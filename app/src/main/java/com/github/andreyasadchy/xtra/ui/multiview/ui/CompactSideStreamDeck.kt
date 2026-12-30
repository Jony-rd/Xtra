package com.github.andreyasadchy.xtra.ui.multiview.ui

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioManager
import android.os.Handler
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.model.ui.Stream
import com.github.andreyasadchy.xtra.ui.common.loadStreamProfileImage
import com.github.andreyasadchy.xtra.ui.multiview.MultiviewSessionReducer
import com.github.andreyasadchy.xtra.ui.multiview.MultiviewSessionState
import com.github.andreyasadchy.xtra.ui.multiview.MultiviewViewModel
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewLiveHealth
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewPlaybackSnapshot
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewQualityPolicy
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewSlotStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Zero-scroll 2x2 landscape Side Stream Deck.
 *
 * Layout (right-docked; mirrored on left-docked):
 * - Slim 7-button vertical rail hanging OUTSIDE the 40% main block on the inner edge:
 *   + ADD, SLEEP, MUTE, EQ, SOLO, CLR, CLOSE. (No duplicate top horizontal row.)
 * - Main block (~40% width, zero scrolling):
 *   - Top 2x2 grid of stream cards (no #1-#4 numbers, no drag dots). Each card has:
 *     1. Ultra-slim 1-line header: draggable circular avatar (with live dot) + name +
 *        4 mini icons (mute, audio-only headphones, expand, remove X).
 *     2. Horizontal neon volume slider + %.
 *     3. Big wide - / + buttons (tap or hold-to-repeat).
 *     4. Extra-tall full-width quality pills (Auto, 1080, 720, 480, 360, 160).
 *   - Bottom 3 stacked global bars:
 *     1. ALL (lime): mute icon + ALL + slider + % + big -/+ AND 6 full-width tall quality pills.
 *     2. Bright (gold): sun + Bright + slider + % + big -/+.
 *     3. System (cyan): speaker icon only + System + slider + % + big -/+.
 */
internal object CompactSideStreamDeck {
    private const val COLOR_ADD = "#22C55E"
    private const val COLOR_VOLT = "#C2FF00"
    private const val COLOR_GOLD = "#FBBF24"
    private const val COLOR_CYAN = "#00E5FF"
    private const val COLOR_CRIMSON = "#FF2E63"
    private const val COLOR_AMBER = "#FF6B2C"
    private const val COLOR_PURPLE = "#C084FC"

    private const val STEP_HOLD_INITIAL_DELAY_MS = 320L
    private const val STEP_HOLD_REPEAT_MS = 75L
    private const val VOL_STEP = 0.01f
    private const val BRIGHTNESS_STEP = 0.03f

    private val STANDARD_QUALITIES = listOf("1080p", "720p", "480p", "360p", "160p")

    data class BuildResult(
        val chassis: View,
        val widthPx: Int,
        val heightPx: Int,
        val volumeReceiver: BroadcastReceiver?,
        val syncSystemVolumeUi: () -> Unit,
        val updateHealth: (Map<String, MultiviewLiveHealth>) -> Unit,
        val updatePlayback: () -> Unit,
    )

    fun build(
        context: Context,
        appContext: Context,
        hostWidth: Int,
        hostHeight: Int,
        side: StreamDeckKnobSide,
        viewModel: MultiviewViewModel,
        stateProvider: () -> MultiviewSessionState,
        playbackProvider: () -> Map<String, MultiviewPlaybackSnapshot>,
        healthProvider: () -> Map<String, MultiviewLiveHealth>,
        overlayScope: CoroutineScope,
        uiHandler: Handler,
        isActive: () -> Boolean,
        onHoldStateChanged: (Boolean) -> Unit,
        onInteraction: () -> Unit,
        onOpenSleepTimer: () -> Unit,
        onOpenNormalPlayer: (String) -> Unit,
        onDismiss: () -> Unit,
        onReadBrightness: (() -> Float)?,
        onSetBrightness: ((Float) -> Unit)?,
        onAddStream: (() -> Unit)? = null,
    ): BuildResult {
        val density = context.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).roundToInt()
        fun dp(v: Int): Int = (v * density).roundToInt()

        val isLeft = side == StreamDeckKnobSide.LEFT
        // Keep the entire 2x2 stream cards + global controls + slim action bar inside ~40% of screen width.
        val initialStreamCount = stateProvider().streams.size
        fun targetMainWidthPx(count: Int): Int = if (count <= 2) {
            (hostWidth * 0.31f).roundToInt()
                .coerceIn(dp(260), dp(340))
                .coerceAtMost((hostWidth * 0.35f).roundToInt().coerceAtLeast(dp(240)))
        } else {
            (hostWidth * 0.405f).roundToInt()
                .coerceIn(dp(316), dp(460))
                .coerceAtMost((hostWidth * 0.43f).roundToInt().coerceAtLeast(dp(290)))
        }
        fun targetHeightPx(count: Int): Int = if (count <= 1) {
            (hostHeight * 0.72f).roundToInt().coerceAtLeast(dp(250))
        } else {
            (hostHeight * 0.96f).roundToInt().coerceAtLeast(dp(300))
        }
        val mainWidthPx = targetMainWidthPx(initialStreamCount)
        val widthPx = mainWidthPx.coerceAtMost(hostWidth)
        val heightPx = targetHeightPx(initialStreamCount)

        val autoLabel = context.getString(R.string.multiview_quality_auto)
        val healthDotUpdaters = mutableMapOf<String, (MultiviewLiveHealth?) -> Unit>()
        val cardVolumeUpdaters = mutableMapOf<String, (Float) -> Unit>()
        val cardPillUpdaters = mutableListOf<() -> Unit>()
        val cardViews = mutableListOf<Pair<String, View>>()
        var updateMasterAudioFn: ((Float, Boolean) -> Unit)? = null
        var lastNonZeroMasterVol = 0.7f

        // Outer wrapper is transparent so the vertical rail cleanly sits outside the 40% glass chassis.
        val chassis = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = false
            clipChildren = false
            clipToPadding = false
        }

        // Smoked-glass neon chassis wrapping ONLY the 40% main deck.
        val innerR = dp(12).toFloat()
        val edgeR = dp(4).toFloat()
        val outerRadii = if (isLeft) {
            floatArrayOf(edgeR, edgeR, innerR, innerR, innerR, innerR, edgeR, edgeR)
        } else {
            floatArrayOf(innerR, innerR, edgeR, edgeR, edgeR, edgeR, innerR, innerR)
        }
        val haloBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.parseColor("#B800E5FF"),
                Color.parseColor("#BA9D4EDD"),
                Color.parseColor("#B800E5FF"),
            ),
        ).apply {
            cornerRadii = outerRadii
        }
        val glassBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.parseColor("#EC060814"),
                Color.parseColor("#F404050E"),
                Color.parseColor("#F00B071C"),
            ),
        ).apply {
            cornerRadii = outerRadii
            setStroke(dp(1f).coerceAtLeast(1), Color.parseColor("#44FFFFFF"))
        }
        val mainLayer = LayerDrawable(arrayOf(haloBg, glassBg)).apply {
            val inset = dp(1.5f).coerceAtLeast(2)
            setLayerInset(1, inset, inset, inset, inset)
        }

        val mainCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            background = mainLayer
            setPadding(dp(5), dp(5), dp(5), dp(5))
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                mainWidthPx,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        // ---------- 1. Slim 8-Button Horizontal Bottom Row (inside panel, mirrored for left) ----------
        val actionBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(34),
            ).apply { topMargin = dp(4) }
        }

        data class ActionSpec(
            val id: String,
            val label: String,
            val iconRes: Int?,
            val isMoonIcon: Boolean = false,
            val iconOnly: Boolean = false,
            val accentHex: String,
            val topHex: String,
            val bottomHex: String,
            val onClick: () -> Unit,
        )

        lateinit var chatRailBtn: HorizontalActionButton
        val rightOrderSpecs = listOf(
            ActionSpec(
                id = "chat",
                label = "CHAT",
                iconRes = R.drawable.ic_settings_chat,
                accentHex = COLOR_CYAN,
                topHex = "#E608242C",
                bottomHex = "#F0041216",
            ) {
                val nextVisible = !stateProvider().chatVisible
                viewModel.setChat(nextVisible)
                chatRailBtn.setActiveHighlight(nextVisible)
            },
            ActionSpec(
                id = "add",
                label = "ADD",
                iconRes = R.drawable.ic_add,
                accentHex = COLOR_ADD,
                topHex = "#E60B2B18",
                bottomHex = "#F005160C",
            ) {
                onDismiss()
                onAddStream?.invoke()
            },
            ActionSpec(
                id = "close",
                label = "CLOSE",
                iconRes = R.drawable.ic_close,
                iconOnly = true,
                accentHex = COLOR_CRIMSON,
                topHex = "#E62E0A16",
                bottomHex = "#F019050B",
            ) {
                onDismiss()
            },
            ActionSpec(
                id = "solo",
                label = "SOLO",
                iconRes = R.drawable.ic_pref_star,
                accentHex = COLOR_CYAN,
                topHex = "#E608242C",
                bottomHex = "#F0041216",
            ) {
                val st = stateProvider()
                val active = st.activeIdentity
                    ?: st.streams.firstOrNull()?.let { MultiviewSessionReducer.stableIdentity(it) }
                st.streams.forEach { s ->
                    MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                        val next = if (id == active) 1f else 0f
                        viewModel.setAudioVolume(id, next)
                        cardVolumeUpdaters[id]?.invoke(next)
                    }
                }
                updateMasterAudioFn?.invoke(1f, true)
            },
            ActionSpec(
                id = "mute",
                label = "MUTE",
                iconRes = R.drawable.baseline_volume_off_black_24,
                accentHex = COLOR_CRIMSON,
                topHex = "#E62A0814",
                bottomHex = "#F0140409",
            ) {
                stateProvider().streams.forEach { s ->
                    MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                        viewModel.setAudioVolume(id, 0f)
                        cardVolumeUpdaters[id]?.invoke(0f)
                    }
                }
                updateMasterAudioFn?.invoke(0f, true)
            },
            ActionSpec(
                id = "eq",
                label = "EQ",
                iconRes = R.drawable.ic_pref_tune,
                accentHex = COLOR_PURPLE,
                topHex = "#E621103A",
                bottomHex = "#F0110620",
            ) {
                val streams = stateProvider().streams
                val equalVol = (1.0f / streams.size.coerceAtLeast(1)).coerceIn(0.15f, 1f)
                streams.forEach { s ->
                    MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                        viewModel.setAudioVolume(id, equalVol)
                        cardVolumeUpdaters[id]?.invoke(equalVol)
                    }
                }
                updateMasterAudioFn?.invoke(equalVol, true)
            },
            ActionSpec(
                id = "sleep",
                label = "SLEEP",
                iconRes = null,
                isMoonIcon = true,
                accentHex = COLOR_PURPLE,
                topHex = "#E6231040",
                bottomHex = "#F0120724",
            ) {
                onDismiss()
                runCatching { onOpenSleepTimer() }
            },
            ActionSpec(
                id = "clr",
                label = "CLR",
                iconRes = R.drawable.ic_pref_delete,
                accentHex = COLOR_AMBER,
                topHex = "#E62A1206",
                bottomHex = "#F0140802",
            ) {
                stateProvider().streams.toList().forEach { s ->
                    MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                        viewModel.remove(id)
                    }
                }
                onDismiss()
            },
        )
        // Mirror button order on the left panel so CHAT/ADD/X stay on the reachable inner edge.
        val orderedSpecs = if (isLeft) rightOrderSpecs.asReversed() else rightOrderSpecs
        orderedSpecs.forEachIndexed { index, spec ->
            val btn = HorizontalActionButton(
                context = context,
                label = spec.label,
                iconRes = spec.iconRes,
                drawMoonIcon = spec.isMoonIcon,
                iconOnly = spec.iconOnly,
                accentColor = Color.parseColor(spec.accentHex),
                topColor = Color.parseColor(spec.topHex),
                bottomColor = Color.parseColor(spec.bottomHex),
            ).apply {
                contentDescription = spec.label
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    1f,
                ).apply { if (index > 0) marginStart = dp(2) }
                setOnClickListener {
                    onInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    spec.onClick()
                }
            }
            if (spec.id == "chat") chatRailBtn = btn
            actionBar.addView(btn)
        }
        chatRailBtn.setActiveHighlight(stateProvider().chatVisible)

        // Helper for press-and-hold +/- buttons
        @SuppressLint("ClickableViewAccessibility")
        fun makeStepButton(
            symbol: String,
            accentColor: Int,
            widthDp: Int,
            heightPxOrMatch: Int,
            textSizeDp: Float = 15f,
            onStep: () -> Unit,
        ): TextView {
            val btn = TextView(context).apply {
                text = symbol
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, textSizeDp)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                background = keycapRipple(
                    GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(
                            ColorUtils.setAlphaComponent(accentColor, 0x4E),
                            ColorUtils.setAlphaComponent(accentColor, 0x22),
                        ),
                    ).apply {
                        cornerRadius = dp(6).toFloat()
                        setStroke(dp(1f).coerceAtLeast(1), ColorUtils.setAlphaComponent(accentColor, 0xD8))
                    },
                )
                layoutParams = LinearLayout.LayoutParams(
                    if (widthDp > 0) dp(widthDp) else 0,
                    heightPxOrMatch,
                    if (widthDp > 0) 0f else 1f,
                )
            }
            var repeatRunnable: Runnable? = null
            var held = false
            fun stopRepeat() {
                repeatRunnable?.let(uiHandler::removeCallbacks)
                repeatRunnable = null
                if (held) {
                    held = false
                    onHoldStateChanged(false)
                }
            }
            btn.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.isPressed = true
                        onInteraction()
                        held = true
                        onHoldStateChanged(true)
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        onStep()
                        val r = object : Runnable {
                            override fun run() {
                                if (!held || !isActive()) {
                                    stopRepeat()
                                    return
                                }
                                onStep()
                                uiHandler.postDelayed(this, STEP_HOLD_REPEAT_MS)
                            }
                        }
                        repeatRunnable = r
                        uiHandler.postDelayed(r, STEP_HOLD_INITIAL_DELAY_MS)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.isPressed = false
                        stopRepeat()
                        true
                    }
                    else -> false
                }
            }
            return btn
        }

        // ---------- 2. Top 2x2 Stream Grid Container ----------
        val gridContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                2.04f,
            ).apply { bottomMargin = dp(4) }
        }
        mainCol.addView(gridContainer)

        // ---------- 3. Bottom 3 Global Cards (zero scroll!) ----------
        val hasBrightness = onReadBrightness != null && onSetBrightness != null
        val bottomWeight = if (hasBrightness) 1.00f else 0.72f
        val bottomControls = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                bottomWeight,
            )
        }

        // Bottom Bar 1: ALL (lime-yellow + FULL-WIDTH tall Auto–160 quality pills)
        val voltColor = Color.parseColor(COLOR_VOLT)
        val initialState = stateProvider()
        val initialMasterVol = initialState.streams.firstOrNull()?.let { s ->
            MultiviewSessionReducer.stableIdentity(s)?.let { viewModel.audioVolume(it) }
        } ?: 1f
        if (initialMasterVol > 0.01f) lastNonZeroMasterVol = initialMasterVol

        val allCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeGlassRect(dp(8).toFloat(), "#D8162106", "#E6090E02", COLOR_VOLT, dp(1.1f))
            setPadding(dp(5), dp(3), dp(5), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1.68f,
            ).apply { bottomMargin = dp(3) }
        }
        val allTopRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                0.96f,
            ).apply { bottomMargin = dp(2.5f) }
        }
        lateinit var allSlider: DjFaderView
        val allIcon = ImageButton(context).apply {
            setImageResource(
                if (initialMasterVol <= 0.01f) R.drawable.baseline_volume_off_black_24
                else R.drawable.baseline_volume_up_black_24,
            )
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageTintList = ColorStateList.valueOf(
                if (initialMasterVol <= 0.01f) Color.parseColor(COLOR_CRIMSON) else voltColor,
            )
            background = null
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(2) }
        }
        val allLabel = TextView(context).apply {
            text = "ALL"
            setTextColor(Color.parseColor("#E9FF99"))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(2)
            }
        }
        val allPctText = TextView(context).apply {
            text = "${(initialMasterVol * 100f).roundToInt()}%"
            setTextColor(Color.parseColor("#E9FF99"))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(3)
            }
        }
        fun syncMasterIcon(vol: Float) {
            allIcon.setImageResource(
                if (vol <= 0.01f) R.drawable.baseline_volume_off_black_24
                else R.drawable.baseline_volume_up_black_24,
            )
            allIcon.imageTintList = ColorStateList.valueOf(
                if (vol <= 0.01f) Color.parseColor(COLOR_CRIMSON) else voltColor,
            )
        }
        fun applyMasterVol(next: Float) {
            val clamped = next.coerceIn(0f, 1f)
            if (clamped > 0.01f) lastNonZeroMasterVol = clamped
            allSlider.setVolume(clamped)
            allPctText.text = "${(clamped * 100f).roundToInt()}%"
            syncMasterIcon(clamped)
            stateProvider().streams.forEach { s ->
                MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                    viewModel.setAudioVolume(id, clamped)
                    cardVolumeUpdaters[id]?.invoke(clamped)
                }
            }
        }
        allIcon.setOnClickListener {
            onInteraction()
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val cur = allSlider.getVolume()
            applyMasterVol(if (cur <= 0.01f) lastNonZeroMasterVol else 0f)
        }
        allSlider = DjFaderView(
            context = context,
            initialVolume = initialMasterVol,
            fillHex = COLOR_VOLT,
            trackBorderHex = "#88C2FF00",
            majorTickHex = "#E5FF80",
            minorTickHex = "#55C2FF00",
            thumbFillHex = "#101802",
            thumbBorderHex = COLOR_VOLT,
            gripHex = COLOR_VOLT,
            isCompact = true,
            onDragStateChanged = onHoldStateChanged,
            onVolumeChanged = { v ->
                onInteraction()
                if (v > 0.01f) lastNonZeroMasterVol = v
                allPctText.text = "${(v * 100f).roundToInt()}%"
                syncMasterIcon(v)
                stateProvider().streams.forEach { s ->
                    MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                        viewModel.setAudioVolume(id, v)
                        cardVolumeUpdaters[id]?.invoke(v)
                    }
                }
            },
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(2)
            }
        }
        val allMinus = makeStepButton("−", voltColor, 36, ViewGroup.LayoutParams.MATCH_PARENT, 18f) {
            val nextPct = ((allSlider.getVolume() * 100f).roundToInt() - 1).coerceIn(0, 100)
            applyMasterVol(nextPct / 100f)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(3)
        }
        val allPlus = makeStepButton("+", voltColor, 36, ViewGroup.LayoutParams.MATCH_PARENT, 18f) {
            val nextPct = ((allSlider.getVolume() * 100f).roundToInt() + 1).coerceIn(0, 100)
            applyMasterVol(nextPct / 100f)
        }
        updateMasterAudioFn = { vol, updateSlider ->
            val clamped = vol.coerceIn(0f, 1f)
            if (clamped > 0.01f) lastNonZeroMasterVol = clamped
            if (updateSlider) allSlider.setVolume(clamped)
            allPctText.text = "${(clamped * 100f).roundToInt()}%"
            syncMasterIcon(clamped)
        }
        allTopRow.addView(allIcon)
        allTopRow.addView(allLabel)
        allTopRow.addView(allSlider)
        allTopRow.addView(allPctText)
        allTopRow.addView(allMinus)
        allTopRow.addView(allPlus)
        allCard.addView(allTopRow)

        // Full-width tall global quality buttons (stretched 100% edge-to-edge)
        val allQualityRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1.04f,
            )
        }
        val masterPills = mutableListOf<Pair<String?, TextView>>()
        fun styleMasterPill(tv: TextView, active: Boolean) {
            tv.background = if (active) {
                GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.parseColor("#E6C2FF00"), Color.parseColor("#D98AB800")),
                ).apply {
                    cornerRadius = dp(5).toFloat()
                    setStroke(dp(1f).coerceAtLeast(1), Color.WHITE)
                }
            } else {
                GradientDrawable().apply {
                    cornerRadius = dp(5).toFloat()
                    setColor(Color.parseColor("#99151E08"))
                    setStroke(dp(1f).coerceAtLeast(1), Color.parseColor("#66C2FF00"))
                }
            }
            tv.setTextColor(if (active) Color.parseColor("#0A1002") else Color.parseColor("#ECFCC4"))
        }
        fun refreshMasterPills() {
            val st = stateProvider()
            val selectedLabels = st.streams.mapNotNull { s ->
                val id = MultiviewSessionReducer.stableIdentity(s) ?: return@mapNotNull null
                st.qualityOverrides[id]?.trim()?.takeIf { it.isNotEmpty() }
            }
            val common: String? = when {
                selectedLabels.isEmpty() -> null
                selectedLabels.size == st.streams.size && selectedLabels.distinct().size == 1 -> selectedLabels.first()
                else -> "__mixed__"
            }
            masterPills.forEach { (qVal, tv) -> styleMasterPill(tv, qVal == common) }
        }
        (listOf<String?>(null) + STANDARD_QUALITIES).forEachIndexed { idx, qVal ->
            val label = shortQualityLabel(qVal, autoLabel)
            val pill = TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx > 0) marginStart = dp(3)
                }
                setOnClickListener {
                    onInteraction()
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    stateProvider().streams.forEach { s ->
                        MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                            viewModel.setQualityOverride(id, qVal)
                        }
                    }
                    refreshMasterPills()
                    cardPillUpdaters.forEach { it() }
                }
            }
            masterPills.add(qVal to pill)
            allQualityRow.addView(pill)
        }
        refreshMasterPills()
        allCard.addView(allQualityRow)
        bottomControls.addView(allCard)

        // Bottom Bar 2: Brightness (gold-yellow)
        if (hasBrightness) {
            val goldColor = Color.parseColor(COLOR_GOLD)
            var currentBrightness = onReadBrightness!!().coerceIn(0.01f, 1f)
            val brightCard = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeGlassRect(dp(8).toFloat(), "#D8241A04", "#E6120C02", COLOR_GOLD, dp(1.1f))
                setPadding(dp(5), dp(3), dp(5), dp(3))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ).apply { bottomMargin = dp(3) }
            }
            val sunView = SunIconView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(4) }
            }
            val brightPctText = TextView(context).apply {
                text = "${(currentBrightness * 100f).roundToInt()}%"
                setTextColor(Color.parseColor("#FDE68A"))
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(4)
                }
            }
            lateinit var brightSlider: DjFaderView
            fun applyBrightness(next: Float) {
                currentBrightness = next.coerceIn(0.01f, 1f)
                brightSlider.setVolume(currentBrightness)
                brightPctText.text = "${(currentBrightness * 100f).roundToInt()}%"
                onSetBrightness!!(currentBrightness)
            }
            brightSlider = DjFaderView(
                context = context,
                initialVolume = currentBrightness,
                fillHex = COLOR_GOLD,
                trackBorderHex = "#88FBBF24",
                majorTickHex = "#FEF08A",
                minorTickHex = "#55FBBF24",
                thumbFillHex = "#241802",
                thumbBorderHex = "#FDE047",
                gripHex = COLOR_GOLD,
                isCompact = true,
                onDragStateChanged = onHoldStateChanged,
                onVolumeChanged = { v ->
                    onInteraction()
                    currentBrightness = v.coerceIn(0.01f, 1f)
                    brightPctText.text = "${(currentBrightness * 100f).roundToInt()}%"
                    onSetBrightness!!(currentBrightness)
                },
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    marginEnd = dp(3)
                }
            }
            val bMinus = makeStepButton("−", goldColor, 72, ViewGroup.LayoutParams.MATCH_PARENT, 21f) {
                applyBrightness(currentBrightness - BRIGHTNESS_STEP)
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(4)
            }
            val bPlus = makeStepButton("+", goldColor, 72, ViewGroup.LayoutParams.MATCH_PARENT, 21f) {
                applyBrightness(currentBrightness + BRIGHTNESS_STEP)
            }
            brightCard.addView(sunView)
            brightCard.addView(brightSlider)
            brightCard.addView(brightPctText)
            brightCard.addView(bMinus)
            brightCard.addView(bPlus)
            bottomControls.addView(brightCard)
        }

        // Bottom Bar 3: System Volume (cyan, speaker icon ONLY)
        val cyanColor = Color.parseColor(COLOR_CYAN)
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val maxSysVol = (audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1)
        fun readSysVolFraction(): Float =
            ((audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0).toFloat() / maxSysVol).coerceIn(0f, 1f)

        val sysCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeGlassRect(dp(8).toFloat(), "#D8061F26", "#E6020F14", COLOR_CYAN, dp(1.1f))
            setPadding(dp(5), dp(3), dp(5), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        val sysIcon = ImageView(context).apply {
            imageTintList = ColorStateList.valueOf(cyanColor)
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(3) }
        }
        val sysLabel = TextView(context).apply {
            text = "Sys"
            setTextColor(Color.parseColor("#B8F8FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 8.5f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(2)
            }
        }
        val sysPctText = TextView(context).apply {
            setTextColor(Color.parseColor("#B8F8FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(28), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(3)
            }
        }
        var isDraggingSys = false
        lateinit var sysSlider: DjFaderView
        val syncSysUi: () -> Unit = {
            val f = readSysVolFraction()
            if (!isDraggingSys) sysSlider.setVolume(f)
            sysPctText.text = "${(f * 100f).roundToInt()}%"
            sysIcon.setImageResource(
                if (f <= 0.001f) R.drawable.baseline_volume_off_black_24 else R.drawable.baseline_volume_up_black_24,
            )
        }
        sysSlider = DjFaderView(
            context = context,
            initialVolume = readSysVolFraction(),
            fillHex = COLOR_CYAN,
            trackBorderHex = "#8800E5FF",
            majorTickHex = "#A5F3FC",
            minorTickHex = "#5500E5FF",
            thumbFillHex = "#03151B",
            thumbBorderHex = COLOR_CYAN,
            gripHex = COLOR_CYAN,
            isCompact = true,
            onDragStateChanged = { held ->
                isDraggingSys = held
                onHoldStateChanged(held)
            },
            onVolumeChanged = { v ->
                onInteraction()
                val targetStep = (v * maxSysVol).roundToInt().coerceIn(0, maxSysVol)
                audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                sysPctText.text = "${(v * 100f).roundToInt()}%"
                sysIcon.setImageResource(
                    if (targetStep == 0) R.drawable.baseline_volume_off_black_24 else R.drawable.baseline_volume_up_black_24,
                )
            },
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(2)
            }
        }
        fun stepSysVolume(delta: Int) {
            val cur = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
            val next = (cur + delta).coerceIn(0, maxSysVol)
            audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
            syncSysUi()
        }
        val sysMinus = makeStepButton("−", cyanColor, 36, ViewGroup.LayoutParams.MATCH_PARENT, 18f) { stepSysVolume(-1) }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(3)
        }
        val sysPlus = makeStepButton("+", cyanColor, 36, ViewGroup.LayoutParams.MATCH_PARENT, 18f) { stepSysVolume(+1) }
        syncSysUi()
        sysCard.addView(sysIcon)
        sysCard.addView(sysLabel)
        sysCard.addView(sysSlider)
        sysCard.addView(sysPctText)
        sysCard.addView(sysMinus)
        sysCard.addView(sysPlus)
        bottomControls.addView(sysCard)

        mainCol.addView(bottomControls)
        mainCol.addView(actionBar)

        val volumeReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (isActive()) syncSysUi()
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                volumeReceiver,
                IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }

        // ---------- Build the 2x2 Stream Cards Grid ----------
        val cardPalettes = mutableMapOf<String, StreamerPalette>()
        val cardPaletteAppliers = mutableMapOf<String, (StreamerPalette) -> Unit>()

        fun applyDistinctPalettes() {
            val ids = stateProvider().streams.mapNotNull { MultiviewSessionReducer.stableIdentity(it) }
            val raw = ids.map { id -> cardPalettes[id] ?: StreamerPaletteCache.fallback(id) }
            val distinct = StreamerPaletteCache.ensureDistinctPalettes(raw)
            ids.forEachIndexed { idx, id -> cardPaletteAppliers[id]?.invoke(distinct[idx]) }
        }

        lateinit var rebuildGrid: () -> Unit
        rebuildGrid = {
            gridContainer.removeAllViews()
            healthDotUpdaters.clear()
            cardVolumeUpdaters.clear()
            cardPillUpdaters.clear()
            cardPaletteAppliers.clear()
            cardViews.clear()

            val state = stateProvider()
            val streams = state.streams.toList()
            val playback = playbackProvider()
            val healthMap = runCatching { healthProvider() }.getOrDefault(emptyMap())

            // Use 1 narrower full-width stacked column for 1-2 streams, 2x2 grid for 3-4 streams.
            val newMainW = targetMainWidthPx(streams.size)
            val newTotalW = newMainW.coerceAtMost(hostWidth)
            val newH = targetHeightPx(streams.size)
            (mainCol.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.width != newMainW) {
                    lp.width = newMainW
                    mainCol.layoutParams = lp
                }
            }
            chassis.layoutParams?.let { lp ->
                if (lp.width != newTotalW || lp.height != newH) {
                    lp.width = newTotalW
                    lp.height = newH
                    chassis.layoutParams = lp
                }
            }
            val columns = if (streams.size <= 2) 1 else 2
            val isWideCard = columns == 1
            val rows = streams.chunked(columns)
            rows.forEachIndexed { rowIdx, rowStreams ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    clipChildren = false
                    clipToPadding = false
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f,
                    ).apply {
                        if (rowIdx > 0) topMargin = dp(4)
                    }
                }
                rowStreams.forEachIndexed { colIdx, stream ->
                    val index = rowIdx * columns + colIdx
                    val id = MultiviewSessionReducer.stableIdentity(stream) ?: return@forEachIndexed
                    val seedKey = stream.channelLogin?.takeIf { it.isNotBlank() }
                        ?: stream.channelName?.takeIf { it.isNotBlank() }
                        ?: id
                    val initialBannerUrl = viewModel.cachedBannerUrl(stream)
                    val cached = StreamerPaletteCache.getCached(stream.channelImage, initialBannerUrl)
                    val basePalette = cached ?: cardPalettes[id] ?: StreamerPaletteCache.fallback(seedKey)
                    cardPalettes[id] = basePalette

                    val card = buildStreamCard(
                        context = context,
                        dp = ::dp,
                        index = index,
                        isWideCard = isWideCard,
                        stream = stream,
                        identity = id,
                        autoLabel = autoLabel,
                        initialPalette = basePalette,
                        initialVolume = viewModel.audioVolume(id),
                        snapshot = playback[id],
                        initialHealth = healthMap[id],
                        viewModel = viewModel,
                        stateProvider = stateProvider,
                        playbackProvider = playbackProvider,
                        cardViewsProvider = { cardViews },
                        onHoldStateChanged = onHoldStateChanged,
                        onInteraction = onInteraction,
                        makeStepButton = ::makeStepButton,
                        onOpenNormalPlayer = {
                            onDismiss()
                            onOpenNormalPlayer(id)
                        },
                        onRemoved = {
                            viewModel.remove(id)
                            if (stateProvider().streams.isEmpty()) {
                                onDismiss()
                            } else {
                                rebuildGrid()
                                refreshMasterPills()
                            }
                        },
                        onReordered = { targetIndex ->
                            if (targetIndex != index) {
                                viewModel.reorder(id, targetIndex)
                                rebuildGrid()
                                refreshMasterPills()
                            }
                        },
                        onQualityChanged = { refreshMasterPills() },
                        registerVolumeUpdater = { updater -> cardVolumeUpdaters[id] = updater },
                        registerPillUpdater = { updater -> cardPillUpdaters.add(updater) },
                        registerHealthUpdater = { updater -> healthDotUpdaters[id] = updater },
                        registerPaletteApplier = { applier -> cardPaletteAppliers[id] = applier },
                    )
                    cardViews.add(id to card)
                    val lp = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        1f,
                    ).apply {
                        if (colIdx > 0) marginStart = dp(4)
                    }
                    row.addView(card, lp)

                    if (cached == null || initialBannerUrl == null) {
                        overlayScope.launch {
                            val resolvedBanner = initialBannerUrl ?: runCatching {
                                viewModel.resolveChannelBannerUrl(stream)
                            }.getOrNull()
                            val loaded = StreamerPaletteCache.loadOrExtract(
                                context = appContext,
                                avatarUrl = stream.channelImage,
                                bannerUrl = resolvedBanner,
                                seedKey = seedKey,
                            )
                            if (isActive()) {
                                cardPalettes[id] = loaded
                                applyDistinctPalettes()
                            }
                        }
                    }
                }
                // If an odd second row has 1 stream (3 total), add a subtle empty spacer so card width stays 50%.
                if (rowStreams.size == 1 && streams.size >= 3) {
                    val emptySlot = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                            marginStart = dp(4)
                        }
                    }
                    row.addView(emptySlot)
                }
                gridContainer.addView(row)
            }
            applyDistinctPalettes()
            refreshMasterPills()
            chatRailBtn.setActiveHighlight(stateProvider().chatVisible)
        }

        rebuildGrid()

        chassis.addView(mainCol)

        return BuildResult(
            chassis = chassis,
            widthPx = widthPx,
            heightPx = heightPx,
            volumeReceiver = volumeReceiver,
            syncSystemVolumeUi = syncSysUi,
            updateHealth = { map ->
                healthDotUpdaters.forEach { (id, updater) -> updater(map[id]) }
            },
            updatePlayback = {
                cardPillUpdaters.forEach { it() }
                refreshMasterPills()
            },
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildStreamCard(
        context: Context,
        dp: (Int) -> Int,
        index: Int,
        isWideCard: Boolean,
        stream: Stream,
        identity: String,
        autoLabel: String,
        initialPalette: StreamerPalette,
        initialVolume: Float,
        snapshot: MultiviewPlaybackSnapshot?,
        initialHealth: MultiviewLiveHealth?,
        viewModel: MultiviewViewModel,
        stateProvider: () -> MultiviewSessionState,
        playbackProvider: () -> Map<String, MultiviewPlaybackSnapshot>,
        cardViewsProvider: () -> List<Pair<String, View>>,
        onHoldStateChanged: (Boolean) -> Unit,
        onInteraction: () -> Unit,
        makeStepButton: (String, Int, Int, Int, Float, () -> Unit) -> TextView,
        onOpenNormalPlayer: () -> Unit,
        onRemoved: () -> Unit,
        onReordered: (Int) -> Unit,
        onQualityChanged: () -> Unit,
        registerVolumeUpdater: ((Float) -> Unit) -> Unit,
        registerPillUpdater: (() -> Unit) -> Unit,
        registerHealthUpdater: ((MultiviewLiveHealth?) -> Unit) -> Unit,
        registerPaletteApplier: ((StreamerPalette) -> Unit) -> Unit,
    ): LinearLayout {
        var palette = initialPalette
        var currentVol = initialVolume.coerceIn(0f, 1f)
        var lastNonZeroVol = if (currentVol > 0.01f) currentVol else 0.7f

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(5), dp(4), dp(5), dp(4))
            clipChildren = false
            clipToPadding = false
        }

        // ---------- 1. Slim 1-line Header: [Avatar+dot] [Name] [mute][audio][expand][X] ----------
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(if (isWideCard) 26 else 24),
            ).apply { bottomMargin = dp(2) }
        }

        // Draggable avatar container with live/buffering status dot
        val avatarBoxSize = if (isWideCard) 24 else 22
        val avatarSize = if (isWideCard) 22 else 20
        val avatarBox = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(avatarBoxSize), dp(avatarBoxSize)).apply { marginEnd = dp(4) }
            contentDescription = "Drag to reorder stream"
        }
        val avatar = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            layoutParams = FrameLayout.LayoutParams(dp(avatarSize), dp(avatarSize), Gravity.CENTER)
            loadStreamProfileImage(context, this, stream)
        }
        val healthDot = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(7), dp(7), Gravity.BOTTOM or Gravity.END)
        }
        fun updateHealthDot(health: MultiviewLiveHealth?) {
            val dotColor = when {
                health?.isBuffering == true || snapshot?.status == MultiviewSlotStatus.BUFFERING -> Color.parseColor(COLOR_CRIMSON)
                health?.isLiveReady == true || snapshot?.status == MultiviewSlotStatus.LIVE -> Color.parseColor("#22C55E")
                else -> Color.parseColor("#F59E0B")
            }
            healthDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
                setStroke(dp(1).coerceAtLeast(1), Color.parseColor("#0A0D18"))
            }
        }
        updateHealthDot(initialHealth)
        registerHealthUpdater(::updateHealthDot)
        avatarBox.addView(avatar)
        avatarBox.addView(healthDot)

        // Swipe/drag on avatar to reorder/swap cards
        var dragStartX = 0f
        var dragStartY = 0f
        var isDraggingCard = false
        var highlightedTarget: View? = null
        val rect = Rect()
        avatarBox.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartX = event.rawX
                    dragStartY = event.rawY
                    isDraggingCard = true
                    onInteraction()
                    onHoldStateChanged(true)
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    card.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    card.elevation = dp(8).toFloat()
                    card.animate().scaleX(1.04f).scaleY(1.04f).alpha(0.90f).setDuration(90).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDraggingCard) {
                        card.translationX = event.rawX - dragStartX
                        card.translationY = event.rawY - dragStartY
                        val hit = cardViewsProvider().firstOrNull { (otherId, otherView) ->
                            otherId != identity && otherView.getGlobalVisibleRect(rect) &&
                                rect.contains(event.rawX.roundToInt(), event.rawY.roundToInt())
                        }?.second
                        if (hit !== highlightedTarget) {
                            highlightedTarget?.alpha = 1f
                            highlightedTarget = hit
                            highlightedTarget?.alpha = 0.60f
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDraggingCard) {
                        isDraggingCard = false
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        onHoldStateChanged(false)
                        highlightedTarget?.alpha = 1f
                        highlightedTarget = null
                        val dropIndex = if (event.actionMasked == MotionEvent.ACTION_UP) {
                            cardViewsProvider().indexOfFirst { (otherId, otherView) ->
                                otherId != identity && otherView.getGlobalVisibleRect(rect) &&
                                    rect.contains(event.rawX.roundToInt(), event.rawY.roundToInt())
                            }
                        } else {
                            -1
                        }
                        card.elevation = 0f
                        card.translationX = 0f
                        card.translationY = 0f
                        card.scaleX = 1f
                        card.scaleY = 1f
                        card.alpha = 1f
                        if (dropIndex >= 0 && dropIndex != index) {
                            card.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onReordered(dropIndex)
                        }
                    }
                    true
                }
                else -> false
            }
        }

        val nameText = TextView(context).apply {
            text = stream.channelName?.takeIf { it.isNotBlank() }
                ?: stream.channelLogin?.takeIf { it.isNotBlank() }
                ?: stream.id.orEmpty()
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWideCard) 14f else 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(3)
            }
        }

        fun makeMiniIcon(iconRes: Int, tint: Int, bgHex: String, strokeColor: Int, onClick: () -> Unit): ImageButton =
            ImageButton(context).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                imageTintList = ColorStateList.valueOf(tint)
                setPadding(dp(2), dp(2), dp(2), dp(2))
                background = keycapRipple(
                    GradientDrawable().apply {
                        cornerRadius = dp(4).toFloat()
                        setColor(Color.parseColor(bgHex))
                        setStroke(dp(1).coerceAtLeast(1), strokeColor)
                    },
                )
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(2) }
                setOnClickListener {
                    onInteraction()
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onClick()
                }
            }

        lateinit var slider: DjFaderView
        lateinit var muteBtn: ImageButton
        lateinit var audioOnlyBtn: ImageButton

        val pctText = TextView(context).apply {
            text = "${(currentVol * 100f).roundToInt()}%"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(26), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(2)
            }
        }

        fun syncVolUi(v: Float, updateSlider: Boolean = true) {
            currentVol = v.coerceIn(0f, 1f)
            if (currentVol > 0.01f) lastNonZeroVol = currentVol
            if (updateSlider) slider.setVolume(currentVol)
            pctText.text = "${(currentVol * 100f).roundToInt()}%"
            muteBtn.setImageResource(
                if (currentVol <= 0.01f) R.drawable.baseline_volume_off_black_24 else R.drawable.baseline_volume_up_black_24,
            )
            muteBtn.imageTintList = ColorStateList.valueOf(
                if (currentVol <= 0.01f) Color.parseColor(COLOR_CRIMSON) else palette.highlight,
            )
        }
        registerVolumeUpdater { v -> syncVolUi(v, updateSlider = true) }

        muteBtn = makeMiniIcon(
            if (currentVol <= 0.01f) R.drawable.baseline_volume_off_black_24 else R.drawable.baseline_volume_up_black_24,
            if (currentVol <= 0.01f) Color.parseColor(COLOR_CRIMSON) else palette.highlight,
            "#88101424",
            ColorUtils.setAlphaComponent(palette.primary, 0x88),
        ) {
            val next = if (currentVol <= 0.01f) lastNonZeroVol else 0f
            viewModel.setAudioVolume(identity, next)
            syncVolUi(next)
        }

        fun refreshAudioOnlyBtn() {
            val isAudioOnly = MultiviewQualityPolicy.isAudioOnlyOverride(stateProvider().qualityOverrides[identity])
            audioOnlyBtn.imageTintList = ColorStateList.valueOf(
                if (isAudioOnly) Color.WHITE else Color.parseColor("#DCE6F5"),
            )
            audioOnlyBtn.background = keycapRipple(
                GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(
                        if (isAudioOnly) ColorUtils.blendARGB(palette.primary, Color.BLACK, 0.35f)
                        else Color.parseColor("#88101424"),
                    )
                    setStroke(
                        dp(1).coerceAtLeast(1),
                        if (isAudioOnly) palette.highlight else ColorUtils.setAlphaComponent(palette.primary, 0x88),
                    )
                },
            )
        }

        audioOnlyBtn = makeMiniIcon(
            R.drawable.ic_media_audio,
            Color.parseColor("#DCE6F5"),
            "#88101424",
            ColorUtils.setAlphaComponent(palette.primary, 0x88),
        ) {
            viewModel.toggleAudioOnly(identity)
            refreshAudioOnlyBtn()
            onQualityChanged()
        }

        val expandBtn = makeMiniIcon(
            R.drawable.ic_pref_fullscreen,
            Color.parseColor("#E2E8F0"),
            "#88101424",
            ColorUtils.setAlphaComponent(palette.primary, 0x88),
        ) {
            onOpenNormalPlayer()
        }

        val removeBtn = makeMiniIcon(
            R.drawable.ic_close,
            Color.parseColor("#FF8AA8"),
            "#88260813",
            Color.parseColor("#99FF2E63"),
        ) {
            onRemoved()
        }

        header.addView(avatarBox)
        header.addView(nameText)
        header.addView(muteBtn)
        header.addView(audioOnlyBtn)
        header.addView(expandBtn)
        header.addView(removeBtn)
        card.addView(header)

        // ---------- 2. Compact Horizontal Volume Slider + % ----------
        val sliderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(20),
            ).apply { bottomMargin = dp(2) }
        }
        slider = DjFaderView(
            context = context,
            initialVolume = currentVol,
            isCompact = true,
            onDragStateChanged = onHoldStateChanged,
            onVolumeChanged = { v ->
                onInteraction()
                viewModel.setAudioVolume(identity, v)
                syncVolUi(v, updateSlider = false)
            },
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        sliderRow.addView(slider)
        sliderRow.addView(pctText)
        card.addView(sliderRow)

        // ---------- 3. BIG Wide − / + Step Buttons ----------
        val stepRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                0.86f,
            ).apply { bottomMargin = dp(3) }
        }
        val stepTextSize = if (isWideCard) 24f else 20f
        val minusBtn = makeStepButton("−", palette.primary, 0, ViewGroup.LayoutParams.MATCH_PARENT, stepTextSize) {
            val nextPct = ((currentVol * 100f).roundToInt() - 1).coerceIn(0, 100)
            val next = nextPct / 100f
            viewModel.setAudioVolume(identity, next)
            syncVolUi(next)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(3)
        }
        val plusBtn = makeStepButton("+", palette.primary, 0, ViewGroup.LayoutParams.MATCH_PARENT, stepTextSize) {
            val nextPct = ((currentVol * 100f).roundToInt() + 1).coerceIn(0, 100)
            val next = nextPct / 100f
            viewModel.setAudioVolume(identity, next)
            syncVolUi(next)
        }
        stepRow.addView(minusBtn)
        stepRow.addView(plusBtn)
        card.addView(stepRow)

        // ---------- 4. Extra-Tall Full-Width Quality Pills (Auto, 1080, 720, 480, 360, 160) ----------
        val qualityRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1.20f,
            )
        }
        val pills = mutableListOf<Pair<String?, TextView>>()
        fun stylePills() {
            val overrideQuality = stateProvider().qualityOverrides[identity]?.trim()?.takeIf { it.isNotEmpty() }
            val playingLabel = playbackProvider()[identity]?.qualityLabel.orEmpty().trim()
            val targetMatch = when {
                overrideQuality != null -> overrideQuality
                playingLabel.isNotBlank() -> playingLabel
                else -> ""
            }
            val matchedConcrete = overrideQuality == null && STANDARD_QUALITIES.any { q ->
                targetMatch.contains(q.removeSuffix("p"), ignoreCase = true)
            }
            val isAutoSelected = overrideQuality == null && !matchedConcrete
            val isAutoModeWithConcrete = overrideQuality == null && matchedConcrete
            refreshAudioOnlyBtn()
            pills.forEach { (qVal, tv) ->
                val active = when {
                    qVal == null -> isAutoSelected
                    else -> targetMatch.contains(qVal.removeSuffix("p"), ignoreCase = true)
                }
                val isAutoHint = qVal == null && isAutoModeWithConcrete
                tv.background = when {
                    active -> GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(palette.primary, palette.secondary),
                    ).apply {
                        cornerRadius = dp(5).toFloat()
                        setStroke(dp(1).coerceAtLeast(1), palette.highlight)
                    }
                    isAutoHint -> GradientDrawable().apply {
                        cornerRadius = dp(5).toFloat()
                        setColor(ColorUtils.setAlphaComponent(palette.primary, 0x26))
                        setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(palette.highlight, 0xAA))
                    }
                    else -> GradientDrawable().apply {
                        cornerRadius = dp(5).toFloat()
                        setColor(Color.parseColor("#880D1120"))
                        setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(palette.primary, 0x55))
                    }
                }
                val isBright = ColorUtils.calculateLuminance(palette.primary) > 0.55
                tv.setTextColor(
                    when {
                        active -> if (isBright) Color.BLACK else Color.WHITE
                        isAutoHint -> palette.highlight
                        else -> Color.parseColor("#DCE6F5")
                    },
                )
            }
        }
        registerPillUpdater(::stylePills)

        (listOf<String?>(null) + STANDARD_QUALITIES).forEachIndexed { qIdx, qVal ->
            val pill = TextView(context).apply {
                text = shortQualityLabel(qVal, autoLabel)
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (isWideCard) 11f else 9.2f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    1f,
                ).apply {
                    if (qIdx > 0) marginStart = dp(2)
                }
                setOnClickListener {
                    onInteraction()
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    viewModel.setQualityOverride(identity, qVal)
                    stylePills()
                    onQualityChanged()
                }
            }
            pills.add(qVal to pill)
            qualityRow.addView(pill)
        }
        card.addView(qualityRow)

        fun applyPalette(next: StreamerPalette) {
            palette = next
            val darkTop = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(next.primary, Color.BLACK, 0.78f), 0xE2)
            val darkBot = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(next.secondary, Color.BLACK, 0.86f), 0xEA)
            val border = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    ColorUtils.setAlphaComponent(next.highlight, 0xCC),
                    ColorUtils.setAlphaComponent(next.primary, 0x99),
                    ColorUtils.setAlphaComponent(next.secondary, 0x88),
                ),
            ).apply {
                cornerRadius = dp(9).toFloat()
            }
            val fill = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(darkTop, darkBot),
            ).apply {
                cornerRadius = dp(8).toFloat()
            }
            card.background = LayerDrawable(arrayOf(border, fill)).apply {
                val inset = dp(1).coerceAtLeast(1)
                setLayerInset(1, inset, inset, inset, inset)
            }
            nameText.setTextColor(next.highlight)
            pctText.setTextColor(next.highlight)
            slider.setAccentPalette(next.primary, next.secondary, next.highlight)
            fun restyleStep(tv: TextView) {
                tv.background = keycapRipple(
                    GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(
                            ColorUtils.setAlphaComponent(next.primary, 0x4E),
                            ColorUtils.setAlphaComponent(next.secondary, 0x22),
                        ),
                    ).apply {
                        cornerRadius = dp(6).toFloat()
                        setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(next.highlight, 0xD8))
                    },
                )
            }
            restyleStep(plusBtn)
            restyleStep(minusBtn)
            syncVolUi(currentVol, updateSlider = false)
            stylePills()
        }

        registerPaletteApplier(::applyPalette)
        applyPalette(initialPalette)
        return card
    }

    private fun shortQualityLabel(qVal: String?, autoLabel: String): String =
        qVal?.removeSuffix("p") ?: autoLabel

    private fun makeGlassRect(
        cornerRadiusPx: Float,
        topHex: String,
        bottomHex: String,
        strokeHex: String,
        strokePx: Int,
    ): Drawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.parseColor(topHex), Color.parseColor(bottomHex)),
    ).apply {
        cornerRadius = cornerRadiusPx
        setStroke(strokePx.coerceAtLeast(1), Color.parseColor(strokeHex))
    }

    private fun keycapRipple(base: Drawable): Drawable = RippleDrawable(
        ColorStateList.valueOf(Color.parseColor("#4400E5FF")),
        base,
        null,
    )
}

/** Slim horizontal bottom-row action button with icon above crisp label (or centered icon for close X). */
@SuppressLint("ViewConstructor")
private class HorizontalActionButton(
    context: Context,
    private val label: String,
    iconRes: Int?,
    private val drawMoonIcon: Boolean,
    private val iconOnly: Boolean,
    @ColorInt private val accentColor: Int,
    @ColorInt private val topColor: Int,
    @ColorInt private val bottomColor: Int,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val icon = iconRes?.let { ContextCompat.getDrawable(context, it)?.mutate() }?.apply {
        setTint(ColorUtils.blendARGB(accentColor, Color.WHITE, 0.35f))
    }
    private val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.35f)
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.78f)
        textSize = dp(6.8f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.02f
    }

    init {
        isClickable = true
        isFocusable = true
        setActiveHighlight(false)
    }

    fun setActiveHighlight(active: Boolean) {
        val bgTop = if (active) ColorUtils.blendARGB(accentColor, Color.BLACK, 0.42f) else topColor
        val bgBottom = if (active) ColorUtils.blendARGB(accentColor, Color.BLACK, 0.65f) else bottomColor
        val strokeColor = if (active) Color.WHITE else ColorUtils.setAlphaComponent(accentColor, 0xD0)
        val iconTint = if (active) Color.WHITE else ColorUtils.blendARGB(accentColor, Color.WHITE, 0.35f)
        val textColor = if (active) Color.WHITE else ColorUtils.blendARGB(accentColor, Color.WHITE, 0.78f)
        icon?.setTint(iconTint)
        moonPaint.color = iconTint
        textPaint.color = textColor
        background = RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(accentColor, 0x44)),
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(bgTop, bgBottom),
            ).apply {
                cornerRadius = dp(6f)
                setStroke(dp(1f).toInt().coerceAtLeast(1), strokeColor)
            },
            null,
        )
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (iconOnly) {
            val iconSize = dp(15f).toInt()
            val left = ((w - iconSize) / 2f).toInt()
            val top = ((h - iconSize) / 2f).toInt()
            icon?.setBounds(left, top, left + iconSize, top + iconSize)
            icon?.draw(canvas)
            return
        }

        val iconSize = dp(12.5f).toInt()
        val iconTop = dp(4f).toInt()
        val iconLeft = ((w - iconSize) / 2f).toInt()
        if (drawMoonIcon) {
            val cx = w / 2f
            val cy = iconTop + iconSize / 2f
            val r = dp(4.9f)
            val moonPath = Path().apply {
                addCircle(cx, cy, r, Path.Direction.CW)
                val cutout = Path().apply { addCircle(cx + r * 0.42f, cy - r * 0.25f, r * 0.80f, Path.Direction.CW) }
                op(cutout, Path.Op.DIFFERENCE)
            }
            canvas.drawPath(moonPath, moonPaint)
        } else {
            icon?.setBounds(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize)
            icon?.draw(canvas)
        }

        val textAreaTop = iconTop + iconSize + dp(1.5f)
        val textCenterY = (textAreaTop + h - dp(2.5f)) / 2f
        val fm = textPaint.fontMetrics
        val baseline = textCenterY - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, w / 2f, baseline, textPaint)
    }

    private fun dp(v: Float): Float = v * density
}

/** Crisp miniature glowing sun icon for the Brightness bar. */
private class SunIconView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FDE047")
        style = Paint.Style.FILL
    }
    private val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBF24")
        style = Paint.Style.STROKE
        strokeWidth = dp(1.4f)
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val rCore = minOf(width, height) * 0.23f
        canvas.drawCircle(cx, cy, rCore, corePaint)
        val r0 = rCore + dp(1.6f)
        val r1 = rCore + dp(3.4f)
        for (i in 0 until 8) {
            val a = i * Math.PI / 4.0
            canvas.drawLine(
                cx + (cos(a) * r0).toFloat(),
                cy + (sin(a) * r0).toFloat(),
                cx + (cos(a) * r1).toFloat(),
                cy + (sin(a) * r1).toFloat(),
                rayPaint,
            )
        }
    }

    private fun dp(v: Float): Float = v * density
}
