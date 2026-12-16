package com.github.andreyasadchy.xtra.ui.multiview.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

enum class StreamDeckKnobSide {
    NONE,
    LEFT,
    RIGHT,
}

sealed interface KnobTargetId {
    data object HeaderSleep : KnobTargetId
    data object HeaderClose : KnobTargetId
    data object SystemMute : KnobTargetId
    data object SystemSlider : KnobTargetId
    data object MasterQuality : KnobTargetId
    data object MasterMute : KnobTargetId
    data object MasterSlider : KnobTargetId

    sealed interface StreamTarget : KnobTargetId {
        val streamId: String
    }

    data class StreamReorder(override val streamId: String) : StreamTarget
    data class StreamWatch(override val streamId: String) : StreamTarget
    data class StreamLive(override val streamId: String) : StreamTarget
    data class StreamAudioOnly(override val streamId: String) : StreamTarget
    data class StreamOpen(override val streamId: String) : StreamTarget
    data class StreamRemove(override val streamId: String) : StreamTarget
    data class StreamMute(override val streamId: String) : StreamTarget
    data class StreamSlider(override val streamId: String) : StreamTarget
    data class StreamQuality(override val streamId: String) : StreamTarget
    data class Macro(val key: String) : KnobTargetId
}

class KnobTarget(
    val id: KnobTargetId,
    @ColorInt val accentColor: Int,
    val isAdjustable: Boolean,
    val cornerRadiusDp: Float = 6f,
    val viewProvider: () -> View?,
    val statusProvider: (() -> String)? = null,
    val onClick: (() -> Unit)? = null,
    val onAdjust: ((deltaSteps: Int) -> Boolean)? = null,
)

class StreamDeckKnobController(
    private val context: Context,
    private val knobView: RotaryKnobView,
    private val streamScroll: ScrollView,
) {
    private val targets = ArrayList<KnobTarget>()
    private var focusedIndex: Int = -1
    private var latched: Boolean = false
    private var highlightedView: View? = null
    private var hasInitializedFocus: Boolean = false

    private val density = context.resources.displayMetrics.density
    private fun dp(value: Float): Int = (value * density).roundToInt()

    init {
        knobView.bindCallbacks(
            canLatchCurrent = { focusedTarget()?.isAdjustable == true },
            isLatched = { latched },
            onLatch = {
                if (focusedTarget()?.isAdjustable == true) {
                    latched = true
                    knobView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    syncFocusVisuals(scrollIntoView = false)
                }
            },
            onUnlatch = {
                if (latched) {
                    latched = false
                    syncFocusVisuals(scrollIntoView = false)
                }
            },
            onTap = {
                val target = focusedTarget() ?: return@bindCallbacks
                if (latched) {
                    latched = false
                    knobView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    syncFocusVisuals(scrollIntoView = false)
                } else if (target.isAdjustable) {
                    latched = true
                    knobView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    syncFocusVisuals(scrollIntoView = false)
                } else {
                    knobView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    target.onClick?.invoke()
                }
            },
            onRotateStep = { deltaSteps ->
                val target = focusedTarget() ?: return@bindRotateStep false
                if (latched) {
                    val changed = target.onAdjust?.invoke(deltaSteps) ?: false
                    if (changed) {
                        knobView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } else {
                        knobView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    }
                    syncFocusVisuals(scrollIntoView = target.id is KnobTargetId.StreamReorder)
                    changed
                } else {
                    val moved = stepCursor(deltaSteps)
                    if (moved) {
                        knobView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    moved
                }
            },
        )
    }

    fun setTargets(newTargets: List<KnobTarget>, preferredFocusId: KnobTargetId? = null) {
        val prevId = preferredFocusId ?: focusedTarget()?.id
        clearHighlightDrawable()
        targets.clear()
        targets.addAll(newTargets)

        if (targets.isEmpty()) {
            focusedIndex = -1
            latched = false
            knobView.updateVisualState(Color.parseColor("#A855F7"), latched = false, adjustable = false, statusText = null)
            return
        }

        val resolvedIndex = when {
            prevId != null -> targets.indexOfFirst { it.id == prevId }.takeIf { it >= 0 }
            else -> null
        } ?: if (!hasInitializedFocus) {
            targets.indexOfFirst { it.id is KnobTargetId.StreamTarget }.takeIf { it >= 0 } ?: 0
        } else {
            focusedIndex.coerceIn(0, targets.lastIndex)
        }

        hasInitializedFocus = true
        focusedIndex = resolvedIndex.coerceIn(0, targets.lastIndex)
        if (latched && focusedTarget()?.isAdjustable != true) {
            latched = false
        }
        syncFocusVisuals(scrollIntoView = preferredFocusId != null)
    }

    fun refreshFocusVisuals() {
        syncFocusVisuals(scrollIntoView = false)
    }

    fun clearFocusVisuals() {
        clearHighlightDrawable()
        latched = false
    }

    private fun focusedTarget(): KnobTarget? = targets.getOrNull(focusedIndex)

    private fun stepCursor(deltaSteps: Int): Boolean {
        if (targets.isEmpty() || deltaSteps == 0) return false
        val next = (focusedIndex + deltaSteps).coerceIn(0, targets.lastIndex)
        if (next == focusedIndex) return false
        focusedIndex = next
        syncFocusVisuals(scrollIntoView = true)
        return true
    }

    private fun clearHighlightDrawable() {
        val prev = highlightedView ?: return
        prev.foreground = null
        prev.animate().cancel()
        prev.scaleX = 1f
        prev.scaleY = 1f
        highlightedView = null
    }

    private fun syncFocusVisuals(scrollIntoView: Boolean) {
        val target = focusedTarget()
        if (target == null) {
            clearHighlightDrawable()
            knobView.updateVisualState(Color.parseColor("#A855F7"), latched = false, adjustable = false, statusText = null)
            return
        }

        val targetView = target.viewProvider()
        if (targetView !== highlightedView) {
            clearHighlightDrawable()
        }

        if (targetView != null) {
            val strokePx = dp(if (latched) 2.5f else 2f).coerceAtLeast(1)
            val glowStroke = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = target.cornerRadiusDp * density
                setColor(ColorUtils.setAlphaComponent(target.accentColor, if (latched) 0x42 else 0x26))
                setStroke(strokePx, ColorUtils.setAlphaComponent(target.accentColor, 0xF5))
            }
            targetView.foreground = glowStroke
            val scale = if (latched) 1.055f else 1.035f
            targetView.scaleX = scale
            targetView.scaleY = scale
            highlightedView = targetView

            if (scrollIntoView) {
                ensureTargetVisible(targetView)
            }
        }

        val status = target.statusProvider?.invoke()
        knobView.updateVisualState(
            accentColor = target.accentColor,
            latched = latched,
            adjustable = target.isAdjustable,
            statusText = status,
        )
    }

    private fun ensureTargetVisible(targetView: View) {
        if (!isDescendantOf(targetView, streamScroll)) {
            if (streamScroll.scrollY > 0) {
                streamScroll.smoothScrollTo(0, 0)
            }
            return
        }
        streamScroll.post {
            if (!targetView.isAttachedToWindow || streamScroll.height <= 0) return@post
            val rect = Rect(0, 0, targetView.width, targetView.height)
            streamScroll.offsetDescendantRectToMyCoords(targetView, rect)
            val pad = dp(18f)
            val visibleTop = streamScroll.scrollY + pad
            val visibleBottom = streamScroll.scrollY + streamScroll.height - pad
            if (rect.top < visibleTop) {
                streamScroll.smoothScrollTo(0, (rect.top - pad).coerceAtLeast(0))
            } else if (rect.bottom > visibleBottom) {
                streamScroll.smoothScrollTo(0, (rect.bottom + pad - streamScroll.height).coerceAtLeast(0))
            }
        }
    }

    private fun isDescendantOf(child: View, ancestor: View): Boolean {
        var current = child.parent
        while (current != null) {
            if (current === ancestor) return true
            current = current.parent
        }
        return false
    }
}

/**
 * 3D translucent smoked-glass rotary encoder dial for one-handed Stream Deck control.
 *
 * Interaction model:
 * - Touch anywhere on the outer dial & rotate: steps cursor (or adjusts when latched).
 * - Tap anywhere with no rotation: clicks instant buttons, or latches adjustable controls.
 * - Press center cap, slide out to the dial edge, and rotate: automatically latches adjustable
 *   controls for that spin, then unlatches cleanly the moment the finger lifts.
 */
@SuppressLint("ClickableViewAccessibility")
class RotaryKnobView(
    context: Context,
    private val onHoldStateChanged: (Boolean) -> Unit,
) : View(context) {

    private var accentPaletteColors: IntArray = intArrayOf(
        Color.parseColor("#00E5FF"),
        Color.parseColor("#C2FF00"),
        Color.parseColor("#A855F7"),
        Color.parseColor("#F472B6"),
        Color.parseColor("#00E5FF"),
    )

    @ColorInt
    private var activeAccentColor: Int = Color.parseColor("#A855F7")
    private var isLatched: Boolean = false
    private var isAdjustableTarget: Boolean = false
    private var statusText: String? = null
    private var visualAngleDeg: Float = -90f
    private var isPressedState: Boolean = false
    private var pressedInCenter: Boolean = false

    private var canLatchCurrent: () -> Boolean = { false }
    private var isLatchedState: () -> Boolean = { false }
    private var onLatch: () -> Unit = {}
    private var onUnlatch: () -> Unit = {}
    private var onTap: () -> Unit = {}
    private var onRotateStep: (Int) -> Boolean = { false }

    private val density = context.resources.displayMetrics.density
    private val tapSlopPx = TAP_SLOP_DP * density
    private fun dpToPx(value: Float): Float = value * density

    private var downX: Float = 0f
    private var downY: Float = 0f
    private var startedInCenter: Boolean = false
    private var rotatedThisGesture: Boolean = false
    private var lastValidAngleDeg: Float? = null
    private var accumulatedDeg: Float = 0f
    private var lastDirection: Int = 0

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val glassBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val bevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pointerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val centerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val centerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val statusTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val subHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CCCBD5E1")
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val sweepMatrix = Matrix()
    private val ringBounds = RectF()
    private var sweepShader: SweepGradient? = null

    fun bindCallbacks(
        canLatchCurrent: () -> Boolean,
        isLatched: () -> Boolean,
        onLatch: () -> Unit,
        onUnlatch: () -> Unit,
        onTap: () -> Unit,
        onRotateStep: (Int) -> Boolean,
    ) {
        this.canLatchCurrent = canLatchCurrent
        this.isLatchedState = isLatched
        this.onLatch = onLatch
        this.onUnlatch = onUnlatch
        this.onTap = onTap
        this.onRotateStep = onRotateStep
    }

    fun setPaletteColors(colors: List<Int>) {
        val merged = buildList {
            add(Color.parseColor("#00E5FF"))
            add(Color.parseColor("#C2FF00"))
            add(Color.parseColor("#A855F7"))
            colors.forEach { color ->
                add(ColorUtils.setAlphaComponent(color, 0xFF))
            }
            add(Color.parseColor("#00E5FF"))
        }
        accentPaletteColors = merged.toIntArray()
        sweepShader = null
        invalidate()
    }

    fun updateVisualState(
        @ColorInt accentColor: Int,
        latched: Boolean,
        adjustable: Boolean,
        statusText: String?,
    ) {
        this.activeAccentColor = ColorUtils.setAlphaComponent(accentColor, 0xFF)
        this.isLatched = latched
        this.isAdjustableTarget = adjustable
        this.statusText = statusText
        invalidate()
    }

    fun containsRawPoint(rawX: Int, rawY: Int): Boolean {
        if (!isShown || width <= 0 || height <= 0) return false
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val cx = loc[0] + width / 2f
        val cy = loc[1] + height / 2f
        val radius = minOf(width, height) / 2f + dpToPx(8f)
        return hypot(rawX - cx, rawY - cy) <= radius
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        sweepShader = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w / 2f
        val cy = h / 2f
        val fullRadius = minOf(w, h) / 2f
        val dialRadius = fullRadius - dpToPx(6f)
        if (dialRadius <= 0f) return

        // 1. Ambient outer glow matching focused/latched item color
        haloPaint.shader = RadialGradient(
            cx,
            cy,
            fullRadius,
            intArrayOf(
                ColorUtils.setAlphaComponent(activeAccentColor, if (isLatched) 0x8C else 0x42),
                ColorUtils.setAlphaComponent(activeAccentColor, if (isLatched) 0x36 else 0x16),
                Color.TRANSPARENT,
            ),
            floatArrayOf(0.55f, 0.82f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, fullRadius, haloPaint)

        // 2. Translucent smoked-glass 3D dial base
        glassBodyPaint.shader = RadialGradient(
            cx - dialRadius * 0.18f,
            cy - dialRadius * 0.22f,
            dialRadius * 1.15f,
            intArrayOf(
                Color.parseColor("#E31B1E36"),
                Color.parseColor("#DC0D0E1B"),
                Color.parseColor("#ED05060C"),
            ),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, dialRadius, glassBodyPaint)

        // 3. Multi-streamer rainbow glass rim (shifts cleanly to solid bright accent while latched)
        val ringStrokeW = dpToPx(if (isLatched) 4.2f else 3f)
        val ringR = dialRadius - ringStrokeW / 2f - dpToPx(1f)
        ringBounds.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
        outerRingPaint.strokeWidth = ringStrokeW
        if (isLatched) {
            outerRingPaint.shader = null
            outerRingPaint.color = activeAccentColor
        } else {
            val shader = sweepShader ?: SweepGradient(cx, cy, accentPaletteColors, null).also {
                sweepShader = it
            }
            sweepMatrix.setRotate(visualAngleDeg * 0.25f, cx, cy)
            shader.setLocalMatrix(sweepMatrix)
            outerRingPaint.shader = shader
            outerRingPaint.color = Color.WHITE
            outerRingPaint.alpha = 215
        }
        canvas.drawOval(ringBounds, outerRingPaint)

        // 4. Subtle 3D glass top specular lip
        bevelPaint.strokeWidth = dpToPx(1.1f)
        bevelPaint.shader = null
        bevelPaint.color = Color.parseColor("#38FFFFFF")
        canvas.drawCircle(cx, cy, dialRadius - dpToPx(5f), bevelPaint)

        // 5. 24 precision etched bezel ticks
        val tickOuter = dialRadius - dpToPx(6.5f)
        for (i in 0 until 24) {
            val deg = i * 15f
            val rad = Math.toRadians(deg.toDouble())
            val isMajor = i % 3 == 0
            val tickLen = dpToPx(if (isMajor) 5.5f else 3f)
            val x1 = cx + (tickOuter - tickLen) * cos(rad).toFloat()
            val y1 = cy + (tickOuter - tickLen) * sin(rad).toFloat()
            val x2 = cx + tickOuter * cos(rad).toFloat()
            val y2 = cy + tickOuter * sin(rad).toFloat()
            tickPaint.strokeWidth = dpToPx(if (isMajor) 1.5f else 0.9f)
            tickPaint.color = if (isMajor) {
                ColorUtils.setAlphaComponent(activeAccentColor, 0xCC)
            } else {
                Color.parseColor("#55CBD5E1")
            }
            canvas.drawLine(x1, y1, x2, y2, tickPaint)
        }

        // 6. Rotating neon pointer notch
        val pointerRad = Math.toRadians(visualAngleDeg.toDouble())
        val capBaseRadius = dialRadius * CENTER_CAP_RATIO
        val pInner = capBaseRadius + dpToPx(3.5f)
        val pOuter = dialRadius - dpToPx(4.5f)
        val px1 = cx + pInner * cos(pointerRad).toFloat()
        val py1 = cy + pInner * sin(pointerRad).toFloat()
        val px2 = cx + pOuter * cos(pointerRad).toFloat()
        val py2 = cy + pOuter * sin(pointerRad).toFloat()
        pointerPaint.strokeWidth = dpToPx(3f)
        pointerPaint.color = activeAccentColor
        canvas.drawLine(px1, py1, px2, py2, pointerPaint)
        pointerGlowPaint.color = Color.WHITE
        canvas.drawCircle(px2, py2, dpToPx(1.8f), pointerGlowPaint)

        // 7. Recessed 3D tactile center cap (depresses subtly on press)
        val capScale = when {
            isPressedState && pressedInCenter -> 0.91f
            isPressedState -> 0.96f
            else -> 1f
        }
        val capR = capBaseRadius * capScale
        centerFillPaint.shader = RadialGradient(
            cx - capR * 0.25f,
            cy - capR * 0.30f,
            capR * 1.2f,
            intArrayOf(
                ColorUtils.blendARGB(activeAccentColor, Color.parseColor("#181A2E"), if (isLatched) 0.56f else 0.78f),
                ColorUtils.blendARGB(activeAccentColor, Color.parseColor("#070811"), 0.88f),
            ),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, capR, centerFillPaint)

        centerStrokePaint.strokeWidth = dpToPx(if (isLatched) 2.3f else 1.5f)
        centerStrokePaint.color = ColorUtils.setAlphaComponent(activeAccentColor, if (isLatched) 0xFF else 0xD4)
        canvas.drawCircle(cx, cy, capR, centerStrokePaint)

        // 8. Center cap label / readout
        val mainLabel = statusText?.takeIf { it.isNotBlank() }
        if (mainLabel != null) {
            statusTextPaint.textSize = dpToPx(if (mainLabel.length >= 4) 10.5f else 12f)
            statusTextPaint.color = Color.WHITE
            val textY = if (isLatched || isAdjustableTarget) {
                cy + statusTextPaint.textSize * 0.14f
            } else {
                cy + statusTextPaint.textSize * 0.35f
            }
            canvas.drawText(mainLabel, cx, textY, statusTextPaint)

            if (isLatched) {
                subHintPaint.textSize = dpToPx(7.2f)
                subHintPaint.color = activeAccentColor
                canvas.drawText("SPIN", cx, cy + dpToPx(13f), subHintPaint)
            } else if (isAdjustableTarget) {
                subHintPaint.textSize = dpToPx(6.8f)
                subHintPaint.color = ColorUtils.setAlphaComponent(activeAccentColor, 0xD8)
                canvas.drawText("HOLD", cx, cy + dpToPx(13f), subHintPaint)
            }
        } else {
            val dotRadius = dpToPx(if (isPressedState) 5f else 4f)
            pointerGlowPaint.color = activeAccentColor
            canvas.drawCircle(cx, cy, dotRadius, pointerGlowPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) / 2f
        if (radius <= 0f) return false

        val dx = event.x - cx
        val dy = event.y - cy
        val dist = hypot(dx, dy)
        val deadzonePx = radius * CENTER_DEADZONE_RATIO

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                onHoldStateChanged(true)
                downX = event.x
                downY = event.y
                startedInCenter = dist <= radius * CENTER_CAP_RATIO
                rotatedThisGesture = false
                accumulatedDeg = 0f
                lastDirection = 0
                lastValidAngleDeg = if (dist >= deadzonePx) angleDeg(dx, dy) else null
                isPressedState = true
                pressedInCenter = startedInCenter
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val movedFromDown = hypot(event.x - downX, event.y - downY)
                if (!rotatedThisGesture && movedFromDown < tapSlopPx) {
                    return true
                }
                if (dist < deadzonePx) {
                    return true
                }
                val currentAngle = angleDeg(dx, dy)
                val previousAngle = lastValidAngleDeg
                if (previousAngle == null) {
                    lastValidAngleDeg = currentAngle
                    return true
                }

                val delta = shortestSignedAngleDelta(previousAngle, currentAngle)
                lastValidAngleDeg = currentAngle
                visualAngleDeg = normalizeDegrees(visualAngleDeg + delta)

                // Exact user gesture: press center -> slide out to edge -> rotate -> auto-latches!
                if (startedInCenter && !isLatchedState() && canLatchCurrent()) {
                    onLatch()
                }

                accumulatedDeg += delta
                var stepped = false
                while (true) {
                    val forwardThresh = if (lastDirection < 0) {
                        STEP_DEGREES + REVERSE_HYSTERESIS_DEGREES
                    } else {
                        STEP_DEGREES
                    }
                    val backwardThresh = if (lastDirection > 0) {
                        STEP_DEGREES + REVERSE_HYSTERESIS_DEGREES
                    } else {
                        STEP_DEGREES
                    }
                    if (accumulatedDeg >= forwardThresh) {
                        accumulatedDeg -= forwardThresh
                        lastDirection = 1
                        rotatedThisGesture = true
                        onRotateStep(1)
                        stepped = true
                    } else if (accumulatedDeg <= -backwardThresh) {
                        accumulatedDeg += backwardThresh
                        lastDirection = -1
                        rotatedThisGesture = true
                        onRotateStep(-1)
                        stepped = true
                    } else {
                        break
                    }
                }
                if (stepped || abs(delta) > 0.4f) {
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                onHoldStateChanged(false)
                parent?.requestDisallowInterceptTouchEvent(false)
                isPressedState = false
                pressedInCenter = false
                val movedFromDown = hypot(event.x - downX, event.y - downY)
                if (rotatedThisGesture) {
                    if (isLatchedState()) {
                        onUnlatch()
                    }
                } else if (movedFromDown < tapSlopPx) {
                    onTap()
                } else if (startedInCenter && isLatchedState()) {
                    onUnlatch()
                }
                lastValidAngleDeg = null
                accumulatedDeg = 0f
                lastDirection = 0
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                onHoldStateChanged(false)
                parent?.requestDisallowInterceptTouchEvent(false)
                isPressedState = false
                pressedInCenter = false
                if (rotatedThisGesture && isLatchedState()) {
                    onUnlatch()
                }
                lastValidAngleDeg = null
                accumulatedDeg = 0f
                lastDirection = 0
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun angleDeg(dx: Float, dy: Float): Float =
        (atan2(dy.toDouble(), dx.toDouble()) * (180.0 / PI)).toFloat()

    private fun shortestSignedAngleDelta(fromDeg: Float, toDeg: Float): Float {
        var diff = (toDeg - fromDeg) % 360f
        if (diff > 180f) diff -= 360f
        if (diff <= -180f) diff += 360f
        return diff
    }

    private fun normalizeDegrees(deg: Float): Float {
        var value = deg % 360f
        if (value < 0f) value += 360f
        return value
    }

    private companion object {
        const val STEP_DEGREES = 24f
        const val REVERSE_HYSTERESIS_DEGREES = 10f
        const val CENTER_DEADZONE_RATIO = 0.20f
        const val CENTER_CAP_RATIO = 0.54f
        const val TAP_SLOP_DP = 10f
    }
}
