package com.github.andreyasadchy.xtra.ui.multiview.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Choreographer
import android.view.ContextThemeWrapper
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.ui.multiview.MultiviewSessionState
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewPlaybackCoordinator
import com.github.andreyasadchy.xtra.util.prefs
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * MX Player-style sharp-corner floating overlay PiP for Multiview.
 *
 * Uses WindowManager TYPE_APPLICATION_OVERLAY with LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
 * and FLAG_LAYOUT_NO_LIMITS so it keeps true 90-degree corners (zero rounded crop) and
 * can be dragged flush into the status bar / notch corners.
 *
 * Gestures:
 * - Drag anywhere (single finger); deliberate push past left/right edges tucks to peek
 * - Flick like a puck on ice to glide smoothly to screen edges/corners (stops flush)
 * - Pinch to resize (maintains aspect ratio, saved separately per layout & stream count)
 * - Double-tap anywhere to expand back into full Multiview
 * - Single-tap to briefly show minimal Mute / Close (x) corner buttons
 */
object MultiviewOverlayPipController {

    private const val PREF_X = "multiview_overlay_pip_x"
    private const val PREF_Y = "multiview_overlay_pip_y"
    private const val PREF_WIDTH_PREFIX = "multiview_overlay_pip_width"
    private const val CONTROLS_AUTO_HIDE_MS = 3500L
    private const val FLICK_PROJECTION_SEC = 0.34f
    private const val FLICK_MIN_DURATION_MS = 180L
    private const val FLICK_MAX_DURATION_MS = 480L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var rootView: FrameLayout? = null
    private var videoContainer: FrameLayout? = null
    private var controlsOverlay: FrameLayout? = null
    private var muteButton: ImageButton? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var coordinatorRef: MultiviewPlaybackCoordinator? = null
    private val tileViews = linkedMapOf<String, PlayerView>()

    private var aspectRatio: Float = 16f / 9f
    private var currentWidthPrefKey: String = "${PREF_WIDTH_PREFIX}_AUTO_1"
    private var currentPlacements: List<TilePlacement> = emptyList()
    private var isLandscapePlan: Boolean = false
    private var glideAnimator: ValueAnimator? = null
    private var velocityTracker: VelocityTracker? = null
    private var onToggleMuteAllCallback: (() -> Unit)? = null
    private var isAnyAudibleCallback: (() -> Boolean)? = null
    private var onExpandCallback: (() -> Unit)? = null
    private var onCloseCallback: (() -> Unit)? = null
    private var density: Float = 1f

    private val hideControlsRunnable = Runnable {
        controlsOverlay?.visibility = View.GONE
    }
    private val delayedExpandDismissRunnable = Runnable {
        dismissInternal(stopPlayback = false)
    }

    @Volatile
    var isActive: Boolean = false
        private set

    fun canDrawOverlays(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show(
        context: Context,
        coordinator: MultiviewPlaybackCoordinator,
        state: MultiviewSessionState,
        isLandscape: Boolean,
        aspectRatioHint: Float,
        isAnyAudible: () -> Boolean,
        onToggleMuteAll: () -> Unit,
        onExpand: () -> Unit,
        onClose: () -> Unit,
    ): Boolean {
        val appContext = context.applicationContext
        if (!canDrawOverlays(appContext) || state.streams.isEmpty()) return false

        // Clean up any existing instance before creating a fresh one
        dismissInternal(stopPlayback = false)

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        windowManager = wm
        coordinatorRef = coordinator
        density = appContext.resources.displayMetrics.density
        isLandscapePlan = isLandscape
        isAnyAudibleCallback = isAnyAudible
        onToggleMuteAllCallback = onToggleMuteAll
        onExpandCallback = onExpand
        onCloseCallback = onClose

        // Always use the compact chat-free portrait grid plan so 2-stream landscape
        // never leaves an empty black chat hole, matching existing Multiview PiP shape.
        val plan = MultiviewLayoutManager.plan(
            identities = state.identities,
            activeIdentity = state.activeIdentity,
            mode = state.layoutMode,
            focusedIdentity = state.focusedIdentity,
            landscape = false,
            chatVisible = false,
            fillVideo = state.fillVideo,
        )
        currentPlacements = plan.placements
        aspectRatio = when {
            plan.portraitHeightWidthRatio > 0f && plan.portraitHeightWidthRatio.isFinite() ->
                (1f / plan.portraitHeightWidthRatio).coerceIn(0.42f, 2.4f)
            aspectRatioHint > 0f && aspectRatioHint.isFinite() -> aspectRatioHint.coerceIn(0.42f, 2.4f)
            else -> 1f
        }

        val (screenW, screenH) = fullScreenSize(wm, appContext)
        val minW = dp(110)
        val maxW = (screenW * 0.92f).roundToInt().coerceAtLeast(minW)
        val maxH = (screenH * 0.72f).roundToInt().coerceAtLeast(dp(72))
        val portraitBaseW = minOf(screenW, screenH)
        val defaultW = (portraitBaseW * 0.56f).roundToInt().coerceIn(minW, maxW)
        currentWidthPrefKey = widthPrefKey(state.layoutMode.name, state.identities.size)
        val prefs = appContext.prefs()
        val (widthPx, heightPx) = fitSizeToAspect(
            desiredW = prefs.getInt(currentWidthPrefKey, defaultW),
            ratio = aspectRatio,
            minW = minW,
            maxW = maxW,
            minH = dp(64),
            maxH = maxH,
        )

        val defaultX = (screenW - widthPx).coerceAtLeast(0)
        val defaultY = 0
        val startX = prefs.getInt(PREF_X, defaultX)
        val startY = prefs.getInt(PREF_Y, defaultY)

        val themedContext = ContextThemeWrapper(appContext, R.style.DarkTheme)
        val root = FrameLayout(themedContext).apply {
            setBackgroundColor(Color.BLACK)
            clipChildren = true
            clipToPadding = true
        }
        val videos = FrameLayout(themedContext).apply {
            setBackgroundColor(Color.BLACK)
            clipChildren = true
            clipToPadding = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(videos)

        // Minimal corner controls shown briefly on single-tap (double-tap expands directly!)
        val controls = FrameLayout(themedContext).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            visibility = View.GONE
        }

        val btnSize = dp(30)
        val btnMargin = dp(4)
        val makeCornerBg = {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 0f
                setColor(Color.parseColor("#B8000000"))
            }
        }

        val muteBtn = ImageButton(themedContext).apply {
            layoutParams = FrameLayout.LayoutParams(btnSize, btnSize, Gravity.TOP or Gravity.START).apply {
                setMargins(btnMargin, btnMargin, 0, 0)
            }
            background = makeCornerBg()
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setColorFilter(Color.WHITE)
            contentDescription = "Mute or unmute all"
            setOnClickListener {
                onToggleMuteAllCallback?.invoke()
                updateMuteIcon()
                scheduleHideControls()
            }
        }
        controls.addView(muteBtn)

        val closeBtn = ImageButton(themedContext).apply {
            layoutParams = FrameLayout.LayoutParams(btnSize, btnSize, Gravity.TOP or Gravity.END).apply {
                setMargins(0, btnMargin, btnMargin, 0)
            }
            background = makeCornerBg()
            setImageResource(R.drawable.ic_close)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setColorFilter(Color.WHITE)
            contentDescription = "Close floating player"
            setOnClickListener {
                val closeCb = onCloseCallback
                dismissInternal(stopPlayback = false)
                closeCb?.invoke()
            }
        }
        controls.addView(closeBtn)

        root.addView(controls)

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            widthPx,
            heightPx,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = clampX(startX, widthPx, screenW)
            y = clampY(startY, heightPx, screenH)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        // Inflate lightweight TextureView PlayerViews and attach live ExoPlayers (zero reload)
        val inflater = LayoutInflater.from(themedContext)
        plan.placements.forEach { placement ->
            val tile = inflater.inflate(R.layout.multiview_overlay_pip_tile, videos, false) as PlayerView
            tile.resizeMode = if (state.fillVideo) {
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            } else {
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
            tileViews[placement.identity] = tile
            videos.addView(tile)
        }
        layoutTiles(widthPx, heightPx)

        val added = runCatching {
            wm.addView(root, params)
            true
        }.getOrDefault(false)
        if (!added) {
            tileViews.clear()
            windowManager = null
            coordinatorRef = null
            return false
        }

        rootView = root
        videoContainer = videos
        controlsOverlay = controls
        muteButton = muteBtn
        layoutParams = params
        isActive = true
        updateMuteIcon()

        // Attach each live player to its TextureView tile once added to the window
        plan.placements.forEach { placement ->
            val tile = tileViews[placement.identity] ?: return@forEach
            coordinator.attach(placement.identity, tile)
            val tw = ((placement.right - placement.left) * widthPx).roundToInt().coerceAtLeast(1)
            val th = ((placement.bottom - placement.top) * heightPx).roundToInt().coerceAtLeast(1)
            coordinator.updateTileBounds(placement.identity, tw, th)
        }

        attachGestures(appContext, root, wm, params)
        return true
    }

    fun dismiss(stopPlayback: Boolean = false) {
        dismissInternal(stopPlayback = stopPlayback)
    }

    private fun dismissInternal(stopPlayback: Boolean) {
        cancelGlide()
        recycleVelocityTracker()
        mainHandler.removeCallbacks(hideControlsRunnable)
        mainHandler.removeCallbacks(delayedExpandDismissRunnable)
        val coordinator = coordinatorRef
        tileViews.forEach { (identity, view) ->
            runCatching { coordinator?.detach(identity, view) }
            runCatching { (view.parent as? ViewGroup)?.removeView(view) }
        }
        tileViews.clear()

        val wm = windowManager
        val root = rootView
        if (wm != null && root != null) {
            runCatching { wm.removeViewImmediate(root) }
        }
        rootView = null
        videoContainer = null
        controlsOverlay = null
        muteButton = null
        layoutParams = null
        windowManager = null
        coordinatorRef = null
        currentPlacements = emptyList()
        isAnyAudibleCallback = null
        onToggleMuteAllCallback = null
        val closeCb = if (stopPlayback) onCloseCallback else null
        onExpandCallback = null
        onCloseCallback = null
        isActive = false
        closeCb?.invoke()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachGestures(
        appContext: Context,
        root: FrameLayout,
        wm: WindowManager,
        params: WindowManager.LayoutParams,
    ) {
        val touchSlop = ViewConfiguration.get(appContext).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false
        var wasMultiTouch = false

        val gestureDetector = GestureDetector(
            appContext,
            object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true

                override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                    val (screenW, screenH) = fullScreenSize(wm, appContext)
                    val maxFlushX = (screenW - params.width).coerceAtLeast(0)
                    if (params.x < 0 || params.x > maxFlushX) {
                        // Pop tucked edge-peek PiP cleanly back out flush against that edge.
                        cancelGlide()
                        val flushX = if (params.x < 0) 0 else maxFlushX
                        val clampedY = clampY(params.y, params.height, screenH)
                        mainHandler.removeCallbacks(hideControlsRunnable)
                        controlsOverlay?.visibility = View.GONE
                        glideTo(appContext, root, wm, params, flushX, clampedY, dp(900).toFloat())
                        return true
                    }
                    val overlay = controlsOverlay ?: return true
                    if (overlay.visibility == View.VISIBLE) {
                        mainHandler.removeCallbacks(hideControlsRunnable)
                        overlay.visibility = View.GONE
                    } else {
                        updateMuteIcon()
                        overlay.visibility = View.VISIBLE
                        scheduleHideControls()
                    }
                    return true
                }

                override fun onDoubleTap(e: MotionEvent): Boolean {
                    cancelGlide()
                    // Launch MainActivity FIRST while the TYPE_APPLICATION_OVERLAY window is
                    // still visible so Android 14+/HyperOS grants background-launch exemption.
                    // MultiviewFragment.onStart() immediately dismisses this overlay; the
                    // delayed runnable is a safety fallback if already visible.
                    onExpandCallback?.invoke()
                    mainHandler.removeCallbacks(delayedExpandDismissRunnable)
                    mainHandler.postDelayed(delayedExpandDismissRunnable, 350L)
                    return true
                }
            },
        )

        val scaleDetector = ScaleGestureDetector(
            appContext,
            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                private val choreographer = Choreographer.getInstance()
                private var targetWidthF = params.width.toFloat()
                private var anchorCenterX = params.x + params.width / 2f
                private var anchorCenterY = params.y + params.height / 2f
                private var frameScheduled = false
                private var lastAppliedW = params.width
                private var lastAppliedH = params.height

                private val applyScaleFrame = Choreographer.FrameCallback {
                    frameScheduled = false
                    commitTarget(force = false)
                }

                private fun commitTarget(force: Boolean) {
                    val (screenW, screenH) = fullScreenSize(wm, appContext)
                    val minW = dp(110)
                    val maxW = (screenW * 0.92f).roundToInt().coerceAtLeast(minW)
                    val maxH = (screenH * 0.72f).roundToInt().coerceAtLeast(dp(64))
                    val (nextW, nextH) = fitSizeToAspect(
                        desiredW = targetWidthF.roundToInt(),
                        ratio = aspectRatio,
                        minW = minW,
                        maxW = maxW,
                        minH = dp(64),
                        maxH = maxH,
                    )
                    if (!force && kotlin.math.abs(nextW - lastAppliedW) < 4 && kotlin.math.abs(nextH - lastAppliedH) < 4) {
                        return
                    }
                    if (nextW == params.width && nextH == params.height) return
                    params.width = nextW
                    params.height = nextH
                    params.x = clampX((anchorCenterX - nextW / 2f).roundToInt(), nextW, screenW)
                    params.y = clampY((anchorCenterY - nextH / 2f).roundToInt(), nextH, screenH)
                    lastAppliedW = nextW
                    lastAppliedH = nextH
                    layoutTiles(nextW, nextH)
                    runCatching { wm.updateViewLayout(root, params) }
                }

                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                    cancelGlide()
                    targetWidthF = params.width.toFloat()
                    anchorCenterX = params.x + params.width / 2f
                    anchorCenterY = params.y + params.height / 2f
                    lastAppliedW = params.width
                    lastAppliedH = params.height
                    return true
                }

                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val (screenW, screenH) = fullScreenSize(wm, appContext)
                    val minW = dp(110).toFloat()
                    val maxW = (screenW * 0.92f).coerceAtLeast(minW)
                    val maxH = (screenH * 0.72f).coerceAtLeast(dp(64).toFloat())
                    val maxWByH = if (aspectRatio > 0f) maxH * aspectRatio else maxW
                    val rawFactor = detector.scaleFactor.coerceIn(0.75f, 1.35f)
                    val smoothedFactor = 1f + (rawFactor - 1f) * 0.85f
                    targetWidthF = (targetWidthF * smoothedFactor).coerceIn(minW, minOf(maxW, maxWByH))
                    if (!frameScheduled) {
                        frameScheduled = true
                        choreographer.postFrameCallback(applyScaleFrame)
                    }
                    return true
                }

                override fun onScaleEnd(detector: ScaleGestureDetector) {
                    if (frameScheduled) {
                        choreographer.removeFrameCallback(applyScaleFrame)
                        frameScheduled = false
                    }
                    commitTarget(force = true)
                    appContext.prefs().edit()
                        .putInt(currentWidthPrefKey, params.width)
                        .putInt(PREF_X, params.x)
                        .putInt(PREF_Y, params.y)
                        .apply()
                }
            },
        )

        val viewConfig = ViewConfiguration.get(appContext)
        val minFlickVelocity = max(dp(380).toFloat(), viewConfig.scaledMinimumFlingVelocity * 4f)
        val maxFlickVelocity = viewConfig.scaledMaximumFlingVelocity.toFloat()

        root.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            gestureDetector.onTouchEvent(event)

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelGlide()
                    recycleVelocityTracker()
                    velocityTracker = VelocityTracker.obtain()
                    addRawMovement(velocityTracker, event)
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    wasMultiTouch = false
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    wasMultiTouch = true
                    isDragging = false
                    cancelGlide()
                }
                MotionEvent.ACTION_MOVE -> {
                    addRawMovement(velocityTracker, event)
                    if (!wasMultiTouch && !scaleDetector.isInProgress && event.pointerCount == 1) {
                        val dx = event.rawX - initialTouchX
                        val dy = event.rawY - initialTouchY
                        if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                            isDragging = true
                        }
                        if (isDragging) {
                            val (screenW, screenH) = fullScreenSize(wm, appContext)
                            val rawX = (initialX + dx).roundToInt()
                            params.x = clampXWithEdgePeek(rawX, params.width, screenW)
                            params.y = clampY((initialY + dy).roundToInt(), params.height, screenH)
                            runCatching { wm.updateViewLayout(root, params) }
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    addRawMovement(velocityTracker, event)
                    var vx = 0f
                    var vy = 0f
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        velocityTracker?.let { vt ->
                            vt.computeCurrentVelocity(1000, maxFlickVelocity)
                            vx = vt.xVelocity
                            vy = vt.yVelocity
                        }
                    }
                    recycleVelocityTracker()

                    if (isDragging && !wasMultiTouch) {
                        val (screenW, screenH) = fullScreenSize(wm, appContext)
                        val maxFlushX = (screenW - params.width).coerceAtLeast(0)
                        val speed = hypot(vx, vy)
                        val inLeftPeek = params.x < 0
                        val inRightPeek = params.x > maxFlushX
                        val flickingOutOfPeek = (inLeftPeek && vx > minFlickVelocity) ||
                            (inRightPeek && vx < -minFlickVelocity)

                        if ((inLeftPeek || inRightPeek) && !flickingOutOfPeek) {
                            // Deliberate edge-peek tuck: hold neatly at the peek offset
                            val settledX = settleEdgePeekX(params.x, params.width, screenW)
                            if (settledX != params.x) {
                                params.x = settledX
                                runCatching { wm.updateViewLayout(root, params) }
                            }
                            params.y = clampY(params.y, params.height, screenH)
                            savePosition(appContext, params.x, params.y)
                        } else if (speed >= minFlickVelocity) {
                            val (targetX, targetY) = computeFlickTarget(
                                startX = params.x,
                                startY = params.y,
                                vx = vx,
                                vy = vy,
                                width = params.width,
                                height = params.height,
                                screenW = screenW,
                                screenH = screenH,
                            )
                            glideTo(appContext, root, wm, params, targetX, targetY, speed)
                        } else {
                            params.x = clampX(params.x, params.width, screenW)
                            params.y = clampY(params.y, params.height, screenH)
                            runCatching { wm.updateViewLayout(root, params) }
                            savePosition(appContext, params.x, params.y)
                        }
                    }
                    isDragging = false
                    wasMultiTouch = false
                }
            }
            true
        }
    }

    private fun layoutTiles(totalW: Int, totalH: Int) {
        val coordinator = coordinatorRef
        currentPlacements.forEach { p ->
            val tile = tileViews[p.identity] ?: return@forEach
            val left = (p.left * totalW).roundToInt()
            val top = (p.top * totalH).roundToInt()
            val right = (p.right * totalW).roundToInt()
            val bottom = (p.bottom * totalH).roundToInt()
            val w = (right - left).coerceAtLeast(1)
            val h = (bottom - top).coerceAtLeast(1)
            val lp = FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.START).apply {
                setMargins(left, top, 0, 0)
            }
            tile.layoutParams = lp
            coordinator?.updateTileBounds(p.identity, w, h)
        }
    }

    private fun updateMuteIcon() {
        val audible = isAnyAudibleCallback?.invoke() ?: true
        muteButton?.setImageResource(
            if (audible) R.drawable.baseline_volume_up_black_24
            else R.drawable.baseline_volume_off_black_24,
        )
    }

    private fun scheduleHideControls() {
        mainHandler.removeCallbacks(hideControlsRunnable)
        mainHandler.postDelayed(hideControlsRunnable, CONTROLS_AUTO_HIDE_MS)
    }

    private fun fullScreenSize(wm: WindowManager, context: Context): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val dm = context.resources.displayMetrics
            dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
        }
    }

    private fun fitSizeToAspect(
        desiredW: Int,
        ratio: Float,
        minW: Int,
        maxW: Int,
        minH: Int,
        maxH: Int,
    ): Pair<Int, Int> {
        val safeRatio = ratio.coerceIn(0.42f, 2.4f)
        var w = desiredW.coerceIn(minW, maxW)
        var h = (w / safeRatio).roundToInt()
        if (h > maxH) {
            h = maxH
            w = (h * safeRatio).roundToInt().coerceIn(minW, maxW)
            h = (w / safeRatio).roundToInt().coerceAtMost(maxH)
        } else if (h < minH) {
            h = minH
            w = (h * safeRatio).roundToInt().coerceIn(minW, maxW)
        }
        return w.coerceAtLeast(1) to h.coerceAtLeast(1)
    }

    private fun clampX(x: Int, width: Int, screenW: Int): Int {
        // Default bounds keep the sharp edges strictly flush inside the left/right screen edges
        val maxX = (screenW - width).coerceAtLeast(0)
        return x.coerceIn(0, maxX)
    }

    private fun clampXWithEdgePeek(rawX: Int, width: Int, screenW: Int): Int {
        val maxFlushX = (screenW - width).coerceAtLeast(0)
        val pushThreshold = dp(52)
        val peek = dp(38).coerceAtMost(width)
        return when {
            rawX < -pushThreshold -> (-width + peek).coerceAtMost(0)
            rawX < 0 -> 0
            rawX > maxFlushX + pushThreshold -> (screenW - peek).coerceAtLeast(maxFlushX)
            rawX > maxFlushX -> maxFlushX
            else -> rawX
        }
    }

    private fun settleEdgePeekX(x: Int, width: Int, screenW: Int): Int {
        val maxFlushX = (screenW - width).coerceAtLeast(0)
        val peek = dp(38).coerceAtMost(width)
        return when {
            x < 0 -> (-width + peek).coerceAtMost(0)
            x > maxFlushX -> (screenW - peek).coerceAtLeast(maxFlushX)
            else -> x
        }
    }

    private fun clampY(y: Int, height: Int, screenH: Int): Int {
        val minVisible = dp(48).coerceAtMost(height)
        // y = 0 places the sharp top edge completely flush at the top of the screen over the status bar & notch
        return y.coerceIn(0, screenH - minVisible)
    }

    private fun widthPrefKey(modeName: String, streamCount: Int): String {
        val count = streamCount.coerceIn(1, 4)
        return "${PREF_WIDTH_PREFIX}_${modeName}_$count"
    }

    private fun savePosition(context: Context, x: Int, y: Int) {
        context.prefs().edit()
            .putInt(PREF_X, x)
            .putInt(PREF_Y, y)
            .apply()
    }

    private fun addRawMovement(tracker: VelocityTracker?, event: MotionEvent) {
        tracker ?: return
        val rawEvent = MotionEvent.obtain(event)
        rawEvent.setLocation(event.rawX, event.rawY)
        tracker.addMovement(rawEvent)
        rawEvent.recycle()
    }

    private fun recycleVelocityTracker() {
        runCatching { velocityTracker?.recycle() }
        velocityTracker = null
    }

    private fun computeFlickTarget(
        startX: Int,
        startY: Int,
        vx: Float,
        vy: Float,
        width: Int,
        height: Int,
        screenW: Int,
        screenH: Int,
    ): Pair<Int, Int> {
        val maxFlushX = (screenW - width).coerceAtLeast(0)
        val maxFlushY = (screenH - height).coerceAtLeast(0)
        val rawTargetX = startX + vx * FLICK_PROJECTION_SEC
        val rawTargetY = startY + vy * FLICK_PROJECTION_SEC

        val edgeSnapX = dp(76).toFloat()
        val edgeSnapY = dp(90).toFloat()
        val snapVel = dp(300).toFloat()

        // Flicks stop strictly flush on screen edges/corners (never accidentally off-screen)
        val targetX = when {
            vx < -snapVel && rawTargetX <= edgeSnapX -> 0
            vx > snapVel && rawTargetX >= maxFlushX - edgeSnapX -> maxFlushX
            else -> clampX(rawTargetX.roundToInt(), width, screenW)
        }
        val targetY = when {
            vy < -snapVel && rawTargetY <= edgeSnapY -> 0
            vy > snapVel && rawTargetY >= maxFlushY - edgeSnapY -> maxFlushY
            else -> rawTargetY.roundToInt().coerceIn(0, maxFlushY)
        }
        return targetX to targetY
    }

    private fun glideTo(
        appContext: Context,
        root: FrameLayout,
        wm: WindowManager,
        params: WindowManager.LayoutParams,
        targetX: Int,
        targetY: Int,
        launchSpeed: Float,
    ) {
        cancelGlide()
        val fromX = params.x
        val fromY = params.y
        val dx = (targetX - fromX).toFloat()
        val dy = (targetY - fromY).toFloat()
        val dist = hypot(dx, dy)
        if (dist < 2f) {
            params.x = targetX
            params.y = targetY
            runCatching { wm.updateViewLayout(root, params) }
            savePosition(appContext, targetX, targetY)
            return
        }

        val durationMs = ((dist / max(launchSpeed * 0.58f, dp(600).toFloat())) * 1000f)
            .toLong()
            .coerceIn(FLICK_MIN_DURATION_MS, FLICK_MAX_DURATION_MS)
        var cancelled = false

        glideAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator(2.2f)
            addUpdateListener { anim ->
                if (!isActive || rootView !== root) {
                    cancel()
                    return@addUpdateListener
                }
                val f = anim.animatedValue as Float
                params.x = (fromX + dx * f).roundToInt()
                params.y = (fromY + dy * f).roundToInt()
                runCatching { wm.updateViewLayout(root, params) }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (glideAnimator === animation) {
                        glideAnimator = null
                    }
                    if (!cancelled && isActive && rootView === root) {
                        params.x = targetX
                        params.y = targetY
                        runCatching { wm.updateViewLayout(root, params) }
                        savePosition(appContext, targetX, targetY)
                    }
                }
            })
            start()
        }
    }

    private fun cancelGlide() {
        glideAnimator?.cancel()
        glideAnimator = null
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()
}
