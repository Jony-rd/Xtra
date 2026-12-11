package com.github.andreyasadchy.xtra.util.watch

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsCategory
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsField
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsFieldKey
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsLogger
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsSeverity
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsTransport
import com.github.andreyasadchy.xtra.model.stats.ViewingPlaybackMetadata
import com.github.andreyasadchy.xtra.model.ui.Stream
import com.github.andreyasadchy.xtra.model.ui.clampMinutesWatched
import com.github.andreyasadchy.xtra.repository.GraphQLRepository
import com.github.andreyasadchy.xtra.repository.PlayerRepository
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.TwitchApiHelper
import com.github.andreyasadchy.xtra.util.prefs
import com.github.andreyasadchy.xtra.util.tokenPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

enum class MultiviewWatchCreditMode(val prefValue: String) {
    DROPS_AND_VIEWS("drops_and_views"),
    STRICT_DROPS("strict_drops");

    companion object {
        fun fromPrefValue(raw: String?): MultiviewWatchCreditMode = when (raw) {
            STRICT_DROPS.prefValue -> STRICT_DROPS
            else -> DROPS_AND_VIEWS
        }
    }
}

enum class WatchCreditStatusMode {
    COUNTING,
    STARTING,
    PAUSED_REWIND,
    PAUSED_USER,
    PAUSED_CAP,
    OFFLINE,
    NO_AUTH,
    MISSING_STREAM_ID,
    PING_FAILED,
}

data class ChannelWatchCreditStatus(
    val channelId: String? = null,
    val channelLogin: String? = null,
    val mode: WatchCreditStatusMode = WatchCreditStatusMode.STARTING,
    val isBuffering: Boolean = false,
    val isAudioOnly: Boolean = false,
    val isBackground: Boolean = false,
    val isMuted: Boolean = false,
    val inMultiview: Boolean = false,
    val isDropsPriority: Boolean = true,
    val isSignedInView: Boolean = true,
    val minutesLogged: Int = 0,
    val consecutiveOkPings: Int = 0,
    val consecutiveFailedPings: Int = 0,
    val lastPingAtElapsedMs: Long? = null,
    val lastSuccessAtElapsedMs: Long? = null,
    val nextPingAtElapsedMs: Long? = null,
    val lastPingSuccess: Boolean? = null,
    val lastPingError: String? = null,
    val activeStreamId: String? = null,
    val gameId: String? = null,
    val gameName: String? = null,
)

data class TwitchDropSessionSnapshot(
    val dropId: String,
    val currentMinutesWatched: Int,
    val requiredMinutesWatched: Int? = null,
    val channelId: String? = null,
    val channelLogin: String? = null,
    val observedAtElapsedMs: Long = SystemClock.elapsedRealtime(),
)

data class DropAdvanceProgressSnapshot(
    val accountId: String? = null,
    val dropId: String,
    val lastMinutesWatched: Int,
    val lastAdvanceAtElapsedMs: Long,
    val pingsSinceAdvance: Int = 0,
)

/**
 * App-scoped watch-credit coordinator for both single-player (including Audio-Only /
 * Background / disabled chat) and Multiview tiles.
 *
 * Ensures single-player heartbeats survive ChatFragment/Chat disabled states, counts live
 * buffering, requires a full 60s minute before sending minute-watched beacons, and enforces
 * honest Multiview watch-credit caps (Strict 1ch Drops or 2ch Drops+Views).
 */
class WatchCreditTracker(
    private val applicationContext: Context,
    private val appScope: CoroutineScope,
    private val primaryPlaybackWatchState: PrimaryPlaybackWatchStateStore,
    private val graphQLRepository: GraphQLRepository,
    private val playerRepository: PlayerRepository,
    private val diagnosticsLogger: DiagnosticsLogger? = null,
) {
    private val started = AtomicBoolean(false)

    private val _channelStatuses = MutableStateFlow<Map<String, ChannelWatchCreditStatus>>(emptyMap())
    val channelStatuses: StateFlow<Map<String, ChannelWatchCreditStatus>> = _channelStatuses.asStateFlow()

    private val _activeMultiviewStreams = MutableStateFlow<List<Stream>>(emptyList())
    val activeMultiviewStreams: StateFlow<List<Stream>> = _activeMultiviewStreams.asStateFlow()

    private val _focusedDropsChannelKey = MutableStateFlow<String?>(null)
    val focusedDropsChannelKey: StateFlow<String?> = _focusedDropsChannelKey.asStateFlow()

    private val _twitchDropSession = MutableStateFlow<TwitchDropSessionSnapshot?>(null)
    val twitchDropSession: StateFlow<TwitchDropSessionSnapshot?> = _twitchDropSession.asStateFlow()

    // Twitch credits one channel at a time for the whole account. Keep the last known
    // session per channel, so no chat can show another tile's credit.
    private val _dropSessions = MutableStateFlow<Map<String, TwitchDropSessionSnapshot>>(emptyMap())
    val dropSessions: StateFlow<Map<String, TwitchDropSessionSnapshot>> = _dropSessions.asStateFlow()

    private val _lastHermesDropEventAtElapsedMs = MutableStateFlow<Long?>(null)
    val lastHermesDropEventAtElapsedMs: StateFlow<Long?> = _lastHermesDropEventAtElapsedMs.asStateFlow()

    private val _dropAdvanceProgress = MutableStateFlow<DropAdvanceProgressSnapshot?>(null)
    val dropAdvanceProgress: StateFlow<DropAdvanceProgressSnapshot?> = _dropAdvanceProgress.asStateFlow()
    // Always keep 1st (Drops ★) + 2nd stream view counting active without a UI mode toggle.
    private val _multiviewWatchCreditMode = MutableStateFlow(MultiviewWatchCreditMode.DROPS_AND_VIEWS)
    val multiviewWatchCreditMode: StateFlow<MultiviewWatchCreditMode> = _multiviewWatchCreditMode.asStateFlow()
    private val multiviewEligibilityListeners = CopyOnWriteArraySet<() -> Unit>()

    private val singleScheduleInput = MutableStateFlow(
        WatchCreditScheduleInput(
            session = null,
            liveEligible = false,
            dropsStreamLive = null,
            isPlaying = false,
            isBuffering = false,
        ),
    )
    private var singleSchedulerJob: Job? = null
    private var singleStreamResolveJob: Job? = null
    private var singleMetadataPeriodicJob: Job? = null

    @Volatile private var singleObservedGeneration: Long? = null
    @Volatile private var singleObservedChannelKey: String? = null
    @Volatile private var singleObservedStreamId: String? = null
    @Volatile private var singleWatchSessionId: Long = 0L
    @Volatile private var singleSessionPlaybackObserved: Boolean = false
    @Volatile private var singleMetadataBaseStreamId: String? = null
    @Volatile private var singleMetadataBaseGameId: String? = null
    @Volatile private var singleResolvedStreamId: String? = null
    @Volatile private var singleResolvedGameId: String? = null
    @Volatile private var singleResolvedGameName: String? = null
    @Volatile private var singleLastMetadataResolveAtMs: Long = 0L
    @Volatile private var singleStreamOffline: Boolean = false
    @Volatile private var lastSingleNextBeatAtMs: Long? = null
    @Volatile private var multiviewFocusExplicitlyCleared: Boolean = false

    fun start() {
        if (!started.compareAndSet(false, true)) return
        ensureSingleSchedulerRunning()
        appScope.launch(Dispatchers.Default) {
            primaryPlaybackWatchState.state.collectLatest { playback ->
                handlePrimaryPlaybackChanged(playback)
            }
        }
    }

    private fun ensureSingleSchedulerRunning() {
        if (singleSchedulerJob?.isActive == true) return
        singleSchedulerJob = WatchCreditScheduler(
            scope = appScope,
            input = singleScheduleInput,
            nextSecondsOffset = { (FIRST_BEAT_DELAY_MS / 1_000L).toInt().coerceIn(0, 59) },
            initialDelayMillisOverride = FIRST_BEAT_DELAY_MS,
            countBuffering = true,
            onNextBeatScheduled = { nextBeatMs ->
                lastSingleNextBeatAtMs = nextBeatMs
                val current = singleScheduleInput.value.session ?: return@WatchCreditScheduler
                val key = channelKey(current.channelId, current.channelLogin, inMultiview = false)
                _channelStatuses.update { map ->
                    val existing = map[key] ?: return@update map
                    map + (key to existing.copy(nextPingAtElapsedMs = nextBeatMs))
                }
            },
            onMinuteWatched = { session, minute, game, gameId ->
                sendSingleHeartbeat(session, minute, game, gameId)
            },
        ).start()
    }

    private fun handlePrimaryPlaybackChanged(playback: PrimaryPlaybackWatchState?) {
        if (playback == null) {
            singleObservedGeneration = null
            singleObservedChannelKey = null
            singleObservedStreamId = null
            singleSessionPlaybackObserved = false
            singleMetadataBaseStreamId = null
            singleMetadataBaseGameId = null
            singleResolvedStreamId = null
            singleResolvedGameId = null
            singleResolvedGameName = null
            singleLastMetadataResolveAtMs = 0L
            singleStreamOffline = false
            singleStreamResolveJob?.cancel()
            singleStreamResolveJob = null
            singleMetadataPeriodicJob?.cancel()
            singleMetadataPeriodicJob = null
            singleScheduleInput.value = WatchCreditScheduleInput(
                session = null,
                liveEligible = false,
                dropsStreamLive = null,
                isPlaying = false,
                isBuffering = false,
            )
            _channelStatuses.update { map -> map.filterKeys { !it.startsWith("single:") } }
            return
        }

        val metadata = playback.metadata
        val channelId = metadata.normalizedChannelId
        val channelLogin = metadata.channelLogin?.trim()?.takeIf(String::isNotEmpty)
        val chKey = focusKey(channelId, channelLogin)
        val channelChanged = singleObservedChannelKey != chKey
        if (singleObservedGeneration != playback.generation || channelChanged) {
            singleObservedGeneration = playback.generation
            if (channelChanged) {
                singleObservedChannelKey = chKey
                singleObservedStreamId = null
                singleMetadataBaseStreamId = null
                singleMetadataBaseGameId = null
                singleResolvedStreamId = null
                singleResolvedGameId = null
                singleResolvedGameName = null
                singleLastMetadataResolveAtMs = 0L
                singleStreamOffline = false
                singleStreamResolveJob?.cancel()
                singleStreamResolveJob = null
                singleMetadataPeriodicJob?.cancel()
                singleMetadataPeriodicJob = null
            }
        }

        val metadataStreamId = metadata.contentId?.trim()?.takeIf(String::isNotEmpty)
        if (metadataStreamId != null && metadataStreamId != singleMetadataBaseStreamId) {
            singleMetadataBaseStreamId = metadataStreamId
            singleResolvedStreamId = metadataStreamId
            singleStreamOffline = false
        }
        val activeStreamId = singleResolvedStreamId ?: metadataStreamId

        val metadataGameId = metadata.categoryId?.trim()?.takeIf(String::isNotEmpty)
        val metadataGameName = metadata.categoryName?.trim()?.takeIf(String::isNotEmpty)
        if (metadataGameId != null && metadataGameId != singleMetadataBaseGameId) {
            singleMetadataBaseGameId = metadataGameId
            singleResolvedGameId = metadataGameId
            if (metadataGameName != null) {
                singleResolvedGameName = metadataGameName
            }
        }

        val userId = applicationContext.tokenPrefs().getString(C.USER_ID, null)?.takeIf(String::isNotBlank)
        val isLiveContent = metadata.contentType == ViewingPlaybackMetadata.CONTENT_TYPE_LIVE
        val streamChanged = activeStreamId != null &&
            singleObservedStreamId != null &&
            activeStreamId != singleObservedStreamId
        if (channelChanged || streamChanged || !isLiveContent || singleWatchSessionId == 0L) {
            singleWatchSessionId++
            singleSessionPlaybackObserved = false
        }
        if (activeStreamId != null) {
            singleObservedStreamId = activeStreamId
        }
        if (playback.isPlaying || playback.isBuffering) {
            singleSessionPlaybackObserved = true
        }
        val multiviewOwnsChannel = multiviewStreamForChannel(channelId, channelLogin) != null

        if (isLiveContent && !singleStreamOffline && !channelLogin.isNullOrBlank() && channelChanged) {
            appScope.launch(Dispatchers.IO) {
                runCatching {
                    playerRepository.warmUpWatchCredit(
                        networkLibrary = applicationContext.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP),
                        channelLogin = channelLogin,
                    )
                }
            }
        }
        val nowMs = SystemClock.elapsedRealtime()
        val metadataStale = singleLastMetadataResolveAtMs == 0L ||
            (nowMs - singleLastMetadataResolveAtMs) >= SINGLE_METADATA_REFRESH_INTERVAL_MS
        if (isLiveContent && !singleStreamOffline && !multiviewOwnsChannel &&
            (!channelId.isNullOrBlank() || !channelLogin.isNullOrBlank())
        ) {
            ensureSingleMetadataPeriodicRefresh(channelId, channelLogin, playback.generation)
            if (activeStreamId == null || metadataStale) {
                resolveSingleStreamMetadata(channelId, channelLogin, playback.generation)
            }
        } else {
            singleMetadataPeriodicJob?.cancel()
            singleMetadataPeriodicJob = null
        }

        val session = if (
            !multiviewOwnsChannel &&
            userId != null &&
            isLiveContent &&
            playback.liveEligible &&
            !singleStreamOffline &&
            !activeStreamId.isNullOrBlank() &&
            !channelId.isNullOrBlank() &&
            !channelLogin.isNullOrBlank()
        ) {
            WatchCreditSession(
                broadcastId = activeStreamId,
                channelId = channelId,
                channelLogin = channelLogin,
                userId = userId,
                playbackSessionId = singleWatchSessionId,
            )
        } else {
            null
        }

        val effectiveGameName = singleResolvedGameName ?: metadataGameName
        val effectiveGameId = singleResolvedGameId ?: metadataGameId

        val recoveringBuffering = singleSessionPlaybackObserved &&
            !playback.isPlaying &&
            playback.playWhenReady &&
            playback.liveEligible &&
            isLiveContent &&
            !singleStreamOffline &&
            !multiviewOwnsChannel
        val effectiveBuffering = (playback.isBuffering && playback.playWhenReady) || recoveringBuffering
        singleScheduleInput.value = WatchCreditScheduleInput(
            session = session,
            liveEligible = playback.liveEligible && isLiveContent && !multiviewOwnsChannel,
            dropsStreamLive = !singleStreamOffline,
            isPlaying = playback.isPlaying,
            isBuffering = effectiveBuffering,
            game = effectiveGameName,
            gameId = effectiveGameId,
        )

        val statusKey = channelKey(channelId, channelLogin, inMultiview = false)
        _channelStatuses.update { map ->
            val existing = map[statusKey]
            val mode = when {
                userId == null -> WatchCreditStatusMode.NO_AUTH
                singleStreamOffline -> WatchCreditStatusMode.OFFLINE
                isLiveContent && !playback.liveEligible -> WatchCreditStatusMode.PAUSED_REWIND
                !playback.playWhenReady && !playback.isPlaying && !playback.isBuffering -> WatchCreditStatusMode.PAUSED_USER
                activeStreamId.isNullOrBlank() -> WatchCreditStatusMode.MISSING_STREAM_ID
                existing?.lastPingSuccess == false -> WatchCreditStatusMode.PING_FAILED
                (existing?.consecutiveOkPings ?: 0) > 0 -> WatchCreditStatusMode.COUNTING
                else -> WatchCreditStatusMode.STARTING
            }
            val resetCounts = existing?.activeStreamId != null && activeStreamId != null && existing.activeStreamId != activeStreamId
            val base = if (resetCounts || existing == null) {
                ChannelWatchCreditStatus(channelId = channelId, channelLogin = channelLogin, inMultiview = false)
            } else {
                existing
            }
            val cleaned = map.filterKeys { !it.startsWith("single:") || it == statusKey }
            cleaned + (statusKey to base.copy(
                channelId = channelId ?: base.channelId,
                channelLogin = channelLogin ?: base.channelLogin,
                mode = mode,
                isBuffering = effectiveBuffering,
                isAudioOnly = playback.isAudioOnly,
                isBackground = playback.isBackground,
                isMuted = playback.isMuted,
                inMultiview = false,
                isDropsPriority = true,
                nextPingAtElapsedMs = if (session != null) lastSingleNextBeatAtMs else null,
                activeStreamId = activeStreamId ?: base.activeStreamId,
                gameId = effectiveGameId ?: base.gameId,
                gameName = effectiveGameName ?: base.gameName,
            ))
        }
    }

    private fun ensureSingleMetadataPeriodicRefresh(
        channelId: String?,
        channelLogin: String?,
        expectedGeneration: Long,
    ) {
        if (singleMetadataPeriodicJob?.isActive == true) return
        singleMetadataPeriodicJob = appScope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(SINGLE_METADATA_REFRESH_INTERVAL_MS)
                val current = primaryPlaybackWatchState.state.value ?: break
                if (current.generation != expectedGeneration || singleStreamOffline) break
                val meta = current.metadata
                if (meta.contentType != ViewingPlaybackMetadata.CONTENT_TYPE_LIVE) break
                if (multiviewStreamForChannel(meta.normalizedChannelId, meta.channelLogin) != null) break
                resolveSingleStreamMetadata(
                    channelId = meta.normalizedChannelId ?: channelId,
                    channelLogin = meta.channelLogin ?: channelLogin,
                    expectedGeneration = expectedGeneration,
                    force = true,
                )
            }
        }
    }

    private fun resolveSingleStreamMetadata(
        channelId: String?,
        channelLogin: String?,
        expectedGeneration: Long,
        force: Boolean = false,
    ) {
        if (!force && singleStreamResolveJob?.isActive == true) return
        if (force) {
            singleStreamResolveJob?.cancel()
        }
        singleStreamResolveJob = appScope.launch(Dispatchers.IO) {
            try {
                val network = applicationContext.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP)
                val headers = TwitchApiHelper.getGQLHeaders(applicationContext, true)
                val response = graphQLRepository.loadQueryUsersStream(
                    networkLibrary = network,
                    headers = headers,
                    ids = channelId?.takeIf(String::isNotBlank)?.let(::listOf),
                    logins = if (channelId.isNullOrBlank()) channelLogin?.takeIf(String::isNotBlank)?.let(::listOf) else null,
                )
                val stream = response.data?.users?.firstOrNull()?.stream
                val current = primaryPlaybackWatchState.state.value ?: return@launch
                if (current.generation != expectedGeneration) return@launch
                singleLastMetadataResolveAtMs = SystemClock.elapsedRealtime()
                if (stream?.id?.isNotBlank() == true) {
                    singleResolvedStreamId = stream.id
                    stream.game?.id?.takeIf(String::isNotBlank)?.let { singleResolvedGameId = it }
                    stream.game?.displayName?.takeIf(String::isNotBlank)?.let { singleResolvedGameName = it }
                    singleStreamOffline = false
                }
                handlePrimaryPlaybackChanged(primaryPlaybackWatchState.state.value)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(WatchCreditTelemetry.LOG_TAG, "single stream metadata resolve failed", e)
            }
        }
    }

    private suspend fun sendSingleHeartbeat(
        session: WatchCreditSession,
        minute: WatchCreditMinute,
        game: String?,
        gameId: String?,
    ) {
        val currentPlayback = primaryPlaybackWatchState.state.value ?: return
        if (singleWatchSessionId != session.playbackSessionId) return
        if (!matchesChannel(
                currentPlayback.metadata.normalizedChannelId,
                currentPlayback.metadata.channelLogin,
                session.channelId,
                session.channelLogin,
            )
        ) return
        if (multiviewStreamForChannel(session.channelId, session.channelLogin) != null) return

        val networkLibrary = applicationContext.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP)
        val sendResult = playerRepository.sendMinuteWatchedDetailed(
            networkLibrary = networkLibrary,
            userId = session.userId,
            streamId = session.broadcastId,
            channelId = session.channelId,
            channelLogin = session.channelLogin,
            playbackSessionId = session.playbackSessionId ?: 0L,
            isSessionCurrent = {
                val cur = primaryPlaybackWatchState.state.value
                cur != null &&
                    singleWatchSessionId == session.playbackSessionId &&
                    matchesChannel(
                        cur.metadata.normalizedChannelId,
                        cur.metadata.channelLogin,
                        session.channelId,
                        session.channelLogin,
                    ) &&
                    cur.liveEligible &&
                    !singleStreamOffline &&
                    applicationContext.tokenPrefs().getString(C.USER_ID, null) == session.userId
            },
            minutesLogged = minute.minutesLogged,
            secondsOffset = minute.secondsOffset,
            game = game,
            gameId = gameId,
            hidden = false,
            muted = false,
            deviceId = TwitchApiHelper.resolveWatchDeviceId(applicationContext),
        )

        if (sendResult.errorReason == "cancelled") return

        val now = SystemClock.elapsedRealtime()
        if (sendResult.success) {
            _dropAdvanceProgress.update { recordDropAdvancePriorityPing(it, session.userId) }
        }
        val statusKey = channelKey(session.channelId, session.channelLogin, inMultiview = false)
        _channelStatuses.update { map ->
            val existing = map[statusKey] ?: ChannelWatchCreditStatus(
                channelId = session.channelId,
                channelLogin = session.channelLogin,
                inMultiview = false,
            )
            map + (statusKey to existing.copy(
                mode = if (sendResult.success) WatchCreditStatusMode.COUNTING else WatchCreditStatusMode.PING_FAILED,
                minutesLogged = if (sendResult.success) maxOf(existing.minutesLogged, minute.minutesLogged) else existing.minutesLogged,
                consecutiveOkPings = if (sendResult.success) existing.consecutiveOkPings + 1 else 0,
                consecutiveFailedPings = if (sendResult.success) 0 else existing.consecutiveFailedPings + 1,
                lastPingAtElapsedMs = now,
                lastSuccessAtElapsedMs = if (sendResult.success) now else existing.lastSuccessAtElapsedMs,
                lastPingSuccess = sendResult.success,
                lastPingError = sendResult.errorReason,
            ))
        }

        if (diagnosticsLogger?.isEnabled == true) {
            diagnosticsLogger.event(
                category = DiagnosticsCategory.PROGRESSION,
                transport = DiagnosticsTransport.WATCH_CREDIT,
                operation = "WatchProgress",
                event = "heartbeat_result",
                severity = if (sendResult.success) DiagnosticsSeverity.INFO else DiagnosticsSeverity.WARN,
                code = if (sendResult.success) "success" else (sendResult.errorReason ?: "heartbeat_failed"),
                fields = listOf(
                    DiagnosticsField(DiagnosticsFieldKey.LIVE, "true"),
                    DiagnosticsField(DiagnosticsFieldKey.COUNT, minute.minutesLogged.toString()),
                    DiagnosticsField(DiagnosticsFieldKey.TARGET, minute.secondsOffset.toString()),
                    DiagnosticsField(DiagnosticsFieldKey.CHANNEL_ID, session.channelId),
                    DiagnosticsField(DiagnosticsFieldKey.STREAM_ID, session.broadcastId),
                ),
            )
        }
    }

    /** Called by ChatViewModel when Hermes stream-up / stream-down arrives for the active channel. */
    fun notifySingleStreamLiveStatus(
        channelId: String?,
        channelLogin: String?,
        isLive: Boolean,
        newStreamId: String? = null,
    ) {
        val current = primaryPlaybackWatchState.state.value ?: return
        if (!matchesChannel(
                current.metadata.normalizedChannelId,
                current.metadata.channelLogin,
                channelId,
                channelLogin,
            )
        ) return
        singleStreamOffline = !isLive
        if (!isLive) {
            singleResolvedStreamId = null
        } else if (!newStreamId.isNullOrBlank()) {
            singleResolvedStreamId = newStreamId
        } else {
            resolveSingleStreamMetadata(
                channelId = current.metadata.normalizedChannelId,
                channelLogin = current.metadata.channelLogin,
                expectedGeneration = current.generation,
                force = true,
            )
        }
        handlePrimaryPlaybackChanged(primaryPlaybackWatchState.state.value)
    }

    // --- Multiview bridge ---

    fun addMultiviewEligibilityListener(listener: () -> Unit): () -> Unit {
        multiviewEligibilityListeners += listener
        return { multiviewEligibilityListeners -= listener }
    }

    private fun notifyMultiviewEligibilityChanged() {
        multiviewEligibilityListeners.forEach { listener ->
            runCatching { listener() }
        }
    }

    fun setMultiviewWatchCreditMode(mode: MultiviewWatchCreditMode) {
        if (_multiviewWatchCreditMode.value == mode) return
        _multiviewWatchCreditMode.value = mode
        applicationContext.prefs().edit()
            .putString(C.MULTIVIEW_WATCH_CREDIT_MODE, mode.prefValue)
            .apply()
        refreshMultiviewPriorityFlags()
        notifyMultiviewEligibilityChanged()
    }

    fun syncMultiviewSession(
        streams: List<Stream>,
        activeIdentity: String?,
        focusedIdentity: String?,
        audioVolumes: Map<String, Float>,
    ) {
        _activeMultiviewStreams.value = streams
        if (streams.isEmpty()) {
            clearMultiviewState()
            return
        }

        // Preserve explicit user Drops focus if that channel is still in Multiview.
        // By default Drops priority (★) starts OFF until the user explicitly enables it.
        val currentFocus = _focusedDropsChannelKey.value
        val currentFocusStillPresent = currentFocus != null && streams.any {
            matchesChannelKey(currentFocus, it.channelId, it.channelLogin)
        }
        if (!currentFocusStillPresent) {
            _focusedDropsChannelKey.value = null
        }

        val validMvKeys = streams.map { channelKey(it.channelId, it.channelLogin, inMultiview = true) }.toSet()
        _channelStatuses.update { map ->
            applyMultiviewPriorityAndSignedInFlags(
                map.filterKeys { !it.startsWith("mv:") || it in validMvKeys },
            )
        }
        handlePrimaryPlaybackChanged(primaryPlaybackWatchState.state.value)
        notifyMultiviewEligibilityChanged()
    }

    fun setDropsFocusChannel(channelId: String?, channelLogin: String?) {
        val key = focusKey(channelId, channelLogin) ?: return
        val changed = _focusedDropsChannelKey.value != key
        multiviewFocusExplicitlyCleared = false
        _focusedDropsChannelKey.value = key
        if (changed) {
            val now = SystemClock.elapsedRealtime()
            _dropAdvanceProgress.update { it?.copy(lastAdvanceAtElapsedMs = now, pingsSinceAdvance = 0) }
        }
        refreshMultiviewPriorityFlags()
        notifyMultiviewEligibilityChanged()
    }

    fun clearDropsFocus() {
        val changed = _focusedDropsChannelKey.value != null
        multiviewFocusExplicitlyCleared = true
        _focusedDropsChannelKey.value = null
        if (changed) {
            val now = SystemClock.elapsedRealtime()
            _dropAdvanceProgress.update { it?.copy(lastAdvanceAtElapsedMs = now, pingsSinceAdvance = 0) }
        }
        refreshMultiviewPriorityFlags()
        notifyMultiviewEligibilityChanged()
    }

    fun toggleDropsFocusChannel(channelId: String?, channelLogin: String?): Boolean {
        return if (_focusedDropsChannelKey.value != null && isDropsPriorityChannel(channelId, channelLogin)) {
            clearDropsFocus()
            false
        } else {
            setDropsFocusChannel(channelId, channelLogin)
            true
        }
    }

    private fun applyMultiviewPriorityAndSignedInFlags(
        map: Map<String, ChannelWatchCreditStatus>,
    ): Map<String, ChannelWatchCreditStatus> {
        val mvStreams = _activeMultiviewStreams.value
        val signedInKeys = selectSignedInMultiviewKeysForStatuses(
            streams = mvStreams,
            statuses = map,
            dropsFocusKey = _focusedDropsChannelKey.value,
        )
        return map.mapValues { (k, v) ->
            if (!k.startsWith("mv:")) {
                v
            } else {
                val priority = isDropsPriorityChannel(v.channelId, v.channelLogin)
                val signedIn = signedInKeys.any { matchesChannelKey(it, v.channelId, v.channelLogin) }
                if (v.isDropsPriority == priority && v.isSignedInView == signedIn) {
                    v
                } else {
                    v.copy(isDropsPriority = priority, isSignedInView = signedIn)
                }
            }
        }
    }

    private fun refreshMultiviewPriorityFlags() {
        _channelStatuses.update(::applyMultiviewPriorityAndSignedInFlags)
    }

    fun isSignedInMultiviewChannel(channelId: String?, channelLogin: String?): Boolean {
        val mvStreams = _activeMultiviewStreams.value
        if (mvStreams.isEmpty()) return true
        val signedInKeys = selectSignedInMultiviewKeysForStatuses(
            streams = mvStreams,
            statuses = _channelStatuses.value,
            dropsFocusKey = _focusedDropsChannelKey.value,
        )
        return signedInKeys.any { matchesChannelKey(it, channelId, channelLogin) }
    }

    fun isDropsPriorityChannel(channelId: String?, channelLogin: String?): Boolean {
        val mvStreams = _activeMultiviewStreams.value
        if (mvStreams.isEmpty()) return true
        val focused = _focusedDropsChannelKey.value ?: return false
        return matchesChannelKey(focused, channelId, channelLogin)
    }

    fun isMultiviewSignedInTarget(
        channelId: String?,
        channelLogin: String?,
        candidateChannelKeys: Set<String>? = null,
    ): Boolean {
        val targetKey = focusKey(channelId, channelLogin) ?: return false
        val signedIn = selectSignedInMultiviewKeys(
            streams = _activeMultiviewStreams.value,
            dropsFocusKey = _focusedDropsChannelKey.value,
            candidateChannelKeys = candidateChannelKeys,
        )
        return targetKey in signedIn
    }

    fun isMultiviewChannelCreditEligible(
        channelId: String?,
        channelLogin: String?,
        candidateChannelKeys: Set<String>? = null,
    ): Boolean {
        val targetKey = focusKey(channelId, channelLogin) ?: return false
        val eligible = selectEligibleMultiviewKeys(
            streams = _activeMultiviewStreams.value,
            mode = _multiviewWatchCreditMode.value,
            dropsFocusKey = _focusedDropsChannelKey.value,
            focusExplicitlyCleared = multiviewFocusExplicitlyCleared,
            candidateChannelKeys = candidateChannelKeys,
        )
        return targetKey in eligible
    }

    fun updateMultiviewTileStatus(
        channelId: String?,
        channelLogin: String?,
        mode: WatchCreditStatusMode,
        isBuffering: Boolean,
        isAudioOnly: Boolean,
        isBackground: Boolean,
        isMuted: Boolean,
        nextPingAtElapsedMs: Long? = null,
        streamId: String? = null,
        gameId: String? = null,
        gameName: String? = null,
    ) {
        val key = channelKey(channelId, channelLogin, inMultiview = true)
        val priority = isDropsPriorityChannel(channelId, channelLogin)
        var signedInAssignmentChanged = false
        _channelStatuses.update { current ->
            val mvStreams = _activeMultiviewStreams.value
            val dropsFocus = _focusedDropsChannelKey.value
            val prevSignedIn = selectSignedInMultiviewKeysForStatuses(mvStreams, current, dropsFocus)
            val existing = current[key]
            val effectiveMode = if (mode == WatchCreditStatusMode.COUNTING && existing?.lastPingSuccess == false) {
                WatchCreditStatusMode.PING_FAILED
            } else if (mode == WatchCreditStatusMode.COUNTING && (existing?.consecutiveOkPings ?: 0) == 0) {
                WatchCreditStatusMode.STARTING
            } else {
                mode
            }
            val updated = (existing ?: ChannelWatchCreditStatus()).copy(
                channelId = channelId ?: existing?.channelId,
                channelLogin = channelLogin ?: existing?.channelLogin,
                mode = effectiveMode,
                isBuffering = isBuffering,
                isAudioOnly = isAudioOnly,
                isBackground = isBackground,
                isMuted = isMuted,
                inMultiview = true,
                isDropsPriority = priority,
                nextPingAtElapsedMs = if (
                    effectiveMode == WatchCreditStatusMode.PAUSED_CAP ||
                    effectiveMode == WatchCreditStatusMode.PAUSED_USER ||
                    effectiveMode == WatchCreditStatusMode.PAUSED_REWIND ||
                    effectiveMode == WatchCreditStatusMode.OFFLINE ||
                    effectiveMode == WatchCreditStatusMode.NO_AUTH ||
                    effectiveMode == WatchCreditStatusMode.MISSING_STREAM_ID
                ) {
                    null
                } else {
                    nextPingAtElapsedMs ?: existing?.nextPingAtElapsedMs
                },
                activeStreamId = streamId ?: existing?.activeStreamId,
                gameId = gameId ?: existing?.gameId,
                gameName = gameName ?: existing?.gameName,
            )
            val nextMap = applyMultiviewPriorityAndSignedInFlags(current + (key to updated))
            val nextSignedIn = selectSignedInMultiviewKeysForStatuses(mvStreams, nextMap, dropsFocus)
            signedInAssignmentChanged = prevSignedIn != nextSignedIn
            nextMap
        }
        if (signedInAssignmentChanged) {
            notifyMultiviewEligibilityChanged()
        }
    }

    fun recordMultiviewHeartbeat(
        channelId: String?,
        channelLogin: String?,
        minutesLogged: Int,
        result: PlayerRepository.WatchCreditSendResult,
        nextPingAtElapsedMs: Long? = null,
    ) {
        if (result.errorReason == "cancelled") return
        val key = channelKey(channelId, channelLogin, inMultiview = true)
        val now = SystemClock.elapsedRealtime()
        val priority = isDropsPriorityChannel(channelId, channelLogin)
        if (result.success && priority) {
            val accountId = applicationContext.tokenPrefs().getString(C.USER_ID, null)?.takeIf(String::isNotBlank)
            _dropAdvanceProgress.update { recordDropAdvancePriorityPing(it, accountId) }
        }
        _channelStatuses.update { current ->
            val existing = current[key] ?: ChannelWatchCreditStatus(
                channelId = channelId,
                channelLogin = channelLogin,
                inMultiview = true,
            )
            val updated = existing.copy(
                channelId = channelId ?: existing.channelId,
                channelLogin = channelLogin ?: existing.channelLogin,
                mode = if (result.success) WatchCreditStatusMode.COUNTING else WatchCreditStatusMode.PING_FAILED,
                inMultiview = true,
                isDropsPriority = priority,
                minutesLogged = if (result.success) maxOf(existing.minutesLogged, minutesLogged) else existing.minutesLogged,
                consecutiveOkPings = if (result.success) existing.consecutiveOkPings + 1 else 0,
                consecutiveFailedPings = if (result.success) 0 else existing.consecutiveFailedPings + 1,
                lastPingAtElapsedMs = now,
                lastSuccessAtElapsedMs = if (result.success) now else existing.lastSuccessAtElapsedMs,
                nextPingAtElapsedMs = nextPingAtElapsedMs ?: existing.nextPingAtElapsedMs,
                lastPingSuccess = result.success,
                lastPingError = result.errorReason,
            )
            applyMultiviewPriorityAndSignedInFlags(current + (key to updated))
        }
    }

    fun clearMultiviewState() {
        _activeMultiviewStreams.value = emptyList()
        _focusedDropsChannelKey.value = null
        multiviewFocusExplicitlyCleared = false
        _channelStatuses.update { map -> map.filterKeys { !it.startsWith("mv:") } }
        handlePrimaryPlaybackChanged(primaryPlaybackWatchState.state.value)
    }

    // --- Account-wide Twitch drop session attribution ---

    fun recordHermesDropProgress(
        dropId: String,
        currentMinutesWatched: Int,
        requiredMinutesWatched: Int?,
        channelId: String?,
        channelLogin: String?,
    ) {
        val now = SystemClock.elapsedRealtime()
        _lastHermesDropEventAtElapsedMs.value = now
        val attributed = inferSessionChannel(channelId, channelLogin)
        val snapshot = TwitchDropSessionSnapshot(
            dropId = dropId,
            currentMinutesWatched = clampMinutesWatched(currentMinutesWatched, requiredMinutesWatched ?: 0),
            requiredMinutesWatched = requiredMinutesWatched,
            channelId = attributed.first,
            channelLogin = attributed.second,
            observedAtElapsedMs = now,
        )
        if (isCurrentDropCreditChannel(attributed.first, attributed.second)) {
            storeDropSession(attributed.first, attributed.second, snapshot)
        }
    }

    fun recordCurrentDropSession(
        dropId: String,
        currentMinutesWatched: Int,
        requiredMinutesWatched: Int?,
        queriedChannelId: String?,
        queriedChannelLogin: String?,
    ) {
        // The query is account-wide. Only keep it for a channel that really earns credit now,
        // otherwise a guest or Views-only tile would show a credit that it does not have.
        if (!isCurrentDropCreditChannel(queriedChannelId, queriedChannelLogin)) {
            forgetDropSession(queriedChannelId, queriedChannelLogin)
            return
        }
        val now = SystemClock.elapsedRealtime()
        storeDropSession(
            queriedChannelId,
            queriedChannelLogin,
            TwitchDropSessionSnapshot(
                dropId = dropId,
                currentMinutesWatched = clampMinutesWatched(currentMinutesWatched, requiredMinutesWatched ?: 0),
                requiredMinutesWatched = requiredMinutesWatched,
                channelId = queriedChannelId,
                channelLogin = queriedChannelLogin,
                observedAtElapsedMs = now,
            ),
        )
    }

    fun dropSessionForChannel(channelId: String?, channelLogin: String?): TwitchDropSessionSnapshot? {
        if (focusKey(channelId, channelLogin) == null) return null
        return _dropSessions.value.entries.firstOrNull {
            matchesChannelKey(it.key, channelId, channelLogin)
        }?.value
    }

    fun clearTwitchDropSession() {
        _twitchDropSession.value = null
        _dropSessions.value = emptyMap()
    }

    private fun storeDropSession(
        channelId: String?,
        channelLogin: String?,
        snapshot: TwitchDropSessionSnapshot,
    ) {
        val key = focusKey(channelId, channelLogin) ?: return
        _dropSessions.update { current ->
            current.filterKeys { !matchesChannelKey(it, channelId, channelLogin) } + (key to snapshot)
        }
        _twitchDropSession.value = snapshot
    }

    private fun forgetDropSession(channelId: String?, channelLogin: String?) {
        if (focusKey(channelId, channelLogin) == null) return
        _dropSessions.update { current ->
            current.filterKeys { !matchesChannelKey(it, channelId, channelLogin) }
        }
    }

    /** True only when this channel is really sending watch minutes for Drops. */
    private fun isCurrentDropCreditChannel(channelId: String?, channelLogin: String?): Boolean {
        val status = statusForChannel(channelId, channelLogin)
        if (status == null) {
            // Before the first heartbeat, trust only the active single-player channel.
            val single = primaryPlaybackWatchState.state.value?.metadata ?: return false
            return single.contentType == ViewingPlaybackMetadata.CONTENT_TYPE_LIVE &&
                matchesChannel(
                    single.normalizedChannelId,
                    single.channelLogin,
                    channelId,
                    channelLogin,
                )
        }
        if (status.inMultiview &&
            (!status.isSignedInView || !isMultiviewChannelCreditEligible(channelId, channelLogin))
        ) {
            return false
        }
        return when (status.mode) {
            WatchCreditStatusMode.STARTING,
            WatchCreditStatusMode.COUNTING,
            WatchCreditStatusMode.PING_FAILED,
            WatchCreditStatusMode.PAUSED_REWIND,
            WatchCreditStatusMode.PAUSED_CAP,
            WatchCreditStatusMode.MISSING_STREAM_ID -> true
            else -> false
        }
    }

    fun reconcileDropAdvanceProgress(
        accountId: String?,
        dropId: String?,
        currentMinutesWatched: Int?,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ): DropAdvanceProgressSnapshot? {
        var latest: DropAdvanceProgressSnapshot? = null
        _dropAdvanceProgress.update { current ->
            reconcileDropAdvanceSnapshot(
                current = current,
                accountId = accountId,
                dropId = dropId,
                currentMinutesWatched = currentMinutesWatched,
                nowElapsedMs = nowElapsedMs,
            ).also { latest = it }
        }
        return latest
    }

    fun currentDropAdvanceProgress(accountId: String?): DropAdvanceProgressSnapshot? {
        val snap = _dropAdvanceProgress.value ?: return null
        return if (!accountId.isNullOrBlank() && snap.accountId == accountId) snap else null
    }

    private fun inferSessionChannel(
        fallbackChannelId: String?,
        fallbackChannelLogin: String?,
    ): Pair<String?, String?> {
        // Never guess. A Hermes drop-progress event has no channel, so use the channel that
        // most recently sent a successful watch minute. Fall back only for a proven channel.
        if (isCurrentDropCreditChannel(fallbackChannelId, fallbackChannelLogin)) {
            return fallbackChannelId to fallbackChannelLogin
        }
        val best = _channelStatuses.value.values
            .filter { it.lastSuccessAtElapsedMs != null }
            .filter { isCurrentDropCreditChannel(it.channelId, it.channelLogin) }
            .maxByOrNull { it.lastSuccessAtElapsedMs ?: 0L }
        if (best != null) return best.channelId to best.channelLogin
        return fallbackChannelId to fallbackChannelLogin
    }

    fun statusForChannel(channelId: String?, channelLogin: String?): ChannelWatchCreditStatus? {
        val values = _channelStatuses.value.values
        return values.firstOrNull {
            it.inMultiview && matchesChannel(it.channelId, it.channelLogin, channelId, channelLogin)
        } ?: values.firstOrNull {
            !it.inMultiview && matchesChannel(it.channelId, it.channelLogin, channelId, channelLogin)
        }
    }

    fun multiviewStreamForChannel(channelId: String?, channelLogin: String?): Stream? =
        _activeMultiviewStreams.value.firstOrNull {
            matchesChannel(it.channelId, it.channelLogin, channelId, channelLogin)
        }

    companion object {
        const val FIRST_BEAT_DELAY_MS = 15_000L
        const val MINUTE_INTERVAL_MS = 60_000L
        private const val SINGLE_METADATA_REFRESH_INTERVAL_MS = 3 * 60_000L

        internal fun reconcileDropAdvanceSnapshot(
            current: DropAdvanceProgressSnapshot?,
            accountId: String?,
            dropId: String?,
            currentMinutesWatched: Int?,
            nowElapsedMs: Long,
        ): DropAdvanceProgressSnapshot? {
            val normalizedAccount = accountId?.takeIf(String::isNotBlank) ?: return null
            if (current != null && current.accountId != normalizedAccount) {
                return if (dropId != null && currentMinutesWatched != null) {
                    DropAdvanceProgressSnapshot(
                        accountId = normalizedAccount,
                        dropId = dropId,
                        lastMinutesWatched = currentMinutesWatched,
                        lastAdvanceAtElapsedMs = nowElapsedMs,
                        pingsSinceAdvance = 0,
                    )
                } else {
                    null
                }
            }
            if (dropId == null || currentMinutesWatched == null) {
                return current
            }
            if (current == null || current.dropId != dropId) {
                return DropAdvanceProgressSnapshot(
                    accountId = normalizedAccount,
                    dropId = dropId,
                    lastMinutesWatched = currentMinutesWatched,
                    lastAdvanceAtElapsedMs = nowElapsedMs,
                    pingsSinceAdvance = 0,
                )
            }
            return if (currentMinutesWatched > current.lastMinutesWatched) {
                current.copy(
                    lastMinutesWatched = currentMinutesWatched,
                    lastAdvanceAtElapsedMs = nowElapsedMs,
                    pingsSinceAdvance = 0,
                )
            } else {
                current
            }
        }

        internal fun recordDropAdvancePriorityPing(
            current: DropAdvanceProgressSnapshot?,
            accountId: String?,
        ): DropAdvanceProgressSnapshot? {
            val normalizedAccount = accountId?.takeIf(String::isNotBlank) ?: return current
            if (current == null || current.accountId != normalizedAccount) return current
            return current.copy(pingsSinceAdvance = current.pingsSinceAdvance + 1)
        }

        fun channelFocusKey(channelId: String?, channelLogin: String?): String? =
            focusKey(channelId, channelLogin)

        internal fun isMultiviewDropsTarget(
            isDropsPriority: Boolean,
            hasDropsFocus: Boolean,
            isFirstActiveStream: Boolean,
        ): Boolean = if (hasDropsFocus) isDropsPriority else isFirstActiveStream

        internal fun multiviewPayloadFlags(
            isDropsPriority: Boolean,
            hasDropsFocus: Boolean,
            isFirstActiveStream: Boolean,
        ): Pair<Boolean, Boolean> {
            val primaryForeground = isMultiviewDropsTarget(
                isDropsPriority = isDropsPriority,
                hasDropsFocus = hasDropsFocus,
                isFirstActiveStream = isFirstActiveStream,
            )
            return (!primaryForeground) to (!primaryForeground)
        }

        internal fun selectEligibleMultiviewKeys(
            streams: List<Stream>,
            mode: MultiviewWatchCreditMode,
            dropsFocusKey: String?,
            focusExplicitlyCleared: Boolean,
            candidateChannelKeys: Set<String>? = null,
        ): Set<String> {
            if (streams.isEmpty()) return emptySet()
            val maxAllowed = when (mode) {
                MultiviewWatchCreditMode.STRICT_DROPS -> 1
                MultiviewWatchCreditMode.DROPS_AND_VIEWS -> 4
            }
            val orderedKeys = buildList {
                if (dropsFocusKey != null) {
                    add(dropsFocusKey)
                } else if (!focusExplicitlyCleared) {
                    streams.firstOrNull()?.let { first ->
                        focusKey(first.channelId, first.channelLogin)?.let(::add)
                    }
                }
                streams.forEach { stream ->
                    focusKey(stream.channelId, stream.channelLogin)?.let(::add)
                }
            }.distinct()

            val selected = linkedSetOf<String>()
            for (key in orderedKeys) {
                if (candidateChannelKeys != null && key !in candidateChannelKeys) continue
                selected += key
                if (selected.size >= maxAllowed) break
            }
            return selected
        }

        internal fun isStatusCandidateForSignedInSlot(mode: WatchCreditStatusMode): Boolean =
            mode != WatchCreditStatusMode.OFFLINE &&
                mode != WatchCreditStatusMode.PAUSED_USER &&
                mode != WatchCreditStatusMode.PAUSED_REWIND

        internal fun selectSignedInMultiviewKeysForStatuses(
            streams: List<Stream>,
            statuses: Map<String, ChannelWatchCreditStatus>,
            dropsFocusKey: String?,
        ): Set<String> {
            if (streams.isEmpty()) return emptySet()
            val candidateChannelKeys = streams.mapNotNullTo(linkedSetOf()) { stream ->
                val key = focusKey(stream.channelId, stream.channelLogin) ?: return@mapNotNullTo null
                val status = statuses.values.firstOrNull {
                    it.inMultiview && matchesChannel(it.channelId, it.channelLogin, stream.channelId, stream.channelLogin)
                }
                if (status == null || isStatusCandidateForSignedInSlot(status.mode)) key else null
            }
            return selectSignedInMultiviewKeys(
                streams = streams,
                dropsFocusKey = dropsFocusKey,
                candidateChannelKeys = candidateChannelKeys,
            )
        }

        internal fun selectSignedInMultiviewKeys(
            streams: List<Stream>,
            dropsFocusKey: String?,
            candidateChannelKeys: Set<String>? = null,
        ): Set<String> {
            if (streams.isEmpty()) return emptySet()
            if (dropsFocusKey != null) {
                // Keep Drops (★) protected on a single signed-in stream so Twitch never throttles Drops.
                val present = streams.any {
                    matchesChannelKey(dropsFocusKey, it.channelId, it.channelLogin)
                }
                val active = candidateChannelKeys == null || dropsFocusKey in candidateChannelKeys
                return if (present && active) setOf(dropsFocusKey) else emptySet()
            }
            // Drops (★) OFF: use up to Twitch's 2-stream account limit for real account views & watch-time.
            val selected = linkedSetOf<String>()
            for (stream in streams) {
                val key = focusKey(stream.channelId, stream.channelLogin) ?: continue
                if (candidateChannelKeys != null && key !in candidateChannelKeys) continue
                selected += key
                if (selected.size >= 2) break
            }
            return selected
        }

        private fun channelKey(channelId: String?, channelLogin: String?, inMultiview: Boolean): String {
            val prefix = if (inMultiview) "mv:" else "single:"
            val id = channelId?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            val login = channelLogin?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            return prefix + (id?.let { "id:$it" } ?: "login:${login.orEmpty()}")
        }

        private fun focusKey(channelId: String?, channelLogin: String?): String? {
            val id = channelId?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            val login = channelLogin?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            if (id == null && login == null) return null
            return buildString {
                if (id != null) append("id:$id;")
                if (login != null) append("login:$login;")
            }
        }

        private fun matchesChannelKey(key: String, channelId: String?, channelLogin: String?): Boolean {
            val id = channelId?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            val login = channelLogin?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            if (id != null && key.contains("id:$id")) return true
            if (login != null && key.contains("login:$login")) return true
            return false
        }

        fun matchesChannel(
            firstId: String?,
            firstLogin: String?,
            secondId: String?,
            secondLogin: String?,
        ): Boolean {
            val id1 = firstId?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            val id2 = secondId?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            if (id1 != null && id2 != null && id1 == id2) return true

            val login1 = firstLogin?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            val login2 = secondLogin?.trim()?.takeIf(String::isNotEmpty)?.lowercase(Locale.ROOT)
            if (login1 != null && login2 != null && login1 == login2) return true

            return false
        }
    }
}
