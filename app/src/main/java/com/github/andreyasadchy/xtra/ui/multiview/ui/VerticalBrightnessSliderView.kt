package com.github.andreyasadchy.xtra.ui.multiview.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Full-height vertical glowing amber Brightness rail mounted on the outer edge of
 * the landscape Stream Deck panel (right edge on right panel, left edge on left panel).
 */
internal class VerticalBrightnessSliderView(
    context: Context,
    initialBrightness: Float,
    private val onHoldStateChanged: (Boolean) -> Unit,
    private val onBrightnessChanged: (Float) -> Unit,
) : View(context) {

    private val density = resources.displayMetrics.density
    private var brightness = initialBrightness.coerceIn(0.01f, 1f)
    private var isDragging = false
    private var lastHapticBucket = (brightness * 10f).roundToInt()

    private val shellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#BA0A0914")
    }
    private val shellStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
        color = Color.parseColor("#99FBBF24")
    }
    private val sunPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FDE047")
        style = Paint.Style.FILL
    }
    private val sunRayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBF24")
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
        strokeCap = Paint.Cap.ROUND
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#661E1B2E")
    }
    private val trackStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.9f)
        color = Color.parseColor("#66FBBF24")
    }
    private val fillGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#44FBBF24")
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#66FDE047")
    }
    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF261A04")
    }
    private val thumbStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.6f)
        color = Color.parseColor("#FFFDE047")
    }
    private val thumbCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFFBEB")
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FDE68A")
        textSize = dp(9f)
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    private val shellRect = RectF()
    private val trackRect = RectF()
    private val fillRect = RectF()
    private val glowRect = RectF()
    private val thumbRect = RectF()

    init {
        contentDescription = "Screen brightness"
        isClickable = true
        isFocusable = true
    }

    fun setBrightness(value: Float) {
        if (isDragging) return
        val clamped = value.coerceIn(0.01f, 1f)
        if (clamped != brightness) {
            brightness = clamped
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val pad = dp(1f)
        shellRect.set(pad, pad, w - pad, h - pad)
        val shellRadius = dp(10f)
        canvas.drawRoundRect(shellRect, shellRadius, shellRadius, shellPaint)
        canvas.drawRoundRect(shellRect, shellRadius, shellRadius, shellStrokePaint)

        val cx = w / 2f
        val sunCenterY = dp(18f)
        val sunCoreR = dp(4.2f)
        canvas.drawCircle(cx, sunCenterY, sunCoreR, sunPaint)
        for (i in 0 until 8) {
            val angle = i * Math.PI / 4.0
            val r0 = dp(6.2f)
            val r1 = dp(8.5f)
            canvas.drawLine(
                cx + (cos(angle) * r0).toFloat(),
                sunCenterY + (sin(angle) * r0).toFloat(),
                cx + (cos(angle) * r1).toFloat(),
                sunCenterY + (sin(angle) * r1).toFloat(),
                sunRayPaint,
            )
        }

        val trackTop = dp(34f)
        val trackBottom = (h - dp(24f)).coerceAtLeast(trackTop + dp(24f))
        val trackHalfW = dp(3.4f)
        trackRect.set(cx - trackHalfW, trackTop, cx + trackHalfW, trackBottom)
        canvas.drawRoundRect(trackRect, trackHalfW, trackHalfW, trackPaint)
        canvas.drawRoundRect(trackRect, trackHalfW, trackHalfW, trackStrokePaint)

        val span = (trackBottom - trackTop).coerceAtLeast(1f)
        val thumbY = trackBottom - brightness * span

        if (brightness > 0.01f) {
            glowRect.set(cx - trackHalfW - dp(3f), thumbY, cx + trackHalfW + dp(3f), trackBottom)
            canvas.drawRoundRect(glowRect, dp(6f), dp(6f), fillGlowPaint)

            fillPaint.shader = LinearGradient(
                cx, trackBottom, cx, trackTop,
                intArrayOf(
                    Color.parseColor("#FFF59E0B"),
                    Color.parseColor("#FFFBBF24"),
                    Color.parseColor("#FFFEF08A"),
                ),
                null,
                Shader.TileMode.CLAMP,
            )
            fillRect.set(trackRect.left, thumbY, trackRect.right, trackBottom)
            canvas.drawRoundRect(fillRect, trackHalfW, trackHalfW, fillPaint)
        }

        val thumbW = (w * 0.68f).coerceIn(dp(18f), dp(28f))
        val thumbH = dp(10f)
        thumbRect.set(
            cx - thumbW / 2f,
            (thumbY - thumbH / 2f).coerceIn(trackTop - dp(2f), trackBottom - thumbH + dp(2f)),
            cx + thumbW / 2f,
            (thumbY + thumbH / 2f).coerceIn(trackTop + thumbH - dp(2f), trackBottom + dp(2f)),
        )
        canvas.drawRoundRect(
            RectF(thumbRect.left - dp(2.5f), thumbRect.top - dp(2.5f), thumbRect.right + dp(2.5f), thumbRect.bottom + dp(2.5f)),
            dp(6f),
            dp(6f),
            thumbGlowPaint,
        )
        canvas.drawRoundRect(thumbRect, dp(5f), dp(5f), thumbFillPaint)
        canvas.drawRoundRect(thumbRect, dp(5f), dp(5f), thumbStrokePaint)
        canvas.drawRoundRect(
            RectF(cx - thumbW * 0.24f, thumbRect.centerY() - dp(1f), cx + thumbW * 0.24f, thumbRect.centerY() + dp(1f)),
            dp(1f),
            dp(1f),
            thumbCorePaint,
        )

        val pct = (brightness * 100f).roundToInt().coerceIn(1, 100)
        canvas.drawText("$pct%", cx, h - dp(8.5f), labelPaint)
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
        val trackTop = dp(34f)
        val trackBottom = (height.toFloat() - dp(24f)).coerceAtLeast(trackTop + dp(24f))
        val norm = (1f - (y - trackTop) / (trackBottom - trackTop)).coerceIn(0.01f, 1f)
        if (norm != brightness) {
            brightness = norm
            val bucket = (brightness * 10f).roundToInt()
            if (bucket != lastHapticBucket) {
                lastHapticBucket = bucket
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            invalidate()
            onBrightnessChanged(brightness)
        }
    }

    private fun dp(value: Float): Float = value * density
}
