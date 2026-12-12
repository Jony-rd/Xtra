package com.github.andreyasadchy.xtra.ui.drops

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.google.android.material.color.MaterialColors

/**
 * One rounded bar with a dot at every day boundary, like the Twitch app.
 * [setProgress] takes the number of days and how full the whole bar is (0..1).
 */
class DropDayProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val dotOnFill: Int
    private val dotOnTrack: Int
    private var segments = 1
    private var fraction = 0f

    init {
        trackPaint.color = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurfaceVariant,
            Color.DKGRAY,
        )
        fillPaint.color = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorPrimary,
            Color.MAGENTA,
        )
        dotOnFill = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnPrimary,
            Color.WHITE,
        )
        dotOnTrack = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            Color.LTGRAY,
        )
    }

    fun setProgress(days: Int, fillFraction: Float) {
        segments = days.coerceAtLeast(1)
        fraction = fillFraction.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val radius = h / 2f
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)
        val fillWidth = w * fraction
        if (fillWidth > 0f) {
            rect.set(0f, 0f, maxOf(fillWidth, h), h)
            canvas.drawRoundRect(rect, radius, radius, fillPaint)
        }
        if (segments > 1) {
            for (i in 1 until segments) {
                val x = w * i / segments
                dotPaint.color = if (x <= fillWidth) dotOnFill else dotOnTrack
                canvas.drawCircle(x, radius, h * 0.16f, dotPaint)
            }
        }
    }
}
