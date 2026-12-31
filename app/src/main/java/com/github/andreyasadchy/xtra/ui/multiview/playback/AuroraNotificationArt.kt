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
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.github.andreyasadchy.xtra.R
import java.util.Random
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Renders crisp high-DPI bitmaps for the Aurora Console multiview notification card:
 * - Full-perimeter inside-edge aurora glow blended from active streamers' Side SD palettes
 * - Delicate, brighter cosmic makeup-shimmer sparkles (tiny pinpricks + rare micro-glints)
 * - Spotlight circular avatar pods + glowing pill volume gauges with centered percentage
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
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val corner = 20f * density
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val colors = normalizeColors(accentColors)

        val clipPath = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clipPath)

        // Deep smoked-glass cosmic base
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(
                    Color.parseColor("#FA090B15"),
                    Color.parseColor("#FA0B0D1A"),
                    Color.parseColor("#FA070912"),
                ),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, basePaint)

        // Soft inward ambient glow from each active streamer's color along the perimeter
        val spread = (min(w, h) * 0.58f)
        colors.forEachIndexed { idx, color ->
            val t = if (colors.size == 1) 0.5f else idx.toFloat() / (colors.size - 1)
            val cx = w * (0.10f + 0.80f * t)
            // Top & bottom subtle washes so the whole card feels lit from within
            val topGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, -spread * 0.12f, spread * 0.95f,
                    ColorUtils.setAlphaComponent(color, 0x4E),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(rect, topGlow)

            val bottomGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, h + spread * 0.18f, spread * 0.82f,
                    ColorUtils.setAlphaComponent(color, 0x36),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(rect, bottomGlow)
        }

        // Left & right inward edge washes for true 4-sided halo inside the notification bounds
        val leftEdgeGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.16f, 0f,
                ColorUtils.setAlphaComponent(colors.first(), 0x44),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, leftEdgeGlow)

        val rightEdgeGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                w.toFloat(), 0f, w * 0.84f, 0f,
                ColorUtils.setAlphaComponent(colors.last(), 0x44),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, rightEdgeGlow)

        // Delicate, brighter ultra-tiny cosmic makeup-shimmer sparkles (fine pinpricks + rare micro 4-pt glints)
        drawCosmicSparkles(
            canvas,
            w.toFloat(),
            h.toFloat(),
            colors,
            seed,
            isCompact = h < 100,
        )

        // Inner soft glowing halo stroke (inside the clipped rounded card edge)
        val perimeterGradient = LinearGradient(
            0f, 0f, w.toFloat(), h * 0.22f,
            colors.toIntArray(),
            null,
            Shader.TileMode.CLAMP,
        )
        val softStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7f * density
            shader = perimeterGradient
            alpha = 110
        }
        val innerRect = RectF(1.5f * density, 1.5f * density, w - 1.5f * density, h - 1.5f * density)
        canvas.drawRoundRect(innerRect, corner - 1f * density, corner - 1f * density, softStroke)

        // Crisp bright aurora perimeter line
        val crispStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * density
            shader = perimeterGradient
            alpha = 245
        }
        val crispRect = RectF(1.1f * density, 1.1f * density, w - 1.1f * density, h - 1.1f * density)
        canvas.drawRoundRect(crispRect, corner - 1f * density, corner - 1f * density, crispStroke)

        canvas.restore()
        return bitmap
    }

    fun renderCompactBackground(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        accentColors: List<Int>,
    ): Bitmap {
        val w = widthPx.coerceAtLeast(180)
        val h = heightPx.coerceAtLeast(48)
        return renderExpandedBackground(
            widthPx = w,
            heightPx = h,
            density = density,
            accentColors = accentColors,
            seed = 20261299L,
        )
    }

    fun renderPodBackground(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        accentColor: Int,
    ): Bitmap {
        val w = widthPx.coerceAtLeast(100)
        val h = heightPx.coerceAtLeast(140)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val corner = 13f * density
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val clipPath = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }

        canvas.save()
        canvas.clipPath(clipPath)

        // Translucent smoked-glass fill so the crisp ultra-tiny card sparkles shine softly through
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(
                    ColorUtils.setAlphaComponent(accentColor, 0x2B),
                    Color.parseColor("#880D101D"),
                    ColorUtils.setAlphaComponent(accentColor, 0x1E),
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, fill)

        // Subtle spotlight sheen directly behind top avatar zone
        val spot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w / 2f, h * 0.21f, w * 0.62f,
                ColorUtils.setAlphaComponent(accentColor, 0x4E),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, spot)

        // Crisp tinted pod border
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.25f * density
            color = ColorUtils.setAlphaComponent(accentColor, 0xB8)
        }
        val bRect = RectF(0.75f * density, 0.75f * density, w - 0.75f * density, h - 0.75f * density)
        canvas.drawRoundRect(bRect, corner - 0.6f * density, corner - 0.6f * density, border)

        canvas.restore()
        return bitmap
    }

    fun renderAvatarWithSpotlight(
        avatar: Bitmap?,
        accentColor: Int,
        initialChar: String,
        sizePx: Int,
        density: Float,
    ): Bitmap {
        val size = sizePx.coerceAtLeast(64)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = size / 2f
        val cy = size / 2f
        val outerGlowR = size * 0.50f
        val avatarR = size * 0.36f

        // Soft glowing radial spotlight behind the avatar
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, outerGlowR,
                intArrayOf(
                    ColorUtils.setAlphaComponent(accentColor, 0xB8),
                    ColorUtils.setAlphaComponent(accentColor, 0x48),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0.55f, 0.78f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, outerGlowR, glow)

        // Dark backing circle
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.blendARGB(accentColor, Color.parseColor("#0B0E18"), 0.72f)
        }
        canvas.drawCircle(cx, cy, avatarR, bg)

        if (avatar != null) {
            val shader = BitmapShader(avatar, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val matrix = Matrix()
            val scale = maxOf(
                (avatarR * 2f) / avatar.width.toFloat(),
                (avatarR * 2f) / avatar.height.toFloat(),
            )
            val dx = (cx - avatarR) + (avatarR * 2f - avatar.width * scale) * 0.5f
            val dy = (cy - avatarR) + (avatarR * 2f - avatar.height * scale) * 0.5f
            matrix.setScale(scale, scale)
            matrix.postTranslate(dx, dy)
            shader.setLocalMatrix(matrix)
            val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
            canvas.drawCircle(cx, cy, avatarR, imgPaint)
        } else {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = avatarR * 0.92f
                typeface = Typeface.DEFAULT_BOLD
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

        // Crisp glowing ring around avatar
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.0f * density
            color = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.25f)
        }
        canvas.drawCircle(cx, cy, avatarR + 0.8f * density, ringPaint)

        return bitmap
    }

    fun renderVolumePill(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        percent: Int,
        accentColor: Int,
        isMuted: Boolean,
    ): Bitmap {
        val w = widthPx.coerceAtLeast(80)
        val h = heightPx.coerceAtLeast(32)
        val clamped = percent.coerceIn(0, 100)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = h / 2f
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val clipPath = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }

        canvas.save()
        canvas.clipPath(clipPath)

        // Recessed dark pill track
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CC141726")
        }
        canvas.drawRect(rect, trackPaint)

        // Glowing fill proportional to volume %
        if (clamped > 0 && !isMuted) {
            val fillRight = (w * (clamped / 100f)).coerceAtLeast(h * 0.55f).coerceAtMost(w.toFloat())
            val fillRect = RectF(0f, 0f, fillRight, h.toFloat())
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, fillRight, 0f,
                    intArrayOf(
                        ColorUtils.blendARGB(accentColor, Color.BLACK, 0.12f),
                        ColorUtils.blendARGB(accentColor, Color.WHITE, 0.24f),
                    ),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRoundRect(fillRect, radius, radius, fillPaint)

            // Soft top glass sheen inside the fill
            val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, h * 0.52f,
                    Color.parseColor("#44FFFFFF"),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRoundRect(fillRect, radius, radius, sheenPaint)
        }

        // Crisp pill border
        val strokeColor = if (isMuted) {
            Color.parseColor("#AAFF4D6D")
        } else {
            ColorUtils.setAlphaComponent(accentColor, 0xDF)
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * density
            color = strokeColor
        }
        val bRect = RectF(0.8f * density, 0.8f * density, w - 0.8f * density, h - 0.8f * density)
        canvas.drawRoundRect(bRect, radius, radius, borderPaint)

        // Bold readable percentage centered right over the glowing fill
        val label = if (isMuted || clamped == 0) "MUTE" else "$clamped%"
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isMuted) Color.parseColor("#FFE4E6") else Color.WHITE
            textSize = h * if (label == "MUTE") 0.36f else 0.44f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
            setShadowLayer(2.5f * density, 0f, 0.8f * density, Color.parseColor("#CC000000"))
        }
        val fm = textPaint.fontMetrics
        canvas.drawText(
            label,
            w / 2f,
            (h / 2f) - (fm.ascent + fm.descent) / 2f,
            textPaint,
        )

        canvas.restore()
        return bitmap
    }

    fun renderAppIconRounded(context: Context, sizePx: Int): Bitmap? {
        val drawable = ContextCompat.getDrawable(context, R.mipmap.ic_launcher) ?: return null
        val size = sizePx.coerceAtLeast(32)
        val raw = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val rawCanvas = Canvas(raw)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(rawCanvas)

        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val path = Path().apply {
            addRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), size * 0.24f, size * 0.24f, Path.Direction.CW)
        }
        canvas.clipPath(path)
        canvas.drawBitmap(raw, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG))
        raw.recycle()
        return out
    }

    fun renderTintedIcon(context: Context, resId: Int, tint: Int, sizePx: Int): Bitmap? {
        val drawable = ContextCompat.getDrawable(context, resId)?.mutate() ?: return null
        drawable.setTint(tint)
        val size = sizePx.coerceAtLeast(24)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }

    private fun drawCosmicSparkles(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: List<Int>,
        seed: Long,
        isCompact: Boolean,
    ) {
        val rng = Random(seed)
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val rayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        // Dense ultra-fine pinprick shimmer dust (raw pixel radius for crisp luxury makeup glitter, never blobs)
        val dotCount = if (isCompact) 130 else 340
        for (i in 0 until dotCount) {
            val x = rng.nextFloat() * w
            val y = rng.nextFloat() * h
            val r = if (rng.nextFloat() < 0.80f) {
                0.30f + rng.nextFloat() * 0.22f
            } else {
                0.50f + rng.nextFloat() * 0.14f
            }
            val baseColor = when (rng.nextInt(3)) {
                0, 1 -> Color.WHITE
                else -> ColorUtils.blendARGB(palette[rng.nextInt(palette.size)], Color.WHITE, 0.68f)
            }
            val alpha = if (rng.nextFloat() < 0.22f) {
                185 + rng.nextInt(70)
            } else {
                70 + rng.nextInt(100)
            }
            dotPaint.color = ColorUtils.setAlphaComponent(baseColor, alpha)
            canvas.drawCircle(x, y, r, dotPaint)
        }

        // Rare whisper-thin micro 4-point diamond glints (kept strictly tiny so they never look bulky)
        val glintCount = if (isCompact) 10 else 24
        for (i in 0 until glintCount) {
            val x = rng.nextFloat() * w
            val y = rng.nextFloat() * h
            val arm = 1.05f + rng.nextFloat() * 0.80f
            val tint = if (rng.nextBoolean()) {
                Color.WHITE
            } else {
                ColorUtils.blendARGB(palette[rng.nextInt(palette.size)], Color.WHITE, 0.72f)
            }
            val alpha = 150 + rng.nextInt(100)

            // Whisper-soft micro-halo
            dotPaint.color = ColorUtils.setAlphaComponent(tint, alpha / 6)
            canvas.drawCircle(x, y, arm * 0.55f, dotPaint)

            // Razor-thin hairline cross glint
            rayPaint.strokeWidth = 0.42f
            rayPaint.color = ColorUtils.setAlphaComponent(tint, alpha)
            canvas.drawLine(x - arm, y, x + arm, y, rayPaint)
            canvas.drawLine(x, y - arm, x, y + arm, rayPaint)

            // Crisp pinpoint white center
            dotPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, alpha)
            canvas.drawCircle(x, y, 0.42f, dotPaint)
        }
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
