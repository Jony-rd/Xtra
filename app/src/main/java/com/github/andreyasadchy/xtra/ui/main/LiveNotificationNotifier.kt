package com.github.andreyasadchy.xtra.ui.main

import android.Manifest
import android.app.Notification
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
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.model.NotificationEvent
import com.github.andreyasadchy.xtra.repository.NotificationsRepository
import com.github.andreyasadchy.xtra.ui.multiview.ui.StreamerPalette
import com.github.andreyasadchy.xtra.ui.multiview.ui.StreamerPaletteCache
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.TwitchApiHelper
import com.github.andreyasadchy.xtra.util.prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class LiveNotificationNotifier(private val context: Context) {

    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    suspend fun deliverPending(repository: NotificationsRepository): Int {
        if (!canPostNotifications()) {
            return 0
        }
        val events = repository.getPendingNotificationEvents()
        if (events.isEmpty()) {
            return 0
        }
        ensureNotificationChannels()
        var delivered = 0
        var firstError: Throwable? = null
        val deliveredEvents = mutableListOf<Pair<NotificationEvent, Bitmap?>>()
        val prefs = context.prefs()
        val shouldShowAvatar = prefs.getBoolean(C.LIVE_NOTIFICATION_SHOW_AVATAR, true)
        events.forEachIndexed { index, event ->
            try {
                if (index > 0) {
                    // Space burst live alerts so Android/OEM SystemUI does not suppress heads-up popups.
                    delay(HEADS_UP_BURST_SPACING_MS)
                }
                val vipEntry = VipStreamerStore.find(context, event.channelId, event.channelLogin)
                val initialAvatar = if (shouldShowAvatar || vipEntry != null) {
                    withTimeoutOrNull(3_000L) {
                        val avatarUrl = resolveAvatarUrlForEvent(event, vipEntry?.channelImageUrl)
                        loadAvatarWithFallback(avatarUrl)
                    }
                } else {
                    null
                }
                synchronized(notificationLock) {
                    notificationManager.notify(
                        liveNotificationTag(event),
                        notificationId(event),
                        buildNotification(
                            event = event,
                            largeIcon = initialAvatar,
                            vipEntry = vipEntry,
                        ),
                    )
                }
                repository.markNotificationDelivered(event.eventId)
                deliveredEvents += event to initialAvatar
                delivered += 1
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (firstError == null) {
                    firstError = e
                }
            }
        }
        // Rich previews (and retry of any avatar that missed the initial 3s window) run right after
        // posting so a slow banner CDN never delays the alert itself.
        deliveredEvents.forEach { (event, initialAvatar) -> enqueueRichUpdate(event, initialAvatar) }
        firstError?.let { throw it }
        return delivered
    }

    suspend fun postTestVipNotification(entry: VipStreamerEntry): Boolean {
        if (!canPostNotifications()) return false
        ensureNotificationChannels()
        val now = System.currentTimeMillis()
        val cachedChannel = withContext(Dispatchers.IO) {
            runCatching {
                (context.applicationContext as? XtraApp)?.xtraModule?.metadataCache?.readChannel(
                    entry.channelId,
                    entry.channelLogin,
                )
            }.getOrNull()
        }
        val cachedStream = cachedChannel?.stream?.takeIf { it.viewerCount != null }
        val resolvedName = cachedChannel?.user?.name?.takeIf { it.isNotBlank() } ?: entry.channelName
        val resolvedLogin = cachedChannel?.user?.login?.takeIf { it.isNotBlank() } ?: entry.channelLogin
        val resolvedAvatar = cachedChannel?.user?.profileImage?.takeIf { it.isNotBlank() } ?: entry.channelImageUrl
        val resolvedBanner = cachedChannel?.user?.bannerImageURL?.takeIf { it.isNotBlank() } ?: entry.bannerImageUrl

        val sampleEvent = NotificationEvent(
            eventId = "vip_test:${entry.channelId}:$now",
            channelId = entry.channelId,
            streamId = cachedStream?.id,
            channelLogin = resolvedLogin,
            channelName = resolvedName,
            channelImageURL = resolvedAvatar,
            gameName = cachedStream?.gameName ?: context.getString(R.string.vip_streamers_test_alert),
            title = cachedStream?.title ?: context.getString(R.string.vip_streamers_dialog_subtitle),
            thumbnailURL = cachedStream?.thumbnailURL,
            createdAt = cachedStream?.createdAt,
            viewerCount = cachedStream?.viewerCount,
            startedAt = now,
            queuedAt = now,
        )

        val hydrated = hydrateVipNotificationVisuals(
            event = sampleEvent,
            vipEntry = entry.copy(
                channelLogin = resolvedLogin,
                channelName = resolvedName,
                channelImageUrl = resolvedAvatar,
                bannerImageUrl = resolvedBanner,
            ),
            forceVisuals = true,
        )

        withContext(Dispatchers.Main.immediate) {
            synchronized(notificationLock) {
                notificationManager.notify(
                    liveNotificationTag(sampleEvent),
                    notificationId(sampleEvent),
                    buildNotification(
                        event = sampleEvent,
                        largeIcon = hydrated.avatar,
                        preview = hydrated.preview,
                        onlyAlertOnce = false,
                        vipEntry = hydrated.resolvedEntry,
                        vipBannerCardBitmap = hydrated.vipCardBitmap,
                        vipPalette = hydrated.palette,
                    ),
                )
                postVipIslandIfEnabled(
                    event = sampleEvent,
                    vipEntry = hydrated.resolvedEntry,
                    avatar = hydrated.avatar,
                    palette = hydrated.palette,
                    onlyAlertOnce = false,
                )
            }
        }
        return true
    }

    fun cancelLiveNotifications() {
        synchronized(notificationLock) {
            notificationManager.cancel(SUMMARY_NOTIFICATION_ID)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                notificationManager.activeNotifications
                    .filter {
                        it.notification.channelId == liveChannelId ||
                            it.notification.channelId == vipLiveChannelId ||
                            it.notification.channelId == vipIslandChannelId
                    }
                    .forEach { notificationManager.cancel(it.tag, it.id) }
            }
        }
    }

    fun cancelLiveNotification(channelId: String?) {
        val cleanId = channelId?.trim()?.takeIf { it.isNotEmpty() } ?: return
        synchronized(notificationLock) {
            notificationManager.cancel(liveNotificationTag(cleanId), cleanId.hashCode())
            notificationManager.cancel(vipIslandTag(cleanId), vipIslandNotificationId(cleanId))
        }
    }

    fun canPostNotifications(): Boolean {
        return notificationBlockReason() == null
    }

    fun notificationBlockReason(): NotificationBlockReason? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return NotificationBlockReason.POST_NOTIFICATIONS_PERMISSION
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return NotificationBlockReason.APP_NOTIFICATIONS_DISABLED
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            notificationManager.getNotificationChannel(liveChannelId)?.importance == NotificationManager.IMPORTANCE_NONE
        ) {
            return NotificationBlockReason.LIVE_CHANNEL_DISABLED
        }
        return null
    }

    fun ensureNotificationChannels() {
        ensureLiveNotificationChannel()
        ensureVipNotificationChannel()
    }

    private fun ensureLiveNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && notificationManager.getNotificationChannel(liveChannelId) == null) {
            notificationManager.createNotificationChannel(
                NotificationChannel(
                    liveChannelId,
                    ContextCompat.getString(context, R.string.notification_live_channel_title),
                    NotificationManager.IMPORTANCE_HIGH,
                )
            )
        }
    }

    fun ensureVipNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && notificationManager.getNotificationChannel(vipLiveChannelId) == null) {
            val channel = NotificationChannel(
                vipLiveChannelId,
                ContextCompat.getString(context, R.string.notification_vip_live_channel_title),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                enableLights(true)
                lightColor = Color.parseColor("#FFFF2D55")
                setShowBadge(true)
                val defaultSoundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                if (defaultSoundUri != null) {
                    setSound(
                        defaultSoundUri,
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                }
            }
            notificationManager.createNotificationChannel(channel)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && notificationManager.getNotificationChannel(vipIslandChannelId) == null) {
            val islandChannel = NotificationChannel(
                vipIslandChannelId,
                ContextCompat.getString(context, R.string.notification_vip_island_channel_title),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(islandChannel)
        }
    }

    private fun resolveDisplayName(event: NotificationEvent): String {
        val channelName = event.channelName?.takeIf { it.isNotBlank() }
        val channelLogin = event.channelLogin?.takeIf { it.isNotBlank() }
        return if (channelName != null && channelLogin != null && !channelLogin.equals(channelName, true)) {
            when (context.prefs().getString(C.UI_NAME_DISPLAY, "0")) {
                "0" -> "$channelName($channelLogin)"
                "1" -> channelName
                else -> channelLogin
            }
        } else {
            channelName ?: channelLogin ?: event.channelId
        }
    }

    private fun buildNotification(
        event: NotificationEvent,
        largeIcon: Bitmap? = null,
        preview: Bitmap? = null,
        onlyAlertOnce: Boolean = false,
        vipEntry: VipStreamerEntry? = VipStreamerStore.find(context, event.channelId, event.channelLogin),
        vipBannerCardBitmap: Bitmap? = null,
        vipPalette: StreamerPalette? = null,
    ): Notification {
        val isVip = vipEntry != null
        val channelId = if (isVip) vipLiveChannelId else liveChannelId
        return NotificationCompat.Builder(context, channelId).apply {
            val displayName = resolveDisplayName(event)
            val gameName = event.gameName?.takeIf { it.isNotBlank() }
            val preferences = context.prefs()
            val richContent = preferences.getBoolean(C.LIVE_NOTIFICATION_RICH_CONTENT, true)
            val showPreview = isVip || (richContent && preferences.getBoolean(C.LIVE_NOTIFICATION_SHOW_PREVIEW, true))
            val showAvatar = isVip || (richContent && preferences.getBoolean(C.LIVE_NOTIFICATION_SHOW_AVATAR, true))
            val showTitle = isVip || !richContent || preferences.getBoolean(C.LIVE_NOTIFICATION_SHOW_TITLE, true)
            val showCategory = isVip || !richContent || preferences.getBoolean(C.LIVE_NOTIFICATION_SHOW_CATEGORY, true)
            val showViewers = isVip || (richContent && preferences.getBoolean(C.LIVE_NOTIFICATION_SHOW_VIEWERS, false))
            val streamTitle = event.title?.takeIf { it.isNotBlank() && showTitle }
                ?: gameName?.let { context.getString(R.string.live_notification_streaming, it) }
                ?: context.getString(R.string.live_notification_live_now)
            val notificationSubtext = listOfNotNull(
                gameName?.takeIf { showCategory },
                event.viewerCount?.takeIf { showViewers && it >= 0 }?.let {
                    context.getString(R.string.live_notification_viewers, TwitchApiHelper.formatCount(it, compact = true))
                },
            ).joinToString(context.getString(R.string.notification_detail_separator))
            setContentTitle(
                if (isVip) {
                    context.getString(R.string.vip_live_notification_title, displayName)
                } else {
                    context.getString(R.string.live_notification, displayName)
                },
            )
            setContentText(streamTitle)
            val effectivePreview = if (isVip) {
                vipBannerCardBitmap ?: preview.takeIf { showPreview }
            } else {
                preview.takeIf { showPreview }
            }
            val effectiveLargeIcon = largeIcon.takeIf { showAvatar }
            if (effectivePreview != null) {
                setStyle(NotificationCompat.BigPictureStyle().bigPicture(effectivePreview).bigLargeIcon(effectiveLargeIcon))
            } else {
                setStyle(NotificationCompat.BigTextStyle().bigText(streamTitle))
            }
            notificationSubtext.takeIf { it.isNotBlank() }?.let(::setSubText)
            setSmallIcon(R.drawable.ic_launcher_monochrome)
            effectiveLargeIcon?.let(::setLargeIcon)
            setWhen(event.startedAt)
            setPriority(if (isVip) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
            setCategory(NotificationCompat.CATEGORY_SOCIAL)
            setVisibility(if (isVip) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            if (isVip) {
                val effectivePalette = vipPalette
                    ?: StreamerPaletteCache.getCached(
                        event.channelImageURL ?: vipEntry?.channelImageUrl,
                        vipEntry?.bannerImageUrl,
                    )
                    ?: StreamerPaletteCache.fallback(displayName)
                setColor(effectivePalette.primary)
                setSortKey(VipNotificationCardRenderer.vipSortKey(event.startedAt))

                val lockTop = preferences.getBoolean(C.LIVE_NOTIFICATION_VIP_LOCK_TOP, true)
                val requestPromoted = preferences.getBoolean(C.LIVE_NOTIFICATION_VIP_PROMOTED, true)
                // Android 16 rejects BigPictureStyle for FLAG_PROMOTED_ONGOING.
                // Promote only when we have no banner picture; otherwise the companion
                // VIP Island notification (BigTextStyle + colorful avatar ring) carries
                // the punch-hole chip while this card keeps the full rich banner artwork.
                if (effectivePreview == null) {
                    val shortChipText = VipNotificationCardRenderer.vipShortCriticalText(
                        vipEntry?.displayTitle() ?: displayName,
                    )
                    requestPromotedOngoingIfAllowed(
                        sdkInt = Build.VERSION.SDK_INT,
                        requested = requestPromoted,
                        permissionGranted = hasPromotedPermission(),
                        systemPromotionAllowed = canPostPromotedNotifications(),
                        shortCriticalText = shortChipText,
                    )
                }
                if (lockTop || requestPromoted) {
                    setOngoing(true)
                    setAutoCancel(false)
                } else {
                    setAutoCancel(true)
                }
            } else {
                setAutoCancel(true)
            }
            if (!onlyAlertOnce) {
                setDefaults(NotificationCompat.DEFAULT_ALL)
            } else {
                setOnlyAlertOnce(true)
            }
            addExtras(Bundle().apply {
                putString(NOTIFICATION_EVENT_ID_EXTRA, event.eventId)
            })
            val notificationIntent = Intent()
            notificationIntent.setClassName(context, MainActivity::class.java.name)
            notificationIntent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
            notificationIntent.action = liveNotificationContentAction()
            notificationIntent.putExtra(MainActivity.KEY_VIDEO, event.toStream())
            setContentIntent(
                PendingIntent.getActivity(
                    context,
                    notificationId(event),
                    notificationIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            val enabledActions = resolveLiveNotificationActions(
                showWatch = preferences.getBoolean(C.LIVE_NOTIFICATION_WATCH_ACTION, true),
                showListen = preferences.getBoolean(C.LIVE_NOTIFICATION_CHAT_ACTION, true),
                showMultiview = preferences.getBoolean(C.LIVE_NOTIFICATION_MULTIVIEW_ACTION, true),
                isVip = isVip,
            )
            enabledActions.forEach { actionType ->
                if (actionType == LiveNotificationActionType.UNPIN) {
                    addAction(
                        NotificationCompat.Action.Builder(
                            R.drawable.ic_launcher_monochrome,
                            context.getString(R.string.vip_live_notification_unpin),
                            PendingIntent.getBroadcast(
                                context,
                                notificationId(event) + 4,
                                Intent(context, LiveUpdateActionReceiver::class.java).apply {
                                    action = LiveUpdateActionReceiver.ACTION_UNPIN_VIP_LIVE
                                    putExtra(LiveUpdateActionReceiver.EXTRA_CHANNEL_ID, event.channelId)
                                },
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                            ),
                        ).build(),
                    )
                } else {
                    val (requestOffset, titleRes, actionIntentAction) = when (actionType) {
                        LiveNotificationActionType.WATCH -> Triple(1, R.string.live_notification_watch, MainActivity.INTENT_LIVE_NOTIFICATION)
                        LiveNotificationActionType.LISTEN -> Triple(2, R.string.live_notification_chat, MainActivity.INTENT_LIVE_NOTIFICATION_LISTEN)
                        LiveNotificationActionType.MULTIVIEW -> Triple(3, R.string.live_notification_multiview, MainActivity.INTENT_LIVE_NOTIFICATION_MULTIVIEW)
                        LiveNotificationActionType.UNPIN -> error("Handled above")
                    }
                    addAction(
                        NotificationCompat.Action.Builder(
                            R.drawable.ic_launcher_monochrome,
                            context.getString(titleRes),
                            PendingIntent.getActivity(
                                context,
                                notificationId(event) + requestOffset,
                                Intent(notificationIntent).setAction(actionIntentAction),
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                            ),
                        ).build(),
                    )
                }
            }
        }.build()
    }

    private fun enqueueRichUpdate(event: NotificationEvent, initialAvatar: Bitmap? = null) {
        val vipEntry = VipStreamerStore.find(context, event.channelId, event.channelLogin)
        val isVip = vipEntry != null
        val preferences = context.prefs()
        if (!isVip) {
            if (!preferences.getBoolean(C.LIVE_NOTIFICATION_RICH_CONTENT, true)) return
            if (!preferences.getBoolean(C.LIVE_NOTIFICATION_SHOW_AVATAR, true) &&
                !preferences.getBoolean(C.LIVE_NOTIFICATION_SHOW_PREVIEW, true)
            ) return
        }
        richUpdateScope.launch(Dispatchers.IO) {
            if (isVip && vipEntry != null) {
                val hydrated = hydrateVipNotificationVisuals(
                    event = event,
                    vipEntry = vipEntry,
                    forceVisuals = false,
                )
                withContext(Dispatchers.Main.immediate) {
                    runCatching {
                        synchronized(notificationLock) {
                            val activeNotification = notificationManager.activeNotifications
                                .firstOrNull { it.tag == liveNotificationTag(event) && it.id == notificationId(event) }
                                ?: return@synchronized
                            val activeEventId = activeNotification.notification.extras.getString(NOTIFICATION_EVENT_ID_EXTRA)
                            if (!isLiveNotificationGenerationCurrent(activeEventId, event.eventId)) return@synchronized
                            val resolvedAvatar = hydrated.avatar ?: initialAvatar
                            notificationManager.notify(
                                liveNotificationTag(event),
                                notificationId(event),
                                buildNotification(
                                    event = event,
                                    largeIcon = resolvedAvatar,
                                    preview = hydrated.preview,
                                    onlyAlertOnce = true,
                                    vipEntry = hydrated.resolvedEntry,
                                    vipBannerCardBitmap = hydrated.vipCardBitmap,
                                    vipPalette = hydrated.palette,
                                ),
                            )
                            postVipIslandIfEnabled(
                                event = event,
                                vipEntry = hydrated.resolvedEntry,
                                avatar = resolvedAvatar,
                                palette = hydrated.palette,
                                onlyAlertOnce = true,
                            )
                        }
                    }
                }
                return@launch
            }

            val showPreview = preferences.getBoolean(C.LIVE_NOTIFICATION_SHOW_PREVIEW, true) && canLoadPreview()
            val showAvatar = preferences.getBoolean(C.LIVE_NOTIFICATION_SHOW_AVATAR, true)
            val previewDeferred = async {
                if (showPreview) {
                    loadBitmap(TwitchApiHelper.getStreamThumbnail(event.thumbnailURL, 720, 405), 720, 405)
                } else null
            }
            val avatarDeferred = async {
                when {
                    !showAvatar -> null
                    initialAvatar != null -> initialAvatar
                    else -> {
                        val firstUrl = resolveAvatarUrlForEvent(event, fallbackUrl = null)
                        loadAvatarWithFallback(firstUrl) ?: run {
                            // Brief single retry handles background wakeups or flaky CDN responses.
                            delay(1_500L)
                            val retryUrl = resolveAvatarUrlForEvent(event, fallbackUrl = firstUrl)
                            loadAvatarWithFallback(retryUrl)
                        }
                    }
                }
            }
            val preview = previewDeferred.await()
            val avatar = avatarDeferred.await()
            if (preview == null && (avatar == null || avatar === initialAvatar)) return@launch
            withContext(Dispatchers.Main.immediate) {
                runCatching {
                    synchronized(notificationLock) {
                        val activeNotification = notificationManager.activeNotifications
                            .firstOrNull { it.tag == liveNotificationTag(event) && it.id == notificationId(event) }
                            ?: return@synchronized
                        val activeEventId = activeNotification.notification.extras.getString(NOTIFICATION_EVENT_ID_EXTRA)
                        if (!isLiveNotificationGenerationCurrent(activeEventId, event.eventId)) return@synchronized
                        notificationManager.notify(
                            liveNotificationTag(event),
                            notificationId(event),
                            buildNotification(
                                event = event,
                                largeIcon = avatar ?: initialAvatar,
                                preview = preview,
                                onlyAlertOnce = true,
                            ),
                        )
                    }
                }
            }
        }
    }

    private data class HydratedVipVisuals(
        val resolvedEntry: VipStreamerEntry,
        val avatar: Bitmap?,
        val preview: Bitmap?,
        val palette: StreamerPalette,
        val vipCardBitmap: Bitmap,
    )

    private suspend fun hydrateVipNotificationVisuals(
        event: NotificationEvent,
        vipEntry: VipStreamerEntry,
        forceVisuals: Boolean,
    ): HydratedVipVisuals = withContext(Dispatchers.IO) {
        val module = (context.applicationContext as? XtraApp)?.xtraModule
        var avatarUrl = event.channelImageURL?.takeIf { it.isNotBlank() } ?: vipEntry.channelImageUrl
        var bannerUrl = vipEntry.bannerImageUrl
        var channelName = event.channelName?.takeIf { it.isNotBlank() } ?: vipEntry.channelName
        var channelLogin = event.channelLogin?.takeIf { it.isNotBlank() } ?: vipEntry.channelLogin

        if (bannerUrl.isNullOrBlank() || avatarUrl.isNullOrBlank()) {
            val cached = runCatching {
                module?.metadataCache?.readChannel(event.channelId, channelLogin)?.user
            }.getOrNull()
            if (cached != null) {
                avatarUrl = avatarUrl ?: cached.profileImage
                bannerUrl = bannerUrl ?: cached.bannerImageURL
                channelName = channelName ?: cached.name
                channelLogin = channelLogin ?: cached.login
            }
        }

        if ((bannerUrl.isNullOrBlank() || avatarUrl.isNullOrBlank()) && module != null) {
            runCatching {
                val response = module.graphQLRepository.loadQueryUserChannelPage(
                    networkLibrary = context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP),
                    headers = TwitchApiHelper.getGQLHeaders(context),
                    id = event.channelId.takeIf { it.isNotBlank() },
                    login = channelLogin.takeIf { event.channelId.isBlank() },
                )
                val user = response.data?.user
                if (user != null) {
                    avatarUrl = avatarUrl ?: user.profileImageURL
                    bannerUrl = bannerUrl ?: user.bannerImageURL
                    channelName = channelName ?: user.displayName
                    channelLogin = channelLogin ?: user.login
                }
            }
        }

        VipStreamerStore.updateProfileMetadata(
            context = context,
            channelId = event.channelId,
            channelLogin = channelLogin,
            channelName = channelName,
            channelImageUrl = avatarUrl,
            bannerImageUrl = bannerUrl,
        )

        val updatedEntry = vipEntry.copy(
            channelLogin = channelLogin,
            channelName = channelName,
            channelImageUrl = avatarUrl,
            bannerImageUrl = bannerUrl,
        )

        val loadPreviewFlag = forceVisuals || (context.prefs().getBoolean(C.LIVE_NOTIFICATION_SHOW_PREVIEW, true) && canLoadPreview())
        val previewDeferred = async {
            if (loadPreviewFlag && !event.thumbnailURL.isNullOrBlank()) {
                loadBitmap(TwitchApiHelper.getStreamThumbnail(event.thumbnailURL, 720, 405), 720, 405)
            } else null
        }
        val avatarDeferred = async {
            loadBitmap(TwitchApiHelper.getProfileImage(avatarUrl), 192, 192)
        }
        val bannerDeferred = async {
            loadBitmap(bannerUrl, 720, 405)
        }
        val displayName = resolveDisplayName(
            event.copy(
                channelName = channelName,
                channelLogin = channelLogin,
            ),
        )
        val secondaryColorUrl = bannerUrl?.takeIf { it.isNotBlank() }
            ?: event.thumbnailURL?.takeIf { it.isNotBlank() }?.let { TwitchApiHelper.getStreamThumbnail(it, 320, 180) }
        val paletteDeferred = async {
            StreamerPaletteCache.loadOrExtract(
                context = context,
                avatarUrl = TwitchApiHelper.getProfileImage(avatarUrl),
                bannerUrl = secondaryColorUrl,
                seedKey = displayName,
            )
        }

        val preview = previewDeferred.await()
        val avatar = avatarDeferred.await()
        val banner = bannerDeferred.await()
        val palette = paletteDeferred.await()
        val viewerText = event.viewerCount?.takeIf { it >= 0 }?.let {
            context.getString(R.string.live_notification_viewers, TwitchApiHelper.formatCount(it, compact = true))
        }
        val cardBitmap = VipNotificationCardRenderer.renderNotificationCard(
            displayName = displayName,
            badgeLabel = context.getString(R.string.vip_live_notification_badge),
            gameName = event.gameName,
            streamTitle = event.title,
            viewerText = viewerText,
            palette = palette,
            bannerBitmap = banner,
            avatarBitmap = avatar,
            previewBitmap = preview,
        )
        HydratedVipVisuals(
            resolvedEntry = updatedEntry,
            avatar = avatar,
            preview = preview,
            palette = palette,
            vipCardBitmap = cardBitmap,
        )
    }

    private fun hasPromotedPermission(): Boolean = Build.VERSION.SDK_INT < 36 ||
        ContextCompat.checkSelfPermission(context, "android.permission.POST_PROMOTED_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED

    private fun canPostPromotedNotifications(): Boolean = Build.VERSION.SDK_INT >= 36 &&
        NotificationManagerCompat.from(context).canPostPromotedNotifications()

    private suspend fun resolveAvatarUrlForEvent(
        event: NotificationEvent,
        fallbackUrl: String?,
    ): String? = withContext(Dispatchers.IO) {
        event.channelImageURL?.takeIf { it.isNotBlank() }?.let { return@withContext it }
        fallbackUrl?.takeIf { it.isNotBlank() }?.let { return@withContext it }
        val module = (context.applicationContext as? XtraApp)?.xtraModule ?: return@withContext null
        val cachedAvatar = runCatching {
            module.metadataCache.readChannel(event.channelId, event.channelLogin)?.user?.profileImage
        }.getOrNull()?.takeIf { it.isNotBlank() }
        if (cachedAvatar != null) return@withContext cachedAvatar
        runCatching {
            val response = module.graphQLRepository.loadQueryUserChannelPage(
                networkLibrary = context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP),
                headers = TwitchApiHelper.getGQLHeaders(context),
                id = event.channelId.takeIf { it.isNotBlank() },
                login = event.channelLogin.takeIf { event.channelId.isBlank() },
            )
            response.data?.user?.profileImageURL?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private suspend fun loadAvatarWithFallback(rawUrl: String?): Bitmap? {
        val cleanRaw = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val resized = TwitchApiHelper.getProfileImage(cleanRaw)
        return loadBitmap(resized, 192, 192)
            ?: if (resized != cleanRaw) loadBitmap(cleanRaw, 192, 192) else null
    }

    private suspend fun loadBitmap(url: String?, width: Int, height: Int): Bitmap? {
        if (url.isNullOrBlank()) return null
        return withTimeoutOrNull(6_000L) {
            runCatching {
                val result = context.imageLoader.execute(
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(width, height)
                        .allowHardware(false)
                        .build(),
                )
                (result as? coil3.request.SuccessResult)?.image?.asDrawable(context.resources)?.let(::drawableToBitmap)
            }.getOrNull()
        }
    }

    private fun canLoadPreview(): Boolean {
        if (context.prefs().getBoolean(C.LIVE_NOTIFICATION_PREVIEW_METERED, true)) return true
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap {
        if (drawable is BitmapDrawable) {
            val bitmap = drawable.bitmap
            if (bitmap.config != Bitmap.Config.HARDWARE) {
                return bitmap.copy(Bitmap.Config.ARGB_8888, false)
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

    private fun postVipIslandIfEnabled(
        event: NotificationEvent,
        vipEntry: VipStreamerEntry?,
        avatar: Bitmap?,
        palette: StreamerPalette,
        onlyAlertOnce: Boolean,
    ) {
        val preferences = context.prefs()
        if (!canPostNotifications() || !preferences.getBoolean(C.LIVE_NOTIFICATION_VIP_PROMOTED, true)) return
        ensureVipNotificationChannel()
        val displayName = vipEntry?.displayTitle()?.takeIf { it.isNotBlank() } ?: resolveDisplayName(event)
        val shortChipText = VipNotificationCardRenderer.vipShortCriticalText(displayName)
        val title = context.getString(R.string.vip_live_notification_title, displayName)
        val subtitle = listOfNotNull(
            event.gameName?.takeIf { it.isNotBlank() },
            event.title?.takeIf { it.isNotBlank() },
        ).joinToString(context.getString(R.string.notification_detail_separator))
            .ifBlank { context.getString(R.string.live_notification_live_now) }
        val colorfulAvatar = LiveIslandHelper.renderColorfulIslandIcon(
            artwork = avatar,
            accentPrimary = palette.primary,
            accentSecondary = palette.secondary,
            accentHighlight = palette.highlight,
            fallbackLetter = displayName,
            progressPercent = null,
            showLiveDot = true,
            sizePx = 144,
        )
        val extras = Bundle().apply {
            putString(NOTIFICATION_EVENT_ID_EXTRA, event.eventId)
        }
        LiveIslandHelper.applyHyperOsVipIslandExtras(
            extras = extras,
            title = title,
            subtitle = subtitle,
            chipLabel = displayName.trim().take(12),
            accentPrimary = palette.primary,
            accentHighlight = palette.highlight,
            avatarBitmap = colorfulAvatar,
            accentSecondary = palette.secondary,
        )
        val openIntent = Intent().apply {
            setClassName(context, MainActivity::class.java.name)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
            action = liveNotificationContentAction()
            putExtra(MainActivity.KEY_VIDEO, event.toStream())
        }
        val contentPending = PendingIntent.getActivity(
            context,
            vipIslandNotificationId(event.channelId),
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val unpinPending = PendingIntent.getBroadcast(
            context,
            vipIslandNotificationId(event.channelId) + 1,
            Intent(context, LiveUpdateActionReceiver::class.java).apply {
                action = LiveUpdateActionReceiver.ACTION_UNPIN_VIP_LIVE
                putExtra(LiveUpdateActionReceiver.EXTRA_CHANNEL_ID, event.channelId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, vipIslandChannelId)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setColor(palette.primary)
            .setColorized(false) // Required for Android 16 promoted ongoing eligibility
            .setContentTitle(title)
            .setContentText(subtitle)
            .setStyle(NotificationCompat.BigTextStyle().bigText(subtitle))
            .setLargeIcon(colorfulAvatar)
            .setWhen(event.startedAt)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSortKey(VipNotificationCardRenderer.vipSortKey(event.startedAt))
            .setContentIntent(contentPending)
            .addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_close,
                    context.getString(R.string.vip_live_notification_unpin),
                    unpinPending,
                ).build(),
            )
            .addExtras(extras)
            .requestPromotedOngoingIfAllowed(
                sdkInt = Build.VERSION.SDK_INT,
                requested = true,
                permissionGranted = hasPromotedPermission(),
                systemPromotionAllowed = canPostPromotedNotifications(),
                shortCriticalText = shortChipText,
            )
            .build()
        notificationManager.notify(
            vipIslandTag(event.channelId),
            vipIslandNotificationId(event.channelId),
            notification,
        )
    }

    private fun notificationId(event: NotificationEvent): Int = event.channelId.hashCode()

    private fun vipIslandNotificationId(channelId: String): Int = channelId.hashCode() xor 0x5A5A

    private fun liveNotificationTag(channelId: String): String = "xtra_live:$channelId"

    private fun liveNotificationTag(event: NotificationEvent): String = liveNotificationTag(event.channelId)

    private fun vipIslandTag(channelId: String): String = "xtra_vip_island:$channelId"

    private val liveChannelId: String
        get() = context.getString(R.string.notification_live_channel_id)

    private val vipLiveChannelId: String
        get() = context.getString(R.string.notification_vip_live_channel_id)

    private val vipIslandChannelId: String
        get() = context.getString(R.string.notification_vip_island_channel_id)

    companion object {
        private const val SUMMARY_NOTIFICATION_ID = 0
        private const val HEADS_UP_BURST_SPACING_MS = 1_200L
        private const val NOTIFICATION_EVENT_ID_EXTRA =
            "com.github.andreyasadchy.xtra.live_notification_event_id"
        private val notificationLock = Any()
        private val richUpdateScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}

internal enum class LiveNotificationActionType {
    WATCH,
    LISTEN,
    MULTIVIEW,
    UNPIN,
}

internal fun liveNotificationContentAction(): String = MainActivity.INTENT_LIVE_NOTIFICATION_MULTIVIEW

internal fun resolveLiveNotificationActions(
    showWatch: Boolean,
    showListen: Boolean,
    showMultiview: Boolean,
    isVip: Boolean = false,
): List<LiveNotificationActionType> = buildList {
    if (showWatch) add(LiveNotificationActionType.WATCH)
    if (showListen) add(LiveNotificationActionType.LISTEN)
    if (showMultiview) add(LiveNotificationActionType.MULTIVIEW)
}.let { base ->
    if (!isVip) base else base.take(2) + LiveNotificationActionType.UNPIN
}

internal fun isLiveNotificationGenerationCurrent(activeEventId: String?, callbackEventId: String): Boolean =
    activeEventId == callbackEventId

enum class NotificationBlockReason {
    POST_NOTIFICATIONS_PERMISSION,
    APP_NOTIFICATIONS_DISABLED,
    LIVE_CHANNEL_DISABLED,
    WATCH_STREAK_CHANNEL_DISABLED,
}
