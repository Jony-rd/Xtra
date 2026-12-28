package com.github.andreyasadchy.xtra.ui.main

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.model.ui.TwitchDrop
import com.github.andreyasadchy.xtra.ui.multiview.ui.StreamerPalette
import com.github.andreyasadchy.xtra.ui.multiview.ui.StreamerPaletteCache
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant

class DropsLiveUpdateManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val json: Json,
) {
    private val lock = Any()
    private val preferences = context.prefs()
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private var artworkJob: Job? = null
    private var artworkKey: String? = null
    private var cachedArtwork: Bitmap? = null
    private var cachedPalette: StreamerPalette? = null
    private var snapshot: DropsLiveUpdateSnapshot? = loadSnapshot()
    private val _trackedDropId = MutableStateFlow(snapshot?.dropId)
    val trackedDropId = _trackedDropId.asStateFlow()
    private var lastFinishedDropId: String? = preferences.getString(C.DROPS_LIVE_UPDATE_RESULT_ID, null)
    private var dismissedDropIds: Set<String> = preferences.getStringSet(C.DROPS_LIVE_UPDATE_DISMISSED_IDS, null)?.toSet().orEmpty()
    private var dismissedCampaignIds: Set<String> = preferences.getStringSet(C.DROPS_LIVE_UPDATE_DISMISSED_CAMPAIGNS, null)?.toSet().orEmpty()
    private var autoTrackPaused: Boolean = preferences.getBoolean(C.DROPS_AUTO_TRACK_PAUSED, false)

    init {
        synchronized(lock) {
            val saved = snapshot
            if (saved != null && preferences.getBoolean(C.DROPS_TRACKING_ENABLED, true)) {
                val isDismissed = saved.dropId in dismissedDropIds || saved.campaignId in dismissedCampaignIds
                if (isDismissed || autoTrackPaused) {
                    clearStateAndCancel(rememberDismissed = false, explicitDropId = null, explicitCampaignId = null)
                } else if (LiveUpdateLogic.dropIsActive(saved) || saved.state == LiveUpdateLogic.DROP_PAUSED) {
                    postSnapshot()
                } else {
                    finishLocked()
                }
            } else {
                cancelAllDropNotifications()
            }
        }
    }

    fun track(drop: TwitchDrop, fromAutoTrack: Boolean = false) {
        synchronized(lock) {
            if (!preferences.getBoolean(C.DROPS_TRACKING_ENABLED, true)) return
            val id = drop.id.takeIf(String::isNotBlank) ?: return
            val campaignId = drop.campaignId?.takeIf(String::isNotBlank) ?: id
            if (fromAutoTrack) {
                if (autoTrackPaused || id in dismissedDropIds || campaignId in dismissedCampaignIds) {
                    return
                }
            } else {
                autoTrackPaused = false
                val updatedDrops = dismissedDropIds - id
                val updatedCampaigns = dismissedCampaignIds - campaignId
                dismissedDropIds = updatedDrops
                dismissedCampaignIds = updatedCampaigns
                preferences.edit(commit = true) {
                    putBoolean(C.DROPS_AUTO_TRACK_PAUSED, false)
                    putStringSet(C.DROPS_LIVE_UPDATE_DISMISSED_IDS, updatedDrops)
                    putStringSet(C.DROPS_LIVE_UPDATE_DISMISSED_CAMPAIGNS, updatedCampaigns)
                }
            }
            if (snapshot?.dropId != id) {
                artworkJob?.cancel()
                artworkJob = null
                lastFinishedDropId = null
                artworkKey = null
                cachedArtwork = null
                cachedPalette = null
                preferences.edit(commit = true) { remove(C.DROPS_LIVE_UPDATE_RESULT_ID) }
            }
            val expiresAtMs = (drop.dropEndTime ?: drop.campaignEndTime)?.let { value ->
                runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
            }
            val now = System.currentTimeMillis()
            val resolvedState = LiveUpdateLogic.resolveDropState(
                isClaimed = drop.isClaimed,
                currentMinutes = drop.displayedCurrentMinutesWatched,
                requiredMinutes = drop.requiredMinutesWatched,
                expiresAtMs = expiresAtMs,
                nowMs = now,
                hasPreconditionsMet = drop.hasPreconditionsMet,
                isAccountConnected = drop.isAccountConnected,
            )
            snapshot = DropsLiveUpdateSnapshot(
                dropId = id,
                campaignId = campaignId,
                campaignName = drop.campaignName.orEmpty(),
                gameName = drop.gameName.orEmpty(),
                rewardName = drop.displayRewardName.orEmpty().ifBlank { drop.gameName.orEmpty().ifBlank { "Drop" } },
                currentMinutes = drop.displayedCurrentMinutesWatched,
                requiredMinutes = drop.requiredMinutesWatched,
                claimed = drop.isClaimed,
                state = resolvedState,
                expiresAtMs = expiresAtMs,
                imageUrl = drop.imageUrl,
                updatedAtMs = now,
            )
            _trackedDropId.value = snapshot?.dropId
            saveSnapshot()
            when (resolvedState) {
                LiveUpdateLogic.DROP_COMPLETED, LiveUpdateLogic.DROP_EXPIRED -> finishLocked()
                else -> postSnapshot(largeIcon = cachedArtwork, palette = cachedPalette)
            }
        }
    }

    fun isTracking(dropId: String): Boolean = synchronized(lock) { snapshot?.dropId == dropId }

    fun toggle(drop: TwitchDrop) {
        if (isTracking(drop.id)) {
            untrack(
                rememberDismissed = true,
                explicitDropId = drop.id,
                explicitCampaignId = drop.campaignId,
            )
        } else {
            track(drop, fromAutoTrack = false)
        }
    }

    fun resumeAutoTrack() {
        synchronized(lock) {
            autoTrackPaused = false
            preferences.edit(commit = true) { putBoolean(C.DROPS_AUTO_TRACK_PAUSED, false) }
        }
    }

    fun update(drops: List<TwitchDrop>) {
        synchronized(lock) {
            if (!preferences.getBoolean(C.DROPS_TRACKING_ENABLED, true)) return
            val trackedId = snapshot?.dropId
            if (trackedId != null) {
                val trackedCampaignId = snapshot?.campaignId
                if (autoTrackPaused || trackedId in dismissedDropIds || (!trackedCampaignId.isNullOrBlank() && trackedCampaignId in dismissedCampaignIds)) {
                    clearStateAndCancel(rememberDismissed = false, explicitDropId = null, explicitCampaignId = null)
                    return
                }
                drops.firstOrNull { it.id == trackedId }?.let { track(it, fromAutoTrack = true) }
            } else if (!autoTrackPaused && preferences.getBoolean(C.DROPS_AUTO_TRACK_ACTIVE, false)) {
                val now = System.currentTimeMillis()
                val candidate = drops
                    .filter { drop ->
                        val campaignId = drop.campaignId?.takeIf(String::isNotBlank) ?: drop.id
                        val expiresAtMs = (drop.dropEndTime ?: drop.campaignEndTime)?.let { value ->
                            runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()
                        }
                        LiveUpdateLogic.dropIsEligibleForAutoTrack(
                            isClaimed = drop.isClaimed,
                            sessionOnly = drop.sessionOnly,
                            currentMinutes = drop.displayedCurrentMinutesWatched,
                            requiredMinutes = drop.requiredMinutesWatched,
                            expiresAtMs = expiresAtMs,
                            nowMs = now,
                            hasPreconditionsMet = drop.hasPreconditionsMet,
                            isAccountConnected = drop.isAccountConnected,
                            isDismissed = drop.id in dismissedDropIds || campaignId in dismissedCampaignIds,
                        )
                    }
                    .sortedWith(
                        compareByDescending<TwitchDrop> { it.displayedCurrentMinutesWatched > 0 }
                            .thenByDescending { it.progressPercent }
                            .thenBy { it.requiredMinutesWatched },
                    )
                    .firstOrNull()
                candidate?.let { track(it, fromAutoTrack = true) }
            }
        }
    }

    fun untrack(
        rememberDismissed: Boolean = true,
        explicitDropId: String? = null,
        explicitCampaignId: String? = null,
    ) {
        synchronized(lock) {
            clearStateAndCancel(rememberDismissed, explicitDropId, explicitCampaignId)
        }
    }

    private fun clearStateAndCancel(
        rememberDismissed: Boolean,
        explicitDropId: String?,
        explicitCampaignId: String?,
    ) {
        val targetDropId = explicitDropId?.takeIf(String::isNotBlank) ?: snapshot?.dropId
        val targetCampaignId = explicitCampaignId?.takeIf(String::isNotBlank) ?: snapshot?.campaignId
        snapshot = null
        _trackedDropId.value = null
        lastFinishedDropId = null
        artworkJob?.cancel()
        artworkJob = null
        artworkKey = null
        cachedArtwork = null
        cachedPalette = null
        preferences.edit(commit = true) {
            remove(C.DROPS_LIVE_UPDATE_SNAPSHOT)
            remove(C.DROPS_LIVE_UPDATE_RESULT_ID)
            if (rememberDismissed) {
                autoTrackPaused = true
                putBoolean(C.DROPS_AUTO_TRACK_PAUSED, true)
                if (!targetDropId.isNullOrBlank()) {
                    val updatedDrops = (dismissedDropIds + targetDropId).toList().takeLast(MAX_DISMISSED_IDS).toSet()
                    dismissedDropIds = updatedDrops
                    putStringSet(C.DROPS_LIVE_UPDATE_DISMISSED_IDS, updatedDrops)
                }
                if (!targetCampaignId.isNullOrBlank()) {
                    val updatedCampaigns = (dismissedCampaignIds + targetCampaignId).toList().takeLast(MAX_DISMISSED_IDS).toSet()
                    dismissedCampaignIds = updatedCampaigns
                    putStringSet(C.DROPS_LIVE_UPDATE_DISMISSED_CAMPAIGNS, updatedCampaigns)
                }
            }
        }
        cancelAllDropNotifications()
    }

    private fun cancelAllDropNotifications() {
        runCatching {
            notificationManager.cancel(LiveUpdateLogic.DROPS_TAG, NOTIFICATION_ID)
            notificationManager.cancel(LiveUpdateLogic.DROPS_RESULT_TAG, RESULT_NOTIFICATION_ID)
            notificationManager.cancel(NOTIFICATION_ID)
            notificationManager.cancel(RESULT_NOTIFICATION_ID)
            notificationManager.activeNotifications.forEach { sbn ->
                if (sbn.tag == LiveUpdateLogic.DROPS_TAG ||
                    sbn.tag == LiveUpdateLogic.DROPS_RESULT_TAG ||
                    sbn.id == NOTIFICATION_ID ||
                    sbn.id == RESULT_NOTIFICATION_ID
                ) {
                    if (sbn.tag != null) notificationManager.cancel(sbn.tag, sbn.id)
                    else notificationManager.cancel(sbn.id)
                }
            }
        }
    }

    private fun finishLocked() {
        artworkJob?.cancel()
        artworkJob = null
        artworkKey = null
        cachedArtwork = null
        cachedPalette = null
        notificationManager.cancel(LiveUpdateLogic.DROPS_TAG, NOTIFICATION_ID)
        val current = snapshot ?: return
        val alreadyNotified = lastFinishedDropId == current.dropId
        if (!alreadyNotified) {
            lastFinishedDropId = current.dropId
            preferences.edit(commit = true) { putString(C.DROPS_LIVE_UPDATE_RESULT_ID, current.dropId) }
            if (preferences.getBoolean(C.DROPS_NOTIFY_COMPLETED, true)) {
                postResult(current)
            }
        }
        snapshot = null
        _trackedDropId.value = null
        preferences.edit(commit = true) { remove(C.DROPS_LIVE_UPDATE_SNAPSHOT) }
    }

    private fun postSnapshot(
        current: DropsLiveUpdateSnapshot? = snapshot,
        largeIcon: Bitmap? = cachedArtwork,
        palette: StreamerPalette? = cachedPalette,
    ) {
        current ?: return
        if (!canPost() || !preferences.getBoolean(C.DROPS_TRACKING_ENABLED, true)) return
        if (autoTrackPaused || current.dropId in dismissedDropIds || current.campaignId in dismissedCampaignIds) {
            cancelAllDropNotifications()
            return
        }
        ensureChannels()
        val percent = LiveUpdateLogic.dropPercent(current.currentMinutes, current.requiredMinutes)
        val title = context.getString(R.string.drops_live_update_title, current.rewardName)
        val body = when (current.state) {
            LiveUpdateLogic.DROP_PAUSED -> context.getString(
                R.string.drops_live_update_paused,
                current.currentMinutes,
                current.requiredMinutes,
                percent,
            )
            LiveUpdateLogic.DROP_EXPIRED -> context.getString(R.string.drops_live_update_expired)
            else -> context.getString(
                R.string.drops_live_update_progress,
                percent,
                LiveUpdateLogic.dropRemainingMinutes(current.currentMinutes, current.requiredMinutes),
                current.currentMinutes,
                current.requiredMinutes,
            )
        }
        val effectivePalette = palette
            ?: StreamerPaletteCache.getCached(current.imageUrl)
            ?: StreamerPalette(
                primary = Color.parseColor("#FF9147FF"),
                secondary = Color.parseColor("#FF00E5FF"),
                highlight = Color.parseColor("#FFC4B5FD"),
            )
        val islandBitmap = LiveIslandHelper.renderColorfulIslandIcon(
            artwork = largeIcon,
            accentPrimary = effectivePalette.primary,
            accentSecondary = effectivePalette.secondary,
            accentHighlight = effectivePalette.highlight,
            fallbackLetter = current.rewardName.ifBlank { current.gameName },
            progressPercent = percent,
            showLiveDot = false,
            sizePx = 144,
        )
        val chip = criticalText(current, percent)
        val extras = Bundle()
        LiveIslandHelper.applyHyperOsDropIslandExtras(
            extras = extras,
            title = title,
            subtitle = body,
            chipText = chip,
            percent = percent,
            accentPrimary = effectivePalette.primary,
            accentHighlight = effectivePalette.highlight,
            rewardBitmap = islandBitmap,
        )
        val builder = NotificationCompat.Builder(context, trackingChannelId)
            .setSmallIcon(R.drawable.ic_drops)
            .setColor(effectivePalette.primary)
            .setColorized(false) // Required for Android 16 promoted ongoing eligibility
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setProgress(100, percent, false)
            .setLargeIcon(islandBitmap)
            .setOngoing(current.state == LiveUpdateLogic.DROP_ACTIVE || current.state == LiveUpdateLogic.DROP_PAUSED)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent(current))
            .addExtras(extras)
            .addAction(untrackAction(current))
            .requestPromotedOngoingIfAllowed(
                Build.VERSION.SDK_INT,
                preferences.getBoolean(C.DROPS_REQUEST_PROMOTED, true),
                hasPromotedPermission(),
                canPostPromotedNotifications(),
                chip,
            )
            .apply {
                if (current.gameName.isNotBlank()) addAction(findStreamsAction(current))
            }
        current.expiresAtMs?.let { expiresAt ->
            val timeoutMs = expiresAt - System.currentTimeMillis() + CLEANUP_GRACE_MS
            if (timeoutMs > 0L) builder.setTimeoutAfter(timeoutMs)
        }
        notificationManager.notify(LiveUpdateLogic.DROPS_TAG, NOTIFICATION_ID, builder.build())
        val expectedKey = "${current.dropId}:${current.imageUrl.orEmpty()}"
        if (largeIcon == null || artworkKey != expectedKey) enqueueArtwork(current)
    }

    private fun enqueueArtwork(current: DropsLiveUpdateSnapshot) {
        val url = current.imageUrl?.takeIf(String::isNotBlank) ?: return
        val key = "${current.dropId}:$url"
        if (artworkKey == key || artworkJob?.isActive == true) return
        artworkJob = scope.launch(Dispatchers.IO) {
            val bitmap = loadArtwork(url) ?: return@launch
            val palette = runCatching {
                StreamerPaletteCache.loadOrExtract(
                    context = context,
                    url = url,
                    seedKey = current.rewardName.ifBlank { current.dropId },
                )
            }.getOrNull()
            withContext(Dispatchers.Main.immediate) {
                synchronized(lock) {
                    if (autoTrackPaused) return@withContext
                    val latest = snapshot?.takeIf { it.dropId == current.dropId && it.imageUrl == current.imageUrl } ?: return@withContext
                    artworkKey = key
                    cachedArtwork = bitmap
                    cachedPalette = palette
                    postSnapshot(latest, bitmap, palette)
                }
            }
        }
    }

    private suspend fun loadArtwork(url: String): Bitmap? = runCatching {
        val result = context.imageLoader.execute(
            ImageRequest.Builder(context)
                .data(url)
                .size(192, 192)
                .allowHardware(false)
                .build(),
        )
        (result as? coil3.request.SuccessResult)?.image?.asDrawable(context.resources)?.let(::drawableToBitmap)
    }.getOrNull()

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable) {
            val bmp = drawable.bitmap
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || bmp.config != Bitmap.Config.HARDWARE) {
                return bmp.copy(Bitmap.Config.ARGB_8888, false)
            }
        }
        val width = drawable.intrinsicWidth.coerceAtLeast(1)
        val height = drawable.intrinsicHeight.coerceAtLeast(1)
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
            Canvas(bitmap).also { canvas ->
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
            }
        }
    }

    private fun postResult(current: DropsLiveUpdateSnapshot) {
        if (!canPost()) return
        ensureChannels()
        val text = if (current.state == LiveUpdateLogic.DROP_EXPIRED) {
            context.getString(R.string.drops_live_update_expired_result, current.rewardName)
        } else {
            context.getString(R.string.drops_live_update_completed_text, current.rewardName)
        }
        notificationManager.notify(
            LiveUpdateLogic.DROPS_RESULT_TAG,
            RESULT_NOTIFICATION_ID,
            NotificationCompat.Builder(context, resultChannelId)
                .setSmallIcon(R.drawable.ic_drops)
                .setColor(Color.parseColor("#FF9147FF"))
                .setContentTitle(
                    context.getString(
                        if (current.state == LiveUpdateLogic.DROP_EXPIRED) R.string.drops_live_update_expired_title
                        else R.string.drops_live_update_completed,
                    ),
                )
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(openIntent(current))
                .build(),
        )
    }

    private fun findStreamsAction(current: DropsLiveUpdateSnapshot): NotificationCompat.Action = NotificationCompat.Action.Builder(
        R.drawable.ic_drops,
        context.getString(R.string.drops_find_streams),
        openIntent(current, findStreams = true),
    ).build()

    private fun untrackAction(current: DropsLiveUpdateSnapshot): NotificationCompat.Action = NotificationCompat.Action.Builder(
        R.drawable.ic_drops,
        context.getString(R.string.live_update_unpin),
        PendingIntent.getBroadcast(
            context,
            4201,
            Intent(context, LiveUpdateActionReceiver::class.java).apply {
                action = LiveUpdateActionReceiver.ACTION_UNPIN_DROPS
                putExtra(LiveUpdateActionReceiver.EXTRA_DROP_ID, current.dropId)
                putExtra(LiveUpdateActionReceiver.EXTRA_CAMPAIGN_ID, current.campaignId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    ).build()

    private fun openIntent(current: DropsLiveUpdateSnapshot, findStreams: Boolean = false): PendingIntent = PendingIntent.getActivity(
        context,
        current.dropId.hashCode() + if (findStreams) 1 else 0,
        Intent(context, MainActivity::class.java).apply {
            action = if (findStreams) MainActivity.INTENT_FIND_DROPS_STREAMS else MainActivity.INTENT_OPEN_DROPS
            putExtra(MainActivity.EXTRA_DROPS_CAMPAIGN_ID, current.campaignId)
            putExtra(MainActivity.EXTRA_DROPS_ID, current.dropId)
            putExtra(MainActivity.EXTRA_DROPS_GAME_NAME, current.gameName)
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        notificationManager.createNotificationChannel(
            NotificationChannel(trackingChannelId, context.getString(R.string.drops_live_update_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
        notificationManager.createNotificationChannel(
            NotificationChannel(resultChannelId, context.getString(R.string.drops_live_update_result_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    private fun canPost(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    private fun hasPromotedPermission(): Boolean = Build.VERSION.SDK_INT < 36 ||
        ContextCompat.checkSelfPermission(context, "android.permission.POST_PROMOTED_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED

    private fun canPostPromotedNotifications(): Boolean = Build.VERSION.SDK_INT >= 36 &&
        NotificationManagerCompat.from(context).canPostPromotedNotifications()

    private fun criticalText(current: DropsLiveUpdateSnapshot, percent: Int): String = when (
        preferences.getString(C.DROPS_STATUS_CHIP_TEXT, C.DROPS_CHIP_PERCENT)
    ) {
        C.DROPS_CHIP_TIME_REMAINING -> context.getString(
            R.string.drops_live_update_remaining_chip,
            LiveUpdateLogic.dropRemainingMinutes(current.currentMinutes, current.requiredMinutes),
        )
        C.DROPS_CHIP_DROP -> context.getString(R.string.drops_live_update_chip)
        else -> context.getString(R.string.drops_live_update_percent_chip, percent)
    }

    private fun saveSnapshot() = preferences.edit(commit = true) {
        putString(C.DROPS_LIVE_UPDATE_SNAPSHOT, json.encodeToString(snapshot))
    }

    private fun loadSnapshot(): DropsLiveUpdateSnapshot? = preferences.getString(C.DROPS_LIVE_UPDATE_SNAPSHOT, null)
        ?.let { runCatching { json.decodeFromString<DropsLiveUpdateSnapshot>(it) }.getOrNull() }

    private val trackingChannelId get() = context.getString(R.string.notification_drops_tracking_channel_id)
    private val resultChannelId get() = context.getString(R.string.notification_drops_results_channel_id)

    private companion object {
        const val NOTIFICATION_ID = 6201
        const val RESULT_NOTIFICATION_ID = 6202
        const val CLEANUP_GRACE_MS = 5 * 60_000L
        const val MAX_DISMISSED_IDS = 50
    }
}
