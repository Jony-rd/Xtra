package com.github.andreyasadchy.xtra.ui.multiview

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsCategory
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsField
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsFieldKey
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsLogger
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsSeverity
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsTransport
import com.github.andreyasadchy.xtra.model.chat.Raid
import com.github.andreyasadchy.xtra.model.ui.Stream
import com.github.andreyasadchy.xtra.repository.DropsRepository
import com.github.andreyasadchy.xtra.repository.GraphQLRepository
import com.github.andreyasadchy.xtra.repository.HelixRepository
import com.github.andreyasadchy.xtra.repository.PlayerRepository
import kotlinx.coroutines.delay
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewBackgroundControlBridge
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewPlaybackAuth
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewPlaybackCoordinator
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewPlaybackSnapshot
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewQualityMode
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewQualityPolicy
import com.github.andreyasadchy.xtra.ui.multiview.ui.MultiviewLayoutMode
import com.github.andreyasadchy.xtra.ui.multiview.ui.MultiviewOverlayPipController
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.TwitchApiHelper
import com.github.andreyasadchy.xtra.util.httpProxyHost
import com.github.andreyasadchy.xtra.util.httpProxyPort
import com.github.andreyasadchy.xtra.util.prefs
import com.github.andreyasadchy.xtra.util.watch.ChannelWatchCreditStatus
import com.github.andreyasadchy.xtra.util.watch.MultiviewWatchCreditMode
import com.github.andreyasadchy.xtra.util.watch.WatchCreditStatusMode
import com.github.andreyasadchy.xtra.util.watch.WatchCreditTracker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.X509TrustManager
import kotlin.math.roundToInt

class MultiviewViewModel(
    private val applicationContext: Context,
    private val savedStateHandle: SavedStateHandle,
    private val graphQLRepository: GraphQLRepository,
    private val helixRepository: HelixRepository,
    private val playerRepository: PlayerRepository,
    private val trustManager: Lazy<X509TrustManager>,
    private val diagnosticsLogger: DiagnosticsLogger? = null,
    private val watchCreditTracker: WatchCreditTracker? = null,
    private val dropsRepository: DropsRepository? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(loadState())
    val state: StateFlow<MultiviewSessionState> = _state.asStateFlow()

    private val _playback = MutableStateFlow<Map<String, MultiviewPlaybackSnapshot>>(emptyMap())
    val playback: StateFlow<Map<String, MultiviewPlaybackSnapshot>> = _playback.asStateFlow()
    private val bannerUrlCache = ConcurrentHashMap<String, String>()
    private val previousNonAudioQualityOverrides = mutableMapOf<String, String?>()
    private val lastNonZeroVolumes = mutableMapOf<String, Float>()
    private var raidMonitoringJob: Job? = null
    private var backgroundDropsAutoClaimJob: Job? = null
    private var raidMonitor: MultiviewRaidMonitor? = null
    private var raidMonitoringGeneration: Any? = null
    private var raidPreferenceListenerRegistered = false
    private val raidPreferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == C.MULTIVIEW_RAIDS || key == C.CHAT_RAIDS_SHOW) {
            viewModelScope.launch { syncRaidMonitoring() }
        }
    }

    // Explicit type: the coordinator callbacks below reference this property, so
    // without it the compiler has to infer a type that depends on itself.
    val playbackCoordinator: MultiviewPlaybackCoordinator = MultiviewPlaybackCoordinator(
        context = applicationContext,
        loadPlaylist = ::loadStreamPlaylist,
        loadCleanPlaylist = ::loadCleanStreamPlaylist,
        onSnapshot = ::updatePlaybackSnapshot,
        checkStreamLive = ::isChannelLive,
        sendWatchCredit = { session, minutesLogged, secondsOffset, game, gameId ->
            val playbackSessionId = session.playbackSessionId
                ?: return@MultiviewPlaybackCoordinator false
            val networkLibrary = applicationContext.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP)
            val auth = resolvePlaybackAuthForChannel(
                channelId = session.channelId,
                channelLogin = session.channelLogin,
                excludeMissingStreamId = true,
            )
            val isSignedInTarget = auth.signedIn
            val sendResult = playerRepository.sendMinuteWatchedDetailed(
                networkLibrary = networkLibrary,
                userId = if (isSignedInTarget) session.userId else null,
                streamId = session.broadcastId,
                channelId = session.channelId,
                channelLogin = session.channelLogin,
                playbackSessionId = playbackSessionId,
                isSessionCurrent = { playbackCoordinator.isWatchCreditSessionCurrent(session) },
                minutesLogged = minutesLogged,
                secondsOffset = secondsOffset,
                game = game,
                gameId = gameId,
                hidden = false,
                muted = false,
                deviceId = auth.deviceId,
                loggedIn = isSignedInTarget,
            )
            watchCreditTracker?.recordMultiviewHeartbeat(
                channelId = session.channelId,
                channelLogin = session.channelLogin,
                minutesLogged = minutesLogged,
                result = sendResult,
            )
            val success = sendResult.success
            if (success && isSignedInTarget &&
                watchCreditTracker?.isDropsPriorityChannel(session.channelId, session.channelLogin) == true
            ) {
                scheduleBackgroundAutoClaimIfNeeded()
            }
            if (diagnosticsLogger?.isEnabled == true) {
                diagnosticsLogger.event(
                    category = DiagnosticsCategory.PROGRESSION,
                    transport = DiagnosticsTransport.WATCH_CREDIT,
                    operation = "WatchProgress",
                    event = "heartbeat_result",
                    severity = if (success) DiagnosticsSeverity.INFO else DiagnosticsSeverity.WARN,
                    code = if (success) "success" else "heartbeat_failed",
                    fields = listOf(
                        DiagnosticsField(DiagnosticsFieldKey.LIVE, "true"),
                        DiagnosticsField(DiagnosticsFieldKey.COUNT, minutesLogged.toString()),
                        DiagnosticsField(DiagnosticsFieldKey.TARGET, secondsOffset.toString()),
                        DiagnosticsField(DiagnosticsFieldKey.CHANNEL_ID, session.channelId),
                        DiagnosticsField(DiagnosticsFieldKey.STREAM_ID, session.broadcastId),
                    ),
                )
            }
            success
        },
        resolveStreamMetadata = ::resolveLiveStream,
        resolvePlaybackAuth = { stream ->
            resolvePlaybackAuthForChannel(
                channelId = stream.channelId,
                channelLogin = stream.channelLogin,
                excludeMissingStreamId = false,
            )
        },
        onStreamMetadataRefreshed = ::applyRefreshedStreamMetadata,
    )

    init {
        attachBackgroundControlBridge()
    }

    fun initialize(initialStream: Stream?) {
        val current = _state.value
        val next = initializeStateOnce(
            savedStateHandle = savedStateHandle,
            state = current,
            initialStream = initialStream,
            initialAudioVolume = { if (current.streams.isEmpty()) defaultAudioVolume() else 0f },
        ) ?: return
        if (next != current) update(next)
    }

    fun startRaidMonitoring() {
        if (raidMonitoringJob != null) return
        applicationContext.prefs().registerOnSharedPreferenceChangeListener(raidPreferenceListener)
        raidPreferenceListenerRegistered = true
        raidMonitoringJob = viewModelScope.launch {
            state.collect { syncRaidMonitoring() }
        }
    }

    fun stopRaidMonitoring() {
        if (raidPreferenceListenerRegistered) {
            applicationContext.prefs().unregisterOnSharedPreferenceChangeListener(raidPreferenceListener)
            raidPreferenceListenerRegistered = false
        }
        raidMonitoringGeneration = null
        raidMonitoringJob?.cancel()
        raidMonitoringJob = null
        raidMonitor?.close()
        raidMonitor = null
    }

    private fun syncRaidMonitoring() {
        if (!isRaidMonitoringEnabled()) {
            raidMonitoringGeneration = null
            raidMonitor?.close()
            raidMonitor = null
            return
        }

        val monitor = raidMonitor ?: run {
            val generation = Any()
            val created = MultiviewRaidMonitor.create(
                context = applicationContext,
                trustManager = trustManager,
                scope = viewModelScope,
                diagnosticsLogger = diagnosticsLogger,
                resolveChannelId = { stream ->
                    stream.channelLogin
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                        ?.let { resolveLiveStream(it)?.channelId }
                },
                onRaid = { identity, raid ->
                    if (raidMonitoringGeneration === generation) {
                        viewModelScope.launch { handleRaid(identity, raid) }
                    }
                },
            )
            raidMonitoringGeneration = generation
            raidMonitor = created
            created
        }
        monitor.sync(_state.value.streams)
    }

    private fun isRaidMonitoringEnabled(): Boolean {
        val preferences = applicationContext.prefs()
        return preferences.getBoolean(C.MULTIVIEW_RAIDS, true) &&
            preferences.getBoolean(C.CHAT_RAIDS_SHOW, true)
    }

    fun addStreams(streams: Collection<Stream>) {
        val next = streams.fold(_state.value) { state, stream ->
            MultiviewSessionReducer.add(
                state = state,
                stream = stream,
                initialAudioVolume = if (state.streams.isEmpty()) defaultAudioVolume() else 0f,
            )
        }
        update(next)
    }

    fun replaceStream(identity: String, stream: Stream) {
        val current = _state.value
        update(
            MultiviewSessionReducer.replace(
                state = current,
                identity = identity,
                stream = stream,
                initialAudioVolume = if (current.activeIdentity.equals(identity, true)) {
                    defaultAudioVolume()
                } else {
                    0f
                },
            ),
        )
        previousNonAudioQualityOverrides.keys.removeAll { it.equals(identity, true) }
        _playback.value = cleanupPlaybackSnapshots(_playback.value, identity, _state.value)
    }

    fun removeStream(identity: String) = remove(identity)

    fun remove(identity: String) {
        val current = _state.value
        val wasFocused = current.focusedIdentity.equals(identity, true)
        val next = MultiviewSessionReducer.remove(current, identity)
        update(
            if (wasFocused) {
                next.copy(layoutMode = next.layoutBeforeFocus ?: next.layoutMode, layoutBeforeFocus = null)
            } else {
                next
            },
        )
        previousNonAudioQualityOverrides.keys.removeAll { it.equals(identity, true) }
        _playback.value = cleanupPlaybackSnapshots(_playback.value, identity, _state.value)
    }

    fun reorder(identity: String, targetIndex: Int) {
        update(MultiviewSessionReducer.reorder(_state.value, identity, targetIndex))
    }

    fun setActive(identity: String) {
        update(MultiviewSessionReducer.setActive(_state.value, identity))
    }

    fun setFocus(identity: String?) {
        val current = _state.value
        if (identity == null) {
            update(
                current.copy(
                    focusedIdentity = null,
                    layoutMode = current.layoutBeforeFocus ?: current.layoutMode,
                    layoutBeforeFocus = null,
                ),
            )
        } else if (current.identities.any { it.equals(identity, true) }) {
            val nextVolumes = current.audioVolumes.toMutableMap()
            val currentVol = nextVolumes[identity] ?: 0f
            if (currentVol <= 0.01f) {
                nextVolumes[identity] = defaultAudioVolume()
            }
            update(
                current.copy(
                    focusedIdentity = identity,
                    layoutBeforeFocus = current.layoutBeforeFocus ?: current.layoutMode.takeUnless { it == MultiviewLayoutMode.FOCUS },
                    layoutMode = MultiviewLayoutMode.FOCUS,
                    audioVolumes = nextVolumes,
                    activeIdentity = identity,
                ),
            )
        }
    }

    fun setLayoutMode(mode: MultiviewLayoutMode) {
        if (mode == MultiviewLayoutMode.FOCUS) {
            update(_state.value.copy(layoutMode = mode))
        } else {
            update(_state.value.copy(layoutMode = mode, focusedIdentity = null, layoutBeforeFocus = null))
        }
    }

    fun setFillVideo(fill: Boolean) {
        applicationContext.prefs().edit().putBoolean(C.MULTIVIEW_FILL, fill).apply()
        update(_state.value.copy(fillVideo = fill))
    }

    fun setChat(visible: Boolean, identity: String? = _state.value.chatIdentity) {
        update(_state.value.copy(chatVisible = visible, chatIdentity = identity))
    }

    fun toggleChatSide() {
        val next = !_state.value.chatOnLeft
        applicationContext.prefs().edit().putBoolean(C.MULTIVIEW_CHAT_ON_LEFT, next).apply()
        update(_state.value.copy(chatOnLeft = next))
    }

    fun setQualityMode(mode: MultiviewQualityMode) {
        applicationContext.prefs().edit().putString(C.MULTIVIEW_QUALITY_MODE, mode.name).apply()
        update(_state.value.copy(qualityMode = mode))
    }

    fun setQualityOverride(identity: String, label: String?) {
        val overrides = _state.value.qualityOverrides.toMutableMap()
        // The UI already maps its localized Smart label to null. Keeping this
        // API language-neutral avoids treating a translated label as a real
        // manual quality override.
        if (!MultiviewQualityPolicy.isAudioOnlyOverride(label)) {
            previousNonAudioQualityOverrides.keys.removeAll { it.equals(identity, true) }
        }
        if (label.isNullOrBlank()) {
            overrides.remove(identity)
        } else {
            overrides[identity] = label
        }
        update(_state.value.copy(qualityOverrides = overrides))
    }

    fun isAudioOnly(identity: String): Boolean {
        val current = _state.value.qualityOverrides
        val existingKey = current.keys.firstOrNull { it.equals(identity, true) } ?: identity
        return MultiviewQualityPolicy.isAudioOnlyOverride(current[existingKey])
    }

    fun toggleAudioOnly(identity: String) {
        val nextOverrides = toggleAudioOnlyOverride(
            qualityOverrides = _state.value.qualityOverrides,
            identity = identity,
            previousNonAudioOverrides = previousNonAudioQualityOverrides,
        )
        update(_state.value.copy(qualityOverrides = nextOverrides))
    }

    fun setAudioVolume(identity: String, volume: Float, persist: Boolean = true) {
        update(
            next = MultiviewSessionReducer.setAudioVolume(_state.value, identity, volume),
            persist = persist,
        )
    }

    fun toggleAudio(identity: String) {
        val current = _state.value.audioVolumes[identity] ?: 0f
        setAudioVolume(
            identity,
            if (current > 0f) 0f else defaultAudioVolume().takeIf { it > 0f } ?: 1f,
        )
    }

    fun audioVolume(identity: String): Float {
        return _state.value.audioVolumes[identity]
            ?: if (_state.value.activeIdentity.equals(identity, true)) defaultAudioVolume() else 0f
    }

    fun persistSession() {
        persistSession(_state.value)
    }

    fun onStart() {
        val current = _state.value
        watchCreditTracker?.syncMultiviewSession(
            streams = current.streams,
            activeIdentity = current.activeIdentity,
            focusedIdentity = current.focusedIdentity,
            audioVolumes = current.audioVolumes,
        )
        playbackCoordinator.onStart()
    }

    fun releaseAll() {
        MultiviewOverlayPipController.dismiss(stopPlayback = false)
        playbackCoordinator.releaseAll()
        watchCreditTracker?.clearMultiviewState()
    }
    fun onStop(allowBackground: Boolean = true, inPictureInPicture: Boolean = false) =
        playbackCoordinator.onStop(allowBackground, inPictureInPicture)

    private fun bannerCacheKey(stream: Stream): String? =
        stream.channelId?.takeIf { it.isNotBlank() }
            ?: stream.channelLogin?.trim()?.lowercase()?.takeIf { it.isNotBlank() }

    fun hasResolvedBanner(stream: Stream): Boolean =
        bannerCacheKey(stream)?.let(bannerUrlCache::containsKey) == true

    fun cachedBannerUrl(stream: Stream): String? =
        bannerCacheKey(stream)?.let(bannerUrlCache::get)?.takeIf { it.isNotEmpty() }

    suspend fun resolveChannelBannerUrl(stream: Stream): String? {
        val key = bannerCacheKey(stream) ?: return null
        bannerUrlCache[key]?.let { cached ->
            return cached.takeIf { it.isNotEmpty() }
        }
        var confirmedNoBanner = false
        val resolved = try {
            val fromCache = (applicationContext as? XtraApp)?.xtraModule?.metadataCache
                ?.readChannel(stream.channelId, stream.channelLogin)
                ?.user?.bannerImageURL?.trim()?.takeIf { it.isNotEmpty() }
            if (fromCache != null) {
                fromCache
            } else {
                val preferences = applicationContext.prefs()
                val networkLibrary = preferences.getString(C.NETWORK_LIBRARY, C.OKHTTP)
                val gqlHeaders = TwitchApiHelper.getGQLHeaders(applicationContext, true)
                val user = graphQLRepository.loadQueryUserChannelPage(
                    networkLibrary = networkLibrary,
                    headers = gqlHeaders,
                    id = stream.channelId,
                    login = if (stream.channelId.isNullOrBlank()) stream.channelLogin else null,
                ).data?.user
                if (user != null) {
                    val banner = user.bannerImageURL?.trim()?.takeIf { it.isNotEmpty() }
                    if (banner == null) confirmedNoBanner = true
                    banner
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }
        if (resolved != null) {
            bannerUrlCache[key] = resolved
        } else if (confirmedNoBanner) {
            bannerUrlCache[key] = ""
        }
        return resolved
    }

    private suspend fun isChannelLive(channelLogin: String): Boolean? {
        return try {
            val preferences = applicationContext.prefs()
            val networkLibrary = preferences.getString(C.NETWORK_LIBRARY, C.OKHTTP)
            val gqlHeaders = TwitchApiHelper.getGQLHeaders(applicationContext, true)
            val user = graphQLRepository.loadQueryUsersStream(
                networkLibrary = networkLibrary,
                headers = gqlHeaders,
                logins = listOf(channelLogin),
            ).data?.users?.firstOrNull() ?: return null
            user.stream != null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            null
        }
    }

    suspend fun resolveLiveStream(channelLogin: String): Stream? {
        val preferences = applicationContext.prefs()
        val networkLibrary = preferences.getString(C.NETWORK_LIBRARY, C.OKHTTP)
        val gqlHeaders = TwitchApiHelper.getGQLHeaders(applicationContext, true)
        val helixHeaders = TwitchApiHelper.getHelixHeaders(applicationContext)

        try {
            graphQLRepository.loadQueryUsersStream(
                networkLibrary = networkLibrary,
                headers = gqlHeaders,
                logins = listOf(channelLogin),
            ).data?.users?.firstOrNull()?.let { user ->
                user.stream?.let { stream ->
                    return Stream(
                        id = stream.id,
                        channelId = user.id,
                        channelLogin = user.login,
                        channelName = user.displayName,
                        channelImageURL = user.profileImageURL,
                        gameId = stream.game?.id,
                        gameSlug = stream.game?.slug,
                        gameName = stream.game?.displayName,
                        title = stream.broadcaster?.broadcastSettings?.title,
                        thumbnailURL = stream.previewImageURL,
                        createdAt = stream.createdAt?.toString(),
                        viewerCount = stream.viewersCount,
                        tags = stream.freeformTags?.mapNotNull { tag -> tag.name },
                    )
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // Helix below is a useful fallback when the persisted GraphQL query is unavailable.
        }

        return runCatching {
            helixRepository.getStreams(
                networkLibrary = networkLibrary,
                headers = helixHeaders,
                logins = listOf(channelLogin),
            ).data.firstOrNull()?.let { stream ->
                Stream(
                    id = stream.id,
                    channelId = stream.channelId,
                    channelLogin = stream.channelLogin,
                    channelName = stream.channelName,
                    gameId = stream.gameId,
                    gameName = stream.gameName,
                    title = stream.title,
                    thumbnailURL = stream.thumbnailURL,
                    createdAt = stream.startedAt,
                    viewerCount = stream.viewerCount,
                    tags = stream.tags,
                )
            }
        }.getOrNull()
    }

    private fun resolvePlaybackAuthForChannel(
        channelId: String?,
        channelLogin: String?,
        excludeMissingStreamId: Boolean,
    ): MultiviewPlaybackAuth {
        val preferences = applicationContext.prefs()
        val streamsSnapshot = state.value.streams
        val activeCandidateKeys = streamsSnapshot.mapNotNullTo(linkedSetOf()) { stream ->
            val status = watchCreditTracker?.statusForChannel(stream.channelId, stream.channelLogin)
            val inactive = status != null && status.inMultiview && (
                !WatchCreditTracker.isStatusCandidateForSignedInSlot(status.mode) ||
                    (excludeMissingStreamId && status.mode == WatchCreditStatusMode.MISSING_STREAM_ID)
                )
            if (inactive) {
                null
            } else {
                WatchCreditTracker.channelFocusKey(
                    stream.channelId,
                    stream.channelLogin,
                ) ?: WatchCreditTracker.channelFocusKey(
                    status?.channelId,
                    status?.channelLogin,
                )
            }
        }
        val isSignedInTarget = watchCreditTracker?.isMultiviewSignedInTarget(
            channelId = channelId,
            channelLogin = channelLogin,
            candidateChannelKeys = activeCandidateKeys.ifEmpty { null },
        ) ?: true
        val slotIndex = streamsSnapshot.indexOfFirst { stream ->
            WatchCreditTracker.matchesChannel(
                stream.channelId,
                stream.channelLogin,
                channelId,
                channelLogin,
            )
        }.coerceAtLeast(0)
        // When ★ is ON, only ★ sends signed-in (both Spade & Usher HLS) so Twitch protects Drops;
        // when ★ is OFF, up to 2 streams send signed-in and remaining slots play/ping as distinct guests.
        val deviceId = if (isSignedInTarget) {
            TwitchApiHelper.resolveWatchDeviceId(applicationContext)
        } else {
            TwitchApiHelper.resolveGuestWatchDeviceId(applicationContext, slotIndex)
        }
        val includeToken = if (isSignedInTarget) {
            preferences.getBoolean(C.TOKEN_INCLUDE_TOKEN_STREAM, true)
        } else {
            false
        }
        return MultiviewPlaybackAuth(
            signedIn = isSignedInTarget,
            deviceId = deviceId,
            gqlHeaders = TwitchApiHelper.getGQLHeaders(applicationContext, includeToken),
        )
    }

    private fun applyRefreshedStreamMetadata(identity: String, refreshed: Stream) {
        val current = _state.value
        val idx = current.streams.indexOfFirst { stream ->
            MultiviewSessionReducer.stableIdentity(stream).equals(identity, ignoreCase = true) ||
                WatchCreditTracker.matchesChannel(
                    stream.channelId,
                    stream.channelLogin,
                    refreshed.channelId,
                    refreshed.channelLogin,
                )
        }
        if (idx < 0) return
        val existing = current.streams[idx]
        val existingIdentity = MultiviewSessionReducer.stableIdentity(existing)
        // Preserve slot identity if channelId was previously null ("login:...") so sync() never recreates the slot.
        val merged = if (existing.channelId.isNullOrBlank() && !refreshed.channelId.isNullOrBlank()) {
            Stream(
                id = refreshed.id,
                channelId = existing.channelId,
                channelLogin = refreshed.channelLogin,
                channelName = refreshed.channelName,
                channelImageURL = refreshed.channelImageURL,
                gameId = refreshed.gameId,
                gameSlug = refreshed.gameSlug,
                gameName = refreshed.gameName,
                title = refreshed.title,
                thumbnailURL = refreshed.thumbnailURL,
                createdAt = refreshed.createdAt,
                viewerCount = refreshed.viewerCount,
                tags = refreshed.tags,
                dropsAvailable = refreshed.dropsAvailable,
                thumbnailGeneration = refreshed.thumbnailGeneration,
                broadcasterType = refreshed.broadcasterType,
                broadcasterTypeFetchedAtEpochMs = refreshed.broadcasterTypeFetchedAtEpochMs,
            )
        } else {
            refreshed
        }
        val unchanged = existing.id == merged.id &&
            existing.gameId == merged.gameId &&
            existing.gameName == merged.gameName &&
            existing.title == merged.title &&
            existing.viewerCount == merged.viewerCount
        if (unchanged || MultiviewSessionReducer.stableIdentity(merged) != existingIdentity) return
        val updatedStreams = current.streams.toMutableList().apply { set(idx, merged) }
        update(current.copy(streams = updatedStreams), persist = true)
    }

    suspend fun loadStreamPlaylist(
        channelLogin: String,
        bypassHttpProxy: Boolean = false,
        auth: MultiviewPlaybackAuth? = null,
    ): String {
        val preferences = applicationContext.prefs()
        val resolvedAuth = auth ?: resolvePlaybackAuthForChannel(
            channelId = null,
            channelLogin = channelLogin,
            excludeMissingStreamId = false,
        )
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                playerRepository.warmUpWatchCredit(
                    networkLibrary = preferences.getString(C.NETWORK_LIBRARY, C.OKHTTP),
                    channelLogin = channelLogin,
                )
            }
        }
        return playerRepository.loadStreamPlaylistUrl(
            context = applicationContext,
            networkLibrary = preferences.getString(C.NETWORK_LIBRARY, C.OKHTTP),
            gqlHeaders = resolvedAuth.gqlHeaders,
            channelLogin = channelLogin,
            randomDeviceId = false,
            xDeviceId = resolvedAuth.deviceId,
            playerType = preferences.getString(C.TOKEN_PLAYER_TYPE, "site"),
            supportedCodecs = preferences.getString(C.TOKEN_SUPPORTED_CODECS, "av1,h265,h264"),
            proxyPlaybackAccessToken = !bypassHttpProxy && preferences.getBoolean(C.PROXY_PLAYBACK_ACCESS_TOKEN, false),
            proxyHost = preferences.httpProxyHost().takeUnless { bypassHttpProxy },
            proxyPort = preferences.httpProxyPort().takeUnless { bypassHttpProxy },
            proxyUser = preferences.getString(C.PROXY_USER, null),
            proxyPassword = preferences.getString(C.PROXY_PASSWORD, null),
        )
    }

    private suspend fun loadCleanStreamPlaylist(
        channelLogin: String,
        playerTypes: List<String>,
        requireVerifiedClean: Boolean,
        bypassHttpProxy: Boolean,
        auth: MultiviewPlaybackAuth? = null,
    ): PlayerRepository.StreamPlaylistCandidate? {
        val preferences = applicationContext.prefs()
        val resolvedAuth = auth ?: resolvePlaybackAuthForChannel(
            channelId = null,
            channelLogin = channelLogin,
            excludeMissingStreamId = false,
        )
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                playerRepository.warmUpWatchCredit(
                    networkLibrary = preferences.getString(C.NETWORK_LIBRARY, C.OKHTTP),
                    channelLogin = channelLogin,
                )
            }
        }
        return try {
            playerRepository.loadCleanStreamPlaylistUrl(
                context = applicationContext,
                networkLibrary = preferences.getString(C.NETWORK_LIBRARY, C.OKHTTP),
                gqlHeaders = resolvedAuth.gqlHeaders,
                channelLogin = channelLogin,
                randomDeviceId = false,
                xDeviceId = resolvedAuth.deviceId,
                playerTypes = playerTypes,
                supportedCodecs = preferences.getString(C.TOKEN_SUPPORTED_CODECS, "av1,h265,h264"),
                proxyPlaybackAccessToken = !bypassHttpProxy && preferences.getBoolean(C.PROXY_PLAYBACK_ACCESS_TOKEN, false),
                proxyHost = preferences.httpProxyHost().takeUnless { bypassHttpProxy },
                proxyPort = preferences.httpProxyPort().takeUnless { bypassHttpProxy },
                proxyUser = preferences.getString(C.PROXY_USER, null),
                proxyPassword = preferences.getString(C.PROXY_PASSWORD, null),
                requireVerifiedClean = requireVerifiedClean,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun scheduleBackgroundAutoClaimIfNeeded() {
        val repo = dropsRepository ?: return
        if (!applicationContext.prefs().getBoolean(C.CHAT_DROPS_AUTO_CLAIM, false)) return
        backgroundDropsAutoClaimJob?.cancel()
        backgroundDropsAutoClaimJob = viewModelScope.launch(Dispatchers.IO) {
            delay(9_000L)
            if (!applicationContext.prefs().getBoolean(C.CHAT_DROPS_AUTO_CLAIM, false)) return@launch
            if (repo.lastInventoryRefreshAgeMillis() >= 15_000L) {
                val inventory = repo.refreshInventory(force = true)
                if (inventory.error == null) {
                    repo.autoClaimCompletedDrops()
                }
            }
        }
    }

    override fun onCleared() {
        MultiviewOverlayPipController.dismiss(stopPlayback = false)
        MultiviewBackgroundControlBridge.detach(this)
        backgroundDropsAutoClaimJob?.cancel()
        backgroundDropsAutoClaimJob = null
        stopRaidMonitoring()
        playbackCoordinator.releaseAll()
    }

    private fun handleRaid(sourceIdentity: String, raid: Raid) {
        val preferences = applicationContext.prefs()
        if (!raid.openStream ||
            !preferences.getBoolean(C.MULTIVIEW_RAIDS, true) ||
            !preferences.getBoolean(C.CHAT_RAIDS_SHOW, true)
        ) return
        if (raid.targetId.isNullOrBlank() && raid.targetLogin.isNullOrBlank()) return
        replaceStream(
            sourceIdentity,
            Stream(
                channelId = raid.targetId,
                channelLogin = raid.targetLogin,
                channelName = raid.targetName,
                channelImageURL = raid.targetImageURL,
            ),
        )
    }

    fun watchCreditStatus(stream: Stream): ChannelWatchCreditStatus? =
        watchCreditTracker?.statusForChannel(stream.channelId, stream.channelLogin)

    fun isDropsPriorityChannel(stream: Stream): Boolean =
        watchCreditTracker?.isDropsPriorityChannel(stream.channelId, stream.channelLogin) ?: false

    fun isSignedInMultiviewChannel(stream: Stream): Boolean =
        watchCreditTracker?.isSignedInMultiviewChannel(stream.channelId, stream.channelLogin) ?: true

    fun selectDropsPriorityChannel(stream: Stream) {
        val status = watchCreditTracker?.statusForChannel(stream.channelId, stream.channelLogin)
        watchCreditTracker?.setDropsFocusChannel(
            channelId = status?.channelId ?: stream.channelId,
            channelLogin = status?.channelLogin ?: stream.channelLogin,
        )
    }

    fun toggleDropsPriorityChannel(stream: Stream): Boolean {
        val status = watchCreditTracker?.statusForChannel(stream.channelId, stream.channelLogin)
        return watchCreditTracker?.toggleDropsFocusChannel(
            channelId = status?.channelId ?: stream.channelId,
            channelLogin = status?.channelLogin ?: stream.channelLogin,
        ) ?: false
    }

    fun multiviewWatchCreditMode(): MultiviewWatchCreditMode =
        watchCreditTracker?.multiviewWatchCreditMode?.value ?: MultiviewWatchCreditMode.DROPS_AND_VIEWS

    fun setMultiviewWatchCreditMode(mode: MultiviewWatchCreditMode) {
        watchCreditTracker?.setMultiviewWatchCreditMode(mode)
    }

    private fun updatePlaybackSnapshot(identity: String, snapshot: MultiviewPlaybackSnapshot) {
        _playback.value = _playback.value + (identity to snapshot)
    }

    private fun update(next: MultiviewSessionState, persist: Boolean = true) {
        _state.value = next
        watchCreditTracker?.syncMultiviewSession(
            streams = next.streams,
            activeIdentity = next.activeIdentity,
            focusedIdentity = next.focusedIdentity,
            audioVolumes = next.audioVolumes,
        )
        savedStateHandle[KEY_STREAMS] = ArrayList(next.streams)
        savedStateHandle[KEY_ACTIVE] = next.activeIdentity
        savedStateHandle[KEY_FOCUSED] = next.focusedIdentity
        savedStateHandle[KEY_LAYOUT] = next.layoutMode.name
        savedStateHandle[KEY_LAYOUT_BEFORE_FOCUS] = next.layoutBeforeFocus?.name
        savedStateHandle[KEY_FILL] = next.fillVideo
        savedStateHandle[KEY_CHAT_VISIBLE] = next.chatVisible
        savedStateHandle[KEY_CHAT_IDENTITY] = next.chatIdentity
        savedStateHandle[KEY_QUALITY_MODE] = next.qualityMode.name
        savedStateHandle[KEY_OVERRIDES] = HashMap(next.qualityOverrides)
        savedStateHandle[KEY_AUDIO_VOLUMES] = HashMap(next.audioVolumes)
        if (persist) persistSession(next)
        next.audioVolumes.forEach { (id, vol) ->
            if (vol > 0.001f) lastNonZeroVolumes[id.lowercase()] = vol
        }
        // Push live volume changes straight to ExoPlayer even when Fragment is stopped (PiP / bg)
        playbackCoordinator.applyAudioVolumes(next.audioVolumes)
        MultiviewBackgroundControlBridge.notifyChanged()
    }

    private fun attachBackgroundControlBridge() {
        MultiviewBackgroundControlBridge.attach(
            owner = this,
            snapshotProvider = {
                val current = _state.value
                current.streams.mapNotNull { stream ->
                    val id = MultiviewSessionReducer.stableIdentity(stream) ?: return@mapNotNull null
                    val name = stream.channelName?.takeIf { it.isNotBlank() }
                        ?: stream.channelLogin?.takeIf { it.isNotBlank() }
                        ?: id
                    MultiviewBackgroundControlBridge.StreamItem(
                        identity = id,
                        displayName = name,
                        avatarUrl = stream.channelImage ?: stream.channelImageURL,
                        volume = audioVolume(id),
                    )
                }
            },
            onAdjustVolume = { identity, deltaPct ->
                val curPct = (audioVolume(identity) * 100f).roundToInt()
                val nextPct = com.github.andreyasadchy.xtra.ui.multiview.playback.AuroraNotificationPrefs
                    .stepStreamVolumeFine(curPct, deltaPct)
                setAudioVolume(identity, nextPct / 100f)
            },
            onToggleMute = { identity ->
                val currentVol = audioVolume(identity)
                val target = if (currentVol > 0.001f) {
                    lastNonZeroVolumes[identity.lowercase()] = currentVol
                    0f
                } else {
                    lastNonZeroVolumes[identity.lowercase()]?.takeIf { it > 0.001f }
                        ?: defaultAudioVolume().takeIf { it > 0.001f }
                        ?: 1f
                }
                setAudioVolume(identity, target)
            },
            onAdjustAllVolume = { deltaPct ->
                val current = _state.value
                val identities = current.streams.mapNotNull(MultiviewSessionReducer::stableIdentity)
                if (identities.isEmpty()) return@attach
                val updatedVolumes = current.audioVolumes.toMutableMap()
                val audibleIds = identities.filter { (audioVolume(it) * 100f).roundToInt() > 0 }
                val targets = if (deltaPct > 0 && audibleIds.isEmpty()) identities else audibleIds
                targets.forEach { id ->
                    val curPct = (audioVolume(id) * 100f).roundToInt()
                    val nextPct = (curPct + deltaPct).coerceIn(0, 100)
                    if (curPct > 0) lastNonZeroVolumes[id.lowercase()] = curPct / 100f
                    updatedVolumes[id] = nextPct / 100f
                }
                update(current.copy(audioVolumes = updatedVolumes))
            },
            onMuteAllToggle = {
                val current = _state.value
                val identities = current.streams.mapNotNull(MultiviewSessionReducer::stableIdentity)
                val anyAudible = identities.any { (audioVolume(it) * 100f).roundToInt() > 0 }
                val updatedVolumes = current.audioVolumes.toMutableMap()
                if (anyAudible) {
                    identities.forEach { id ->
                        val v = audioVolume(id)
                        if (v > 0.001f) lastNonZeroVolumes[id.lowercase()] = v
                        updatedVolumes[id] = 0f
                    }
                } else {
                    val fallback = defaultAudioVolume().takeIf { it > 0.001f } ?: 1f
                    identities.forEachIndexed { idx, id ->
                        val restored = lastNonZeroVolumes[id.lowercase()]?.takeIf { it > 0.001f }
                        updatedVolumes[id] = restored ?: if (idx == 0) fallback else 0f
                    }
                }
                update(current.copy(audioVolumes = updatedVolumes))
            },
            onStopAll = {
                releaseAll()
            },
        )
    }

    private fun persistSession(state: MultiviewSessionState) {
        applicationContext.prefs().edit().apply {
            if (state.streams.isEmpty()) {
                remove(C.MULTIVIEW_SESSION)
            } else {
                putString(C.MULTIVIEW_SESSION, MultiviewSessionStore.encode(state))
            }
        }.apply()
    }

    private fun loadState(): MultiviewSessionState {
        val preferences = applicationContext.prefs()
        val persisted = MultiviewSessionStore.decode(preferences.getString(C.MULTIVIEW_SESSION, null))
        val streams = savedStateHandle.get<ArrayList<Stream>>(KEY_STREAMS)?.toList().orEmpty()
        val chatOnLeft = preferences.getBoolean(C.MULTIVIEW_CHAT_ON_LEFT, false)
        if (streams.isEmpty() && persisted != null) {
            return persisted.copy(chatOnLeft = chatOnLeft).withAudioDefaults(preferences)
        }
        val fillVideo = savedStateHandle.get<Boolean>(KEY_FILL) ?: preferences.getBoolean(C.MULTIVIEW_FILL, false)
        val qualityMode = savedStateHandle.get<String>(KEY_QUALITY_MODE)
            ?.let(MultiviewQualityMode::fromPersistedName)
            ?: preferences.getString(C.MULTIVIEW_QUALITY_MODE, MultiviewQualityMode.AUTO.name)
                ?.let(MultiviewQualityMode::fromPersistedName)
            ?: MultiviewQualityMode.AUTO
        return MultiviewSessionState(
            streams = streams,
            activeIdentity = savedStateHandle[KEY_ACTIVE] ?: streams.firstOrNull()?.let(MultiviewSessionReducer::stableIdentity),
            focusedIdentity = savedStateHandle[KEY_FOCUSED],
            layoutMode = savedStateHandle.get<String>(KEY_LAYOUT)
                ?.let { runCatching { MultiviewLayoutMode.valueOf(it) }.getOrNull() }
                ?: MultiviewLayoutMode.AUTO,
            layoutBeforeFocus = savedStateHandle.get<String>(KEY_LAYOUT_BEFORE_FOCUS)
                ?.let { runCatching { MultiviewLayoutMode.valueOf(it) }.getOrNull() },
            fillVideo = fillVideo,
            chatVisible = savedStateHandle[KEY_CHAT_VISIBLE] ?: false,
            chatIdentity = savedStateHandle[KEY_CHAT_IDENTITY],
            qualityMode = qualityMode,
            qualityOverrides = (savedStateHandle.get<HashMap<String, String>>(KEY_OVERRIDES) ?: hashMapOf()).toMap(),
            audioVolumes = (savedStateHandle.get<HashMap<String, Float>>(KEY_AUDIO_VOLUMES) ?: hashMapOf()).toMap(),
            chatOnLeft = chatOnLeft,
        ).withAudioDefaults(preferences)
    }

    fun defaultAudioVolume(): Float {
        return (applicationContext.prefs().getInt(C.PLAYER_VOLUME, 100) / 100f).coerceIn(0f, 1f)
    }

    private fun MultiviewSessionState.withAudioDefaults(
        preferences: android.content.SharedPreferences,
    ): MultiviewSessionState {
        val fallback = (preferences.getInt(C.PLAYER_VOLUME, 100) / 100f).coerceIn(0f, 1f)
        val volumes = audioVolumes.toMutableMap()
        streams.mapNotNull(MultiviewSessionReducer::stableIdentity).forEach { identity ->
            if (identity !in volumes) {
                volumes[identity] = if (identity.equals(activeIdentity, true)) fallback else 0f
            }
        }
        return copy(audioVolumes = volumes)
    }

    companion object {
        private const val KEY_INITIAL_STREAM_APPLIED = "multiview_initial_stream_applied"
        private const val KEY_STREAMS = "multiview_state_streams"
        private const val KEY_ACTIVE = "multiview_state_active"
        private const val KEY_FOCUSED = "multiview_state_focused"
        private const val KEY_LAYOUT = "multiview_state_layout"
        private const val KEY_LAYOUT_BEFORE_FOCUS = "multiview_state_layout_before_focus"
        private const val KEY_FILL = "multiview_state_fill"
        private const val KEY_CHAT_VISIBLE = "multiview_state_chat_visible"
        private const val KEY_CHAT_IDENTITY = "multiview_state_chat_identity"
        private const val KEY_QUALITY_MODE = "multiview_state_quality_mode"
        private const val KEY_OVERRIDES = "multiview_state_quality_overrides"
        private const val KEY_AUDIO_VOLUMES = "multiview_state_audio_volumes"

        internal fun initializeStateOnce(
            savedStateHandle: SavedStateHandle,
            state: MultiviewSessionState,
            initialStream: Stream?,
            initialAudioVolume: () -> Float,
        ): MultiviewSessionState? {
            if (savedStateHandle.get<Boolean>(KEY_INITIAL_STREAM_APPLIED) == true) return null
            savedStateHandle[KEY_INITIAL_STREAM_APPLIED] = true
            if (initialStream == null) return state
            return MultiviewSessionReducer.addOrReplaceLast(
                state = state,
                stream = initialStream,
                initialAudioVolume = initialAudioVolume(),
            )
        }

        internal fun toggleAudioOnlyOverride(
            qualityOverrides: Map<String, String>,
            identity: String,
            previousNonAudioOverrides: MutableMap<String, String?>,
        ): Map<String, String> {
            val overrides = qualityOverrides.toMutableMap()
            val existingKey = overrides.keys.firstOrNull { it.equals(identity, true) } ?: identity
            val currentOverride = overrides[existingKey]
            if (MultiviewQualityPolicy.isAudioOnlyOverride(currentOverride)) {
                val restored = previousNonAudioOverrides.keys
                    .filter { it.equals(identity, true) }
                    .mapNotNull { key -> previousNonAudioOverrides.remove(key) }
                    .firstOrNull()
                    ?.takeUnless { MultiviewQualityPolicy.isAudioOnlyOverride(it) || it.isBlank() }
                if (restored != null) {
                    overrides[existingKey] = restored
                } else {
                    overrides.remove(existingKey)
                }
            } else {
                previousNonAudioOverrides.keys.removeAll { it.equals(identity, true) }
                previousNonAudioOverrides[existingKey] = currentOverride
                overrides[existingKey] = MultiviewQualityPolicy.AUDIO_ONLY_LABEL
            }
            return overrides
        }

        internal fun cleanupPlaybackSnapshots(
            playback: Map<String, MultiviewPlaybackSnapshot>,
            sourceIdentity: String,
            state: MultiviewSessionState,
        ): Map<String, MultiviewPlaybackSnapshot> {
            return if (state.identities.any { it.equals(sourceIdentity, true) }) {
                playback
            } else {
                playback.filterKeys { !it.equals(sourceIdentity, true) }
            }
        }

        val MultiviewViewModelFactory = viewModelFactory {
            initializer {
                val application = this[APPLICATION_KEY] as XtraApp
                val xtraModule = application.xtraModule
                MultiviewViewModel(
                    applicationContext = application.applicationContext,
                    savedStateHandle = createSavedStateHandle(),
                    graphQLRepository = xtraModule.graphQLRepository,
                    helixRepository = xtraModule.helixRepository,
                    playerRepository = xtraModule.playerRepository,
                    trustManager = xtraModule.trustManager,
                    diagnosticsLogger = xtraModule.diagnosticsLogger,
                    watchCreditTracker = xtraModule.watchCreditTracker,
                    dropsRepository = xtraModule.dropsRepository,
                )
            }
        }
    }
}
