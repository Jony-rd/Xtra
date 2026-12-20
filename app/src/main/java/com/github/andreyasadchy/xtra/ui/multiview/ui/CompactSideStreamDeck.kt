package com.github.andreyasadchy.xtra.ui.multiview.ui

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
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
 * Ultra-compact ~40%-width zero-scroll landscape side Stream Deck.
 *
 * Right-docked layout (mirrored on left-docked):
 * - Slim inner vertical rail: close X, SLEEP, MUTE ALL, EQUALIZE, SOLO, CLEAR.
 * - Top section (flush to top): up to 4 side-by-side neon stream pillars (#1-#4, avatar only, no names),
 *   each with top + / - buttons, %, vertical glowing volume slider, 2x2 action icons
 *   (mute, audio-only headphones, expand, remove X), and 6 stacked Auto-160p quality pills.
 * - Bottom section (no title rows): ALL (lime-yellow + Auto-160p quality row),
 *   Brightness (gold-yellow + sun), System (cyan + speaker icon only).
 */
internal object CompactSideStreamDeck {
    private const val COLOR_VOLT = "#C2FF00"
    private const val COLOR_GOLD = "#FBBF24"
    private const val COLOR_CYAN = "#00E5FF"
    private const val COLOR_CRIMSON = "#FF2E63"
    private const val COLOR_AMBER = "#FF6B2C"

    private const val STEP_HOLD_INITIAL_DELAY_MS = 320L
    private const val STEP_HOLD_REPEAT_MS = 75L
    private const val VOL_STEP = 0.05f
    private const val BRIGHTNESS_STEP = 0.05f

    private val STANDARD_QUALITIES = listOf("1080p", "720p", "480p", "360p", "160p")

    data class BuildResult(
        val chassis: View,
        val widthPx: Int,
        val heightPx: Int,
        val volumeReceiver: BroadcastReceiver?,
        val syncSystemVolumeUi: () -> Unit,
        val updateHealth: (Map<String, MultiviewLiveHealth>) -> Unit,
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
    ): BuildResult {
        val density = context.resources.displayMetrics.density
        fun dp(v: Float): Int = (v * density).roundToInt()
        fun dp(v: Int): Int = (v * density).roundToInt()

        val isLeft = side == StreamDeckKnobSide.LEFT
        val widthPx = (hostWidth * 0.405f).roundToInt()
            .coerceIn(dp(316), dp(420))
            .coerceAtMost((hostWidth * 0.43f).roundToInt().coerceAtLeast(dp(290)))
        val heightPx = (hostHeight * 0.96f).roundToInt()
            .coerceAtLeast(dp(290))

        val autoLabel = context.getString(R.string.multiview_quality_auto)
        val healthDotUpdaters = mutableMapOf<String, (MultiviewLiveHealth?) -> Unit>()
        val pillarVolumeUpdaters = mutableMapOf<String, (Float) -> Unit>()
        val pillarPillUpdaters = mutableListOf<() -> Unit>()
        var updateMasterAudioFn: ((Float, Boolean) -> Unit)? = null

        // Outer neon smoked-glass chassis docked flush against active screen edge.
        val innerR = dp(14).toFloat()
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
                Color.parseColor("#F204050E"),
                Color.parseColor("#EF0B071C"),
            ),
        ).apply {
            cornerRadii = outerRadii
            setStroke(dp(1f).coerceAtLeast(1), Color.parseColor("#44FFFFFF"))
        }
        val chassisLayer = LayerDrawable(arrayOf(haloBg, glassBg)).apply {
            val inset = dp(1.5f).coerceAtLeast(2)
            setLayerInset(1, inset, inset, inset, inset)
        }

        val chassis = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            isClickable = true
            background = chassisLayer
            setPadding(dp(5), dp(5), dp(5), dp(5))
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(10).toFloat())
                }
            }
        }

        val pillarsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply {
                bottomMargin = dp(4)
            }
        }

        lateinit var rebuildPillars: () -> Unit

        // ---------- 1. Slim Vertical Action Rail (inner edge) ----------
        val rail = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                dp(34),
                ViewGroup.LayoutParams.MATCH_PARENT,
            ).apply {
                if (isLeft) marginStart = dp(4) else marginEnd = dp(4)
            }
        }

        val closeBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageTintList = ColorStateList.valueOf(Color.parseColor("#FFD2DC"))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = keycapRipple(makeGlassRect(dp(8).toFloat(), "#CC2E0A16", "#E019050B", COLOR_CRIMSON, dp(1f)))
            contentDescription = "Close Stream Deck"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(28),
            ).apply { bottomMargin = dp(3) }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onDismiss()
            }
        }
        rail.addView(closeBtn)

        fun addVerticalRailButton(
            label: String,
            iconRes: Int?,
            isMoonIcon: Boolean = false,
            accentHex: String,
            topHex: String,
            bottomHex: String,
            onClick: () -> Unit,
        ) {
            val btn = VerticalRailButton(
                context = context,
                label = label,
                iconRes = iconRes,
                drawMoonIcon = isMoonIcon,
                accentColor = Color.parseColor(accentHex),
                topColor = Color.parseColor(topHex),
                bottomColor = Color.parseColor(bottomHex),
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ).apply { topMargin = dp(3) }
                setOnClickListener {
                    onInteraction()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onClick()
                }
            }
            rail.addView(btn)
        }

        addVerticalRailButton("SLEEP", null, isMoonIcon = true, accentHex = "#C084FC", topHex = "#CC231040", bottomHex = "#E6120724") {
            onDismiss()
            runCatching { onOpenSleepTimer() }
        }
        addVerticalRailButton("MUTE ALL", R.drawable.baseline_volume_off_black_24, accentHex = COLOR_CRIMSON, topHex = "#CC2A0814", bottomHex = "#E6140409") {
            stateProvider().streams.forEach { s ->
                MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                    viewModel.setAudioVolume(id, 0f)
                    pillarVolumeUpdaters[id]?.invoke(0f)
                }
            }
            updateMasterAudioFn?.invoke(0f, true)
        }
        addVerticalRailButton("EQUALIZE", R.drawable.ic_pref_tune, accentHex = "#C084FC", topHex = "#CC21103A", bottomHex = "#E6110620") {
            val streams = stateProvider().streams
            val equalVol = (1.0f / streams.size.coerceAtLeast(1)).coerceIn(0.15f, 1f)
            streams.forEach { s ->
                MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                    viewModel.setAudioVolume(id, equalVol)
                    pillarVolumeUpdaters[id]?.invoke(equalVol)
                }
            }
            updateMasterAudioFn?.invoke(equalVol, true)
        }
        addVerticalRailButton("SOLO", R.drawable.ic_pref_star, accentHex = COLOR_CYAN, topHex = "#CC08242C", bottomHex = "#E6041216") {
            val st = stateProvider()
            val active = st.activeIdentity
                ?: st.streams.firstOrNull()?.let { MultiviewSessionReducer.stableIdentity(it) }
            st.streams.forEach { s ->
                MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                    val next = if (id == active) 1f else 0f
                    viewModel.setAudioVolume(id, next)
                    pillarVolumeUpdaters[id]?.invoke(next)
                }
            }
            updateMasterAudioFn?.invoke(1f, true)
        }
        addVerticalRailButton("CLEAR", R.drawable.ic_pref_delete, accentHex = COLOR_AMBER, topHex = "#CC2A1206", bottomHex = "#E6140802") {
            stateProvider().streams.toList().forEach { s ->
                MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                    viewModel.remove(id)
                }
            }
            onDismiss()
        }

        // ---------- 2. Main Column (Top 4 Pillars + Bottom 3 Control Bars) ----------
        val mainCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f,
            )
        }
        mainCol.addView(pillarsRow)

        val bottomControls = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        // Helper for press-and-hold +/- buttons
        @SuppressLint("ClickableViewAccessibility")
        fun makeStepButton(
            symbol: String,
            accentColor: Int,
            heightDp: Int,
            onStep: () -> Unit,
        ): TextView {
            val btn = TextView(context).apply {
                text = symbol
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                background = keycapRipple(
                    GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(
                            ColorUtils.setAlphaComponent(accentColor, 0x45),
                            ColorUtils.setAlphaComponent(accentColor, 0x20),
                        ),
                    ).apply {
                        cornerRadius = dp(6).toFloat()
                        setStroke(dp(1f).coerceAtLeast(1), ColorUtils.setAlphaComponent(accentColor, 0xCC))
                    },
                )
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(heightDp))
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

        // ---------- Bottom Bar 1: ALL (lime-yellow + Auto-160p quality buttons) ----------
        val voltColor = Color.parseColor(COLOR_VOLT)
        val initialState = stateProvider()
        val initialMasterVol = initialState.streams.firstOrNull()?.let { s ->
            MultiviewSessionReducer.stableIdentity(s)?.let { viewModel.audioVolume(it) }
        } ?: 1f

        val allCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeGlassRect(dp(9).toFloat(), "#D8162106", "#E6090E02", COLOR_VOLT, dp(1.1f))
            setPadding(dp(6), dp(4), dp(6), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(3) }
        }
        val allTopRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(23),
            ).apply { bottomMargin = dp(3) }
        }
        val allIcon = ImageView(context).apply {
            setImageResource(R.drawable.baseline_volume_up_black_24)
            imageTintList = ColorStateList.valueOf(voltColor)
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(4) }
        }
        val allPctText = TextView(context).apply {
            text = "${(initialMasterVol * 100f).roundToInt()}%"
            setTextColor(Color.parseColor("#E9FF99"))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(4)
            }
        }
        lateinit var allSlider: DjFaderView
        fun applyMasterVol(next: Float) {
            val clamped = next.coerceIn(0f, 1f)
            allSlider.setVolume(clamped)
            allPctText.text = "${(clamped * 100f).roundToInt()}%"
            stateProvider().streams.forEach { s ->
                MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                    viewModel.setAudioVolume(id, clamped)
                    pillarVolumeUpdaters[id]?.invoke(clamped)
                }
            }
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
                allPctText.text = "${(v * 100f).roundToInt()}%"
                stateProvider().streams.forEach { s ->
                    MultiviewSessionReducer.stableIdentity(s)?.let { id ->
                        viewModel.setAudioVolume(id, v)
                        pillarVolumeUpdaters[id]?.invoke(v)
                    }
                }
            },
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(22), 1f).apply { marginEnd = dp(3) }
        }
        val allMinus = makeStepButton("−", voltColor, 22) { applyMasterVol(allSlider.getVolume() - VOL_STEP) }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(3)
        }
        val allPlus = makeStepButton("+", voltColor, 22) { applyMasterVol(allSlider.getVolume() + VOL_STEP) }
        updateMasterAudioFn = { vol, updateSlider ->
            val clamped = vol.coerceIn(0f, 1f)
            if (updateSlider) allSlider.setVolume(clamped)
            allPctText.text = "${(clamped * 100f).roundToInt()}%"
        }
        allTopRow.addView(allIcon)
        allTopRow.addView(allSlider)
        allTopRow.addView(allPctText)
        allTopRow.addView(allMinus)
        allTopRow.addView(allPlus)
        allCard.addView(allTopRow)

        val allQualityRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(21),
            )
        }
        val masterPills = mutableListOf<Pair<String?, TextView>>()
        fun styleMasterPill(tv: TextView, active: Boolean) {
            tv.background = if (active) {
                GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.parseColor("#E6C2FF00"), Color.parseColor("#D98AB800")),
                ).apply {
                    cornerRadius = dp(4).toFloat()
                    setStroke(dp(1f).coerceAtLeast(1), Color.WHITE)
                }
            } else {
                GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(Color.parseColor("#99151E08"))
                    setStroke(dp(1f).coerceAtLeast(1), Color.parseColor("#55C2FF00"))
                }
            }
            tv.setTextColor(if (active) Color.parseColor("#0A1002") else Color.parseColor("#E8F5CC"))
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
            val label = qVal ?: autoLabel
            val pill = TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 8.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx > 0) marginStart = dp(2.5f)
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
                    pillarPillUpdaters.forEach { it() }
                }
            }
            masterPills.add(qVal to pill)
            allQualityRow.addView(pill)
        }
        refreshMasterPills()
        allCard.addView(allQualityRow)
        bottomControls.addView(allCard)

        // ---------- Bottom Bar 2: Brightness (gold-yellow right next to ALL) ----------
        if (onReadBrightness != null && onSetBrightness != null) {
            val goldColor = Color.parseColor(COLOR_GOLD)
            var currentBrightness = onReadBrightness().coerceIn(0.01f, 1f)
            val brightCard = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makeGlassRect(dp(9).toFloat(), "#D8241A04", "#E6120C02", COLOR_GOLD, dp(1.1f))
                setPadding(dp(6), dp(3), dp(6), dp(3))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(29),
                ).apply { bottomMargin = dp(3) }
            }
            val sunView = SunIconView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(4) }
            }
            val brightPctText = TextView(context).apply {
                text = "${(currentBrightness * 100f).roundToInt()}%"
                setTextColor(Color.parseColor("#FDE68A"))
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(4)
                }
            }
            lateinit var brightSlider: DjFaderView
            fun applyBrightness(next: Float) {
                currentBrightness = next.coerceIn(0.01f, 1f)
                brightSlider.setVolume(currentBrightness)
                brightPctText.text = "${(currentBrightness * 100f).roundToInt()}%"
                onSetBrightness(currentBrightness)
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
                    onSetBrightness(currentBrightness)
                },
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(22), 1f).apply { marginEnd = dp(3) }
            }
            val bMinus = makeStepButton("−", goldColor, 22) { applyBrightness(currentBrightness - BRIGHTNESS_STEP) }.apply {
                (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(3)
            }
            val bPlus = makeStepButton("+", goldColor, 22) { applyBrightness(currentBrightness + BRIGHTNESS_STEP) }
            brightCard.addView(sunView)
            brightCard.addView(brightSlider)
            brightCard.addView(brightPctText)
            brightCard.addView(bMinus)
            brightCard.addView(bPlus)
            bottomControls.addView(brightCard)
        }

        // ---------- Bottom Bar 3: System Volume (cyan, speaker icon ONLY) ----------
        val cyanColor = Color.parseColor(COLOR_CYAN)
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val maxSysVol = (audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1)
        fun readSysVolFraction(): Float =
            ((audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0).toFloat() / maxSysVol).coerceIn(0f, 1f)

        val sysCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeGlassRect(dp(9).toFloat(), "#D8061F26", "#E6020F14", COLOR_CYAN, dp(1.1f))
            setPadding(dp(6), dp(3), dp(6), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(29),
            )
        }
        val sysIcon = ImageView(context).apply {
            imageTintList = ColorStateList.valueOf(cyanColor)
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(4) }
        }
        val sysPctText = TextView(context).apply {
            setTextColor(Color.parseColor("#B8F8FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(4)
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
            layoutParams = LinearLayout.LayoutParams(0, dp(22), 1f).apply { marginEnd = dp(3) }
        }
        fun stepSysVolume(delta: Int) {
            val cur = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
            val next = (cur + delta).coerceIn(0, maxSysVol)
            audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
            syncSysUi()
        }
        val sysMinus = makeStepButton("−", cyanColor, 22) { stepSysVolume(-1) }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(3)
        }
        val sysPlus = makeStepButton("+", cyanColor, 22) { stepSysVolume(+1) }
        syncSysUi()
        sysCard.addView(sysIcon)
        sysCard.addView(sysSlider)
        sysCard.addView(sysPctText)
        sysCard.addView(sysMinus)
        sysCard.addView(sysPlus)
        bottomControls.addView(sysCard)

        mainCol.addView(bottomControls)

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

        // ---------- Build the 4 Vertical Stream Pillars ----------
        val pillarPalettes = mutableMapOf<String, StreamerPalette>()
        val pillarPaletteAppliers = mutableMapOf<String, (StreamerPalette) -> Unit>()

        fun applyDistinctPalettes() {
            val ids = stateProvider().streams.mapNotNull { MultiviewSessionReducer.stableIdentity(it) }
            val raw = ids.map { id -> pillarPalettes[id] ?: StreamerPaletteCache.fallback(id) }
            val distinct = StreamerPaletteCache.ensureDistinctPalettes(raw)
            ids.forEachIndexed { idx, id -> pillarPaletteAppliers[id]?.invoke(distinct[idx]) }
        }

        rebuildPillars = {
            pillarsRow.removeAllViews()
            healthDotUpdaters.clear()
            pillarVolumeUpdaters.clear()
            pillarPillUpdaters.clear()
            pillarPaletteAppliers.clear()

            val state = stateProvider()
            val streams = state.streams.toList()
            val playback = playbackProvider()
            val healthMap = runCatching { healthProvider() }.getOrDefault(emptyMap())

            streams.forEachIndexed { index, stream ->
                val id = MultiviewSessionReducer.stableIdentity(stream) ?: return@forEachIndexed
                val seedKey = stream.channelLogin?.takeIf { it.isNotBlank() }
                    ?: stream.channelName?.takeIf { it.isNotBlank() }
                    ?: id
                val initialBannerUrl = viewModel.cachedBannerUrl(stream)
                val cached = StreamerPaletteCache.getCached(stream.channelImage, initialBannerUrl)
                val basePalette = cached ?: pillarPalettes[id] ?: StreamerPaletteCache.fallback(seedKey)
                pillarPalettes[id] = basePalette

                val pillar = buildStreamPillar(
                    context = context,
                    dp = ::dp,
                    index = index,
                    totalStreams = streams.size,
                    stream = stream,
                    identity = id,
                    autoLabel = autoLabel,
                    initialPalette = basePalette,
                    initialVolume = viewModel.audioVolume(id),
                    snapshot = playback[id],
                    initialHealth = healthMap[id],
                    viewModel = viewModel,
                    stateProvider = stateProvider,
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
                            rebuildPillars()
                            refreshMasterPills()
                        }
                    },
                    onQualityChanged = { refreshMasterPills() },
                    registerVolumeUpdater = { updater -> pillarVolumeUpdaters[id] = updater },
                    registerPillUpdater = { updater -> pillarPillUpdaters.add(updater) },
                    registerHealthUpdater = { updater -> healthDotUpdaters[id] = updater },
                    registerPaletteApplier = { applier -> pillarPaletteAppliers[id] = applier },
                )
                val lp = LinearLayout.LayoutParams(
                    0,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    1f,
                ).apply {
                    if (index > 0) marginStart = dp(3.5f)
                }
                pillarsRow.addView(pillar, lp)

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
                            pillarPalettes[id] = loaded
                            applyDistinctPalettes()
                        }
                    }
                }
            }
            applyDistinctPalettes()
            refreshMasterPills()
        }

        rebuildPillars()

        if (isLeft) {
            chassis.addView(mainCol)
            chassis.addView(rail)
        } else {
            chassis.addView(rail)
            chassis.addView(mainCol)
        }

        return BuildResult(
            chassis = chassis,
            widthPx = widthPx,
            heightPx = heightPx,
            volumeReceiver = volumeReceiver,
            syncSystemVolumeUi = syncSysUi,
            updateHealth = { map ->
                healthDotUpdaters.forEach { (id, updater) -> updater(map[id]) }
            },
        )
    }

    private fun buildStreamPillar(
        context: Context,
        dp: (Int) -> Int,
        index: Int,
        totalStreams: Int,
        stream: Stream,
        identity: String,
        autoLabel: String,
        initialPalette: StreamerPalette,
        initialVolume: Float,
        snapshot: MultiviewPlaybackSnapshot?,
        initialHealth: MultiviewLiveHealth?,
        viewModel: MultiviewViewModel,
        stateProvider: () -> MultiviewSessionState,
        onHoldStateChanged: (Boolean) -> Unit,
        onInteraction: () -> Unit,
        makeStepButton: (String, Int, Int, () -> Unit) -> TextView,
        onOpenNormalPlayer: () -> Unit,
        onRemoved: () -> Unit,
        onQualityChanged: () -> Unit,
        registerVolumeUpdater: ((Float) -> Unit) -> Unit,
        registerPillUpdater: (() -> Unit) -> Unit,
        registerHealthUpdater: ((MultiviewLiveHealth?) -> Unit) -> Unit,
        registerPaletteApplier: ((StreamerPalette) -> Unit) -> Unit,
    ): LinearLayout {
        var palette = initialPalette
        var currentVol = initialVolume.coerceIn(0f, 1f)
        var lastNonZeroVol = if (currentVol > 0.01f) currentVol else 0.7f

        val pillar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        // Top compact header: Avatar + #N + live/buf status dot (no names!)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(22),
            ).apply { bottomMargin = dp(3) }
        }
        val avatar = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(3) }
            loadStreamProfileImage(context, this, stream)
        }
        val slotLabel = TextView(context).apply {
            text = "#${index + 1}"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
        }
        val healthDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginStart = dp(3) }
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
            }
        }
        updateHealthDot(initialHealth)
        registerHealthUpdater(::updateHealthDot)
        header.addView(avatar)
        header.addView(slotLabel)
        header.addView(healthDot)
        pillar.addView(header)

        // Body: 2 clean sub-columns (Left: +/−, %, vertical slider, 2x2 icons; Right: Auto-160p stack)
        val body = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }

        val leftCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1.08f,
            ).apply { marginEnd = dp(3) }
        }

        val stepRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(22),
            ).apply { bottomMargin = dp(2) }
        }

        val pctText = TextView(context).apply {
            text = "${(currentVol * 100f).roundToInt()}%"
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 8.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(1) }
        }

        lateinit var slider: VerticalVolumeSliderView
        lateinit var muteBtn: ImageButton
        lateinit var audioOnlyBtn: ImageButton

        fun syncVolUi(v: Float, updateSlider: Boolean = true) {
            currentVol = v.coerceIn(0f, 1f)
            if (currentVol > 0.01f) lastNonZeroVol = currentVol
            if (updateSlider) slider.setValue(currentVol)
            pctText.text = "${(currentVol * 100f).roundToInt()}%"
            muteBtn.setImageResource(
                if (currentVol <= 0.01f) R.drawable.baseline_volume_off_black_24 else R.drawable.baseline_volume_up_black_24,
            )
            muteBtn.imageTintList = ColorStateList.valueOf(
                if (currentVol <= 0.01f) Color.parseColor(COLOR_CRIMSON) else palette.highlight,
            )
        }
        registerVolumeUpdater { v -> syncVolUi(v, updateSlider = true) }

        val plusBtn = makeStepButton("+", palette.primary, 22) {
            val next = (currentVol + VOL_STEP).coerceIn(0f, 1f)
            viewModel.setAudioVolume(identity, next)
            syncVolUi(next)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = dp(2)
            }
        }
        val minusBtn = makeStepButton("−", palette.primary, 22) {
            val next = (currentVol - VOL_STEP).coerceIn(0f, 1f)
            viewModel.setAudioVolume(identity, next)
            syncVolUi(next)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        stepRow.addView(plusBtn)
        stepRow.addView(minusBtn)

        slider = VerticalVolumeSliderView(
            context = context,
            initialValue = currentVol,
            palette = palette,
            onHoldStateChanged = onHoldStateChanged,
            onValueChanged = { v ->
                onInteraction()
                viewModel.setAudioVolume(identity, v)
                syncVolUi(v, updateSlider = false)
            },
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ).apply {
                topMargin = dp(1)
                bottomMargin = dp(3)
            }
        }

        fun makeMiniIcon(iconRes: Int, tint: Int, bgHex: String, strokeColor: Int, onClick: () -> Unit): ImageButton =
            ImageButton(context).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                imageTintList = ColorStateList.valueOf(tint)
                setPadding(dp(3), dp(3), dp(3), dp(3))
                background = keycapRipple(
                    GradientDrawable().apply {
                        cornerRadius = dp(4).toFloat()
                        setColor(Color.parseColor(bgHex))
                        setStroke(dp(1).coerceAtLeast(1), strokeColor)
                    },
                )
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    onInteraction()
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onClick()
                }
            }

        val iconsRow1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(20)).apply {
                bottomMargin = dp(2)
            }
        }
        muteBtn = makeMiniIcon(
            if (currentVol <= 0.01f) R.drawable.baseline_volume_off_black_24 else R.drawable.baseline_volume_up_black_24,
            if (currentVol <= 0.01f) Color.parseColor(COLOR_CRIMSON) else palette.highlight,
            "#88101424",
            ColorUtils.setAlphaComponent(palette.primary, 0x88),
        ) {
            val next = if (currentVol <= 0.01f) lastNonZeroVol else 0f
            viewModel.setAudioVolume(identity, next)
            syncVolUi(next)
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(2)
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
        iconsRow1.addView(muteBtn)
        iconsRow1.addView(audioOnlyBtn)

        val iconsRow2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(20))
        }
        val expandBtn = makeMiniIcon(
            R.drawable.ic_pref_fullscreen,
            Color.parseColor("#E2E8F0"),
            "#88101424",
            ColorUtils.setAlphaComponent(palette.primary, 0x88),
        ) {
            onOpenNormalPlayer()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(2)
        }
        val removeBtn = makeMiniIcon(
            R.drawable.ic_close,
            Color.parseColor("#FF8AA8"),
            "#88260813",
            Color.parseColor("#99FF2E63"),
        ) {
            onRemoved()
        }
        iconsRow2.addView(expandBtn)
        iconsRow2.addView(removeBtn)

        leftCol.addView(stepRow)
        leftCol.addView(pctText)
        leftCol.addView(slider)
        leftCol.addView(iconsRow1)
        leftCol.addView(iconsRow2)

        // Right sub-column: 6 stacked Auto-160p pills
        val rightCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                0.96f,
            )
        }
        val pills = mutableListOf<Pair<String?, TextView>>()
        fun stylePills() {
            val activeQuality = stateProvider().qualityOverrides[identity]?.trim()?.takeIf { it.isNotEmpty() }
            refreshAudioOnlyBtn()
            pills.forEach { (qVal, tv) ->
                val active = qVal == activeQuality
                tv.background = if (active) {
                    GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(palette.primary, palette.secondary),
                    ).apply {
                        cornerRadius = dp(4).toFloat()
                        setStroke(dp(1).coerceAtLeast(1), palette.highlight)
                    }
                } else {
                    GradientDrawable().apply {
                        cornerRadius = dp(4).toFloat()
                        setColor(Color.parseColor("#880D1120"))
                        setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(palette.primary, 0x44))
                    }
                }
                val isBright = ColorUtils.calculateLuminance(palette.primary) > 0.55
                tv.setTextColor(
                    if (active) (if (isBright) Color.BLACK else Color.WHITE)
                    else Color.parseColor("#DCE6F5"),
                )
            }
        }
        registerPillUpdater(::stylePills)

        (listOf<String?>(null) + STANDARD_QUALITIES).forEachIndexed { qIdx, qVal ->
            val label = qVal ?: autoLabel
            val pill = TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (totalStreams >= 4) 7.5f else 9f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ).apply {
                    if (qIdx > 0) topMargin = dp(2)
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
            rightCol.addView(pill)
        }

        body.addView(leftCol)
        body.addView(rightCol)
        pillar.addView(body)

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
            pillar.background = LayerDrawable(arrayOf(border, fill)).apply {
                val inset = dp(1).coerceAtLeast(1)
                setLayerInset(1, inset, inset, inset, inset)
            }
            slotLabel.setTextColor(next.highlight)
            pctText.setTextColor(next.highlight)
            slider.setPalette(next)
            fun restyleStep(tv: TextView) {
                tv.background = keycapRipple(
                    GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(
                            ColorUtils.setAlphaComponent(next.primary, 0x45),
                            ColorUtils.setAlphaComponent(next.secondary, 0x22),
                        ),
                    ).apply {
                        cornerRadius = dp(5).toFloat()
                        setStroke(dp(1).coerceAtLeast(1), ColorUtils.setAlphaComponent(next.highlight, 0xC8))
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
        return pillar
    }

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

/**
 * Glowing vertical volume slider with dual-tone neon streamer gradient,
 * outer bloom, luminous pill thumb, and haptic feedback.
 */
@SuppressLint("ViewConstructor")
private class VerticalVolumeSliderView(
    context: Context,
    initialValue: Float,
    private var palette: StreamerPalette,
    private val onHoldStateChanged: (Boolean) -> Unit,
    private val onValueChanged: (Float) -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private var value = initialValue.coerceIn(0f, 1f)
    private var isDragging = false
    private var lastHapticBucket = (value * 10f).roundToInt()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#880A0D18")
    }
    private val trackStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.9f)
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val thumbCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }
    private val rect = RectF()
    private val thumbRect = RectF()

    init {
        isClickable = true
        isFocusable = true
        refreshColors()
    }

    fun setPalette(next: StreamerPalette) {
        palette = next
        refreshColors()
        invalidate()
    }

    fun setValue(next: Float) {
        if (isDragging) return
        val clamped = next.coerceIn(0f, 1f)
        if (clamped != value) {
            value = clamped
            invalidate()
        }
    }

    private fun refreshColors() {
        trackStrokePaint.color = ColorUtils.setAlphaComponent(palette.primary, 0x66)
        glowPaint.color = ColorUtils.setAlphaComponent(palette.primary, 0x44)
        thumbGlowPaint.color = ColorUtils.setAlphaComponent(palette.highlight, 0x66)
        thumbFillPaint.color = ColorUtils.blendARGB(palette.primary, Color.BLACK, 0.72f)
        thumbStrokePaint.color = palette.highlight
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val top = dp(7f)
        val bottom = (h - dp(7f)).coerceAtLeast(top + dp(12f))
        val span = (bottom - top).coerceAtLeast(1f)
        val trackHalfW = dp(3.2f)

        rect.set(cx - trackHalfW, top, cx + trackHalfW, bottom)
        canvas.drawRoundRect(rect, trackHalfW, trackHalfW, trackPaint)
        canvas.drawRoundRect(rect, trackHalfW, trackHalfW, trackStrokePaint)

        val thumbY = bottom - value * span
        if (value > 0.01f) {
            rect.set(cx - trackHalfW - dp(3f), thumbY, cx + trackHalfW + dp(3f), bottom)
            canvas.drawRoundRect(rect, dp(6f), dp(6f), glowPaint)

            fillPaint.shader = LinearGradient(
                cx, bottom, cx, top,
                intArrayOf(palette.secondary, palette.primary, palette.highlight),
                null,
                Shader.TileMode.CLAMP,
            )
            rect.set(cx - trackHalfW, thumbY, cx + trackHalfW, bottom)
            canvas.drawRoundRect(rect, trackHalfW, trackHalfW, fillPaint)
        }

        val thumbW = (w * 0.72f).coerceIn(dp(16f), dp(26f))
        val thumbH = dp(9f)
        thumbRect.set(
            cx - thumbW / 2f,
            (thumbY - thumbH / 2f).coerceIn(top - dp(2f), bottom - thumbH + dp(2f)),
            cx + thumbW / 2f,
            (thumbY + thumbH / 2f).coerceIn(top + thumbH - dp(2f), bottom + dp(2f)),
        )
        canvas.drawRoundRect(
            RectF(thumbRect.left - dp(2f), thumbRect.top - dp(2f), thumbRect.right + dp(2f), thumbRect.bottom + dp(2f)),
            dp(5f),
            dp(5f),
            thumbGlowPaint,
        )
        canvas.drawRoundRect(thumbRect, dp(4.5f), dp(4.5f), thumbFillPaint)
        canvas.drawRoundRect(thumbRect, dp(4.5f), dp(4.5f), thumbStrokePaint)
        canvas.drawRoundRect(
            RectF(cx - thumbW * 0.24f, thumbRect.centerY() - dp(0.9f), cx + thumbW * 0.24f, thumbRect.centerY() + dp(0.9f)),
            dp(1f),
            dp(1f),
            thumbCorePaint,
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                isDragging = true
                onHoldStateChanged(true)
                updateFromY(event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) updateFromY(event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    isDragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onHoldStateChanged(false)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromY(y: Float) {
        val top = dp(7f)
        val bottom = (height.toFloat() - dp(7f)).coerceAtLeast(top + dp(12f))
        val norm = (1f - (y - top) / (bottom - top)).coerceIn(0f, 1f)
        val snapped = when {
            norm < 0.03f -> 0f
            norm > 0.97f -> 1f
            else -> norm
        }
        if (snapped != value) {
            value = snapped
            val bucket = (value * 10f).roundToInt()
            if (bucket != lastHapticBucket) {
                lastHapticBucket = bucket
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            invalidate()
            onValueChanged(value)
        }
    }

    private fun dp(v: Float): Float = v * density
}

/** Slim vertical rail button with icon + crisp rotated label. */
@SuppressLint("ViewConstructor")
private class VerticalRailButton(
    context: Context,
    private val label: String,
    iconRes: Int?,
    private val drawMoonIcon: Boolean,
    @ColorInt private val accentColor: Int,
    @ColorInt topColor: Int,
    @ColorInt bottomColor: Int,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val icon = iconRes?.let { ContextCompat.getDrawable(context, it)?.mutate() }?.apply {
        setTint(ColorUtils.blendARGB(accentColor, Color.WHITE, 0.3f))
    }
    private val moonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.3f)
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.65f)
        textSize = dp(7.4f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
        letterSpacing = 0.07f
    }

    init {
        isClickable = true
        isFocusable = true
        background = RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(accentColor, 0x44)),
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(topColor, bottomColor),
            ).apply {
                cornerRadius = dp(7f)
                setStroke(dp(1f).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(accentColor, 0xCC))
            },
            null,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val iconSize = dp(12f).toInt()
        val iconTop = dp(5f).toInt()
        val iconLeft = ((w - iconSize) / 2f).toInt()
        if (drawMoonIcon) {
            val cx = w / 2f
            val cy = iconTop + iconSize / 2f
            val r = dp(4.8f)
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

        val textAreaTop = iconTop + iconSize + dp(3f)
        val textCenterY = (textAreaTop + h - dp(4f)) / 2f
        canvas.save()
        canvas.translate(w / 2f, textCenterY)
        canvas.rotate(-90f)
        val fm = textPaint.fontMetrics
        val baseline = -(fm.ascent + fm.descent) / 2f
        canvas.drawText(label, 0f, baseline, textPaint)
        canvas.restore()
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
