package com.github.andreyasadchy.xtra.ui.multiview.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.model.ui.Stream
import com.github.andreyasadchy.xtra.ui.common.loadStreamProfileImage
import com.github.andreyasadchy.xtra.ui.multiview.MultiviewSessionReducer
import com.github.andreyasadchy.xtra.ui.multiview.MultiviewSessionState
import com.github.andreyasadchy.xtra.ui.multiview.MultiviewViewModel
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewLiveHealth
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewQualityPolicy
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewPlaybackSnapshot
import com.github.andreyasadchy.xtra.util.watch.WatchCreditStatusMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

object MultiviewStreamDeckDialog {
    // Cyber / Marathon Solid-Glass & Purple Accent Palette
    private const val COLOR_PURPLE = "#A855F7"
    private const val COLOR_PURPLE_BRIGHT = "#C084FC"
    private const val COLOR_PURPLE_GLASS_TOP = "#E6231040"
    private const val COLOR_PURPLE_GLASS_BOTTOM = "#F0120724"
    private const val COLOR_PURPLE_SHADOW = "#080212"
    private const val COLOR_PURPLE_STROKE = "#C084FC"

    private const val COLOR_VOLT = "#C2FF00"
    private const val COLOR_VOLT_GLASS_TOP = "#E6172207"
    private const val COLOR_VOLT_GLASS_BOTTOM = "#F00A1003"
    private const val COLOR_VOLT_SHADOW = "#040701"
    private const val COLOR_VOLT_STROKE = "#C2FF00"

    private const val COLOR_CYAN = "#00E5FF"
    private const val COLOR_CYAN_GLASS_TOP = "#E6081F26"
    private const val COLOR_CYAN_GLASS_BOTTOM = "#F0041014"
    private const val COLOR_CYAN_SHADOW = "#010709"
    private const val COLOR_CYAN_STROKE = "#00E5FF"

    private const val COLOR_CRIMSON = "#FF2E63"
    private const val COLOR_CRIMSON_GLASS_TOP = "#E6260813"
    private const val COLOR_CRIMSON_GLASS_BOTTOM = "#F0120409"
    private const val COLOR_CRIMSON_SHADOW = "#090104"
    private const val COLOR_CRIMSON_STROKE = "#FF2E63"

    private const val COLOR_AMBER = "#FF5E1A"
    private const val COLOR_AMBER_GLASS_TOP = "#E6291105"
    private const val COLOR_AMBER_GLASS_BOTTOM = "#F0140702"
    private const val COLOR_AMBER_SHADOW = "#090301"
    private const val COLOR_AMBER_STROKE = "#FF5E1A"

    // High-contrast frosted slate glass for unselected controls so they pop immediately on dark glass
    private const val COLOR_UNSEL_GLASS_TOP = "#D62B3350"
    private const val COLOR_UNSEL_GLASS_BOTTOM = "#E01B2036"
    private const val COLOR_UNSEL_SHADOW = "#9905070F"
    private const val COLOR_UNSEL_STROKE = "#A694A3B8"
    private const val COLOR_UNSEL_TEXT = "#F1F5F9"

    private const val AUTO_DISMISS_MS = 3_000L
    private const val HEALTH_REFRESH_MS = 1_000L
    private const val STEP_HOLD_INITIAL_DELAY_MS = 320L
    private const val STEP_HOLD_REPEAT_MS = 75L
    private val STANDARD_QUALITIES = listOf("1080p", "720p", "480p", "360p", "160p")

    private class ActiveOverlay(
        val hostContainer: FrameLayout,
        val knobSide: StreamDeckKnobSide,
        val dismissFn: () -> Unit,
    )

    private class StreamCardSlot(
        val index: Int,
        val identity: String,
        val card: LinearLayout,
        val rowParent: View?,
        val setDropHighlight: (Boolean) -> Unit,
    )

    private class DeckUiContext(
        val context: Context,
        val density: Float,
        val isLandscape: Boolean,
        val autoLabel: String,
        val viewModel: MultiviewViewModel,
        val stateProvider: () -> MultiviewSessionState,
        val playbackProvider: () -> Map<String, MultiviewPlaybackSnapshot>,
        val healthProvider: () -> Map<String, MultiviewLiveHealth>,
        val overlayScope: CoroutineScope,
        val uiHandler: Handler,
        val onHoldStateChanged: (Boolean) -> Unit,
    ) {
        fun dp(value: Int): Int = (value * density).roundToInt()
        fun dp(value: Float): Int = (value * density).roundToInt()

        fun displayName(stream: Stream): String =
            stream.channelName?.takeIf { it.isNotBlank() }
                ?: stream.channelLogin?.takeIf { it.isNotBlank() }
                ?: stream.id.orEmpty()

        fun make3DKeycap(
            topColorHex: String,
            bottomColorHex: String,
            shadowColorHex: String,
            strokeColorHex: String,
            cornerRadiusDp: Float = 6f,
            shadowDepthDp: Float = 3f,
        ): Drawable = make3DKeycapInt(
            topColor = Color.parseColor(topColorHex),
            bottomColor = Color.parseColor(bottomColorHex),
            shadowColor = Color.parseColor(shadowColorHex),
            strokeColor = Color.parseColor(strokeColorHex),
            cornerRadiusDp = cornerRadiusDp,
            shadowDepthDp = shadowDepthDp,
        )

        fun make3DKeycapInt(
            @ColorInt topColor: Int,
            @ColorInt bottomColor: Int,
            @ColorInt shadowColor: Int,
            @ColorInt strokeColor: Int,
            cornerRadiusDp: Float = 6f,
            shadowDepthDp: Float = 3f,
        ): Drawable {
            fun shade(c: Int, f: Float): Int = Color.argb(
                Color.alpha(c),
                (Color.red(c) * f).toInt().coerceIn(0, 255),
                (Color.green(c) * f).toInt().coerceIn(0, 255),
                (Color.blue(c) * f).toInt().coerceIn(0, 255),
            )

            fun build(depthPx: Int, pressed: Boolean): Drawable {
                val radiusPx = dp(cornerRadiusDp).toFloat()
                val plinth = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        shadowColor,
                        shade(shadowColor, 0.7f),
                    ),
                ).apply {
                    cornerRadius = radiusPx
                    setStroke(dp(0.8f).coerceAtLeast(1), Color.parseColor("#66000000"))
                }

                val faceColors = if (pressed) {
                    intArrayOf(shade(topColor, 0.84f), shade(bottomColor, 0.84f))
                } else {
                    intArrayOf(shade(topColor, 1.15f), topColor, bottomColor)
                }
                val face = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    faceColors,
                ).apply {
                    cornerRadius = radiusPx
                    setStroke(
                        dp(1.1f).coerceAtLeast(1),
                        if (pressed) Color.WHITE else strokeColor,
                    )
                }

                val topGloss = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.parseColor("#38FFFFFF"),
                        Color.TRANSPARENT,
                    ),
                ).apply {
                    cornerRadius = (radiusPx - dp(1)).coerceAtLeast(0f)
                }

                val layer = LayerDrawable(arrayOf(plinth, face, topGloss))
                if (pressed) {
                    val pressInset = dp(shadowDepthDp)
                    layer.setLayerInset(0, 0, pressInset, 0, 0)
                    layer.setLayerInset(1, 0, pressInset, 0, 0)
                    layer.setLayerInset(2, dp(1), pressInset + dp(1), dp(1), pressInset / 2)
                } else {
                    layer.setLayerInset(0, 0, depthPx, 0, 0)
                    layer.setLayerInset(1, 0, 0, 0, depthPx)
                    layer.setLayerInset(2, dp(1), dp(1), dp(1), depthPx + dp(2))
                }
                return layer
            }

            return StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), build(0, true))
                addState(intArrayOf(), build(dp(shadowDepthDp), false))
            }
        }

        fun centerKeycapText(tv: TextView, depthDp: Float = 3f, sidePadDp: Float = 2f) {
            tv.gravity = Gravity.CENTER
            tv.textAlignment = View.TEXT_ALIGNMENT_CENTER
            tv.includeFontPadding = false
            tv.setPadding(dp(sidePadDp), 0, dp(sidePadDp), dp(depthDp))
        }

        fun deckRipple(base: Drawable): Drawable =
            RippleDrawable(
                ColorStateList.valueOf(Color.parseColor("#55A855F7")),
                base,
                null,
            )
    }

    private var activeOverlay: ActiveOverlay? = null

    fun isShowing(): Boolean = activeOverlay != null

    fun activeKnobSide(): StreamDeckKnobSide? = activeOverlay?.knobSide

    fun dismiss(): Boolean {
        val current = activeOverlay ?: return false
        current.dismissFn()
        return true
    }

    fun show(
        context: Context,
        hostContainer: FrameLayout,
        toolbarView: View,
        toggleButton: View,
        isFloatingWindow: Boolean,
        anchorBottomPx: Int? = null,
        knobSide: StreamDeckKnobSide = StreamDeckKnobSide.NONE,
        stateProvider: () -> MultiviewSessionState,
        playbackProvider: () -> Map<String, MultiviewPlaybackSnapshot>,
        healthProvider: () -> Map<String, MultiviewLiveHealth>,
        viewModel: MultiviewViewModel,
        onOpenSleepTimer: () -> Unit,
        onOpenNormalPlayer: (String) -> Unit,
        onUnlockControls: () -> Unit,
        onReadBrightness: (() -> Float)? = null,
        onSetBrightness: ((Float) -> Unit)? = null,
        onAddStream: (() -> Unit)? = null,
    ) {
        if (dismiss()) {
            onUnlockControls()
            return
        }

        val initialState = stateProvider()
        if (initialState.streams.isEmpty()) {
            onUnlockControls()
            return
        }

        var unlocked = false
        fun unlockOnce() {
            if (!unlocked) {
                unlocked = true
                onUnlockControls()
            }
        }

        try {
            val res = context.resources
            val metrics = res.displayMetrics
            val isLandscape = res.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val effectiveKnobSide = if (isLandscape) knobSide else StreamDeckKnobSide.NONE

            // Measure against the always-visible parent container (multiviewScreenRoot)
            // because hostContainer starts View.GONE (width=0) and retains stale dimensions
            // from the previous orientation if rotated while hidden.
            val measureTarget = (hostContainer.parent as? View)
                ?.takeIf { it.width > 0 && it.height > 0 }
                ?: hostContainer.takeIf { it.isVisible && it.width > 0 && it.height > 0 }
            val rawW = measureTarget?.width ?: metrics.widthPixels
            val rawH = measureTarget?.height ?: metrics.heightPixels
            val needsAxisSwap = (isLandscape && rawW < rawH) || (!isLandscape && rawW > rawH)
            val hostWidth = (if (needsAxisSwap) rawH else rawW).coerceAtLeast(1)
            val hostHeight = (if (needsAxisSwap) rawW else rawH).coerceAtLeast(1)

            val hostLoc = IntArray(2)
            (measureTarget ?: hostContainer).getLocationOnScreen(hostLoc)
            val localAnchorBottom = anchorBottomPx?.let { (it - hostLoc[1]).coerceAtLeast(0) }

            val shouldAnchorUnderHeader = !isLandscape && !isFloatingWindow &&
                (initialState.layoutMode == MultiviewLayoutMode.FOCUS || initialState.streams.size <= 1) &&
                localAnchorBottom != null

            val appContext = context.applicationContext
            val uiHandler = Handler(Looper.getMainLooper())
            val overlayScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            var overlayRef: ActiveOverlay? = null
            var cleanedUp = false
            var volumeReceiver: BroadcastReceiver? = null
            var holdCount = 0
            var knobController: StreamDeckKnobController? = null

            val healthUpdaters = mutableMapOf<String, (MultiviewLiveHealth?) -> Unit>()
            val cardVolumeUpdaters = mutableMapOf<String, (Float) -> Unit>()
            val cardPillUpdaters = mutableListOf<() -> Unit>()
            var syncSystemVolumeUi: (() -> Unit)? = null

            val dismissRunnable = Runnable { overlayRef?.dismissFn?.invoke() }
            fun resetDismissTimer() {
                uiHandler.removeCallbacks(dismissRunnable)
                if (holdCount <= 0 && !cleanedUp) {
                    uiHandler.postDelayed(dismissRunnable, AUTO_DISMISS_MS)
                }
            }
            fun setInteractionHold(held: Boolean) {
                if (held) {
                    holdCount++
                    uiHandler.removeCallbacks(dismissRunnable)
                } else {
                    holdCount = (holdCount - 1).coerceAtLeast(0)
                    if (holdCount == 0) resetDismissTimer()
                }
            }

            val ui = DeckUiContext(
                context = context,
                density = metrics.density,
                isLandscape = isLandscape,
                autoLabel = context.getString(R.string.multiview_quality_auto),
                viewModel = viewModel,
                stateProvider = stateProvider,
                playbackProvider = playbackProvider,
                healthProvider = healthProvider,
                overlayScope = overlayScope,
                uiHandler = uiHandler,
                onHoldStateChanged = ::setInteractionHold,
            )

            val healthTickerRunnable = object : Runnable {
                override fun run() {
                    if (cleanedUp || activeOverlay !== overlayRef) return
                    val healthMap = try {
                        healthProvider()
                    } catch (_: Throwable) {
                        emptyMap()
                    }
                    healthUpdaters.forEach { (id, updater) -> updater(healthMap[id]) }
                    syncSystemVolumeUi?.invoke()
                    uiHandler.postDelayed(this, HEALTH_REFRESH_MS)
                }
            }

            fun cleanupOverlay() {
                if (cleanedUp) return
                if (activeOverlay != null && activeOverlay !== overlayRef) return
                cleanedUp = true
                knobController?.clearFocusVisuals()
                if (activeOverlay === overlayRef) {
                    activeOverlay = null
                }
                uiHandler.removeCallbacks(dismissRunnable)
                uiHandler.removeCallbacks(healthTickerRunnable)
                overlayScope.cancel()
                volumeReceiver?.let { receiver ->
                    try {
                        appContext.unregisterReceiver(receiver)
                    } catch (_: Throwable) {
                    }
                    volumeReceiver = null
                }
                hostContainer.removeAllViews()
                hostContainer.visibility = View.GONE
                viewModel.persistSession()
                unlockOnce()
            }

            overlayRef = ActiveOverlay(hostContainer, effectiveKnobSide, ::cleanupOverlay)
            activeOverlay = overlayRef

            // Left/Right landscape buttons open the ~40%-width zero-scroll pillar side deck.
            // The middle button (StreamDeckKnobSide.NONE) opens the OG full 2x2 center deck below.
            if (isLandscape && effectiveKnobSide != StreamDeckKnobSide.NONE) {
                val sideDeck = CompactSideStreamDeck.build(
                    context = context,
                    appContext = appContext,
                    hostWidth = hostWidth,
                    hostHeight = hostHeight,
                    side = effectiveKnobSide,
                    viewModel = viewModel,
                    stateProvider = stateProvider,
                    playbackProvider = playbackProvider,
                    healthProvider = healthProvider,
                    overlayScope = overlayScope,
                    uiHandler = uiHandler,
                    isActive = { !cleanedUp && activeOverlay === overlayRef },
                    onHoldStateChanged = ::setInteractionHold,
                    onInteraction = ::resetDismissTimer,
                    onOpenSleepTimer = onOpenSleepTimer,
                    onOpenNormalPlayer = onOpenNormalPlayer,
                    onDismiss = ::cleanupOverlay,
                    onReadBrightness = onReadBrightness,
                    onSetBrightness = onSetBrightness,
                    onAddStream = onAddStream,
                )
                volumeReceiver = sideDeck.volumeReceiver
                syncSystemVolumeUi = sideDeck.syncSystemVolumeUi
                val sideHealthTicker = object : Runnable {
                    override fun run() {
                        if (cleanedUp || activeOverlay !== overlayRef) return
                        val healthMap = runCatching { healthProvider() }.getOrDefault(emptyMap())
                        sideDeck.updateHealth(healthMap)
                        sideDeck.updatePlayback()
                        sideDeck.syncSystemVolumeUi()
                        uiHandler.postDelayed(this, HEALTH_REFRESH_MS)
                    }
                }
                val sideLp = FrameLayout.LayoutParams(sideDeck.widthPx, sideDeck.heightPx).apply {
                    gravity = Gravity.CENTER_VERTICAL or if (effectiveKnobSide == StreamDeckKnobSide.LEFT) {
                        Gravity.LEFT
                    } else {
                        Gravity.RIGHT
                    }
                }
                val overlayWrapper = createTouchInterceptWrapper(
                    context = context,
                    chassis = sideDeck.chassis,
                    knobView = null,
                    toolbarView = toolbarView,
                    toggleButton = toggleButton,
                    onInteraction = ::resetDismissTimer,
                    onDismissImmediate = ::cleanupOverlay,
                    onDismissDeferred = { view -> view.post { cleanupOverlay() } },
                ).apply {
                    clipChildren = false
                    clipToPadding = false
                }
                overlayWrapper.addView(sideDeck.chassis, sideLp)
                hostContainer.removeAllViews()
                hostContainer.clipChildren = false
                hostContainer.clipToPadding = false
                hostContainer.addView(
                    overlayWrapper,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                hostContainer.visibility = View.VISIBLE
                hostContainer.bringToFront()
                val slideFrom = if (effectiveKnobSide == StreamDeckKnobSide.LEFT) -ui.dp(18).toFloat() else ui.dp(18).toFloat()
                sideDeck.chassis.alpha = 0f
                sideDeck.chassis.translationX = slideFrom
                sideDeck.chassis.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(170L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                uiHandler.postDelayed(sideHealthTicker, HEALTH_REFRESH_MS)
                resetDismissTimer()
                return
            }

            val baseMaxHeight = (hostHeight * (if (isLandscape) 0.92f else 0.84f)).roundToInt()
            val availBelowHeader = if (shouldAnchorUnderHeader && localAnchorBottom != null) {
                hostHeight - localAnchorBottom - ui.dp(8)
            } else {
                baseMaxHeight
            }
            var maxDialogHeight = if (shouldAnchorUnderHeader && availBelowHeader >= ui.dp(260)) {
                minOf(baseMaxHeight, availBelowHeader)
            } else {
                baseMaxHeight
            }

            var topRowRef: LinearLayout? = null
            var headerRef: LinearLayout? = null
            var systemCardRef: LinearLayout? = null
            var masterCardRef: LinearLayout? = null
            var bottomMacrosRef: LinearLayout? = null
            var streamScrollMaxCapPx = (maxDialogHeight * 0.56f).roundToInt()

            val hasBrightnessRail = onReadBrightness != null && onSetBrightness != null && isLandscape
            val brightnessRailReservePx = if (hasBrightnessRail) ui.dp(40) else 0

            val chassis = buildChassis(ui, { maxDialogHeight }) { innerWidth ->
                val contentColumnWidth = (innerWidth - brightnessRailReservePx).coerceAtLeast(1)
                val fixedViews = if (topRowRef != null) {
                    listOfNotNull(topRowRef, bottomMacrosRef)
                } else {
                    listOfNotNull(headerRef, systemCardRef, masterCardRef, bottomMacrosRef)
                }
                val innerWSpec = View.MeasureSpec.makeMeasureSpec(contentColumnWidth, View.MeasureSpec.EXACTLY)
                val looseHSpec = View.MeasureSpec.makeMeasureSpec(maxDialogHeight, View.MeasureSpec.AT_MOST)
                var fixedH = paddingTop + paddingBottom
                fixedViews.forEach { child ->
                    child.measure(innerWSpec, looseHSpec)
                    val lp = child.layoutParams as? ViewGroup.MarginLayoutParams
                    fixedH += child.measuredHeight + (lp?.topMargin ?: 0) + (lp?.bottomMargin ?: 0)
                }
                streamScrollMaxCapPx = (maxDialogHeight - fixedH).coerceAtLeast(ui.dp(84))
            }

            // 1. Header bar
            val header = buildHeaderBar(
                ui = ui,
                onSleepClick = {
                    cleanupOverlay()
                    try {
                        onOpenSleepTimer()
                    } catch (_: Throwable) {
                    }
                },
                onCloseClick = ::cleanupOverlay,
            )

            // 2. Standalone top module: System Out
            val systemVolumeSetup = buildSystemVolumeModule(
                ui = ui,
                appContext = appContext,
                isActive = { !cleanedUp && activeOverlay === overlayRef },
            )
            syncSystemVolumeUi = systemVolumeSetup.syncUi
            volumeReceiver = systemVolumeSetup.receiver

            // 3. Master bus module (Acid-Volt all-streams quality + volume)
            val masterBus = buildMasterBusModule(
                ui = ui,
                initialState = initialState,
                cardVolumeUpdaters = cardVolumeUpdaters,
                cardPillUpdaters = cardPillUpdaters,
            )

            val brightnessRail = if (hasBrightnessRail) {
                VerticalBrightnessSliderView(
                    context = context,
                    initialBrightness = onReadBrightness?.invoke() ?: 0.5f,
                    onHoldStateChanged = ::setInteractionHold,
                    onBrightnessChanged = { value -> onSetBrightness?.invoke(value) },
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ui.dp(34),
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (effectiveKnobSide == StreamDeckKnobSide.LEFT) {
                            marginEnd = ui.dp(6)
                        } else {
                            marginStart = ui.dp(6)
                        }
                    }
                }
            } else {
                null
            }

            val mainColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    1f,
                )
            }
            headerRef = header.card
            systemCardRef = systemVolumeSetup.card
            masterCardRef = masterBus.card
            mainColumn.addView(header.card)
            mainColumn.addView(systemVolumeSetup.card)
            mainColumn.addView(masterBus.card)

            val deckContentRow = object : LinearLayout(context) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                    val rail = brightnessRail ?: return
                    val colH = mainColumn.measuredHeight
                    if (colH > 0 && rail.measuredHeight != colH) {
                        val railW = if (rail.measuredWidth > 0) rail.measuredWidth else ui.dp(34)
                        val railWSpec = MeasureSpec.makeMeasureSpec(railW, MeasureSpec.EXACTLY)
                        val railHSpec = MeasureSpec.makeMeasureSpec(colH, MeasureSpec.EXACTLY)
                        rail.measure(railWSpec, railHSpec)
                        setMeasuredDimension(measuredWidth, colH + paddingTop + paddingBottom)
                    }
                }
            }.apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            if (brightnessRail != null && effectiveKnobSide == StreamDeckKnobSide.LEFT) {
                deckContentRow.addView(brightnessRail)
                deckContentRow.addView(mainColumn)
            } else {
                deckContentRow.addView(mainColumn)
                if (brightnessRail != null) deckContentRow.addView(brightnessRail)
            }
            topRowRef = null
            chassis.addView(deckContentRow)

            // 4. Stream mixer channel strips
            val streamScroll = object : ScrollView(context) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val constrained = MeasureSpec.makeMeasureSpec(streamScrollMaxCapPx, MeasureSpec.AT_MOST)
                    super.onMeasure(widthMeasureSpec, constrained)
                }
            }.apply {
                isVerticalScrollBarEnabled = false
                isFillViewport = false
                clipChildren = false
                clipToPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            val streamListLayout = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            }
            streamScroll.addView(streamListLayout)

            val cardKnobHandles = mutableListOf<StreamCardKnobHandle>()
            lateinit var bottomMacros: MacroDeckModule
            lateinit var syncKnobTargets: (KnobTargetId?) -> Unit
            lateinit var populateCards: (KnobTargetId?) -> Unit
            populateCards = { preferredFocusId ->
                cardKnobHandles.clear()
                populateStreamCards(
                    ui = ui,
                    container = streamListLayout,
                    cardPillUpdaters = cardPillUpdaters,
                    cardVolumeUpdaters = cardVolumeUpdaters,
                    healthUpdaters = healthUpdaters,
                    cardKnobHandles = cardKnobHandles,
                    onMasterRefresh = {
                        masterBus.refreshPills()
                        knobController?.refreshFocusVisuals()
                    },
                    onOpenNormalPlayer = { id ->
                        cleanupOverlay()
                        onOpenNormalPlayer(id)
                    },
                    onDismissIfEmpty = ::cleanupOverlay,
                    onCardsChanged = { nextPreferredId ->
                        populateCards(nextPreferredId)
                    },
                    onPaletteUpdated = {
                        syncKnobTargets(null)
                    },
                )
                if (effectiveKnobSide != StreamDeckKnobSide.NONE) {
                    syncKnobTargets(preferredFocusId)
                }
            }

            // 5. Bottom macro bar
            bottomMacros = buildMacroDeck(
                ui = ui,
                onAfterMacro = { firstVol ->
                    masterBus.updateAudioUi(firstVol, true)
                    populateCards(null)
                },
                onDismiss = ::cleanupOverlay,
            )
            bottomMacrosRef = bottomMacros.card

            val knobView: RotaryKnobView? = null

            syncKnobTargets = { preferredFocusId ->
                val controller = knobController
                val kv = knobView
                if (controller != null && kv != null) {
                    kv.setPaletteColors(cardKnobHandles.map { it.accentColor })
                    val builtTargets = buildList {
                        add(
                            KnobTarget(
                                id = KnobTargetId.HeaderSleep,
                                accentColor = Color.parseColor(COLOR_PURPLE_BRIGHT),
                                isAdjustable = false,
                                cornerRadiusDp = 5.5f,
                                viewProvider = { header.sleepButton },
                                statusProvider = { "SLEEP" },
                                onClick = { header.sleepButton.performClick() },
                            ),
                        )
                        add(
                            KnobTarget(
                                id = KnobTargetId.HeaderClose,
                                accentColor = Color.parseColor("#FF7096"),
                                isAdjustable = false,
                                cornerRadiusDp = 5.5f,
                                viewProvider = { header.closeButton },
                                statusProvider = { "CLOSE" },
                                onClick = { header.closeButton.performClick() },
                            ),
                        )
                        add(
                            KnobTarget(
                                id = KnobTargetId.SystemMute,
                                accentColor = Color.parseColor(COLOR_CYAN),
                                isAdjustable = false,
                                cornerRadiusDp = 5.5f,
                                viewProvider = { systemVolumeSetup.muteButton },
                                statusProvider = { "SYS" },
                                onClick = { systemVolumeSetup.muteButton.performClick() },
                            ),
                        )
                        add(
                            KnobTarget(
                                id = KnobTargetId.SystemSlider,
                                accentColor = Color.parseColor(COLOR_CYAN),
                                isAdjustable = true,
                                cornerRadiusDp = 6f,
                                viewProvider = { systemVolumeSetup.fader },
                                statusProvider = { systemVolumeSetup.percentTextProvider() },
                                onAdjust = { deltaSteps -> systemVolumeSetup.stepByTicks(deltaSteps) },
                            ),
                        )
                        add(
                            KnobTarget(
                                id = KnobTargetId.MasterQuality,
                                accentColor = Color.parseColor(COLOR_VOLT),
                                isAdjustable = true,
                                cornerRadiusDp = 5.5f,
                                viewProvider = { masterBus.activeQualityViewProvider() },
                                statusProvider = { masterBus.activeQualityLabelProvider() },
                                onAdjust = { deltaSteps -> masterBus.stepQualityByTicks(deltaSteps) },
                            ),
                        )
                        add(
                            KnobTarget(
                                id = KnobTargetId.MasterMute,
                                accentColor = Color.parseColor(COLOR_VOLT),
                                isAdjustable = false,
                                cornerRadiusDp = 5.5f,
                                viewProvider = { masterBus.muteButton },
                                statusProvider = { "ALL" },
                                onClick = { masterBus.muteButton.performClick() },
                            ),
                        )
                        add(
                            KnobTarget(
                                id = KnobTargetId.MasterSlider,
                                accentColor = Color.parseColor(COLOR_VOLT),
                                isAdjustable = true,
                                cornerRadiusDp = 6f,
                                viewProvider = { masterBus.fader },
                                statusProvider = { masterBus.percentTextProvider() },
                                onAdjust = { deltaSteps -> masterBus.stepVolumeByTicks(deltaSteps) },
                            ),
                        )
                        cardKnobHandles.forEach { handle ->
                            val id = handle.identity
                            add(
                                KnobTarget(
                                    id = KnobTargetId.StreamReorder(id),
                                    accentColor = handle.accentColor,
                                    isAdjustable = handle.canReorder,
                                    cornerRadiusDp = 5f,
                                    viewProvider = { handle.dragBadge },
                                    statusProvider = { "#${handle.index + 1}" },
                                    onAdjust = { deltaSteps -> handle.reorderBy(deltaSteps) },
                                ),
                            )
                            add(
                                KnobTarget(
                                    id = KnobTargetId.StreamWatch(id),
                                    accentColor = handle.accentColor,
                                    isAdjustable = false,
                                    cornerRadiusDp = 4.5f,
                                    viewProvider = { handle.watchPill },
                                    statusProvider = { "DROP" },
                                    onClick = { handle.watchPill.performClick() },
                                ),
                            )
                            add(
                                KnobTarget(
                                    id = KnobTargetId.StreamLive(id),
                                    accentColor = Color.parseColor("#5EEAD4"),
                                    isAdjustable = false,
                                    cornerRadiusDp = 4.5f,
                                    viewProvider = { handle.healthPill },
                                    statusProvider = { "LIVE" },
                                    onClick = { handle.healthPill.performClick() },
                                ),
                            )
                            add(
                                KnobTarget(
                                    id = KnobTargetId.StreamAudioOnly(id),
                                    accentColor = handle.accentColor,
                                    isAdjustable = false,
                                    cornerRadiusDp = 5f,
                                    viewProvider = { handle.audioOnlyBtn },
                                    statusProvider = { "AUDIO" },
                                    onClick = { handle.audioOnlyBtn.performClick() },
                                ),
                            )
                            add(
                                KnobTarget(
                                    id = KnobTargetId.StreamOpen(id),
                                    accentColor = handle.accentColor,
                                    isAdjustable = false,
                                    cornerRadiusDp = 5f,
                                    viewProvider = { handle.openBtn },
                                    statusProvider = { "OPEN" },
                                    onClick = { handle.openBtn.performClick() },
                                ),
                            )
                            add(
                                KnobTarget(
                                    id = KnobTargetId.StreamRemove(id),
                                    accentColor = Color.parseColor("#FF7096"),
                                    isAdjustable = false,
                                    cornerRadiusDp = 5f,
                                    viewProvider = { handle.removeBtn },
                                    statusProvider = { "DEL" },
                                    onClick = { handle.directRemove() },
                                ),
                            )
                            add(
                                KnobTarget(
                                    id = KnobTargetId.StreamMute(id),
                                    accentColor = handle.accentColor,
                                    isAdjustable = false,
                                    cornerRadiusDp = 5f,
                                    viewProvider = { handle.muteBtn },
                                    statusProvider = { "MUTE" },
                                    onClick = { handle.muteBtn.performClick() },
                                ),
                            )
                            add(
                                KnobTarget(
                                    id = KnobTargetId.StreamSlider(id),
                                    accentColor = handle.accentColor,
                                    isAdjustable = true,
                                    cornerRadiusDp = 6f,
                                    viewProvider = { handle.fader },
                                    statusProvider = { handle.percentTextProvider() },
                                    onAdjust = { deltaSteps -> handle.stepVolumeByTicks(deltaSteps) },
                                ),
                            )
                            add(
                                KnobTarget(
                                    id = KnobTargetId.StreamQuality(id),
                                    accentColor = handle.accentColor,
                                    isAdjustable = true,
                                    cornerRadiusDp = 4.5f,
                                    viewProvider = { handle.activeQualityViewProvider() },
                                    statusProvider = { handle.activeQualityLabelProvider() },
                                    onAdjust = { deltaSteps -> handle.stepQualityByTicks(deltaSteps) },
                                ),
                            )
                        }
                        add(
                            KnobTarget(
                                id = KnobTargetId.Macro("MUTE_ALL"),
                                accentColor = Color.parseColor("#FF7096"),
                                isAdjustable = false,
                                cornerRadiusDp = 6f,
                                viewProvider = { bottomMacros.muteAllButton },
                                statusProvider = { "MUTE" },
                                onClick = { bottomMacros.muteAllButton.performClick() },
                            ),
                        )
                        add(
                            KnobTarget(
                                id = KnobTargetId.Macro("EQUALIZE"),
                                accentColor = Color.parseColor(COLOR_PURPLE_BRIGHT),
                                isAdjustable = false,
                                cornerRadiusDp = 6f,
                                viewProvider = { bottomMacros.equalizeButton },
                                statusProvider = { "EQ" },
                                onClick = { bottomMacros.equalizeButton.performClick() },
                            ),
                        )
                        add(
                            KnobTarget(
                                id = KnobTargetId.Macro("SOLO_ACTIVE"),
                                accentColor = Color.parseColor(COLOR_CYAN),
                                isAdjustable = false,
                                cornerRadiusDp = 6f,
                                viewProvider = { bottomMacros.soloActiveButton },
                                statusProvider = { "SOLO" },
                                onClick = { bottomMacros.soloActiveButton.performClick() },
                            ),
                        )
                        add(
                            KnobTarget(
                                id = KnobTargetId.Macro("REMOVE_ALL"),
                                accentColor = Color.parseColor("#FF9666"),
                                isAdjustable = false,
                                cornerRadiusDp = 6f,
                                viewProvider = { bottomMacros.removeAllButton },
                                statusProvider = { "CLR" },
                                onClick = { bottomMacros.removeAllButton.performClick() },
                            ),
                        )
                    }
                    controller.setTargets(builtTargets, preferredFocusId = preferredFocusId)
                }
            }

            populateCards(null)
            mainColumn.addView(streamScroll)
            mainColumn.addView(bottomMacros.card)

            // 6. Measure, position, and attach inside hostContainer (centered OG 2x2 deck)
            val isCenteredOgDeck = isLandscape && effectiveKnobSide == StreamDeckKnobSide.NONE
            val sideGapRatio = if (isCenteredOgDeck) 0f else 0.10f
            val computeLandscapeWidth: (Int) -> Int = { availableW ->
                if (isCenteredOgDeck) {
                    (availableW * 0.84f).roundToInt().coerceIn(ui.dp(520), ui.dp(760))
                        .coerceAtMost((availableW - ui.dp(16)).coerceAtLeast(ui.dp(320)))
                } else {
                    val gapPx = (availableW * sideGapRatio).roundToInt()
                    val desired = (availableW * 0.48f).roundToInt().coerceIn(ui.dp(340), ui.dp(450))
                    desired.coerceAtMost((availableW - gapPx - ui.dp(12)).coerceAtLeast(ui.dp(260)))
                }
            }
            val cardWidth = if (isLandscape) {
                computeLandscapeWidth(hostWidth)
            } else {
                (hostWidth * 0.94f).roundToInt()
            }
            val sideGapPx = if (isLandscape) (hostWidth * sideGapRatio).roundToInt() else 0
            chassis.measure(
                View.MeasureSpec.makeMeasureSpec(cardWidth, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxDialogHeight, View.MeasureSpec.AT_MOST),
            )
            val measuredDeckHeight = chassis.measuredHeight.coerceAtLeast(ui.dp(180))

            val chassisLp = FrameLayout.LayoutParams(
                cardWidth,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            when {
                isLandscape && isCenteredOgDeck -> {
                    chassisLp.gravity = Gravity.CENTER
                }
                isLandscape -> {
                    if (effectiveKnobSide == StreamDeckKnobSide.LEFT) {
                        chassisLp.gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
                        chassisLp.leftMargin = sideGapPx
                    } else {
                        chassisLp.gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
                        chassisLp.rightMargin = sideGapPx
                    }
                }
                isFloatingWindow -> chassisLp.gravity = Gravity.CENTER
                initialState.layoutMode == MultiviewLayoutMode.FOCUS || initialState.streams.size <= 1 -> {
                    chassisLp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    val targetY = localAnchorBottom ?: ui.dp(48)
                    val maxAllowedY = (hostHeight - measuredDeckHeight - ui.dp(8)).coerceAtLeast(0)
                    chassisLp.topMargin = targetY.coerceIn(0, maxAllowedY)
                }
                initialState.layoutMode == MultiviewLayoutMode.TIERED -> {
                    chassisLp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    chassisLp.bottomMargin = (hostHeight * 0.14f).roundToInt()
                }
                else -> {
                    chassisLp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    chassisLp.bottomMargin = ui.dp(16)
                }
            }

            val knobOverhangX = if (knobView != null) ui.dp(28) else 0
            val knobOverhangTop = if (knobView != null) ui.dp(10) else 0
            val rootHostView: View = if (knobView != null) {
                val deckRoot = FrameLayout(context).apply {
                    clipChildren = false
                    clipToPadding = false
                }
                deckRoot.addView(
                    chassis,
                    FrameLayout.LayoutParams(
                        cardWidth,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                        topMargin = knobOverhangTop
                        bottomMargin = knobOverhangTop
                    },
                )
                val knobSizePx = ui.dp(124)
                knobView.elevation = ui.dp(14).toFloat()
                deckRoot.addView(
                    knobView,
                    FrameLayout.LayoutParams(knobSizePx, knobSizePx).apply {
                        gravity = Gravity.TOP or if (effectiveKnobSide == StreamDeckKnobSide.LEFT) {
                            Gravity.START
                        } else {
                            Gravity.END
                        }
                    },
                )
                chassisLp.width = cardWidth + knobOverhangX * 2
                deckRoot
            } else {
                chassis
            }

            val overlayWrapper = createTouchInterceptWrapper(
                context = context,
                chassis = chassis,
                knobView = knobView,
                toolbarView = toolbarView,
                toggleButton = toggleButton,
                onInteraction = ::resetDismissTimer,
                onDismissImmediate = ::cleanupOverlay,
                onDismissDeferred = { view -> view.post { cleanupOverlay() } },
            ).apply {
                clipChildren = false
                clipToPadding = false
            }
            overlayWrapper.addView(rootHostView, chassisLp)

            hostContainer.removeAllViews()
            hostContainer.clipChildren = false
            hostContainer.clipToPadding = false
            hostContainer.addView(
                overlayWrapper,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            hostContainer.visibility = View.VISIBLE
            hostContainer.bringToFront()

            val fromTop = !isLandscape && !isFloatingWindow &&
                (initialState.layoutMode == MultiviewLayoutMode.FOCUS || initialState.streams.size <= 1)
            rootHostView.alpha = 0f
            rootHostView.translationY = ui.dp(if (fromTop) -10 else 14).toFloat()
            rootHostView.post {
                if (cleanedUp || activeOverlay !== overlayRef) return@post
                val lp = rootHostView.layoutParams as FrameLayout.LayoutParams
                var lpChanged = false
                if (hostContainer.width > 0 && hostContainer.height > 0) {
                    val actualWidth = if (isLandscape) {
                        computeLandscapeWidth(hostContainer.width)
                    } else {
                        (hostContainer.width * 0.94f).roundToInt()
                    }
                    val targetHostWidth = actualWidth + knobOverhangX * 2
                    if (actualWidth > 0 && lp.width != targetHostWidth) {
                        lp.width = targetHostWidth
                        lpChanged = true
                    }
                    if (isLandscape && !isCenteredOgDeck) {
                        val actualGap = (hostContainer.width * sideGapRatio).roundToInt()
                        if (effectiveKnobSide == StreamDeckKnobSide.LEFT && lp.leftMargin != actualGap) {
                            lp.leftMargin = actualGap
                            lpChanged = true
                        } else if (effectiveKnobSide != StreamDeckKnobSide.LEFT && lp.rightMargin != actualGap) {
                            lp.rightMargin = actualGap
                            lpChanged = true
                        }
                    }
                    val actualBaseMaxH = (hostContainer.height * (if (isLandscape) 0.92f else 0.84f)).roundToInt()
                    val actualAvailBelow = if (shouldAnchorUnderHeader && localAnchorBottom != null) {
                        hostContainer.height - localAnchorBottom - ui.dp(8)
                    } else {
                        actualBaseMaxH
                    }
                    val actualMaxH = if (shouldAnchorUnderHeader && actualAvailBelow >= ui.dp(260)) {
                        minOf(actualBaseMaxH, actualAvailBelow)
                    } else {
                        actualBaseMaxH
                    }
                    if (actualMaxH > 0 && maxDialogHeight != actualMaxH) {
                        maxDialogHeight = actualMaxH
                        lpChanged = true
                    }
                }
                if (fromTop && localAnchorBottom != null) {
                    val deckHeight = rootHostView.height.takeIf { it > 0 } ?: rootHostView.measuredHeight
                    val containerH = hostContainer.height.takeIf { it > 0 } ?: hostHeight
                    val maxAllowedY = (containerH - deckHeight - ui.dp(8)).coerceAtLeast(0)
                    val targetY = localAnchorBottom.coerceIn(0, maxAllowedY)
                    if (lp.topMargin != targetY) {
                        lp.topMargin = targetY
                        lpChanged = true
                    }
                }
                if (lpChanged) {
                    rootHostView.layoutParams = lp
                    rootHostView.requestLayout()
                }
                rootHostView.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(170L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }

            resetDismissTimer()
            uiHandler.postDelayed(healthTickerRunnable, HEALTH_REFRESH_MS)
        } catch (_: Throwable) {
            hostContainer.removeAllViews()
            hostContainer.visibility = View.GONE
            activeOverlay = null
            unlockOnce()
        }
    }

    private fun buildChassis(
        ui: DeckUiContext,
        maxDialogHeightProvider: () -> Int,
        onPreMeasureFixed: LinearLayout.(Int) -> Unit,
    ): LinearLayout {
        val chassisRadius = ui.dp(15).toFloat()
        val outerHalo = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.parseColor("#8000E5FF"),
                Color.parseColor("#7A9D4EDD"),
                Color.parseColor("#807C3AED"),
            ),
        ).apply {
            cornerRadius = chassisRadius
            setStroke(ui.dp(1.8f).coerceAtLeast(2), Color.parseColor("#D900E5FF"))
        }
        val glassFill = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.parseColor("#DE060812"),
                Color.parseColor("#E604050D"),
                Color.parseColor("#E20C071B"),
            ),
        ).apply {
            cornerRadius = chassisRadius - ui.dp(1.5f)
            setStroke(ui.dp(1.3f).coerceAtLeast(1), Color.parseColor("#CCB45CFF"))
        }
        val glassBevelHighlight = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.parseColor("#2E67E8F9"),
                Color.parseColor("#14A855F7"),
                Color.TRANSPARENT,
            ),
        ).apply {
            cornerRadius = chassisRadius - ui.dp(2f)
            setStroke(ui.dp(0.8f).coerceAtLeast(1), Color.parseColor("#5522D3EE"))
        }
        val chassisLayer = LayerDrawable(arrayOf(outerHalo, glassFill, glassBevelHighlight)).apply {
            val inset1 = ui.dp(1.5f).coerceAtLeast(1)
            val inset2 = ui.dp(2.5f).coerceAtLeast(2)
            setLayerInset(1, inset1, inset1, inset1, inset1)
            setLayerInset(2, inset2, inset2, inset2, inset2)
        }

        return object : LinearLayout(ui.context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val widthSize = MeasureSpec.getSize(widthMeasureSpec)
                val innerWidth = (widthSize - paddingLeft - paddingRight).coerceAtLeast(1)
                onPreMeasureFixed(innerWidth)

                val maxDialogH = maxDialogHeightProvider()
                val rawH = MeasureSpec.getSize(heightMeasureSpec)
                val capH = if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY) {
                    val limit = if (rawH > 0) minOf(rawH, maxDialogH) else maxDialogH
                    MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST)
                } else {
                    heightMeasureSpec
                }
                super.onMeasure(widthMeasureSpec, capH)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setPadding(ui.dp(if (ui.isLandscape) 9 else 8), ui.dp(6), ui.dp(if (ui.isLandscape) 9 else 8), ui.dp(6))
            background = chassisLayer
            elevation = 0f
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, chassisRadius)
                }
            }
            clipToOutline = true
        }
    }

    private class HeaderModule(
        val card: LinearLayout,
        val sleepButton: TextView,
        val closeButton: TextView,
    )

    private fun buildHeaderBar(
        ui: DeckUiContext,
        onSleepClick: () -> Unit,
        onCloseClick: () -> Unit,
    ): HeaderModule {
        val header = LinearLayout(ui.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(8), ui.dp(4), ui.dp(6), ui.dp(4))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#36120D26"), Color.parseColor("#42090714")),
            ).apply {
                cornerRadius = ui.dp(9).toFloat()
                setStroke(ui.dp(1), Color.parseColor("#6E8B5CF6"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = ui.dp(4)
            }
        }

        header.addView(ImageView(ui.context).apply {
            val iconSize = ui.dp(if (ui.isLandscape) 19 else 18)
            layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
            setImageResource(R.drawable.ic_hw_stream_deck)
        })

        header.addView(TextView(ui.context).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = ui.dp(7)
            }
            text = "STREAM DECK"
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.WHITE)
            textSize = if (ui.isLandscape) 12.5f else 12f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.05f
            setShadowLayer(4f, 0f, 1.5f, Color.BLACK)
        })

        val sleepBtn = TextView(ui.context).apply {
            text = "SLEEP"
            textSize = if (ui.isLandscape) 10f else 9.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E9D5FF"))
            background = ui.deckRipple(
                ui.make3DKeycap(COLOR_PURPLE_GLASS_TOP, COLOR_PURPLE_GLASS_BOTTOM, COLOR_PURPLE_SHADOW, COLOR_PURPLE, 5.5f, 2.5f),
            )
            ui.centerKeycapText(this, depthDp = 2.5f, sidePadDp = 10f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ui.dp(if (ui.isLandscape) 26 else 27),
            ).apply {
                marginEnd = ui.dp(6)
            }
            setOnClickListener { onSleepClick() }
        }
        header.addView(sleepBtn)

        val closeBtn = TextView(ui.context).apply {
            text = "✕"
            textSize = if (ui.isLandscape) 13f else 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FF7096"))
            background = ui.deckRipple(
                ui.make3DKeycap(COLOR_CRIMSON_GLASS_TOP, COLOR_CRIMSON_GLASS_BOTTOM, COLOR_CRIMSON_SHADOW, COLOR_CRIMSON_STROKE, 5.5f, 2.5f),
            )
            ui.centerKeycapText(this, depthDp = 2.5f, sidePadDp = 0f)
            val btnSize = ui.dp(if (ui.isLandscape) 26 else 28)
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize)
            setOnClickListener { onCloseClick() }
        }
        header.addView(closeBtn)

        return HeaderModule(header, sleepBtn, closeBtn)
    }

    private class SystemVolumeModule(
        val card: LinearLayout,
        val syncUi: () -> Unit,
        val receiver: BroadcastReceiver?,
        val muteButton: ImageButton,
        val fader: DjFaderView,
        val percentTextProvider: () -> String,
        val stepByTicks: (Int) -> Boolean,
    )

    private fun buildSystemVolumeModule(
        ui: DeckUiContext,
        appContext: Context,
        isActive: () -> Boolean,
    ): SystemVolumeModule {
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val sysMinStep = if (audioManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            audioManager.getStreamMinVolume(AudioManager.STREAM_MUSIC)
        } else {
            0
        }
        val sysMaxStep = (audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(sysMinStep + 1)
        val isSysFixed = audioManager?.isVolumeFixed == true
        fun readSysStep(): Int =
            (audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: sysMinStep).coerceIn(sysMinStep, sysMaxStep)
        fun stepToFraction(step: Int): Float =
            ((step - sysMinStep).toFloat() / (sysMaxStep - sysMinStep).coerceAtLeast(1)).coerceIn(0f, 1f)
        fun fractionToStep(norm: Float): Int =
            (sysMinStep + norm.coerceIn(0f, 1f) * (sysMaxStep - sysMinStep)).roundToInt().coerceIn(sysMinStep, sysMaxStep)

        var lastSysStep = readSysStep()
        var lastNonZeroSysStep = lastSysStep.takeIf { it > sysMinStep } ?: fractionToStep(0.5f).coerceAtLeast(sysMinStep + 1)
        var isDraggingSysVol = false

        val sysCardFill = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#47041D26"), Color.parseColor("#5C020B12"), Color.parseColor("#4A061822")),
        ).apply {
            cornerRadius = ui.dp(10).toFloat()
            setStroke(ui.dp(1.3f).coerceAtLeast(1), Color.parseColor("#D900E5FF"))
        }
        val sysCardBevel = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#3367E8F9"), Color.parseColor("#0800E5FF"), Color.TRANSPARENT),
        ).apply {
            cornerRadius = ui.dp(10).toFloat()
            setStroke(ui.dp(0.8f).coerceAtLeast(1), Color.parseColor("#4400E5FF"))
        }
        val sysCardBg = LayerDrawable(arrayOf(sysCardFill, sysCardBevel)).apply {
            setLayerInset(1, ui.dp(1), ui.dp(1), ui.dp(1), ui.dp(1))
        }

        val systemCard = LinearLayout(ui.context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(7), ui.dp(5), ui.dp(7), ui.dp(5))
            background = sysCardBg
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = ui.dp(4.5f)
            }
        }

        val sysPercentView = TextView(ui.context).apply {
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#66031820"))
                cornerRadius = ui.dp(5).toFloat()
                setStroke(ui.dp(1), Color.parseColor("#AA00E5FF"))
            }
            setPadding(ui.dp(5), ui.dp(2), ui.dp(5), ui.dp(2))
            layoutParams = LinearLayout.LayoutParams(ui.dp(42), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = ui.dp(4)
                marginEnd = ui.dp(5)
            }
        }

        val sysFaderRow = LinearLayout(ui.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        val sysMuteBtn = ImageButton(ui.context).apply {
            layoutParams = LinearLayout.LayoutParams(ui.dp(32), ui.dp(34)).apply {
                marginEnd = ui.dp(5)
            }
            background = ui.deckRipple(
                ui.make3DKeycap(COLOR_CYAN_GLASS_TOP, COLOR_CYAN_GLASS_BOTTOM, COLOR_CYAN_SHADOW, COLOR_CYAN_STROKE, 6f, 2.5f),
            )
            setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(7))
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "System media volume mute"
            isEnabled = !isSysFixed
        }
        sysFaderRow.addView(sysMuteBtn)

        lateinit var sysFader: DjFaderView
        fun renderSysVolumeUi(norm: Float, updateFader: Boolean) {
            val clamped = norm.coerceIn(0f, 1f)
            if (updateFader) sysFader.setVolume(clamped)
            val pct = (clamped * 100).roundToInt()
            sysPercentView.text = if (pct == 0) "MUTE" else "$pct%"
            sysPercentView.setTextColor(Color.parseColor(if (pct > 0) "#7CEEFF" else "#FF7096"))
            (sysPercentView.background as? GradientDrawable)?.setStroke(
                ui.dp(1),
                Color.parseColor(if (pct > 0) "#AA00E5FF" else "#AAFF2E63"),
            )
            sysMuteBtn.setImageResource(
                if (pct > 0) R.drawable.baseline_volume_up_black_24
                else R.drawable.baseline_volume_off_black_24,
            )
            sysMuteBtn.setColorFilter(Color.parseColor(if (pct > 0) COLOR_CYAN else COLOR_CRIMSON))
        }

        sysFader = DjFaderView(
            context = ui.context,
            initialVolume = stepToFraction(lastSysStep),
            isCompact = false,
            fillHex = COLOR_CYAN,
            thumbBorderHex = "#67E8F9",
            thumbFillHex = "#062533",
            gripHex = "#0891B2",
            trackBorderHex = "#8800E5FF",
            majorTickHex = COLOR_CYAN,
            minorTickHex = "#6638BDF8",
            onDragStateChanged = { dragging ->
                isDraggingSysVol = dragging
                if (!dragging) {
                    val actual = readSysStep()
                    lastSysStep = actual
                    if (actual > sysMinStep) lastNonZeroSysStep = actual
                    renderSysVolumeUi(stepToFraction(actual), updateFader = true)
                }
            },
            onVolumeChanged = { newVol ->
                if (!isSysFixed) {
                    val targetStep = fractionToStep(newVol)
                    if (targetStep > sysMinStep) lastNonZeroSysStep = targetStep
                    if (targetStep != lastSysStep) {
                        lastSysStep = targetStep
                        try {
                            audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                        } catch (_: Throwable) {
                        }
                    }
                    renderSysVolumeUi(newVol, updateFader = false)
                }
            },
        ).apply {
            isEnabled = !isSysFixed
            layoutParams = LinearLayout.LayoutParams(0, ui.dp(25), 1f)
        }
        renderSysVolumeUi(stepToFraction(lastSysStep), updateFader = false)
        sysFaderRow.addView(sysFader)

        sysMuteBtn.setOnClickListener {
            if (isSysFixed) return@setOnClickListener
            val cur = readSysStep()
            if (cur > sysMinStep) lastNonZeroSysStep = cur
            val nextStep = if (cur > sysMinStep) sysMinStep else lastNonZeroSysStep.coerceIn(sysMinStep + 1, sysMaxStep)
            try {
                audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, nextStep, 0)
            } catch (_: Throwable) {
            }
            val actual = readSysStep()
            lastSysStep = actual
            renderSysVolumeUi(stepToFraction(actual), updateFader = true)
        }

        val syncUi = {
            if (!isDraggingSysVol) {
                val actual = readSysStep()
                if (actual != lastSysStep) {
                    lastSysStep = actual
                    if (actual > sysMinStep) lastNonZeroSysStep = actual
                    renderSysVolumeUi(stepToFraction(actual), updateFader = true)
                }
            }
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (!isActive()) return
                val streamType = intent?.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", AudioManager.STREAM_MUSIC)
                if (streamType == null || streamType == AudioManager.STREAM_MUSIC) {
                    syncUi()
                }
            }
        }
        val registeredReceiver = try {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
                ContextCompat.RECEIVER_EXPORTED,
            )
            receiver
        } catch (_: Throwable) {
            null
        }

        val stepSysByTicks: (Int) -> Boolean = { deltaSteps ->
            if (isSysFixed || deltaSteps == 0) {
                false
            } else {
                val cur = readSysStep()
                val stepUnit = maxOf(1, ((sysMaxStep - sysMinStep) / 15f).roundToInt())
                val nextStep = (cur + deltaSteps * stepUnit).coerceIn(sysMinStep, sysMaxStep)
                if (nextStep == cur) {
                    false
                } else {
                    if (nextStep > sysMinStep) lastNonZeroSysStep = nextStep
                    try {
                        audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, nextStep, 0)
                    } catch (_: Throwable) {
                    }
                    val actual = readSysStep()
                    lastSysStep = actual
                    renderSysVolumeUi(stepToFraction(actual), updateFader = true)
                    actual != cur
                }
            }
        }

        val sysStepW = ui.dp(42)
        val sysStepH = ui.dp(35)
        fun makeSysStepBtn(symbol: String, desc: String): TextView = TextView(ui.context).apply {
            text = symbol
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#CCFBF1"))
            background = ui.deckRipple(
                ui.make3DKeycap(COLOR_CYAN_GLASS_TOP, COLOR_CYAN_GLASS_BOTTOM, COLOR_CYAN_SHADOW, COLOR_CYAN_STROKE, 6f, 2.5f),
            )
            ui.centerKeycapText(this, depthDp = 2.5f, sidePadDp = 0f)
            contentDescription = desc
            isEnabled = !isSysFixed
            alpha = if (isSysFixed) 0.45f else 1f
        }
        val sysMinusBtn = makeSysStepBtn("−", "Decrease system volume").apply {
            layoutParams = LinearLayout.LayoutParams(sysStepW, sysStepH).apply { marginEnd = ui.dp(4) }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                stepSysByTicks(-1)
            }
        }
        val sysPlusBtn = makeSysStepBtn("+", "Increase system volume").apply {
            layoutParams = LinearLayout.LayoutParams(sysStepW, sysStepH)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                stepSysByTicks(1)
            }
        }
        sysFaderRow.addView(sysPercentView)
        sysFaderRow.addView(sysMinusBtn)
        sysFaderRow.addView(sysPlusBtn)

        systemCard.addView(sysFaderRow)
        return SystemVolumeModule(
            card = systemCard,
            syncUi = syncUi,
            receiver = registeredReceiver,
            muteButton = sysMuteBtn,
            fader = sysFader,
            percentTextProvider = {
                val pct = (stepToFraction(readSysStep()) * 100).roundToInt()
                if (pct == 0) "MUTE" else "$pct%"
            },
            stepByTicks = stepSysByTicks,
        )
    }

    private class MasterBusModule(
        val card: LinearLayout,
        val refreshPills: () -> Unit,
        val updateAudioUi: (Float, Boolean) -> Unit,
        val muteButton: ImageButton,
        val fader: DjFaderView,
        val percentTextProvider: () -> String,
        val stepVolumeByTicks: (Int) -> Boolean,
        val activeQualityViewProvider: () -> View?,
        val activeQualityLabelProvider: () -> String,
        val stepQualityByTicks: (Int) -> Boolean,
    )

    private fun buildMasterBusModule(
        ui: DeckUiContext,
        initialState: MultiviewSessionState,
        cardVolumeUpdaters: Map<String, (Float) -> Unit>,
        cardPillUpdaters: List<() -> Unit>,
    ): MasterBusModule {
        val masterCard = LinearLayout(ui.context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ui.dp(7), ui.dp(5), ui.dp(7), ui.dp(5))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    Color.parseColor("#47172304"),
                    Color.parseColor("#54080D02"),
                    Color.parseColor("#4A121B04"),
                ),
            ).apply {
                cornerRadius = ui.dp(10).toFloat()
                setStroke(ui.dp(1.3f).coerceAtLeast(1), Color.parseColor("#D9C2FF00"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = ui.dp(4.5f)
            }
        }

        val masterPercentView = TextView(ui.context).apply {
            textSize = 9.8f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            setTextColor(Color.parseColor(COLOR_VOLT))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#660B1005"))
                cornerRadius = ui.dp(5).toFloat()
                setStroke(ui.dp(1), Color.parseColor("#AAC2FF00"))
            }
            setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(2))
            layoutParams = LinearLayout.LayoutParams(ui.dp(38), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = ui.dp(4)
                marginEnd = ui.dp(4)
            }
        }

        val masterQualities = listOf(ui.autoLabel) + STANDARD_QUALITIES
        val masterQualityRow = LinearLayout(ui.context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = ui.dp(4)
            }
        }
        val masterPillViews = mutableListOf<TextView>()

        fun resolveActiveMasterQuality(): String {
            val state = ui.stateProvider()
            val playback = ui.playbackProvider()
            val resList = state.streams.mapNotNull { stream ->
                val id = MultiviewSessionReducer.stableIdentity(stream) ?: return@mapNotNull null
                val ov = state.qualityOverrides[id]
                val act = playback[id]?.qualityLabel.orEmpty()
                ov ?: act.takeIf { it.isNotBlank() }
            }
            return STANDARD_QUALITIES.firstOrNull { label ->
                val prefix = label.removeSuffix("p")
                resList.any { it.contains(prefix) }
            } ?: ui.autoLabel
        }

        var selectedMasterQuality = resolveActiveMasterQuality()
        fun refreshMasterPills(recomputeSelection: Boolean) {
            if (recomputeSelection) {
                selectedMasterQuality = resolveActiveMasterQuality()
            }
            masterPillViews.forEach { pill ->
                val pillQual = pill.tag as? String ?: ""
                val isSelected = pillQual == selectedMasterQuality
                val bg = if (isSelected) {
                    ui.make3DKeycap(
                        topColorHex = "#ED273B07",
                        bottomColorHex = "#F5121D03",
                        shadowColorHex = COLOR_VOLT_SHADOW,
                        strokeColorHex = COLOR_VOLT_STROKE,
                        cornerRadiusDp = 5.5f,
                        shadowDepthDp = 2.6f,
                    )
                } else {
                    ui.make3DKeycap(
                        topColorHex = "#D6263218",
                        bottomColorHex = "#E0151C0C",
                        shadowColorHex = "#99030501",
                        strokeColorHex = "#A6A3E635",
                        cornerRadiusDp = 5.5f,
                        shadowDepthDp = 2.6f,
                    )
                }
                pill.background = ui.deckRipple(bg)
                pill.setTextColor(Color.parseColor(if (isSelected) "#F4FF99" else COLOR_UNSEL_TEXT))
                ui.centerKeycapText(pill, depthDp = 2.6f, sidePadDp = 1f)
            }
        }

        masterQualities.forEachIndexed { qIdx, qual ->
            val pill = TextView(ui.context).apply {
                tag = qual
                text = if (qual == ui.autoLabel) "Auto" else qual
                maxLines = 1
                typeface = Typeface.DEFAULT_BOLD
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    this,
                    7,
                    if (ui.isLandscape) 10 else 10,
                    1,
                    TypedValue.COMPLEX_UNIT_SP,
                )
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ui.dp(if (ui.isLandscape) 22 else 25),
                    1f,
                ).apply {
                    if (qIdx < masterQualities.lastIndex) marginEnd = ui.dp(3f)
                }
                setOnClickListener {
                    selectedMasterQuality = qual
                    val state = ui.stateProvider()
                    val playback = ui.playbackProvider()
                    state.streams.forEach { stream ->
                        val id = MultiviewSessionReducer.stableIdentity(stream) ?: return@forEach
                        val targetLabel = if (qual == ui.autoLabel) {
                            null
                        } else {
                            playback[id]?.availableQualities?.firstOrNull { it.contains(qual, ignoreCase = true) } ?: qual
                        }
                        ui.viewModel.setQualityOverride(id, targetLabel)
                    }
                    refreshMasterPills(recomputeSelection = false)
                    cardPillUpdaters.forEach { it.invoke() }
                }
            }
            masterPillViews.add(pill)
            masterQualityRow.addView(pill)
        }
        refreshMasterPills(recomputeSelection = false)

        val masterFaderRow = LinearLayout(ui.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val masterMuteBtn = ImageButton(ui.context).apply {
            val btnSize = ui.dp(28)
            layoutParams = LinearLayout.LayoutParams(btnSize, btnSize).apply {
                marginEnd = ui.dp(5)
            }
            background = ui.deckRipple(
                ui.make3DKeycap(COLOR_VOLT_GLASS_TOP, COLOR_VOLT_GLASS_BOTTOM, COLOR_VOLT_SHADOW, "#B8C2FF00", 5.5f, 2.5f),
            )
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(6))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        masterFaderRow.addView(masterMuteBtn)

        var masterVol = initialState.streams.firstOrNull()?.let { s ->
            MultiviewSessionReducer.stableIdentity(s)?.let { ui.viewModel.audioVolume(it) }
        } ?: 1f

        lateinit var masterFader: DjFaderView
        fun updateMasterAudioUi(vol: Float, updateFader: Boolean) {
            masterVol = vol.coerceIn(0f, 1f)
            if (updateFader) masterFader.setVolume(masterVol)
            masterPercentView.text = "${(masterVol * 100).roundToInt()}%"
            masterMuteBtn.setImageResource(
                if (masterVol > 0f) R.drawable.baseline_volume_up_black_24
                else R.drawable.baseline_volume_off_black_24,
            )
            masterMuteBtn.setColorFilter(Color.parseColor(if (masterVol > 0f) COLOR_VOLT else COLOR_CRIMSON))
        }

        masterFader = DjFaderView(
            context = ui.context,
            initialVolume = masterVol,
            isCompact = false,
            fillHex = COLOR_VOLT,
            thumbBorderHex = "#E4FF7A",
            thumbFillHex = "#172204",
            gripHex = "#65A30D",
            trackBorderHex = "#88C2FF00",
            majorTickHex = "#E4FF7A",
            minorTickHex = "#6684CC16",
            onDragStateChanged = ui.onHoldStateChanged,
        ) { newVol ->
            updateMasterAudioUi(newVol, updateFader = false)
            ui.stateProvider().streams.forEach { stream ->
                val id = MultiviewSessionReducer.stableIdentity(stream) ?: return@forEach
                ui.viewModel.setAudioVolume(id, newVol)
                cardVolumeUpdaters[id]?.invoke(newVol)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ui.dp(24), 1f)
        }
        updateMasterAudioUi(masterVol, updateFader = false)
        masterFaderRow.addView(masterFader)

        masterMuteBtn.setOnClickListener {
            val target = if (masterVol > 0f) 0f else ui.viewModel.defaultAudioVolume().takeIf { it > 0f } ?: 1f
            updateMasterAudioUi(target, updateFader = true)
            ui.stateProvider().streams.forEach { stream ->
                val id = MultiviewSessionReducer.stableIdentity(stream) ?: return@forEach
                ui.viewModel.setAudioVolume(id, target)
                cardVolumeUpdaters[id]?.invoke(target)
            }
        }
        val stepAllMasterBy: (Int) -> Unit = { deltaPct ->
            val curPct = (masterVol * 100f).roundToInt().coerceIn(0, 100)
            val nextPct = (curPct + deltaPct).coerceIn(0, 100)
            if (nextPct != curPct) {
                val target = nextPct / 100f
                updateMasterAudioUi(target, updateFader = true)
                ui.stateProvider().streams.forEach { stream ->
                    val id = MultiviewSessionReducer.stableIdentity(stream) ?: return@forEach
                    ui.viewModel.setAudioVolume(id, target)
                    cardVolumeUpdaters[id]?.invoke(target)
                }
            }
        }
        val mStepW = ui.dp(34)
        val mStepH = ui.dp(28)
        fun makeMasterStepBtn(symbol: String, desc: String): TextView = TextView(ui.context).apply {
            text = symbol
            textSize = 15.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F4FF99"))
            background = ui.deckRipple(
                ui.make3DKeycap(COLOR_VOLT_GLASS_TOP, COLOR_VOLT_GLASS_BOTTOM, COLOR_VOLT_SHADOW, COLOR_VOLT_STROKE, 5.5f, 2f),
            )
            ui.centerKeycapText(this, depthDp = 2f, sidePadDp = 0f)
            contentDescription = desc
        }
        val masterMinusBtn = makeMasterStepBtn("−", "Decrease all streams volume").apply {
            layoutParams = LinearLayout.LayoutParams(mStepW, mStepH).apply { marginEnd = ui.dp(3.5f) }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                stepAllMasterBy(-5)
            }
        }
        val masterPlusBtn = makeMasterStepBtn("+", "Increase all streams volume").apply {
            layoutParams = LinearLayout.LayoutParams(mStepW, mStepH)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                stepAllMasterBy(5)
            }
        }
        masterFaderRow.addView(masterPercentView)
        masterFaderRow.addView(masterMinusBtn)
        masterFaderRow.addView(masterPlusBtn)

        masterCard.addView(masterFaderRow)
        masterCard.addView(masterQualityRow)

        return MasterBusModule(
            card = masterCard,
            refreshPills = { refreshMasterPills(recomputeSelection = true) },
            updateAudioUi = ::updateMasterAudioUi,
            muteButton = masterMuteBtn,
            fader = masterFader,
            percentTextProvider = { "${(masterVol * 100).roundToInt()}%" },
            stepVolumeByTicks = { deltaSteps ->
                val curPct = (masterVol * 100f).roundToInt().coerceIn(0, 100)
                val nextPct = (curPct + deltaSteps * 5).coerceIn(0, 100)
                if (nextPct == curPct) {
                    false
                } else {
                    val target = nextPct / 100f
                    updateMasterAudioUi(target, updateFader = true)
                    ui.stateProvider().streams.forEach { stream ->
                        val id = MultiviewSessionReducer.stableIdentity(stream) ?: return@forEach
                        ui.viewModel.setAudioVolume(id, target)
                        cardVolumeUpdaters[id]?.invoke(target)
                    }
                    true
                }
            },
            activeQualityViewProvider = {
                masterPillViews.firstOrNull { (it.tag as? String) == selectedMasterQuality }
                    ?: masterPillViews.firstOrNull()
            },
            activeQualityLabelProvider = {
                if (selectedMasterQuality == ui.autoLabel) "Auto" else selectedMasterQuality
            },
            stepQualityByTicks = { deltaSteps ->
                val curIdx = masterQualities.indexOfFirst { it == selectedMasterQuality }.takeIf { it >= 0 } ?: 0
                val nextIdx = (curIdx + deltaSteps).coerceIn(0, masterQualities.lastIndex)
                if (nextIdx == curIdx) {
                    false
                } else {
                    masterPillViews.getOrNull(nextIdx)?.performClick()
                    true
                }
            },
        )
    }

    private class StreamCardKnobHandle(
        val identity: String,
        val index: Int,
        var accentColor: Int,
        val canReorder: Boolean,
        val dragBadge: TextView,
        val watchPill: TextView,
        val healthPill: TextView,
        val audioOnlyBtn: ImageView,
        val openBtn: ImageView,
        val removeBtn: TextView,
        val muteBtn: ImageButton,
        val fader: DjFaderView,
        val percentTextProvider: () -> String,
        val stepVolumeByTicks: (Int) -> Boolean,
        val directRemove: () -> Unit,
        val reorderBy: (Int) -> Boolean,
        val activeQualityViewProvider: () -> View?,
        val activeQualityLabelProvider: () -> String,
        val stepQualityByTicks: (Int) -> Boolean,
    )

    private fun populateStreamCards(
        ui: DeckUiContext,
        container: LinearLayout,
        cardPillUpdaters: MutableList<() -> Unit>,
        cardVolumeUpdaters: MutableMap<String, (Float) -> Unit>,
        healthUpdaters: MutableMap<String, (MultiviewLiveHealth?) -> Unit>,
        cardKnobHandles: MutableList<StreamCardKnobHandle>,
        onMasterRefresh: () -> Unit,
        onOpenNormalPlayer: (String) -> Unit,
        onDismissIfEmpty: () -> Unit,
        onCardsChanged: (KnobTargetId?) -> Unit,
        onPaletteUpdated: () -> Unit,
    ) {
        container.removeAllViews()
        cardPillUpdaters.clear()
        cardVolumeUpdaters.clear()
        healthUpdaters.clear()

        val streams = ui.stateProvider().streams.toList()
        // Use a 2-column grid for the centered OG landscape Stream Deck so all 4 streams fit cleanly.
        val useTwoColumns = ui.isLandscape && streams.size > 1
        val cardSlots = mutableListOf<StreamCardSlot>()
        if (useTwoColumns) {
            val rows = streams.chunked(2)
            rows.forEachIndexed { rowIdx, pair ->
                val rowContainer = LinearLayout(ui.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    clipChildren = false
                    clipToPadding = false
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (rowIdx < rows.lastIndex) bottomMargin = ui.dp(4.5f)
                    }
                }
                val firstCard = buildStreamCard(
                    ui = ui,
                    index = rowIdx * 2,
                    stream = pair[0],
                    isGridCell = true,
                    useTwoColumns = true,
                    totalCount = streams.size,
                    rowParent = rowContainer,
                    cardSlots = cardSlots,
                    cardPillUpdaters = cardPillUpdaters,
                    cardVolumeUpdaters = cardVolumeUpdaters,
                    healthUpdaters = healthUpdaters,
                    onMasterRefresh = onMasterRefresh,
                    cardKnobHandles = cardKnobHandles,
                    onOpenNormalPlayer = onOpenNormalPlayer,
                    onDismissIfEmpty = onDismissIfEmpty,
                    onCardsChanged = onCardsChanged,
                    onPaletteUpdated = onPaletteUpdated,
                ).apply {
                    (layoutParams as LinearLayout.LayoutParams).marginEnd = ui.dp(3.5f)
                }
                rowContainer.addView(firstCard)

                if (pair.size > 1) {
                    val secondCard = buildStreamCard(
                        ui = ui,
                        index = rowIdx * 2 + 1,
                        stream = pair[1],
                        isGridCell = true,
                        useTwoColumns = true,
                        totalCount = streams.size,
                        rowParent = rowContainer,
                        cardSlots = cardSlots,
                        cardPillUpdaters = cardPillUpdaters,
                        cardVolumeUpdaters = cardVolumeUpdaters,
                        healthUpdaters = healthUpdaters,
                        onMasterRefresh = onMasterRefresh,
                        cardKnobHandles = cardKnobHandles,
                        onOpenNormalPlayer = onOpenNormalPlayer,
                        onDismissIfEmpty = onDismissIfEmpty,
                        onCardsChanged = onCardsChanged,
                        onPaletteUpdated = onPaletteUpdated,
                    ).apply {
                        (layoutParams as LinearLayout.LayoutParams).marginStart = ui.dp(3.5f)
                    }
                    rowContainer.addView(secondCard)
                } else {
                    rowContainer.addView(View(ui.context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                            marginStart = ui.dp(3.5f)
                        }
                    })
                }
                container.addView(rowContainer)
            }
        } else {
            streams.forEachIndexed { index, stream ->
                container.addView(
                    buildStreamCard(
                        ui = ui,
                        index = index,
                        stream = stream,
                        isGridCell = false,
                        useTwoColumns = false,
                        totalCount = streams.size,
                        rowParent = null,
                        cardSlots = cardSlots,
                        cardPillUpdaters = cardPillUpdaters,
                        cardVolumeUpdaters = cardVolumeUpdaters,
                        healthUpdaters = healthUpdaters,
                        onMasterRefresh = onMasterRefresh,
                        cardKnobHandles = cardKnobHandles,
                        onOpenNormalPlayer = onOpenNormalPlayer,
                        onDismissIfEmpty = onDismissIfEmpty,
                        onCardsChanged = onCardsChanged,
                        onPaletteUpdated = onPaletteUpdated,
                    ),
                )
            }
        }

        val initialHealth = try {
            ui.healthProvider()
        } catch (_: Throwable) {
            emptyMap()
        }
        healthUpdaters.forEach { (id, updater) -> updater(initialHealth[id]) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildStreamCard(
        ui: DeckUiContext,
        index: Int,
        stream: Stream,
        isGridCell: Boolean,
        useTwoColumns: Boolean,
        totalCount: Int,
        rowParent: View?,
        cardSlots: MutableList<StreamCardSlot>,
        cardPillUpdaters: MutableList<() -> Unit>,
        cardVolumeUpdaters: MutableMap<String, (Float) -> Unit>,
        healthUpdaters: MutableMap<String, (MultiviewLiveHealth?) -> Unit>,
        cardKnobHandles: MutableList<StreamCardKnobHandle>,
        onMasterRefresh: () -> Unit,
        onOpenNormalPlayer: (String) -> Unit,
        onDismissIfEmpty: () -> Unit,
        onCardsChanged: (KnobTargetId?) -> Unit,
        onPaletteUpdated: () -> Unit,
    ): LinearLayout {
        val identity = MultiviewSessionReducer.stableIdentity(stream) ?: ""
        val seedKey = stream.channelLogin?.takeIf { it.isNotBlank() }
            ?: stream.channelName?.takeIf { it.isNotBlank() }
            ?: identity
        val initialBannerUrl = ui.viewModel.cachedBannerUrl(stream)
        var palette = StreamerPaletteCache.getCached(stream.channelImage, initialBannerUrl)
            ?: StreamerPaletteCache.fallback(seedKey)
        var vol = ui.viewModel.audioVolume(identity)
        var dropHighlighted = false
        fun blendRgb(@ColorInt color: Int, @ColorInt into: Int, ratio: Float): Int =
            ColorUtils.blendARGB(color, into, ratio)

        val card = LinearLayout(ui.context).apply {
            orientation = LinearLayout.VERTICAL
            val pSide = ui.dp(8f)
            val pVert = ui.dp(5f)
            setPadding(pSide, pVert, pSide, pVert)
            layoutParams = if (isGridCell) {
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            } else {
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    bottomMargin = ui.dp(if (index < totalCount - 1) 4 else 0)
                }
            }
        }

        fun applyCardBackground() {
            val radius = ui.dp(9).toFloat()
            val topTint = ColorUtils.setAlphaComponent(
                blendRgb(palette.primary, 0xFF0B0C16.toInt(), 0.48f),
                0x96,
            )
            val midCore = ColorUtils.setAlphaComponent(
                blendRgb(palette.primary, 0xFF070810.toInt(), 0.68f),
                0x88,
            )
            val bottomTint = ColorUtils.setAlphaComponent(
                blendRgb(palette.secondary, 0xFF090A14.toInt(), 0.52f),
                0x92,
            )
            val base = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(topTint, midCore, bottomTint),
            ).apply {
                cornerRadius = radius
                val strokeColor = when {
                    dropHighlighted -> Color.WHITE
                    vol > 0f -> ColorUtils.setAlphaComponent(palette.highlight, 0xE6)
                    else -> ColorUtils.setAlphaComponent(palette.primary, 0x99)
                }
                val strokeWidth = ui.dp(if (dropHighlighted) 2f else if (vol > 0f) 1.35f else 1.1f).coerceAtLeast(1)
                setStroke(strokeWidth, strokeColor)
            }
            val topSheen = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    ColorUtils.setAlphaComponent(palette.highlight, if (dropHighlighted) 0x4A else 0x36),
                    ColorUtils.setAlphaComponent(palette.secondary, 0x10),
                    Color.TRANSPARENT,
                ),
            ).apply {
                cornerRadius = (radius - ui.dp(1)).coerceAtLeast(0f)
            }
            val layer = LayerDrawable(arrayOf(base, topSheen)).apply {
                setLayerInset(1, ui.dp(1), ui.dp(1), ui.dp(1), ui.dp(1))
            }
            card.background = layer
        }
        applyCardBackground()

        // Row 1: #N (direct drag handle) + Avatar + Streamer Name + Watch/Drops Pill + FPS Pill + Health Pill + Open Player + 2-Tap Remove
        val row1 = LinearLayout(ui.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val dragBadge = TextView(ui.context).apply {
            text = if (totalCount > 1) "⋮#${index + 1}" else "#${index + 1}"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            minWidth = ui.dp(if (isGridCell) 31 else 36)
            minHeight = ui.dp(25)
            setPadding(ui.dp(5), ui.dp(2), ui.dp(6), ui.dp(2))
            contentDescription = "Drag #${index + 1} to reorder stream"
        }
        fun applyDragBadgeStyle() {
            dragBadge.setTextColor(palette.highlight)
            dragBadge.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    ColorUtils.setAlphaComponent(blendRgb(palette.primary, Color.BLACK, 0.72f), 0xCC),
                    ColorUtils.setAlphaComponent(blendRgb(palette.secondary, Color.BLACK, 0.80f), 0xD8),
                ),
            ).apply {
                cornerRadius = ui.dp(5).toFloat()
                setStroke(ui.dp(1), ColorUtils.setAlphaComponent(palette.highlight, 0xB8))
            }
        }
        applyDragBadgeStyle()
        run {
            val touchSlop = ViewConfiguration.get(ui.context).scaledTouchSlop.toFloat()
            var downRawX = 0f
            var downRawY = 0f
            var dragging = false
            var holdingDrag = false
            var hoveredIndex: Int? = null
            var slotRects: List<Pair<StreamCardSlot, Rect>> = emptyList()
            fun findHoveredSlot(rawX: Int, rawY: Int): StreamCardSlot? {
                slotRects.firstOrNull { (_, rect) -> rect.contains(rawX, rawY) }?.let { return it.first }
                return slotRects.minByOrNull { (_, rect) ->
                    val cx = rect.exactCenterX()
                    val cy = rect.exactCenterY()
                    hypot(rawX - cx, rawY - cy)
                }?.takeIf { (_, rect) ->
                    val maxDist = maxOf(rect.width(), rect.height()).toFloat()
                    hypot(rawX - rect.exactCenterX(), rawY - rect.exactCenterY()) <= maxDist
                }?.first
            }
            fun finishDrag(commit: Boolean) {
                dragBadge.isPressed = false
                dragBadge.parent?.requestDisallowInterceptTouchEvent(false)
                if (holdingDrag) {
                    holdingDrag = false
                    ui.onHoldStateChanged(false)
                }
                if (dragging) {
                    card.translationX = 0f
                    card.translationY = 0f
                    card.scaleX = 1f
                    card.scaleY = 1f
                    card.alpha = 1f
                    card.elevation = 0f
                    card.translationZ = 0f
                    rowParent?.translationZ = 0f
                    cardSlots.forEach { it.setDropHighlight(false) }
                    val target = hoveredIndex
                    dragging = false
                    hoveredIndex = null
                    slotRects = emptyList()
                    if (commit && target != null && target != index) {
                        ui.viewModel.reorder(identity, target)
                        onCardsChanged(null)
                    }
                }
            }
            dragBadge.setOnTouchListener { view, event ->
                if (totalCount <= 1) return@setOnTouchListener false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        if (!holdingDrag) {
                            holdingDrag = true
                            ui.onHoldStateChanged(true)
                        }
                        downRawX = event.rawX
                        downRawY = event.rawY
                        dragging = false
                        hoveredIndex = null
                        view.isPressed = true
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (!dragging && hypot(dx, dy) >= touchSlop) {
                            dragging = true
                            card.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            slotRects = cardSlots.map { slot ->
                                val loc = IntArray(2)
                                slot.card.getLocationOnScreen(loc)
                                slot to Rect(loc[0], loc[1], loc[0] + slot.card.width, loc[1] + slot.card.height)
                            }
                            rowParent?.translationZ = ui.dp(14).toFloat()
                            card.translationZ = ui.dp(14).toFloat()
                            card.animate().cancel()
                            card.scaleX = 1.03f
                            card.scaleY = 1.03f
                            card.alpha = 0.94f
                            card.elevation = ui.dp(12).toFloat()
                        }
                        if (dragging) {
                            card.translationX = if (useTwoColumns) dx else dx * 0.25f
                            card.translationY = dy
                            val nextHovered = findHoveredSlot(event.rawX.roundToInt(), event.rawY.roundToInt())?.index
                            if (nextHovered != hoveredIndex) {
                                hoveredIndex?.let { prev ->
                                    cardSlots.firstOrNull { it.index == prev }?.setDropHighlight(false)
                                }
                                hoveredIndex = nextHovered
                                if (nextHovered != null && nextHovered != index) {
                                    cardSlots.firstOrNull { it.index == nextHovered }?.setDropHighlight(true)
                                    card.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        finishDrag(commit = true)
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        finishDrag(commit = false)
                        true
                    }
                    else -> false
                }
            }
            dragBadge.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    finishDrag(commit = false)
                }
            })
        }
        row1.addView(dragBadge)

        val avSize = ui.dp(if (isGridCell) 19 else 20)
        val avatarFrame = FrameLayout(ui.context).apply {
            val pad = ui.dp(1.2f).coerceAtLeast(1)
            layoutParams = LinearLayout.LayoutParams(avSize + pad * 2, avSize + pad * 2).apply {
                marginStart = ui.dp(if (isGridCell) 4 else 5)
            }
            setPadding(pad, pad, pad, pad)
        }
        fun applyAvatarRingStyle() {
            avatarFrame.background = GradientDrawable().apply {
                setColor(Color.parseColor("#66070810"))
                cornerRadius = ui.dp(5).toFloat()
                setStroke(ui.dp(1.2f).coerceAtLeast(1), ColorUtils.setAlphaComponent(palette.highlight, 0xCC))
            }
        }
        applyAvatarRingStyle()
        val avatar = ImageView(ui.context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, ui.dp(4).toFloat())
                }
            }
            setImageResource(R.drawable.ic_person_placeholder)
        }
        try {
            loadStreamProfileImage(ui.context, avatar, stream)
        } catch (_: Throwable) {
        }
        avatarFrame.addView(avatar)
        row1.addView(avatarFrame)

        row1.addView(TextView(ui.context).apply {
            text = ui.displayName(stream)
            setTextColor(Color.WHITE)
            textSize = if (isGridCell) 11.5f else 12f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(6f, 0f, 1.5f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = ui.dp(if (isGridCell) 5 else 6)
                marginEnd = ui.dp(if (isGridCell) 3 else 4)
            }
        })

        val watchPill = TextView(ui.context).apply {
            textSize = if (isGridCell) 8f else 8.5f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            includeFontPadding = false
            setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = ui.dp(3.5f)
            }
            setOnClickListener {
                ui.viewModel.toggleDropsPriorityChannel(stream)
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                val latestHealth = try {
                    ui.healthProvider()
                } catch (_: Throwable) {
                    emptyMap()
                }
                healthUpdaters.forEach { (id, updater) -> updater(latestHealth[id]) }
                onMasterRefresh()
            }
        }
        row1.addView(watchPill)

        val fpsPill = TextView(ui.context).apply {
            textSize = if (isGridCell) 8f else 8.5f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            includeFontPadding = false
            setPadding(ui.dp(4), ui.dp(2), ui.dp(4), ui.dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = ui.dp(3.5f)
            }
            visibility = View.GONE
        }
        row1.addView(fpsPill)

        val healthPill = TextView(ui.context).apply {
            textSize = if (isGridCell) 8.5f else 9f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            includeFontPadding = false
            setPadding(ui.dp(if (isGridCell) 4 else 5), ui.dp(2), ui.dp(if (isGridCell) 4 else 5), ui.dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = ui.dp(if (isGridCell) 3.5f else 4f)
            }
            setOnClickListener {
                ui.viewModel.playbackCoordinator.seekToLive(identity)
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                text = "LIVE"
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                setTextColor(Color.parseColor("#5EEAD4"))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#7A04181E"))
                    cornerRadius = ui.dp(4.5f).toFloat()
                    setStroke(ui.dp(1), Color.parseColor("#9900E5FF"))
                }
            }
        }
        healthUpdaters[identity] = { health ->
            val credit = ui.viewModel.watchCreditStatus(stream)
            val isDropsTarget = credit?.isDropsPriority ?: ui.viewModel.isDropsPriorityChannel(stream)
            val isSignedInView = isDropsTarget || (credit?.isSignedInView ?: ui.viewModel.isSignedInMultiviewChannel(stream))
            val isGuestView = !isDropsTarget && !isSignedInView
            val (watchLabel, watchTextHex, watchStrokeHex, watchFillHex) = when (credit?.mode) {
                WatchCreditStatusMode.COUNTING -> when {
                    isDropsTarget -> arrayOf("✓★", "#4ADE80", "#CCC084FC", "#80051F10")
                    isSignedInView -> arrayOf("✓", "#4ADE80", "#9922C55E", "#80051F10")
                    else -> arrayOf("G✓", "#7DD3FC", "#8838BDF8", "#80061826")
                }
                WatchCreditStatusMode.STARTING, null -> when {
                    isDropsTarget -> arrayOf("~★", "#FCD34D", "#B3F59E0B", "#80221604")
                    isSignedInView -> arrayOf("~", "#FCD34D", "#B3F59E0B", "#80221604")
                    else -> arrayOf("G~", "#93C5FD", "#8838BDF8", "#80061826")
                }
                WatchCreditStatusMode.MISSING_STREAM_ID -> when {
                    isDropsTarget -> arrayOf("…★", "#FCD34D", "#B3F59E0B", "#80221604")
                    isSignedInView -> arrayOf("…", "#FCD34D", "#B3F59E0B", "#80221604")
                    else -> arrayOf("G…", "#93C5FD", "#8838BDF8", "#80061826")
                }
                WatchCreditStatusMode.PAUSED_CAP, WatchCreditStatusMode.PAUSED_USER, WatchCreditStatusMode.PAUSED_REWIND -> arrayOf(
                    when {
                        isDropsTarget -> "⏸★"
                        isGuestView -> "G⏸"
                        else -> "⏸"
                    },
                    "#94A3B8",
                    "#7764748B",
                    "#800E1322",
                )
                WatchCreditStatusMode.PING_FAILED, WatchCreditStatusMode.OFFLINE, WatchCreditStatusMode.NO_AUTH -> arrayOf(
                    when {
                        isDropsTarget -> "!★"
                        isGuestView -> "G!"
                        else -> "!"
                    },
                    "#FF7096",
                    "#CCFF2E63",
                    "#80260612",
                )
            }
            watchPill.text = watchLabel
            watchPill.contentDescription = when {
                credit?.mode == WatchCreditStatusMode.PAUSED_CAP ->
                    "Paused while other streams count. Tap to make this stream Drops priority."
                credit?.mode == WatchCreditStatusMode.COUNTING && isDropsTarget ->
                    "Twitch counting watch credit and Drops priority on your account. Tap to turn star off."
                credit?.mode == WatchCreditStatusMode.COUNTING && isSignedInView ->
                    "Twitch counting watch credit on your account. Tap to use for Drops."
                credit?.mode == WatchCreditStatusMode.COUNTING ->
                    "Guest view counting for this streamer. Tap to use for Drops."
                isGuestView ->
                    "Guest view slot. Tap to select stream for Drops priority."
                else ->
                    "Tap to select stream for Drops priority"
            }
            watchPill.setTextColor(Color.parseColor(watchTextHex))
            watchPill.background = GradientDrawable().apply {
                setColor(Color.parseColor(watchFillHex))
                cornerRadius = ui.dp(4.5f).toFloat()
                setStroke(ui.dp(1), Color.parseColor(watchStrokeHex))
            }

            val fps = health?.renderedFps
            if (fps == null) {
                fpsPill.visibility = View.GONE
            } else {
                fpsPill.visibility = View.VISIBLE
                fpsPill.text = "${fps}f"
                val targetFps = health.targetFps?.takeIf { it > 0 } ?: 60
                val ratio = fps.toFloat() / targetFps.toFloat()
                val (fpsTextHex, fpsStrokeHex, fpsFillHex) = when {
                    ratio >= 0.88f -> Triple("#4ADE80", "#9922C55E", "#80051F10")
                    ratio >= 0.65f -> Triple("#FCD34D", "#B3F59E0B", "#80221604")
                    else -> Triple("#FF7096", "#CCFF2E63", "#80260612")
                }
                fpsPill.setTextColor(Color.parseColor(fpsTextHex))
                fpsPill.background = GradientDrawable().apply {
                    setColor(Color.parseColor(fpsFillHex))
                    cornerRadius = ui.dp(4.5f).toFloat()
                    setStroke(ui.dp(1), Color.parseColor(fpsStrokeHex))
                }
            }
            val isRedAlert: Boolean
            val label: String
            val textHex: String
            val strokeHex: String
            val fillHex: String
            when {
                health == null -> {
                    isRedAlert = false
                    label = "--/--"
                    textHex = "#CBD5E1"
                    strokeHex = "#7764748B"
                    fillHex = "#800E1322"
                }
                health.isBuffering || health.liveOffsetSeconds >= 7 || (health.bufferSeconds == 0 && !health.isLiveReady) -> {
                    isRedAlert = true
                    label = if (health.isBuffering && health.liveOffsetSeconds <= 0) {
                        "BUF"
                    } else {
                        "${health.bufferSeconds}/${health.liveOffsetSeconds}s"
                    }
                    textHex = "#FF4D6D"
                    strokeHex = "#FFFF1E4D"
                    fillHex = "#C83B0512"
                }
                health.liveOffsetSeconds >= 5 || health.bufferSeconds <= 1 -> {
                    isRedAlert = false
                    val arrow = if (health.isDecreasing && health.bufferSeconds <= 1) "↓" else ""
                    label = "${health.bufferSeconds}$arrow/${health.liveOffsetSeconds}s"
                    textHex = "#FCD34D"
                    strokeHex = "#CCF59E0B"
                    fillHex = "#8C241604"
                }
                else -> {
                    isRedAlert = false
                    label = "${health.bufferSeconds}/${health.liveOffsetSeconds}s"
                    textHex = "#5EEAD4"
                    strokeHex = "#B300E5FF"
                    fillHex = "#8C041A22"
                }
            }
            healthPill.text = label
            healthPill.setTextColor(Color.parseColor(textHex))
            if (isRedAlert) {
                healthPill.setShadowLayer(ui.dp(7).toFloat(), 0f, 0f, Color.parseColor("#FFFF1E4D"))
            } else {
                healthPill.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            healthPill.background = GradientDrawable().apply {
                setColor(Color.parseColor(fillHex))
                cornerRadius = ui.dp(4.5f).toFloat()
                setStroke(ui.dp(if (isRedAlert) 1.5f else 1f), Color.parseColor(strokeHex))
            }
        }
        row1.addView(healthPill)

        val actionBtnW = ui.dp(if (isGridCell) 28 else 31)
        val actionBtnH = ui.dp(if (isGridCell) 27 else 28)

        lateinit var audioOnlyBtn: ImageView
        var refreshThisPillsRef: (() -> Unit)? = null
        audioOnlyBtn = ImageView(ui.context).apply {
            layoutParams = LinearLayout.LayoutParams(actionBtnW, actionBtnH).apply {
                marginEnd = ui.dp(if (isGridCell) 4 else 5)
            }
            setImageResource(R.drawable.ic_media_audio)
            setPadding(ui.dp(5.5f), ui.dp(4.5f), ui.dp(5.5f), ui.dp(6.5f))
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = ui.context.getString(R.string.audio_only)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                ui.viewModel.toggleAudioOnly(identity)
                refreshThisPillsRef?.invoke()
                onMasterRefresh()
            }
        }
        row1.addView(audioOnlyBtn)

        val openBtn = ImageView(ui.context).apply {
            layoutParams = LinearLayout.LayoutParams(actionBtnW, actionBtnH).apply {
                marginEnd = ui.dp(if (isGridCell) 4 else 5)
            }
            background = ui.deckRipple(
                ui.make3DKeycap(COLOR_UNSEL_GLASS_TOP, COLOR_UNSEL_GLASS_BOTTOM, COLOR_UNSEL_SHADOW, COLOR_UNSEL_STROKE, 5f, 2f),
            )
            setImageResource(R.drawable.ic_pref_fullscreen)
            setColorFilter(Color.parseColor("#F8FAFC"))
            setPadding(ui.dp(5.5f), ui.dp(4.5f), ui.dp(5.5f), ui.dp(6.5f))
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = ui.context.getString(R.string.multiview_open_player)
            setOnClickListener { onOpenNormalPlayer(identity) }
        }
        row1.addView(openBtn)

        var removeArmed = false
        lateinit var removeBtn: TextView
        val disarmRemoveRunnable = Runnable {
            if (!removeArmed || !removeBtn.isAttachedToWindow) return@Runnable
            removeArmed = false
            removeBtn.text = "✕"
            removeBtn.textSize = if (isGridCell) 11.5f else 12.5f
            removeBtn.setTextColor(Color.parseColor("#FF7096"))
            removeBtn.background = ui.deckRipple(
                ui.make3DKeycap(COLOR_CRIMSON_GLASS_TOP, COLOR_CRIMSON_GLASS_BOTTOM, COLOR_CRIMSON_SHADOW, COLOR_CRIMSON_STROKE, 5f, 2f),
            )
            removeBtn.layoutParams = (removeBtn.layoutParams as LinearLayout.LayoutParams).apply {
                width = actionBtnW
            }
            ui.centerKeycapText(removeBtn, depthDp = 2f, sidePadDp = 0f)
            removeBtn.requestLayout()
        }
        removeBtn = TextView(ui.context).apply {
            text = "✕"
            textSize = if (isGridCell) 11.5f else 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#FF7096"))
            layoutParams = LinearLayout.LayoutParams(actionBtnW, actionBtnH)
            background = ui.deckRipple(
                ui.make3DKeycap(COLOR_CRIMSON_GLASS_TOP, COLOR_CRIMSON_GLASS_BOTTOM, COLOR_CRIMSON_SHADOW, COLOR_CRIMSON_STROKE, 5f, 2f),
            )
            ui.centerKeycapText(this, depthDp = 2f, sidePadDp = 0f)
            contentDescription = ui.context.getString(R.string.multiview_remove_stream)
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    ui.uiHandler.removeCallbacks(disarmRemoveRunnable)
                    removeArmed = false
                }
            })
            setOnClickListener {
                if (!removeArmed) {
                    removeArmed = true
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    text = "DEL?"
                    textSize = if (isGridCell) 8.5f else 9f
                    setTextColor(Color.WHITE)
                    background = ui.deckRipple(
                        ui.make3DKeycap("#FF991B3C", "#FF5E0D22", COLOR_CRIMSON_SHADOW, "#FFFF7096", 5f, 2f),
                    )
                    layoutParams = (layoutParams as LinearLayout.LayoutParams).apply {
                        width = ui.dp(if (isGridCell) 35 else 39)
                    }
                    ui.centerKeycapText(this, depthDp = 2f, sidePadDp = 2f)
                    requestLayout()
                    ui.uiHandler.removeCallbacks(disarmRemoveRunnable)
                    ui.uiHandler.postDelayed(disarmRemoveRunnable, 2_500L)
                } else {
                    ui.uiHandler.removeCallbacks(disarmRemoveRunnable)
                    removeArmed = false
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    ui.viewModel.remove(identity)
                    if (ui.stateProvider().streams.isEmpty()) {
                        onDismissIfEmpty()
                    } else {
                        onCardsChanged(null)
                    }
                }
            }
        }
        row1.addView(removeBtn)
        card.addView(row1)

        // Row 2: Mute + % + Cyber DJ Fader + [−] + [+]
        val row2 = LinearLayout(ui.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = ui.dp(4.5f)
                bottomMargin = ui.dp(3.5f)
            }
        }

        val muteBtnSize = ui.dp(if (isGridCell) 26 else 28)
        val muteBtn = ImageButton(ui.context).apply {
            layoutParams = LinearLayout.LayoutParams(muteBtnSize, muteBtnSize).apply {
                marginEnd = ui.dp(if (isGridCell) 3 else 4)
            }
            setPadding(ui.dp(4f), ui.dp(3.5f), ui.dp(4f), ui.dp(5.5f))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        row2.addView(muteBtn)

        val percentView = TextView(ui.context).apply {
            textSize = if (isGridCell) 8.8f else 9.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ui.dp(if (isGridCell) 28 else 32), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = ui.dp(if (isGridCell) 3 else 4)
            }
        }

        val stepBtnW = ui.dp(if (isGridCell) 36 else 40)
        val stepBtnH = ui.dp(if (isGridCell) 30 else 32)
        fun makeStepButton(symbol: String): TextView = TextView(ui.context).apply {
            text = symbol
            textSize = if (isGridCell) 15f else 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            ui.centerKeycapText(this, depthDp = 2f, sidePadDp = 0f)
        }
        val minusBtn = makeStepButton("−").apply {
            layoutParams = LinearLayout.LayoutParams(stepBtnW, stepBtnH).apply {
                marginEnd = ui.dp(4)
            }
            contentDescription = "Decrease ${ui.displayName(stream)} volume by 1%"
        }
        val plusBtn = makeStepButton("+").apply {
            layoutParams = LinearLayout.LayoutParams(stepBtnW, stepBtnH)
            contentDescription = "Increase ${ui.displayName(stream)} volume by 1%"
        }

        lateinit var fader: DjFaderView
        fun renderMuteButtonStyle() {
            if (vol > 0f) {
                muteBtn.background = ui.deckRipple(
                    ui.make3DKeycapInt(
                        topColor = ColorUtils.setAlphaComponent(blendRgb(palette.primary, Color.BLACK, 0.56f), 0xE6),
                        bottomColor = ColorUtils.setAlphaComponent(blendRgb(palette.secondary, Color.BLACK, 0.72f), 0xF0),
                        shadowColor = Color.parseColor("#080212"),
                        strokeColor = palette.highlight,
                        cornerRadiusDp = 5f,
                        shadowDepthDp = 2f,
                    ),
                )
            } else {
                muteBtn.background = ui.deckRipple(
                    ui.make3DKeycap(COLOR_UNSEL_GLASS_TOP, COLOR_UNSEL_GLASS_BOTTOM, COLOR_UNSEL_SHADOW, COLOR_UNSEL_STROKE, 5f, 2f),
                )
            }
        }
        fun renderCardAudio(newVol: Float, updateFader: Boolean) {
            vol = newVol.coerceIn(0f, 1f)
            if (updateFader) fader.setVolume(vol)
            percentView.text = "${(vol * 100).roundToInt()}%"
            percentView.setTextColor(if (vol > 0f) palette.highlight else Color.parseColor("#CBD5E1"))
            muteBtn.setImageResource(
                if (vol > 0f) R.drawable.baseline_volume_up_black_24
                else R.drawable.baseline_volume_off_black_24,
            )
            muteBtn.setColorFilter(if (vol > 0f) palette.highlight else Color.parseColor(COLOR_CRIMSON))
            renderMuteButtonStyle()
            val stepStroke = if (vol > 0f) ColorUtils.setAlphaComponent(palette.highlight, 0xB8) else Color.parseColor(COLOR_UNSEL_STROKE)
            val stepTop = if (vol > 0f) ColorUtils.setAlphaComponent(blendRgb(palette.primary, Color.BLACK, 0.62f), 0xE0) else Color.parseColor(COLOR_UNSEL_GLASS_TOP)
            val stepBottom = if (vol > 0f) ColorUtils.setAlphaComponent(blendRgb(palette.secondary, Color.BLACK, 0.76f), 0xEB) else Color.parseColor(COLOR_UNSEL_GLASS_BOTTOM)
            val stepShadow = Color.parseColor(COLOR_UNSEL_SHADOW)
            minusBtn.background = ui.deckRipple(ui.make3DKeycapInt(stepTop, stepBottom, stepShadow, stepStroke, 5.5f, 2f))
            plusBtn.background = ui.deckRipple(ui.make3DKeycapInt(stepTop, stepBottom, stepShadow, stepStroke, 5.5f, 2f))
            applyCardBackground()
        }

        fader = DjFaderView(
            ui.context,
            vol,
            isCompact = isGridCell,
            onDragStateChanged = ui.onHoldStateChanged,
        ) { newVol ->
            ui.viewModel.setAudioVolume(identity, newVol)
            renderCardAudio(newVol, updateFader = false)
        }.apply {
            setAccentPalette(palette.primary, palette.secondary, palette.highlight)
            layoutParams = LinearLayout.LayoutParams(0, ui.dp(23), 1f).apply {
                marginEnd = ui.dp(4)
            }
        }
        renderCardAudio(vol, updateFader = false)
        cardVolumeUpdaters[identity] = { newVol -> renderCardAudio(newVol, updateFader = true) }

        muteBtn.setOnClickListener {
            val target = if (vol > 0f) 0f else ui.viewModel.defaultAudioVolume().takeIf { it > 0f } ?: 1f
            ui.viewModel.setAudioVolume(identity, target)
            renderCardAudio(target, updateFader = true)
        }

        fun stepVolumeBy(deltaPercent: Int) {
            val currentPct = (vol * 100f).roundToInt().coerceIn(0, 100)
            val nextPct = (currentPct + deltaPercent).coerceIn(0, 100)
            if (nextPct == currentPct) return
            val target = nextPct / 100f
            ui.viewModel.setAudioVolume(identity, target)
            renderCardAudio(target, updateFader = true)
        }

        fun installHoldStepListener(button: TextView, deltaPercent: Int) {
            var repeatRunnable: Runnable? = null
            var isHolding = false
            fun stopHold() {
                repeatRunnable?.let(ui.uiHandler::removeCallbacks)
                repeatRunnable = null
                button.isPressed = false
                button.parent?.requestDisallowInterceptTouchEvent(false)
                if (isHolding) {
                    isHolding = false
                    ui.onHoldStateChanged(false)
                }
            }
            button.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        button.isPressed = true
                        isHolding = true
                        ui.onHoldStateChanged(true)
                        button.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        stepVolumeBy(deltaPercent)
                        val r = object : Runnable {
                            override fun run() {
                                if (!isHolding || !button.isAttachedToWindow) return
                                stepVolumeBy(deltaPercent)
                                ui.uiHandler.postDelayed(this, STEP_HOLD_REPEAT_MS)
                            }
                        }
                        repeatRunnable = r
                        ui.uiHandler.postDelayed(r, STEP_HOLD_INITIAL_DELAY_MS)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        stopHold()
                        true
                    }
                    else -> false
                }
            }
            button.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    stopHold()
                }
            })
        }

        installHoldStepListener(minusBtn, -1)
        installHoldStepListener(plusBtn, +1)

        row2.addView(percentView)
        row2.addView(fader)
        row2.addView(minusBtn)
        row2.addView(plusBtn)
        card.addView(row2)

        // Row 3: Transparent 3D glass quality pills
        val row3 = LinearLayout(ui.context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        val pillViews = mutableListOf<TextView>()
        fun refreshThisPills() {
            val state = ui.stateProvider()
            val overrideQuality = state.qualityOverrides[identity]
            val isAudioOnly = MultiviewQualityPolicy.isAudioOnlyOverride(overrideQuality)
            audioOnlyBtn.background = ui.deckRipple(
                if (isAudioOnly) {
                    ui.make3DKeycapInt(
                        topColor = ColorUtils.setAlphaComponent(blendRgb(palette.primary, Color.BLACK, 0.50f), 0xEB),
                        bottomColor = ColorUtils.setAlphaComponent(blendRgb(palette.secondary, Color.BLACK, 0.68f), 0xF2),
                        shadowColor = Color.parseColor(COLOR_PURPLE_SHADOW),
                        strokeColor = palette.highlight,
                        cornerRadiusDp = 5f,
                        shadowDepthDp = 2f,
                    )
                } else {
                    ui.make3DKeycap(COLOR_UNSEL_GLASS_TOP, COLOR_UNSEL_GLASS_BOTTOM, COLOR_UNSEL_SHADOW, COLOR_UNSEL_STROKE, 5f, 2f)
                },
            )
            audioOnlyBtn.setColorFilter(Color.parseColor(if (isAudioOnly) "#FFFFFF" else "#CBD5E1"))

            val activePlaying = ui.playbackProvider()[identity]?.qualityLabel.orEmpty()
            val targetMatch = when {
                overrideQuality != null -> overrideQuality
                activePlaying.isNotBlank() -> activePlaying
                else -> ui.autoLabel
            }

            pillViews.forEach { pill ->
                val pTag = pill.tag as? String ?: ""
                val isSelected = !isAudioOnly && when {
                    pTag == ui.autoLabel && overrideQuality == null && activePlaying.isBlank() -> true
                    pTag == ui.autoLabel && overrideQuality == null && activePlaying.equals("AUTO", ignoreCase = true) -> true
                    pTag != ui.autoLabel && targetMatch.contains(pTag, ignoreCase = true) -> true
                    else -> false
                }
                val bg = if (isSelected) {
                    ui.make3DKeycapInt(
                        topColor = ColorUtils.setAlphaComponent(blendRgb(palette.primary, Color.BLACK, 0.50f), 0xEB),
                        bottomColor = ColorUtils.setAlphaComponent(blendRgb(palette.secondary, Color.BLACK, 0.68f), 0xF2),
                        shadowColor = Color.parseColor(COLOR_PURPLE_SHADOW),
                        strokeColor = palette.highlight,
                        cornerRadiusDp = 4.5f,
                        shadowDepthDp = 2.2f,
                    )
                } else {
                    ui.make3DKeycap(
                        topColorHex = COLOR_UNSEL_GLASS_TOP,
                        bottomColorHex = COLOR_UNSEL_GLASS_BOTTOM,
                        shadowColorHex = COLOR_UNSEL_SHADOW,
                        strokeColorHex = COLOR_UNSEL_STROKE,
                        cornerRadiusDp = 4.5f,
                        shadowDepthDp = 2.2f,
                    )
                }
                pill.background = ui.deckRipple(bg)
                pill.setTextColor(if (isSelected) Color.WHITE else Color.parseColor(COLOR_UNSEL_TEXT))
                ui.centerKeycapText(pill, depthDp = 2.2f, sidePadDp = 1f)
            }
        }
        refreshThisPillsRef = ::refreshThisPills
        cardPillUpdaters.add(::refreshThisPills)

        val displayQualities = listOf(ui.autoLabel) + STANDARD_QUALITIES
        displayQualities.forEachIndexed { qIdx, qual ->
            val pill = TextView(ui.context).apply {
                tag = qual
                text = if (qual == ui.autoLabel) "Auto" else qual
                maxLines = 1
                typeface = Typeface.DEFAULT_BOLD
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                    this,
                    7,
                    if (isGridCell) 9 else 10,
                    1,
                    TypedValue.COMPLEX_UNIT_SP,
                )
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ui.dp(if (isGridCell) 23 else 24),
                    1f,
                ).apply {
                    if (qIdx < displayQualities.lastIndex) marginEnd = ui.dp(3)
                }
                setOnClickListener {
                    val available = ui.playbackProvider()[identity]?.availableQualities.orEmpty()
                    val match = if (qual == ui.autoLabel) {
                        null
                    } else {
                        available.firstOrNull { it.contains(qual, ignoreCase = true) } ?: qual
                    }
                    ui.viewModel.setQualityOverride(identity, match)
                    refreshThisPills()
                    onMasterRefresh()
                }
            }
            pillViews.add(pill)
            row3.addView(pill)
        }
        refreshThisPills()
        card.addView(row3)

        cardSlots += StreamCardSlot(
            index = index,
            identity = identity,
            card = card,
            rowParent = rowParent,
            setDropHighlight = { highlighted ->
                if (dropHighlighted != highlighted) {
                    dropHighlighted = highlighted
                    card.alpha = if (highlighted) 0.80f else 1f
                    applyCardBackground()
                }
            },
        )

        fun resolveSelectedQualityIndex(): Int {
            val state = ui.stateProvider()
            val overrideQuality = state.qualityOverrides[identity]
            val isAudioOnly = MultiviewQualityPolicy.isAudioOnlyOverride(overrideQuality)
            if (isAudioOnly) return -1
            val activePlaying = ui.playbackProvider()[identity]?.qualityLabel.orEmpty()
            val targetMatch = when {
                overrideQuality != null -> overrideQuality
                activePlaying.isNotBlank() -> activePlaying
                else -> ui.autoLabel
            }
            return displayQualities.indexOfFirst { pTag ->
                when {
                    pTag == ui.autoLabel && overrideQuality == null && activePlaying.isBlank() -> true
                    pTag == ui.autoLabel && overrideQuality == null && activePlaying.equals("AUTO", ignoreCase = true) -> true
                    pTag != ui.autoLabel && targetMatch.contains(pTag, ignoreCase = true) -> true
                    else -> false
                }
            }
        }

        val knobHandle = StreamCardKnobHandle(
            identity = identity,
            index = index,
            accentColor = palette.highlight,
            canReorder = totalCount > 1,
            dragBadge = dragBadge,
            watchPill = watchPill,
            healthPill = healthPill,
            audioOnlyBtn = audioOnlyBtn,
            openBtn = openBtn,
            removeBtn = removeBtn,
            muteBtn = muteBtn,
            fader = fader,
            percentTextProvider = { "${(vol * 100).roundToInt()}%" },
            stepVolumeByTicks = { deltaSteps ->
                val curPct = (vol * 100f).roundToInt().coerceIn(0, 100)
                val nextPct = (curPct + deltaSteps * 5).coerceIn(0, 100)
                if (nextPct == curPct) {
                    false
                } else {
                    val target = nextPct / 100f
                    ui.viewModel.setAudioVolume(identity, target)
                    renderCardAudio(target, updateFader = true)
                    true
                }
            },
            directRemove = {
                ui.uiHandler.removeCallbacks(disarmRemoveRunnable)
                removeArmed = false
                ui.viewModel.remove(identity)
                if (ui.stateProvider().streams.isEmpty()) {
                    onDismissIfEmpty()
                } else {
                    onCardsChanged(null)
                }
            },
            reorderBy = { deltaSteps ->
                if (totalCount <= 1 || deltaSteps == 0) {
                    false
                } else {
                    val targetIdx = (index + deltaSteps).coerceIn(0, totalCount - 1)
                    if (targetIdx == index) {
                        false
                    } else {
                        ui.viewModel.reorder(identity, targetIdx)
                        onCardsChanged(KnobTargetId.StreamReorder(identity))
                        true
                    }
                }
            },
            activeQualityViewProvider = {
                val selIdx = resolveSelectedQualityIndex()
                when {
                    selIdx >= 0 -> pillViews.getOrNull(selIdx)
                    else -> pillViews.firstOrNull()
                }
            },
            activeQualityLabelProvider = {
                val selIdx = resolveSelectedQualityIndex()
                if (selIdx < 0) {
                    "AUDIO"
                } else {
                    val q = displayQualities[selIdx]
                    if (q == ui.autoLabel) "Auto" else q
                }
            },
            stepQualityByTicks = { deltaSteps ->
                val curIdx = resolveSelectedQualityIndex().let { if (it >= 0) it else 0 }
                val nextIdx = (curIdx + deltaSteps).coerceIn(0, displayQualities.lastIndex)
                if (nextIdx == curIdx && resolveSelectedQualityIndex() >= 0) {
                    false
                } else {
                    pillViews.getOrNull(nextIdx)?.performClick()
                    true
                }
            },
        )
        cardKnobHandles += knobHandle

        val imageUrl = stream.channelImage
        val needsBannerResolve = !ui.viewModel.hasResolvedBanner(stream)
        val cachedBannerPalette = StreamerPaletteCache.getCached(imageUrl, initialBannerUrl)
        val hasLookupSource = !imageUrl.isNullOrBlank() ||
            !stream.channelLogin.isNullOrBlank() ||
            !stream.channelId.isNullOrBlank()
        if ((needsBannerResolve || cachedBannerPalette == null) && hasLookupSource) {
            ui.overlayScope.launch {
                val bannerUrl = if (needsBannerResolve) {
                    ui.viewModel.resolveChannelBannerUrl(stream)
                } else {
                    initialBannerUrl
                }
                if (!card.isAttachedToWindow) return@launch
                val extracted = StreamerPaletteCache.loadOrExtract(
                    context = ui.context,
                    avatarUrl = imageUrl,
                    bannerUrl = bannerUrl,
                    seedKey = seedKey,
                )
                if (!card.isAttachedToWindow) return@launch
                if (extracted != palette) {
                    palette = extracted
                    knobHandle.accentColor = palette.highlight
                    fader.setAccentPalette(palette.primary, palette.secondary, palette.highlight)
                    applyDragBadgeStyle()
                    applyAvatarRingStyle()
                    renderCardAudio(vol, updateFader = false)
                    refreshThisPills()
                    onPaletteUpdated()
                }
            }
        }

        return card
    }

    private class MacroDeckModule(
        val card: LinearLayout,
        val muteAllButton: TextView,
        val equalizeButton: TextView,
        val soloActiveButton: TextView,
        val removeAllButton: TextView,
    )

    private fun buildMacroDeck(
        ui: DeckUiContext,
        onAfterMacro: (Float) -> Unit,
        onDismiss: () -> Unit,
    ): MacroDeckModule {
        val bottomMacros = LinearLayout(ui.context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(ui.dp(4f), ui.dp(4f), ui.dp(4f), ui.dp(4f))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#4D090A14"))
                cornerRadius = ui.dp(10).toFloat()
                setStroke(ui.dp(1.1f).coerceAtLeast(1), Color.parseColor("#886D28D9"))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = ui.dp(4.5f)
            }
        }

        fun createMacroBtn(
            label: String,
            topHex: String,
            bottomHex: String,
            shadowHex: String,
            strokeHex: String,
            textHex: String,
            onClick: () -> Unit,
        ): TextView = TextView(ui.context).apply {
            text = label
            maxLines = 1
            typeface = Typeface.DEFAULT_BOLD
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                this,
                8,
                if (ui.isLandscape) 11 else 10,
                1,
                TypedValue.COMPLEX_UNIT_SP,
            )
            setTextColor(Color.parseColor(textHex))
            background = ui.deckRipple(ui.make3DKeycap(topHex, bottomHex, shadowHex, strokeHex, 6.5f, 3f))
            ui.centerKeycapText(this, depthDp = 3f, sidePadDp = 4f)
            layoutParams = LinearLayout.LayoutParams(
                0,
                ui.dp(if (ui.isLandscape) 29 else 32),
                1f,
            ).apply {
                marginStart = ui.dp(2.5f)
                marginEnd = ui.dp(2.5f)
            }
            setOnClickListener {
                onClick()
                val firstVol = ui.stateProvider().streams.firstOrNull()?.let { s ->
                    MultiviewSessionReducer.stableIdentity(s)?.let { ui.viewModel.audioVolume(it) }
                } ?: 0f
                onAfterMacro(firstVol)
            }
        }

        val muteAllBtn = createMacroBtn("MUTE ALL", COLOR_CRIMSON_GLASS_TOP, COLOR_CRIMSON_GLASS_BOTTOM, COLOR_CRIMSON_SHADOW, COLOR_CRIMSON_STROKE, "#FF7096") {
            ui.stateProvider().streams.forEach { stream ->
                MultiviewSessionReducer.stableIdentity(stream)?.let { id ->
                    ui.viewModel.setAudioVolume(id, 0f)
                }
            }
        }
        val equalizeBtn = createMacroBtn("EQUALIZE", COLOR_PURPLE_GLASS_TOP, COLOR_PURPLE_GLASS_BOTTOM, COLOR_PURPLE_SHADOW, COLOR_PURPLE_STROKE, "#E2C6FF") {
            val streams = ui.stateProvider().streams
            val equalVol = (1.0f / streams.size.coerceAtLeast(1)).coerceIn(0.15f, 1f)
            streams.forEach { stream ->
                MultiviewSessionReducer.stableIdentity(stream)?.let { id ->
                    ui.viewModel.setAudioVolume(id, equalVol)
                }
            }
        }
        val soloActiveBtn = createMacroBtn("SOLO ACTIVE", COLOR_CYAN_GLASS_TOP, COLOR_CYAN_GLASS_BOTTOM, COLOR_CYAN_SHADOW, COLOR_CYAN_STROKE, "#7CEEFF") {
            val state = ui.stateProvider()
            val active = state.activeIdentity
                ?: state.streams.firstOrNull()?.let { MultiviewSessionReducer.stableIdentity(it) }
            state.streams.forEach { stream ->
                MultiviewSessionReducer.stableIdentity(stream)?.let { id ->
                    ui.viewModel.setAudioVolume(id, if (id == active) 1f else 0f)
                }
            }
        }
        val removeAllBtn = createMacroBtn("REMOVE ALL", COLOR_AMBER_GLASS_TOP, COLOR_AMBER_GLASS_BOTTOM, COLOR_AMBER_SHADOW, COLOR_AMBER_STROKE, "#FF9666") {
            ui.stateProvider().streams.toList().forEach { stream ->
                MultiviewSessionReducer.stableIdentity(stream)?.let { id ->
                    ui.viewModel.remove(id)
                }
            }
            onDismiss()
        }

        val rowTop = LinearLayout(ui.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = ui.dp(3.5f)
            }
        }
        val rowBottom = LinearLayout(ui.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        rowTop.addView(muteAllBtn)
        rowTop.addView(equalizeBtn)
        rowBottom.addView(soloActiveBtn)
        rowBottom.addView(removeAllBtn)
        bottomMacros.addView(rowTop)
        bottomMacros.addView(rowBottom)
        return MacroDeckModule(bottomMacros, muteAllBtn, equalizeBtn, soloActiveBtn, removeAllBtn)
    }

    private fun createTouchInterceptWrapper(
        context: Context,
        chassis: View,
        knobView: RotaryKnobView?,
        toolbarView: View,
        toggleButton: View,
        onInteraction: () -> Unit,
        onDismissImmediate: () -> Unit,
        onDismissDeferred: (View) -> Unit,
    ): FrameLayout {
        fun isPointInsideView(view: View, rawX: Int, rawY: Int): Boolean {
            if (!view.isShown || view.width <= 0 || view.height <= 0) return false
            val loc = IntArray(2)
            view.getLocationOnScreen(loc)
            return rawX in loc[0] until (loc[0] + view.width) &&
                rawY in loc[1] until (loc[1] + view.height)
        }

        return object : FrameLayout(context) {
            private var touchStartedInsideChassis = false
            private var isDismissing = false

            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (isDismissing) return false
                val rawX = ev.rawX.roundToInt()
                val rawY = ev.rawY.roundToInt()
                val insideChassis = isPointInsideView(chassis, rawX, rawY) || (knobView?.containsRawPoint(rawX, rawY) == true)

                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        touchStartedInsideChassis = insideChassis
                        if (insideChassis) {
                            onInteraction()
                            return super.dispatchTouchEvent(ev)
                        }
                        if (isPointInsideView(toggleButton, rawX, rawY)) {
                            isDismissing = true
                            onDismissImmediate()
                            return true
                        }
                        if (toolbarView.isShown && isPointInsideView(toolbarView, rawX, rawY)) {
                            isDismissing = true
                            onDismissDeferred(this)
                            return false
                        }
                        isDismissing = true
                        onDismissImmediate()
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (touchStartedInsideChassis) {
                            onInteraction()
                            return super.dispatchTouchEvent(ev)
                        }
                        return false
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val wasInside = touchStartedInsideChassis
                        touchStartedInsideChassis = false
                        if (wasInside) {
                            onInteraction()
                            return super.dispatchTouchEvent(ev)
                        }
                        return false
                    }
                }
                return if (touchStartedInsideChassis) super.dispatchTouchEvent(ev) else false
            }
        }
    }
}

class DjFaderView(
    context: Context,
    initialVolume: Float,
    private val isCompact: Boolean = false,
    fillHex: String = "#A855F7",
    thumbBorderHex: String = "#C084FC",
    thumbFillHex: String = "#1D1036",
    gripHex: String = "#7E22CE",
    trackBorderHex: String = "#776D28D9",
    majorTickHex: String = "#C2FF00",
    minorTickHex: String = "#6664748B",
    private val onDragStateChanged: ((Boolean) -> Unit)? = null,
    private val onVolumeChanged: (Float) -> Unit,
) : View(context) {

    private var volume: Float = initialVolume.coerceIn(0f, 1f)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5905050B")
        style = Paint.Style.FILL
    }
    private var fillStartColor: Int = Color.parseColor(fillHex)
    private var fillEndColor: Int = Color.parseColor(fillHex)
    private var useGradientFill: Boolean = false
    private val trackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = fillStartColor
        style = Paint.Style.FILL
    }

    fun setAccentPalette(@ColorInt primary: Int, @ColorInt secondary: Int, @ColorInt highlight: Int) {
        fillStartColor = primary
        fillEndColor = secondary
        useGradientFill = true
        trackFillPaint.color = primary
        capBorderPaint.color = highlight
        capBodyPaint.color = ColorUtils.blendARGB(primary, Color.BLACK, 0.72f)
        knobGripPaint.color = primary
        trackBorderPaint.color = ColorUtils.setAlphaComponent(primary, 0xB3)
        majorTickPaint.color = highlight
        minorTickPaint.color = ColorUtils.setAlphaComponent(secondary, 0x99)
        updateFillShader()
        invalidate()
    }

    private fun updateFillShader() {
        if (!useGradientFill || width <= 0) {
            trackFillPaint.shader = null
            return
        }
        val pad = capWidth / 2f + dpToPx(if (isCompact) 3f else 4f)
        val trackW = (width.toFloat() - pad * 2f).coerceAtLeast(1f)
        trackFillPaint.shader = LinearGradient(
            pad,
            0f,
            pad + trackW,
            0f,
            fillStartColor,
            fillEndColor,
            Shader.TileMode.CLAMP,
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateFillShader()
    }
    private val trackBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor(trackBorderHex)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor(majorTickHex)
        strokeWidth = if (isCompact) 2f else 2.5f
    }
    private val minorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor(minorTickHex)
        strokeWidth = if (isCompact) 1.2f else 1.5f
    }
    private val knobShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B0000000")
        style = Paint.Style.FILL
    }
    private val capBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor(thumbFillHex)
        style = Paint.Style.FILL
    }
    private val capBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor(thumbBorderHex)
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
    }
    private val knobGripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor(gripHex)
        strokeWidth = 1.4f
    }
    private val capGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = if (isCompact) 2.2f else 3f
    }

    private val capWidth = dpToPx(if (isCompact) 15f else 18f)
    private val capHeight = dpToPx(if (isCompact) 18f else 22f)
    private val capRadius = dpToPx(if (isCompact) 3f else 4f)

    private fun dpToPx(dp: Float): Float = dp * resources.displayMetrics.density

    fun setVolume(newVol: Float) {
        volume = newVol.coerceIn(0f, 1f)
        invalidate()
    }

    fun getVolume(): Float = volume

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultH = dpToPx(if (isCompact) 20f else 24f).toInt()
        val h = resolveSize(defaultH, heightMeasureSpec)
        val w = getDefaultSize(suggestedMinimumWidth, widthMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = capWidth / 2f + dpToPx(if (isCompact) 3f else 4f)
        val trackW = w - (pad * 2f)
        if (trackW <= 0f) return

        val centerY = h / 2f + dpToPx(2f)
        val trackHalfH = dpToPx(if (isCompact) 2.2f else 2.8f)
        val trackTop = centerY - trackHalfH
        val trackBottom = centerY + trackHalfH
        val trackRadius = trackHalfH

        val tickBottom = trackTop - dpToPx(2f)
        val tickTopMajor = tickBottom - dpToPx(if (isCompact) 4.5f else 5.5f)
        val tickTopMinor = tickBottom - dpToPx(if (isCompact) 2.8f else 3.2f)
        for (i in 0..20) {
            val tickX = pad + (trackW * (i / 20f))
            val isMajor = i == 0 || i == 10 || i == 20
            canvas.drawLine(
                tickX,
                if (isMajor) tickTopMajor else tickTopMinor,
                tickX,
                tickBottom,
                if (isMajor) majorTickPaint else minorTickPaint,
            )
        }

        val trackRect = RectF(pad, trackTop, pad + trackW, trackBottom)
        canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackPaint)

        val knobCenterX = pad + (trackW * volume)
        if (knobCenterX > pad + 1f) {
            val fillRect = RectF(pad, trackTop, knobCenterX, trackBottom)
            canvas.drawRoundRect(fillRect, trackRadius, trackRadius, trackFillPaint)
        }
        canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackBorderPaint)

        val knobLeft = knobCenterX - (capWidth / 2f)
        val knobRight = knobCenterX + (capWidth / 2f)
        val knobTop = centerY - (capHeight / 2f)
        val knobBottom = knobTop + capHeight

        val shadowOffset = dpToPx(2.2f)
        val knobShadowRect = RectF(knobLeft, knobTop + shadowOffset, knobRight, knobBottom + shadowOffset)
        canvas.drawRoundRect(knobShadowRect, capRadius, capRadius, knobShadowPaint)

        val knobRect = RectF(knobLeft, knobTop, knobRight, knobBottom)
        canvas.drawRoundRect(knobRect, capRadius, capRadius, capBodyPaint)
        canvas.drawRoundRect(knobRect, capRadius, capRadius, capBorderPaint)

        val gripInset = dpToPx(if (isCompact) 3.5f else 4.5f)
        val gripSpacing = dpToPx(if (isCompact) 2.5f else 3.2f)
        canvas.drawLine(knobCenterX - gripSpacing, knobTop + gripInset, knobCenterX - gripSpacing, knobBottom - gripInset, knobGripPaint)
        canvas.drawLine(knobCenterX + gripSpacing, knobTop + gripInset, knobCenterX + gripSpacing, knobBottom - gripInset, knobGripPaint)

        val stripeInset = dpToPx(if (isCompact) 2f else 2.8f)
        canvas.drawLine(knobCenterX, knobTop + stripeInset, knobCenterX, knobBottom - stripeInset, capGlowPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val pad = capWidth / 2f + dpToPx(if (isCompact) 3f else 4f)
        val trackW = width.toFloat() - (pad * 2f)
        if (trackW <= 0f) return super.onTouchEvent(event)

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                onDragStateChanged?.invoke(true)
                updateFromTouch(event.x, pad, trackW, snap = false)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event.x, pad, trackW, snap = false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                updateFromTouch(event.x, pad, trackW, snap = true)
                onDragStateChanged?.invoke(false)
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(touchX: Float, pad: Float, trackW: Float, snap: Boolean) {
        var newVol = ((touchX - pad) / trackW).coerceIn(0f, 1f)
        if (snap) {
            newVol = when {
                newVol < 0.03f -> 0f
                newVol > 0.97f -> 1f
                newVol in 0.48f..0.52f -> 0.5f
                else -> newVol
            }
        }
        volume = newVol
        invalidate()
        onVolumeChanged(newVol)
    }
}
