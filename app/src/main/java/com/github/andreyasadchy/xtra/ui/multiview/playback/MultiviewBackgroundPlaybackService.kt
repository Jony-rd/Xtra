package com.github.andreyasadchy.xtra.ui.multiview.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import coil3.BitmapImage
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.ui.multiview.MultiviewFloatingLauncher
import com.github.andreyasadchy.xtra.ui.multiview.ui.StreamerPaletteCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * In-process bridge connecting the live MultiviewViewModel session to the
 * Aurora Console foreground notification without duplicating playback state.
 */
internal object MultiviewBackgroundControlBridge {
    data class StreamItem(
        val identity: String,
        val displayName: String,
        val avatarUrl: String?,
        val volume: Float,
    )

    @Volatile
    private var ownerRef: Any? = null

    @Volatile
    private var activeServiceRef: WeakReference<MultiviewBackgroundPlaybackService>? = null

    @Volatile
    private var snapshotProvider: (() -> List<StreamItem>)? = null

    @Volatile
    private var onAdjustVolume: ((identity: String, deltaPct: Int) -> Unit)? = null

    @Volatile
    private var onAdjustAllVolume: ((deltaPct: Int) -> Unit)? = null

    @Volatile
    private var onToggleMute: ((identity: String) -> Unit)? = null

    @Volatile
    private var onMuteAllToggle: (() -> Unit)? = null

    @Volatile
    private var onStopAll: (() -> Unit)? = null

    fun attach(
        owner: Any,
        snapshotProvider: () -> List<StreamItem>,
        onAdjustVolume: (identity: String, deltaPct: Int) -> Unit,
        onAdjustAllVolume: (deltaPct: Int) -> Unit,
        onToggleMute: (identity: String) -> Unit,
        onMuteAllToggle: () -> Unit,
        onStopAll: () -> Unit,
    ) {
        ownerRef = owner
        this.snapshotProvider = snapshotProvider
        this.onAdjustVolume = onAdjustVolume
        this.onAdjustAllVolume = onAdjustAllVolume
        this.onToggleMute = onToggleMute
        this.onMuteAllToggle = onMuteAllToggle
        this.onStopAll = onStopAll
        notifyChanged()
    }

    fun detach(owner: Any) {
        if (ownerRef !== owner) return
        ownerRef = null
        snapshotProvider = null
        onAdjustVolume = null
        onAdjustAllVolume = null
        onToggleMute = null
        onMuteAllToggle = null
        onStopAll = null
        notifyChanged()
    }

    internal fun registerService(service: MultiviewBackgroundPlaybackService) {
        activeServiceRef = WeakReference(service)
    }

    internal fun unregisterService(service: MultiviewBackgroundPlaybackService) {
        if (activeServiceRef?.get() === service) {
            activeServiceRef = null
        }
    }

    fun notifyChanged() {
        activeServiceRef?.get()?.scheduleRender()
    }

    fun snapshot(): List<StreamItem> = snapshotProvider?.invoke().orEmpty()

    fun adjustVolume(identity: String, deltaPct: Int) {
        onAdjustVolume?.invoke(identity, deltaPct)
    }

    fun adjustAllVolume(deltaPct: Int) {
        onAdjustAllVolume?.invoke(deltaPct)
    }

    fun toggleMute(identity: String) {
        onToggleMute?.invoke(identity)
    }

    fun toggleMuteAll() {
        onMuteAllToggle?.invoke()
    }

    fun stopAll() {
        onStopAll?.invoke()
    }
}

/** Keeps the multiview process alive while rendering the Studio Dual-Key Aurora notification. */
class MultiviewBackgroundPlaybackService : Service() {
    private var cpuWakeLock: PowerManager.WakeLock? = null
    private var wifiWakeLock: WifiManager.WifiLock? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val avatarCache = ConcurrentHashMap<String, Bitmap>()
    private val failedAvatarUrls = ConcurrentHashMap.newKeySet<String>()
    private var assetFetchJob: Job? = null
    private var customBgBitmap: Bitmap? = null
    private var customBgVersion: Long = -1L
    private var isStopping = false

    override fun onCreate() {
        super.onCreate()
        acquireBackgroundLocks()
        ensureNotificationChannel(this)
        MultiviewBackgroundControlBridge.registerService(this)

        val initialNotification = buildNotification(MultiviewBackgroundControlBridge.snapshot())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }
        fetchMissingAssetsAndRefresh(MultiviewBackgroundControlBridge.snapshot())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                isStopping = true
                MultiviewBackgroundControlBridge.stopAll()
                stopSelfCleanly()
            }
            ACTION_STEP_VOLUME -> {
                val identity = intent.getStringExtra(EXTRA_IDENTITY)
                val deltaPct = intent.getIntExtra(EXTRA_DELTA_PCT, 0)
                if (!identity.isNullOrBlank() && deltaPct != 0) {
                    MultiviewBackgroundControlBridge.adjustVolume(identity, deltaPct)
                }
                scheduleRender()
            }
            ACTION_STEP_ALL_VOLUME -> {
                val deltaPct = intent.getIntExtra(EXTRA_DELTA_PCT, 0)
                if (deltaPct != 0) {
                    MultiviewBackgroundControlBridge.adjustAllVolume(deltaPct)
                }
                scheduleRender()
            }
            ACTION_NOOP -> {
                // Swallow stray/double taps around controls so Multiview does not open.
            }
            ACTION_TOGGLE_MUTE -> {
                val identity = intent.getStringExtra(EXTRA_IDENTITY)
                if (!identity.isNullOrBlank()) {
                    MultiviewBackgroundControlBridge.toggleMute(identity)
                }
                scheduleRender()
            }
            ACTION_MUTE_ALL -> {
                MultiviewBackgroundControlBridge.toggleMuteAll()
                scheduleRender()
            }
            ACTION_RESTORE -> {
                if (!isStopping && MultiviewBackgroundControlBridge.snapshot().isNotEmpty()) {
                    scheduleRender()
                }
            }
            ACTION_REFRESH, null -> {
                if (!isStopping) scheduleRender()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isStopping = true
        MultiviewBackgroundControlBridge.unregisterService(this)
        assetFetchJob?.cancel()
        assetFetchJob = null
        serviceScope.cancel()
        releaseBackgroundLocks()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    internal fun scheduleRender() {
        if (isStopping) return
        val streams = MultiviewBackgroundControlBridge.snapshot().take(MAX_PODS)
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.notify(NOTIFICATION_ID, buildNotification(streams))
        fetchMissingAssetsAndRefresh(streams)
    }

    private fun stopSelfCleanly() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    private fun fetchMissingAssetsAndRefresh(streams: List<MultiviewBackgroundControlBridge.StreamItem>) {
        if (streams.isEmpty() || isStopping) return
        val missing = streams.filter { item ->
            val url = item.avatarUrl?.trim().orEmpty()
            url.isNotEmpty() && (
                (!avatarCache.containsKey(url) && !failedAvatarUrls.contains(url)) ||
                    StreamerPaletteCache.getCached(url) == null
                )
        }
        if (missing.isEmpty()) return

        assetFetchJob?.cancel()
        assetFetchJob = serviceScope.launch {
            var changed = false
            for (item in missing) {
                if (isStopping) return@launch
                val url = item.avatarUrl?.trim().orEmpty()
                if (url.isEmpty()) continue
                if (StreamerPaletteCache.getCached(url) == null) {
                    runCatching {
                        StreamerPaletteCache.loadOrExtract(
                            context = applicationContext,
                            url = url,
                            seedKey = item.identity,
                        )
                    }
                    changed = true
                }
                if (!avatarCache.containsKey(url) && !failedAvatarUrls.contains(url)) {
                    val bmp = withContext(Dispatchers.IO) { loadAvatarBitmap(url) }
                    if (bmp != null) {
                        avatarCache[url] = bmp
                        changed = true
                    } else {
                        failedAvatarUrls.add(url)
                    }
                }
            }
            if (changed && !isStopping) {
                val latest = MultiviewBackgroundControlBridge.snapshot().take(MAX_PODS)
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.notify(NOTIFICATION_ID, buildNotification(latest))
            }
        }
    }

    private fun resolveCustomBackground(): Bitmap? {
        val ver = AuroraNotificationPrefs.customBgVersion(this)
        if (ver != customBgVersion) {
            customBgVersion = ver
            customBgBitmap = if (ver > 0L) AuroraNotificationPrefs.loadCustomBgBitmap(this) else null
        }
        return customBgBitmap
    }

    private suspend fun loadAvatarBitmap(url: String): Bitmap? = runCatching {
        val request = ImageRequest.Builder(applicationContext)
            .data(url)
            .size(96, 96)
            .allowHardware(false)
            .build()
        val result = applicationContext.imageLoader.execute(request)
        val image = (result as? SuccessResult)?.image ?: return@runCatching null
        when (image) {
            is BitmapImage -> image.bitmap
            else -> drawableToBitmap(image.asDrawable(applicationContext.resources), 96)
        }
    }.getOrNull()

    private fun drawableToBitmap(drawable: Drawable, maxSide: Int): Bitmap {
        if (drawable is BitmapDrawable && drawable.bitmap.config != Bitmap.Config.HARDWARE) {
            return drawable.bitmap
        }
        val w = drawable.intrinsicWidth.coerceIn(1, maxSide)
        val h = drawable.intrinsicHeight.coerceIn(1, maxSide)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
        }
    }

    private fun buildNotification(rawStreams: List<MultiviewBackgroundControlBridge.StreamItem>): Notification {
        val cfg = AuroraNotificationPrefs.read(this)
        val streams = rawStreams.take(MAX_PODS)
        val rawPalettes = streams.map { item ->
            val url = item.avatarUrl?.trim()?.takeIf { it.isNotEmpty() }
            StreamerPaletteCache.getCached(url) ?: StreamerPaletteCache.fallback(item.identity)
        }
        val palettes = StreamerPaletteCache.ensureDistinctPalettes(rawPalettes)
        val accentColors = palettes.map { it.primary }
        val mutedFlags = streams.map { (it.volume * 100f).roundToInt() <= 0 }
        val allMuted = streams.isNotEmpty() && mutedFlags.all { it }
        val headerTitle = if (streams.isEmpty()) {
            getString(R.string.multiview_background_playback)
        } else {
            "Multiview"
        }

        val collapsedViews = RemoteViews(packageName, R.layout.notification_multiview_aurora_collapsed)
        val expandedViews = RemoteViews(packageName, R.layout.notification_multiview_aurora_expanded)

        val customBg = resolveCustomBackground()

        // Sized carefully (~681 KB total across both RemoteViews) to stay safely below the 1 MB Binder cap.
        collapsedViews.setImageViewBitmap(
            R.id.auroraCompactBg,
            AuroraNotificationArt.renderCompactBackground(
                widthPx = 420,
                heightPx = 56,
                density = 1.0f,
                accentColors = accentColors,
                mutedFlags = mutedFlags,
                glowStrength = cfg.glowStrength,
                glitterScale = cfg.glitterScale,
                customBackground = customBg,
                customBgDim = cfg.customBgDim,
            ),
        )
        expandedViews.setImageViewBitmap(
            R.id.auroraExpandedBg,
            AuroraNotificationArt.renderExpandedBackground(
                widthPx = 460,
                heightPx = 238,
                density = 1.2f,
                accentColors = accentColors,
                mutedFlags = mutedFlags,
                glowStrength = cfg.glowStrength,
                glitterScale = cfg.glitterScale,
                customBackground = customBg,
                customBgDim = cfg.customBgDim,
            ),
        )

        val muteAllLabel = if (allMuted) "Unmute" else "Mute All"
        val muteAllBg = if (allMuted) R.drawable.bg_aurora_key_muted else R.drawable.bg_aurora_key
        val muteAllIntent = serviceActionPendingIntent(ACTION_MUTE_ALL, REQUEST_CODE_MUTE_ALL)
        val stopIntent = serviceActionPendingIntent(ACTION_STOP, REQUEST_CODE_STOP)

        collapsedViews.setTextViewText(R.id.auroraCompactMuteAllBtn, muteAllLabel)
        collapsedViews.setInt(R.id.auroraCompactMuteAllBtn, "setBackgroundResource", muteAllBg)
        collapsedViews.setOnClickPendingIntent(R.id.auroraCompactMuteAllBtn, muteAllIntent)
        collapsedViews.setOnClickPendingIntent(R.id.auroraCompactStopBtn, stopIntent)

        expandedViews.setTextViewText(R.id.auroraMuteAllBtn, muteAllLabel)
        expandedViews.setInt(R.id.auroraMuteAllBtn, "setBackgroundResource", muteAllBg)
        expandedViews.setOnClickPendingIntent(R.id.auroraMuteAllBtn, muteAllIntent)
        expandedViews.setOnClickPendingIntent(R.id.auroraStopBtn, stopIntent)

        val activeGradientColors = mutableListOf<Int>()

        for (i in 0 until MAX_PODS) {
            val ids = POD_IDS[i]
            val compactAvatarId = COMPACT_AVATAR_IDS[i]
            val dotId = DOT_IDS[i]
            if (i >= streams.size) {
                expandedViews.setViewVisibility(ids.pod, View.GONE)
                expandedViews.setViewVisibility(dotId, View.GONE)
                collapsedViews.setViewVisibility(compactAvatarId, View.GONE)
                continue
            }

            val item = streams[i]
            val accent = palettes[i].primary
            val pct = (item.volume * 100f).roundToInt().coerceIn(0, 100)
            val isMuted = pct <= 0
            if (!isMuted) activeGradientColors.add(accent)

            val avatarUrl = item.avatarUrl?.trim()?.takeIf { it.isNotEmpty() }
            val rawAvatar = avatarUrl?.let { avatarCache[it] }
            val initial = item.displayName.ifBlank { "?" }
            val baseReq = REQUEST_CODE_POD_BASE + i * 3

            val muteIntent = serviceActionPendingIntent(
                action = ACTION_TOGGLE_MUTE,
                requestCode = baseReq + 2,
                identity = item.identity,
            )

            // Collapsed avatar (tap avatar = mute/unmute)
            collapsedViews.setViewVisibility(compactAvatarId, View.VISIBLE)
            collapsedViews.setImageViewBitmap(
                compactAvatarId,
                AuroraNotificationArt.renderAvatarWithSpotlight(
                    avatar = rawAvatar,
                    accentColor = accent,
                    initialChar = initial,
                    sizePx = 40,
                    density = 0.85f,
                    isMuted = isMuted,
                    showMuteBadge = true,
                    glowStrength = cfg.glowStrength,
                ),
            )
            collapsedViews.setOnClickPendingIntent(compactAvatarId, muteIntent)

            // Expanded LED channel dot (solid glowing when live, hollow dim ring when muted)
            expandedViews.setViewVisibility(dotId, View.VISIBLE)
            expandedViews.setImageViewResource(
                dotId,
                if (isMuted) R.drawable.ic_aurora_dot_off else R.drawable.ic_aurora_dot_on,
            )
            expandedViews.setInt(
                dotId,
                "setColorFilter",
                if (isMuted) ColorUtils.setAlphaComponent(accent, 0x6E) else accent,
            )

            // Glowing tinted 3D card interior
            expandedViews.setViewVisibility(ids.pod, View.VISIBLE)
            expandedViews.setImageViewBitmap(
                ids.podBg,
                AuroraNotificationArt.renderPodGlowCard(
                    widthPx = 64,
                    heightPx = 84,
                    accentColor = accent,
                    isMuted = isMuted,
                    glowStrength = cfg.glowStrength,
                ),
            )

            // Larger tappable avatar (tap avatar = mute/unmute)
            expandedViews.setImageViewBitmap(
                ids.avatar,
                AuroraNotificationArt.renderAvatarWithSpotlight(
                    avatar = rawAvatar,
                    accentColor = accent,
                    initialChar = initial,
                    sizePx = 56,
                    density = 1.0f,
                    isMuted = isMuted,
                    showMuteBadge = true,
                    glowStrength = cfg.glowStrength,
                ),
            )
            expandedViews.setOnClickPendingIntent(ids.avatar, muteIntent)

            // Editable decimal dp sizes on Android 12+ (API 31+, HyperOS/Redmi Note 13 Pro+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                expandedViews.setViewLayoutWidth(ids.avatar, cfg.avatarSizeDp, TypedValue.COMPLEX_UNIT_DIP)
                expandedViews.setViewLayoutHeight(ids.avatar, cfg.avatarSizeDp, TypedValue.COMPLEX_UNIT_DIP)
                expandedViews.setViewLayoutHeight(ids.volTrack, cfg.barHeightDp, TypedValue.COMPLEX_UNIT_DIP)
                expandedViews.setViewLayoutHeight(ids.minus, cfg.streamBtnHeightDp, TypedValue.COMPLEX_UNIT_DIP)
                expandedViews.setViewLayoutHeight(ids.plus, cfg.streamBtnHeightDp, TypedValue.COMPLEX_UNIT_DIP)
            }

            expandedViews.setTextViewText(ids.name, item.displayName)
            expandedViews.setTextViewText(
                ids.volText,
                if (isMuted) "MUTE" else "$pct%",
            )
            expandedViews.setTextColor(
                ids.volText,
                if (isMuted) Color.parseColor("#FFFDA4AF") else ColorUtils.blendARGB(accent, Color.WHITE, 0.28f),
            )
            expandedViews.setImageViewBitmap(
                ids.volPill,
                AuroraNotificationArt.renderSharpVolumeFill(
                    widthPx = 160,
                    percent = pct,
                    accentColor = accent,
                    isMuted = isMuted,
                ),
            )

            expandedViews.setOnClickPendingIntent(
                ids.minus,
                serviceActionPendingIntent(
                    action = ACTION_STEP_VOLUME,
                    requestCode = baseReq,
                    identity = item.identity,
                    deltaPct = -VOLUME_STEP_PCT,
                ),
            )
            expandedViews.setOnClickPendingIntent(
                ids.plus,
                serviceActionPendingIntent(
                    action = ACTION_STEP_VOLUME,
                    requestCode = baseReq + 1,
                    identity = item.identity,
                    deltaPct = VOLUME_STEP_PCT,
                ),
            )
        }

        // Bottom master row (no "ALL" text bloat, bigger -/+ keys, smoky active-streamer gradient)
        val audiblePcts = streams.map { (it.volume * 100f).roundToInt().coerceIn(0, 100) }.filter { it > 0 }
        val masterPct = if (audiblePcts.isEmpty()) 0 else audiblePcts.average().roundToInt().coerceIn(0, 100)
        val masterMuted = streams.isNotEmpty() && audiblePcts.isEmpty()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            expandedViews.setViewLayoutWidth(R.id.auroraGlobalMinus, cfg.masterBtnWidthDp, TypedValue.COMPLEX_UNIT_DIP)
            expandedViews.setViewLayoutHeight(R.id.auroraGlobalMinus, cfg.masterBtnHeightDp, TypedValue.COMPLEX_UNIT_DIP)
            expandedViews.setViewLayoutWidth(R.id.auroraGlobalPlus, cfg.masterBtnWidthDp, TypedValue.COMPLEX_UNIT_DIP)
            expandedViews.setViewLayoutHeight(R.id.auroraGlobalPlus, cfg.masterBtnHeightDp, TypedValue.COMPLEX_UNIT_DIP)
            expandedViews.setViewLayoutHeight(R.id.auroraGlobalWell, cfg.masterBtnHeightDp, TypedValue.COMPLEX_UNIT_DIP)
            expandedViews.setViewLayoutHeight(R.id.auroraGlobalVolTrack, cfg.barHeightDp, TypedValue.COMPLEX_UNIT_DIP)
        }

        expandedViews.setImageViewBitmap(
            R.id.auroraGlobalVolFill,
            AuroraNotificationArt.renderSmokyMasterFill(
                widthPx = 220,
                percent = masterPct,
                activeColors = activeGradientColors,
                isMuted = masterMuted,
            ),
        )
        expandedViews.setTextViewText(
            R.id.auroraGlobalVolText,
            if (masterMuted) "MUTE" else "$masterPct%",
        )
        expandedViews.setTextColor(
            R.id.auroraGlobalVolText,
            if (masterMuted) Color.parseColor("#FFFDA4AF") else Color.WHITE,
        )
        expandedViews.setOnClickPendingIntent(
            R.id.auroraGlobalMinus,
            serviceActionPendingIntent(
                action = ACTION_STEP_ALL_VOLUME,
                requestCode = REQUEST_CODE_MASTER_MINUS,
                deltaPct = -cfg.masterStepPct,
            ),
        )
        expandedViews.setOnClickPendingIntent(
            R.id.auroraGlobalPlus,
            serviceActionPendingIntent(
                action = ACTION_STEP_ALL_VOLUME,
                requestCode = REQUEST_CODE_MASTER_PLUS,
                deltaPct = cfg.masterStepPct,
            ),
        )

        val contentIntent = MultiviewFloatingLauncher.buildPendingIntent(
            context = this,
            requestCode = NOTIFICATION_REQUEST_CODE,
            floatingWindow = cfg.openInFloatingWindow,
        )
        val noopIntent = serviceActionPendingIntent(ACTION_NOOP, REQUEST_CODE_NOOP)

        // Swallow stray/double taps on card body so rapid +/- tapping never accidentally opens Multiview.
        collapsedViews.setOnClickPendingIntent(R.id.auroraCompactRoot, noopIntent)
        collapsedViews.setOnClickPendingIntent(R.id.auroraCompactHeaderInfo, contentIntent)
        expandedViews.setOnClickPendingIntent(R.id.auroraExpandedRoot, noopIntent)
        expandedViews.setOnClickPendingIntent(R.id.auroraGlobalRow, noopIntent)
        expandedViews.setOnClickPendingIntent(R.id.auroraHeaderInfo, contentIntent)
        for (i in 0 until MAX_PODS) {
            expandedViews.setOnClickPendingIntent(POD_IDS[i].pod, noopIntent)
        }

        val deleteIntent = serviceActionPendingIntent(ACTION_RESTORE, REQUEST_CODE_RESTORE)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(headerTitle)
            .setContentText(getString(R.string.multiview_background_playback_description))
            .setCustomContentView(collapsedViews)
            .setCustomBigContentView(expandedViews)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSortKey("0000_multiview")
            .setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setDeleteIntent(deleteIntent)
            .build()

        notification.flags = notification.flags or
            Notification.FLAG_NO_CLEAR or
            Notification.FLAG_ONGOING_EVENT
        return notification
    }

    private fun serviceActionPendingIntent(
        action: String,
        requestCode: Int,
        identity: String? = null,
        deltaPct: Int = 0,
    ): PendingIntent {
        val intent = Intent(this, MultiviewBackgroundPlaybackService::class.java).apply {
            this.action = action
            if (identity != null) putExtra(EXTRA_IDENTITY, identity)
            if (deltaPct != 0) putExtra(EXTRA_DELTA_PCT, deltaPct)
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun acquireBackgroundLocks() {
        runCatching {
            val powerManager = getSystemService(PowerManager::class.java)
            cpuWakeLock = powerManager?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "Xtra:MultiviewBackgroundCpu",
            )?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.onFailure { error ->
            Log.w(TAG, "Unable to acquire CPU wake lock", error)
        }
        runCatching {
            val wifiManager = applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION")
            val wifiMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiWakeLock = wifiManager?.createWifiLock(wifiMode, "Xtra:MultiviewBackgroundWifi")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.onFailure { error ->
            Log.w(TAG, "Unable to acquire Wi-Fi lock", error)
        }
    }

    private fun releaseBackgroundLocks() {
        runCatching {
            if (cpuWakeLock?.isHeld == true) cpuWakeLock?.release()
        }
        cpuWakeLock = null
        runCatching {
            if (wifiWakeLock?.isHeld == true) wifiWakeLock?.release()
        }
        wifiWakeLock = null
    }

    private data class PodViewIds(
        val pod: Int,
        val podBg: Int,
        val avatar: Int,
        val name: Int,
        val volTrack: Int,
        val volPill: Int,
        val volText: Int,
        val minus: Int,
        val plus: Int,
    )

    companion object {
        private const val LEGACY_CHANNEL_ID = "multiview_background_playback"
        private const val LEGACY_CHANNEL_ID_V2 = "multiview_aurora_console_v2"
        private const val CHANNEL_ID = "multiview_aurora_console_v3"
        private const val NOTIFICATION_ID = 1101
        private const val NOTIFICATION_REQUEST_CODE = 1102
        private const val REQUEST_CODE_MUTE_ALL = 1110
        private const val REQUEST_CODE_STOP = 1111
        private const val REQUEST_CODE_RESTORE = 1112
        private const val REQUEST_CODE_NOOP = 1113
        private const val REQUEST_CODE_MASTER_MINUS = 1114
        private const val REQUEST_CODE_MASTER_PLUS = 1115
        private const val REQUEST_CODE_POD_BASE = 1120
        private const val MAX_PODS = 4
        private const val VOLUME_STEP_PCT = 5

        private const val ACTION_STOP = "com.github.andreyasadchy.xtra.action.STOP_MULTIVIEW_BACKGROUND"
        private const val ACTION_RESTORE = "com.github.andreyasadchy.xtra.action.RESTORE_MULTIVIEW_NOTIFICATION"
        private const val ACTION_NOOP = "com.github.andreyasadchy.xtra.action.MULTIVIEW_NOTIFICATION_NOOP"
        private const val ACTION_STEP_VOLUME = "com.github.andreyasadchy.xtra.action.MULTIVIEW_STEP_VOLUME"
        private const val ACTION_STEP_ALL_VOLUME = "com.github.andreyasadchy.xtra.action.MULTIVIEW_STEP_ALL_VOLUME"
        private const val ACTION_TOGGLE_MUTE = "com.github.andreyasadchy.xtra.action.MULTIVIEW_TOGGLE_MUTE"
        private const val ACTION_MUTE_ALL = "com.github.andreyasadchy.xtra.action.MULTIVIEW_MUTE_ALL"
        private const val ACTION_REFRESH = "com.github.andreyasadchy.xtra.action.MULTIVIEW_REFRESH_NOTIFICATION"
        private const val EXTRA_IDENTITY = "extra_identity"
        private const val EXTRA_DELTA_PCT = "extra_delta_pct"
        private const val TAG = "MultiviewBackground"

        private val COMPACT_AVATAR_IDS = intArrayOf(
            R.id.auroraCompactAvatar0,
            R.id.auroraCompactAvatar1,
            R.id.auroraCompactAvatar2,
            R.id.auroraCompactAvatar3,
        )

        private val DOT_IDS = intArrayOf(
            R.id.auroraDot0,
            R.id.auroraDot1,
            R.id.auroraDot2,
            R.id.auroraDot3,
        )

        private val POD_IDS = arrayOf(
            PodViewIds(
                pod = R.id.auroraPod0,
                podBg = R.id.auroraPodBg0,
                avatar = R.id.auroraAvatar0,
                name = R.id.auroraName0,
                volTrack = R.id.auroraVolTrack0,
                volPill = R.id.auroraVolPill0,
                volText = R.id.auroraVolText0,
                minus = R.id.auroraMinus0,
                plus = R.id.auroraPlus0,
            ),
            PodViewIds(
                pod = R.id.auroraPod1,
                podBg = R.id.auroraPodBg1,
                avatar = R.id.auroraAvatar1,
                name = R.id.auroraName1,
                volTrack = R.id.auroraVolTrack1,
                volPill = R.id.auroraVolPill1,
                volText = R.id.auroraVolText1,
                minus = R.id.auroraMinus1,
                plus = R.id.auroraPlus1,
            ),
            PodViewIds(
                pod = R.id.auroraPod2,
                podBg = R.id.auroraPodBg2,
                avatar = R.id.auroraAvatar2,
                name = R.id.auroraName2,
                volTrack = R.id.auroraVolTrack2,
                volPill = R.id.auroraVolPill2,
                volText = R.id.auroraVolText2,
                minus = R.id.auroraMinus2,
                plus = R.id.auroraPlus2,
            ),
            PodViewIds(
                pod = R.id.auroraPod3,
                podBg = R.id.auroraPodBg3,
                avatar = R.id.auroraAvatar3,
                name = R.id.auroraName3,
                volTrack = R.id.auroraVolTrack3,
                volPill = R.id.auroraVolPill3,
                volText = R.id.auroraVolText3,
                minus = R.id.auroraMinus3,
                plus = R.id.auroraPlus3,
            ),
        )

        fun start(context: Context): Boolean {
            return runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, MultiviewBackgroundPlaybackService::class.java),
                )
                true
            }.onFailure { error ->
                Log.e(TAG, "Unable to start multiview background playback", error)
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MultiviewBackgroundPlaybackService::class.java))
        }

        private fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_ID) }
            runCatching { manager.deleteNotificationChannel(LEGACY_CHANNEL_ID_V2) }
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.multiview_background_playback),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = context.getString(R.string.multiview_background_playback_description)
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
            )
        }
    }
}
