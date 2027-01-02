package com.github.andreyasadchy.xtra.ui.multiview.playback

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.github.andreyasadchy.xtra.R
import java.util.Random
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Renders high-DPI backgrounds and avatars for the Aurora Console multiview notification:
 * - Obsidian smoked-glass base with subtle streamer-colored edge washes
 * - Dense, ultra-fine 1-pixel micro-glitter fabric dust (no circles, stars, or halos)
 * - Sharp 90-degree flat volume bar fill (cards, borders, buttons, and text use native XML)
 */
internal object AuroraNotificationArt {

    fun renderExpandedBackground(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        accentColors: List<Int>,
        seed: Long = 20261231L,
    ): Bitmap {
        val w = widthPx.coerceAtLeast(180)
        val h = heightPx.coerceAtLeast(48)
        val isCompact = h < 100
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val corner = (if (isCompact) 14f else 18f) * density
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val colors = normalizeColors(accentColors)
        val clipPath = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }

        canvas.save()
        canvas.clipPath(clipPath)

        // Deep obsidian fabric-like base
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(
                    Color.parseColor("#FC090A10"),
                    Color.parseColor("#FC0C0D16"),
                    Color.parseColor("#FC08090F"),
                ),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, basePaint)

        // Subtle atmospheric streamer color washes from edges
        val spread = min(w, h) * 0.62f
        colors.forEachIndexed { idx, color ->
            val t = if (colors.size == 1) 0.5f else idx.toFloat() / (colors.size - 1)
            val cx = w * (0.12f + 0.76f * t)
            val topGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, -spread * 0.08f, spread * 0.98f,
                    ColorUtils.setAlphaComponent(color, 0x3D),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(rect, topGlow)

            val bottomGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, h + spread * 0.16f, spread * 0.85f,
                    ColorUtils.setAlphaComponent(color, 0x2B),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(rect, bottomGlow)
        }

        val leftEdgeGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.18f, 0f,
                ColorUtils.setAlphaComponent(colors.first(), 0x38),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, leftEdgeGlow)

        val rightEdgeGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                w.toFloat(), 0f, w * 0.82f, 0f,
                ColorUtils.setAlphaComponent(colors.last(), 0x38),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, rightEdgeGlow)

        // Crisp hairline outer aurora rim (drawn inside the clip before glitter overlay? After glitter!)
        drawMicroGlitterDust(
            bitmap = bitmap,
            w = w,
            h = h,
            palette = colors,
            seed = seed,
            isCompact = isCompact,
        )

        val perimeterGradient = LinearGradient(
            0f, 0f, w.toFloat(), h * 0.2f,
            colors.toIntArray(),
            null,
            Shader.TileMode.CLAMP,
        )
        val softStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4.5f * density
            shader = perimeterGradient
            alpha = 72
        }
        val innerRect = RectF(1.2f * density, 1.2f * density, w - 1.2f * density, h - 1.2f * density)
        canvas.drawRoundRect(innerRect, corner - 1f * density, corner - 1f * density, softStroke)

        val crispStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * density
            shader = perimeterGradient
            alpha = 235
        }
        val crispRect = RectF(0.9f * density, 0.9f * density, w - 0.9f * density, h - 0.9f * density)
        canvas.drawRoundRect(crispRect, corner - 0.8f * density, corner - 0.8f * density, crispStroke)

        canvas.restore()
        return bitmap
    }

    fun renderCompactBackground(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        accentColors: List<Int>,
    ): Bitmap {
        return renderExpandedBackground(
            widthPx = widthPx.coerceAtLeast(180),
            heightPx = heightPx.coerceAtLeast(48),
            density = density,
            accentColors = accentColors,
            seed = 20261299L,
        )
    }

    /**
     * Renders a razor-sharp 1-pixel-tall horizontal fill strip stretched vertically across
     * the native XML 0dp rectangular track — zero rounded caps, zero pointy ends at any %.
     */
    fun renderSharpVolumeFill(
        widthPx: Int = 200,
        percent: Int,
        accentColor: Int,
        isMuted: Boolean,
    ): Bitmap {
        val w = widthPx.coerceIn(100, 240)
        val bitmap = Bitmap.createBitmap(w, 1, Bitmap.Config.ARGB_8888)
        val clamped = percent.coerceIn(0, 100)
        if (isMuted || clamped == 0) {
            return bitmap
        }
        val fillPx = ((w * clamped) / 100f).roundToInt().coerceIn(4, w)
        val startColor = ColorUtils.blendARGB(accentColor, Color.BLACK, 0.16f)
        val endColor = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.22f)
        val denom = (fillPx - 1).coerceAtLeast(1).toFloat()
        for (x in 0 until fillPx) {
            val c = ColorUtils.blendARGB(startColor, endColor, x / denom)
            bitmap.setPixel(x, 0, c)
        }
        return bitmap
    }

    fun renderAvatarWithSpotlight(
        avatar: Bitmap?,
        accentColor: Int,
        initialChar: String,
        sizePx: Int,
        density: Float,
    ): Bitmap {
        val s = sizePx.coerceAtLeast(24)
        val bitmap = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = s / 2f
        val cy = s / 2f
        val avatarRadius = s * 0.36f

        // Subtle spotlight halo around the avatar (no thick boxy ring)
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, s * 0.50f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(accentColor, 0x80),
                    ColorUtils.setAlphaComponent(accentColor, 0x26),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0.50f, 0.78f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, s * 0.50f, halo)

        val clip = Path().apply { addCircle(cx, cy, avatarRadius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clip)
        if (avatar != null && !avatar.isRecycled) {
            val scale = maxOf(
                (avatarRadius * 2f) / avatar.width.coerceAtLeast(1),
                (avatarRadius * 2f) / avatar.height.coerceAtLeast(1),
            )
            val dx = cx - (avatar.width * scale) / 2f
            val dy = cy - (avatar.height * scale) / 2f
            val shader = BitmapShader(avatar, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(dx, dy)
                })
            }
            val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                this.shader = shader
            }
            canvas.drawCircle(cx, cy, avatarRadius, imgPaint)
        } else {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.blendARGB(accentColor, Color.BLACK, 0.42f)
            }
            canvas.drawCircle(cx, cy, avatarRadius, bgPaint)
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = avatarRadius * 1.05f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
            val fm = textPaint.fontMetrics
            canvas.drawText(
                initialChar.take(1).uppercase(),
                cx,
                cy - (fm.ascent + fm.descent) / 2f,
                textPaint,
            )
        }
        canvas.restore()

        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * density
            color = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.18f)
        }
        canvas.drawCircle(cx, cy, avatarRadius, ringPaint)
        return bitmap
    }

    fun renderAppIconRounded(context: Context, sizePx: Int): Bitmap? {
        val drawable = ContextCompat.getDrawable(context, R.mipmap.ic_launcher) ?: return null
        val s = sizePx.coerceAtLeast(24)
        val bitmap = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val clip = Path().apply {
            addRoundRect(RectF(0f, 0f, s.toFloat(), s.toFloat()), s * 0.22f, s * 0.22f, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clip)
        drawable.setBounds(0, 0, s, s)
        drawable.draw(canvas)
        canvas.restore()
        return bitmap
    }

    fun renderTintedIcon(context: Context, resId: Int, tint: Int, sizePx: Int): Bitmap? {
        val drawable = ContextCompat.getDrawable(context, resId)?.mutate() ?: return null
        val s = sizePx.coerceAtLeast(16)
        drawable.setTint(tint)
        val bitmap = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, s, s)
        drawable.draw(canvas)
        return bitmap
    }

    /**
     * Paints dense, strictly 1-pixel micro-glitter specks directly into the pixel buffer
     * (like fine glitter-coated dark fabric catching light). Respects existing rounded-corner
     * alpha so specks stay strictly inside the card silhouette.
     *
     * No circles, no stars, no 4-point cross glints, no glow halos.
     */
    private fun drawMicroGlitterDust(
        bitmap: Bitmap,
        w: Int,
        h: Int,
        palette: List<Int>,
        seed: Long,
        isCompact: Boolean,
    ) {
        val rng = Random(seed)
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val speckCount = if (isCompact) 1400 else 5600
        for (i in 0 until speckCount) {
            val x = rng.nextInt(w)
            val y = rng.nextInt(h)
            val idx = y * w + x
            val dst = pixels[idx]
            val dstA = Color.alpha(dst)
            if (dstA < 220) continue // Stay strictly inside the clipped rounded card edge

            val roll = rng.nextFloat()
            val strength = when {
                roll < 0.62f -> 0.06f + rng.nextFloat() * 0.14f // ultra-subtle dust texture
                roll < 0.92f -> 0.20f + rng.nextFloat() * 0.22f // soft fabric sparkle
                else -> 0.45f + rng.nextFloat() * 0.42f         // rare tiny light-catching pinpoint
            }
            val glintColor = if (rng.nextFloat() < 0.62f) {
                Color.WHITE
            } else {
                ColorUtils.blendARGB(palette[rng.nextInt(palette.size)], Color.WHITE, 0.72f)
            }
            val blended = ColorUtils.blendARGB(dst, glintColor, strength)
            pixels[idx] = ColorUtils.setAlphaComponent(blended, dstA)
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun normalizeColors(input: List<Int>): List<Int> {
        if (input.isEmpty()) {
            return listOf(
                Color.parseColor("#F59E0B"),
                Color.parseColor("#00E5FF"),
                Color.parseColor("#FF2E93"),
                Color.parseColor("#A855F7"),
            )
        }
        return if (input.size == 1) {
            val c = input[0]
            listOf(
                c,
                ColorUtils.blendARGB(c, Color.parseColor("#00E5FF"), 0.38f),
                ColorUtils.blendARGB(c, Color.WHITE, 0.16f),
            )
        } else {
            input
        }
    }
}
