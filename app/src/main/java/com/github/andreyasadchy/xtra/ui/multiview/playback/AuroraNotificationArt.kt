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
 * Renders high-DPI Studio Dual-Key visuals for the Multiview Aurora Console notification:
 * - Obsidian smoked-glass base with subtle streamer-colored edge washes
 * - Strictly 1-pixel raw micro-glitter dust specks (no big dots, stars, or halos)
 * - Glowing tinted 3D stream card interiors fading into smoked dark glass
 * - Smoky active-streamer master gradient bar fill with bright edge cursor tip
 * - Muted avatar treatment with subtle rose mute badge
 */
internal object AuroraNotificationArt {

    fun renderExpandedBackground(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        accentColors: List<Int>,
        mutedFlags: List<Boolean> = emptyList(),
        glowStrength: Float = 0.75f,
        glitterScale: Float = 1.2f,
        customBackground: Bitmap? = null,
        customBgDim: Float = 0.52f,
        seed: Long = 20261231L,
    ): Bitmap {
        val w = widthPx.coerceAtLeast(180)
        val h = heightPx.coerceAtLeast(48)
        val isCompact = h < 100
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val corner = (if (isCompact) 13f else 15f) * density
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val colors = normalizeColors(accentColors)
        val glow = glowStrength.coerceIn(0f, 1.5f)
        val clipPath = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }

        canvas.save()
        canvas.clipPath(clipPath)

        if (customBackground != null && !customBackground.isRecycled) {
            val scale = maxOf(
                w.toFloat() / customBackground.width.coerceAtLeast(1),
                h.toFloat() / customBackground.height.coerceAtLeast(1),
            )
            val dx = (w - customBackground.width * scale) / 2f
            val dy = (h - customBackground.height * scale) / 2f
            val photoShader = BitmapShader(customBackground, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(dx, dy)
                })
            }
            canvas.drawRect(
                rect,
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    shader = photoShader
                },
            )
            val scrimAlpha = (customBgDim.coerceIn(0f, 0.92f) * 255f).roundToInt()
            if (scrimAlpha > 0) {
                canvas.drawRect(
                    rect,
                    Paint().apply { color = Color.argb(scrimAlpha, 8, 10, 16) },
                )
            }
        } else {
            // Deep smoked obsidian base
            val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, w.toFloat(), h.toFloat(),
                    intArrayOf(
                        Color.parseColor("#FC090B12"),
                        Color.parseColor("#FC0E1119"),
                        Color.parseColor("#FC080A10"),
                    ),
                    null,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(rect, basePaint)
        }

        // Subtle atmospheric streamer edge washes (dimmed for muted channels)
        if (glow > 0.02f) {
            val spread = min(w, h) * 0.65f
            colors.forEachIndexed { idx, color ->
                val isMuted = mutedFlags.getOrNull(idx) == true
                val muteScale = if (isMuted) 0.25f else 1f
                val topAlpha = (0x36 * glow * muteScale).roundToInt().coerceIn(0, 220)
                val botAlpha = (0x24 * glow * muteScale).roundToInt().coerceIn(0, 200)
                val t = if (colors.size == 1) 0.5f else idx.toFloat() / (colors.size - 1)
                val cx = w * (0.14f + 0.72f * t)
                canvas.drawRect(
                    rect,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        shader = RadialGradient(
                            cx, -spread * 0.08f, spread * 0.96f,
                            ColorUtils.setAlphaComponent(color, topAlpha),
                            Color.TRANSPARENT,
                            Shader.TileMode.CLAMP,
                        )
                    },
                )
                canvas.drawRect(
                    rect,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        shader = RadialGradient(
                            cx, h + spread * 0.16f, spread * 0.85f,
                            ColorUtils.setAlphaComponent(color, botAlpha),
                            Color.TRANSPARENT,
                            Shader.TileMode.CLAMP,
                        )
                    },
                )
            }
        }

        // True raw 1px micro-glitter dust
        if (glitterScale > 0.01f) {
            drawMicroGlitterDust(
                bitmap = bitmap,
                w = w,
                h = h,
                palette = colors,
                seed = seed,
                isCompact = isCompact,
                glitterScale = glitterScale,
            )
        }

        // Outer rim gradient weighted by live vs muted status
        val rimColors = colors.mapIndexed { idx, c ->
            val muted = mutedFlags.getOrNull(idx) == true
            if (muted) ColorUtils.setAlphaComponent(c, 0x48) else ColorUtils.setAlphaComponent(c, 0xD8)
        }
        val safeRim = if (rimColors.size == 1) {
            intArrayOf(rimColors[0], rimColors[0])
        } else {
            rimColors.toIntArray()
        }
        val perimeterGradient = LinearGradient(
            0f, 0f, w.toFloat(), h * 0.18f,
            safeRim,
            null,
            Shader.TileMode.CLAMP,
        )
        if (glow > 0.05f) {
            val softAlpha = (70 * glow).roundToInt().coerceIn(0, 140)
            canvas.drawRoundRect(
                RectF(1.2f * density, 1.2f * density, w - 1.2f * density, h - 1.2f * density),
                corner - 1f * density,
                corner - 1f * density,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3.8f * density
                    shader = perimeterGradient
                    alpha = softAlpha
                },
            )
        }
        canvas.drawRoundRect(
            RectF(0.75f * density, 0.75f * density, w - 0.75f * density, h - 0.75f * density),
            corner - 0.7f * density,
            corner - 0.7f * density,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.4f * density
                shader = perimeterGradient
                alpha = 230
            },
        )

        canvas.restore()
        return bitmap
    }

    fun renderCompactBackground(
        widthPx: Int,
        heightPx: Int,
        density: Float,
        accentColors: List<Int>,
        mutedFlags: List<Boolean> = emptyList(),
        glowStrength: Float = 0.75f,
        glitterScale: Float = 1.2f,
        customBackground: Bitmap? = null,
        customBgDim: Float = 0.52f,
    ): Bitmap {
        return renderExpandedBackground(
            widthPx = widthPx.coerceAtLeast(180),
            heightPx = heightPx.coerceAtLeast(48),
            density = density,
            accentColors = accentColors,
            mutedFlags = mutedFlags,
            glowStrength = glowStrength,
            glitterScale = glitterScale,
            customBackground = customBackground,
            customBgDim = customBgDim,
            seed = 20261299L,
        )
    }

    /**
     * Renders a glowing tinted 3D interior backdrop for each stream card:
     * radial bloom behind the avatar fading into smoked dark glass, top specular sheen,
     * and crisp tinted bevel border.
     */
    fun renderPodGlowCard(
        widthPx: Int = 72,
        heightPx: Int = 96,
        accentColor: Int,
        isMuted: Boolean,
        glowStrength: Float = 0.75f,
    ): Bitmap {
        val w = widthPx.coerceIn(48, 96)
        val h = heightPx.coerceIn(64, 128)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val corner = 8f
        val glow = glowStrength.coerceIn(0f, 1.5f)
        val clipPath = Path().apply { addRoundRect(rect, corner, corner, Path.Direction.CW) }

        canvas.save()
        canvas.clipPath(clipPath)

        // Smoked dark card base
        canvas.drawRect(
            rect,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    intArrayOf(
                        if (isMuted) Color.parseColor("#E61A1C24") else Color.parseColor("#EB181D29"),
                        if (isMuted) Color.parseColor("#F0101218") else Color.parseColor("#F20F121B"),
                    ),
                    null,
                    Shader.TileMode.CLAMP,
                )
            },
        )

        // Real radial tinted glow behind the avatar
        if (!isMuted && glow > 0.02f) {
            val topBloom = (0x5C * glow).roundToInt().coerceIn(0, 175)
            val midBloom = (0x24 * glow).roundToInt().coerceIn(0, 110)
            canvas.drawRect(
                rect,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        w * 0.5f, h * 0.28f, w * 0.92f,
                        intArrayOf(
                            ColorUtils.setAlphaComponent(accentColor, topBloom),
                            ColorUtils.setAlphaComponent(accentColor, midBloom),
                            Color.TRANSPARENT,
                        ),
                        floatArrayOf(0f, 0.55f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                },
            )
        }

        // Subtle 3D glass top specular lip
        canvas.drawRect(
            RectF(0f, 0f, w.toFloat(), h * 0.16f),
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, h * 0.16f,
                    Color.argb(if (isMuted) 18 else 36, 255, 255, 255),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            },
        )

        // Vertical gradient border (strong top edge -> softer bottom)
        val borderTop = if (isMuted) {
            ColorUtils.setAlphaComponent(accentColor, 0x45)
        } else {
            ColorUtils.setAlphaComponent(ColorUtils.blendARGB(accentColor, Color.WHITE, 0.12f), 0xD8)
        }
        val borderBot = if (isMuted) {
            Color.argb(26, 255, 255, 255)
        } else {
            ColorUtils.setAlphaComponent(accentColor, 0x48)
        }
        canvas.drawRoundRect(
            RectF(0.75f, 0.75f, w - 0.75f, h - 0.75f),
            corner - 0.5f,
            corner - 0.5f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.4f
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(), borderTop, borderBot, Shader.TileMode.CLAMP)
            },
        )

        canvas.restore()
        return bitmap
    }

    /**
     * Renders a sleek horizontal volume meter fill strip with a soft streamer gradient
     * and crisp bright edge cap where the volume stops.
     */
    fun renderSharpVolumeFill(
        widthPx: Int = 160,
        percent: Int,
        accentColor: Int,
        isMuted: Boolean,
    ): Bitmap {
        val w = widthPx.coerceIn(80, 220)
        val bitmap = Bitmap.createBitmap(w, 1, Bitmap.Config.ARGB_8888)
        val clamped = percent.coerceIn(0, 100)
        if (isMuted || clamped == 0) {
            return bitmap
        }
        val fillPx = ((w * clamped) / 100f).roundToInt().coerceIn(4, w)
        val startColor = ColorUtils.blendARGB(accentColor, Color.BLACK, 0.34f)
        val endColor = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.12f)
        val denom = (fillPx - 1).coerceAtLeast(1).toFloat()
        for (x in 0 until fillPx) {
            val c = ColorUtils.blendARGB(startColor, endColor, x / denom)
            bitmap.setPixel(x, 0, c)
        }
        // Bright crisp tip marker at the leading edge
        val tipWidth = if (fillPx >= 10) 3 else 2
        val tipColor = ColorUtils.blendARGB(accentColor, Color.WHITE, 0.72f)
        for (x in (fillPx - tipWidth).coerceAtLeast(0) until fillPx) {
            bitmap.setPixel(x, 0, tipColor)
        }
        return bitmap
    }

    /**
     * Renders the bottom master bar using a smoky, slightly dimmed gradient of ONLY
     * active (unmuted) streamers' colors so muted streams fade cleanly out of the bar.
     */
    fun renderSmokyMasterFill(
        widthPx: Int = 220,
        percent: Int,
        activeColors: List<Int>,
        isMuted: Boolean,
    ): Bitmap {
        val w = widthPx.coerceIn(120, 260)
        val bitmap = Bitmap.createBitmap(w, 1, Bitmap.Config.ARGB_8888)
        val clamped = percent.coerceIn(0, 100)
        if (isMuted || clamped == 0) {
            return bitmap
        }
        val fillPx = ((w * clamped) / 100f).roundToInt().coerceIn(4, w)
        val palette = if (activeColors.isEmpty()) {
            listOf(Color.parseColor("#8A94A8"), Color.parseColor("#636D82"))
        } else if (activeColors.size == 1) {
            val c = ColorUtils.blendARGB(activeColors[0], Color.parseColor("#181C26"), 0.25f)
            listOf(c, ColorUtils.blendARGB(activeColors[0], Color.WHITE, 0.12f))
        } else {
            activeColors.map { c ->
                // Smoky luxury tone — avoid cheap oversaturated rainbow
                ColorUtils.blendARGB(c, Color.parseColor("#161923"), 0.24f)
            }
        }
        val segs = (palette.size - 1).coerceAtLeast(1)
        val denom = (fillPx - 1).coerceAtLeast(1).toFloat()
        for (x in 0 until fillPx) {
            val t = (x / denom).coerceIn(0f, 1f)
            val scaled = t * segs
            val idx = scaled.toInt().coerceIn(0, segs - 1)
            val localT = (scaled - idx).coerceIn(0f, 1f)
            bitmap.setPixel(x, 0, ColorUtils.blendARGB(palette[idx], palette[idx + 1], localT))
        }
        val tipWidth = if (fillPx >= 12) 3 else 2
        val tipColor = ColorUtils.blendARGB(palette.last(), Color.WHITE, 0.72f)
        for (x in (fillPx - tipWidth).coerceAtLeast(0) until fillPx) {
            bitmap.setPixel(x, 0, tipColor)
        }
        return bitmap
    }

    fun renderAvatarWithSpotlight(
        avatar: Bitmap?,
        accentColor: Int,
        initialChar: String,
        sizePx: Int,
        density: Float,
        isMuted: Boolean = false,
        showMuteBadge: Boolean = false,
        glowStrength: Float = 0.75f,
    ): Bitmap {
        val s = sizePx.coerceAtLeast(24)
        val bitmap = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = s / 2f
        val cy = s / 2f
        val avatarRadius = s * 0.37f
        val glow = glowStrength.coerceIn(0f, 1.5f)

        // Spotlight glow halo (quiet/off when muted)
        if (!isMuted && glow > 0.02f) {
            val outerA = (0x88 * glow).roundToInt().coerceIn(0, 195)
            val midA = (0x2A * glow).roundToInt().coerceIn(0, 120)
            val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, cy, s * 0.50f,
                    intArrayOf(
                        ColorUtils.setAlphaComponent(accentColor, outerA),
                        ColorUtils.setAlphaComponent(accentColor, midA),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0.50f, 0.78f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawCircle(cx, cy, s * 0.50f, halo)
        }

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
                alpha = if (isMuted) 128 else 255
            }
            canvas.drawCircle(cx, cy, avatarRadius, imgPaint)
        } else {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.blendARGB(accentColor, Color.BLACK, if (isMuted) 0.65f else 0.42f)
            }
            canvas.drawCircle(cx, cy, avatarRadius, bgPaint)
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isMuted) Color.argb(145, 255, 255, 255) else Color.WHITE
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
        if (isMuted) {
            canvas.drawCircle(cx, cy, avatarRadius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(90, 12, 14, 20)
            })
        }
        canvas.restore()

        val ringColor = if (isMuted) {
            ColorUtils.setAlphaComponent(accentColor, 0x55)
        } else {
            ColorUtils.blendARGB(accentColor, Color.WHITE, 0.22f)
        }
        canvas.drawCircle(
            cx,
            cy,
            avatarRadius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.65f * density
                color = ringColor
            },
        )

        // Subtle rose mute badge on bottom-right corner when muted
        if (isMuted && showMuteBadge) {
            val br = (s * 0.16f).coerceAtLeast(5.5f)
            val bx = cx + avatarRadius * 0.72f
            val by = cy + avatarRadius * 0.72f
            canvas.drawCircle(bx, by, br, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FF28121A")
            })
            canvas.drawCircle(bx, by, br, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.2f * density
                color = Color.parseColor("#CCFF6B84")
            })
            val slash = br * 0.48f
            canvas.drawLine(
                bx - slash, by - slash, bx + slash, by + slash,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#FFFFA3B5")
                    strokeWidth = 1.35f * density
                    strokeCap = Paint.Cap.ROUND
                },
            )
        }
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
     * Paints dense, strictly 1-pixel micro-glitter specks directly into the pixel buffer.
     * Higher pinpoint contrast gives a crisp fine-glitter sparkle without any big dots,
     * stars, 4-point cross glints, or halos.
     */
    private fun drawMicroGlitterDust(
        bitmap: Bitmap,
        w: Int,
        h: Int,
        palette: List<Int>,
        seed: Long,
        isCompact: Boolean,
        glitterScale: Float,
    ) {
        val rng = Random(seed)
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        val baseCount = if (isCompact) 1450 else 5600
        val speckCount = (baseCount * glitterScale.coerceIn(0f, 2.5f)).roundToInt()
        for (i in 0 until speckCount) {
            val x = rng.nextInt(w)
            val y = rng.nextInt(h)
            val idx = y * w + x
            val dst = pixels[idx]
            val dstA = Color.alpha(dst)
            if (dstA < 220) continue

            val roll = rng.nextFloat()
            val strength = when {
                roll < 0.56f -> 0.08f + rng.nextFloat() * 0.14f // fine dust grain
                roll < 0.87f -> 0.24f + rng.nextFloat() * 0.26f // soft shimmer speck
                else -> 0.56f + rng.nextFloat() * 0.40f         // crisp bright 1px pinpoint sparkle
            }
            val glintColor = if (rng.nextFloat() < 0.68f) {
                Color.WHITE
            } else {
                ColorUtils.blendARGB(palette[rng.nextInt(palette.size)], Color.WHITE, 0.78f)
            }
            val blended = ColorUtils.blendARGB(dst, glintColor, strength)
            pixels[idx] = ColorUtils.setAlphaComponent(blended, dstA)
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun normalizeColors(input: List<Int>): List<Int> {
        if (input.isEmpty()) {
            return listOf(
                Color.parseColor("#4CE08A"),
                Color.parseColor("#E85BE6"),
                Color.parseColor("#4AA8FF"),
                Color.parseColor("#E5CF58"),
            )
        }
        return if (input.size == 1) {
            val c = input[0]
            listOf(
                c,
                ColorUtils.blendARGB(c, Color.parseColor("#4AA8FF"), 0.38f),
                ColorUtils.blendARGB(c, Color.WHITE, 0.18f),
            )
        } else {
            input
        }
    }
}
