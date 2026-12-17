package com.github.andreyasadchy.xtra.ui.main

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.ColorUtils
import com.github.andreyasadchy.xtra.ui.multiview.ui.StreamerPalette

internal object VipNotificationCardRenderer {

    private const val CARD_WIDTH = 720
    private const val CARD_HEIGHT = 405

    fun vipShortCriticalText(displayName: String): String {
        val clean = displayName.trim().ifEmpty { "VIP" }
        return "LIVE · ${clean.take(12)}"
    }

    fun vipSortKey(startedAt: Long): String {
        val inverted = (Long.MAX_VALUE - startedAt.coerceAtLeast(0L))
            .toString()
            .padStart(19, '0')
        return "0000_vip_$inverted"
    }

    fun renderNotificationCard(
        displayName: String,
        badgeLabel: String,
        gameName: String?,
        streamTitle: String?,
        viewerText: String?,
        palette: StreamerPalette,
        bannerBitmap: Bitmap?,
        avatarBitmap: Bitmap?,
        previewBitmap: Bitmap?,
    ): Bitmap {
        val out = Bitmap.createBitmap(CARD_WIDTH, CARD_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val w = CARD_WIDTH.toFloat()
        val h = CARD_HEIGHT.toFloat()

        // Base dark surface
        canvas.drawColor(Color.parseColor("#0A0C14"))

        // Backdrop: Twitch profile banner primary, else stream preview, else streamer gradient
        val backdrop = bannerBitmap ?: previewBitmap
        if (backdrop != null) {
            drawCenterCroppedBitmap(canvas, backdrop, RectF(0f, 0f, w, h), alpha = 235)
        } else {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(
                        ColorUtils.blendARGB(Color.parseColor("#0A0C14"), palette.primary, 0.55f),
                        ColorUtils.blendARGB(Color.parseColor("#0E111C"), palette.secondary, 0.45f),
                        Color.parseColor("#090A10"),
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, w, h, bgPaint)
        }

        // Streamer palette ambient glow + readable vignette scrim
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.16f,
                h * 0.72f,
                w * 0.65f,
                ColorUtils.setAlphaComponent(palette.primary, 130),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w, h, glowPaint)

        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(
                    Color.argb(115, 8, 10, 16),
                    Color.argb(150, 9, 11, 18),
                    Color.argb(236, 8, 10, 16),
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w, h, scrimPaint)

        val leftScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w * 0.75f, 0f,
                Color.argb(175, 8, 10, 16),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, w, h, leftScrimPaint)

        // Outer neon streamer-colored border
        val borderRect = RectF(3f, 3f, w - 3f, h - 3f)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            shader = LinearGradient(
                0f, 0f, w, h,
                palette.highlight,
                palette.secondary,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(borderRect, 26f, 26f, borderPaint)

        // Top-left VIP LIVE badge
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.06f
        }
        val badgeTextWidth = badgeTextPaint.measureText(badgeLabel)
        val badgeRect = RectF(26f, 24f, 26f + badgeTextWidth + 32f, 62f)
        val badgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                badgeRect.left, badgeRect.top, badgeRect.right, badgeRect.bottom,
                ColorUtils.setAlphaComponent(palette.primary, 242),
                ColorUtils.setAlphaComponent(palette.secondary, 242),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(badgeRect, 19f, 19f, badgeFillPaint)
        val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = ColorUtils.setAlphaComponent(palette.highlight, 220)
        }
        canvas.drawRoundRect(badgeRect, 19f, 19f, badgeStrokePaint)
        val badgeFm = badgeTextPaint.fontMetrics
        val badgeBaseline = badgeRect.centerY() - (badgeFm.ascent + badgeFm.descent) / 2f
        canvas.drawText(badgeLabel, badgeRect.left + 16f, badgeBaseline, badgeTextPaint)

        // Optional mini live preview window on the bottom-right when profile banner is the hero
        val showMiniPreview = bannerBitmap != null && previewBitmap != null
        val previewBox = if (showMiniPreview) RectF(w - 252f, h - 156f, w - 24f, h - 28f) else null
        if (previewBox != null && previewBitmap != null) {
            val previewShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(190, 0, 0, 0)
            }
            canvas.drawRoundRect(
                RectF(previewBox.left - 3f, previewBox.top - 3f, previewBox.right + 3f, previewBox.bottom + 3f),
                18f, 18f, previewShadow,
            )
            drawRoundedBitmap(canvas, previewBitmap, previewBox, 16f)
            val previewBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
                color = ColorUtils.setAlphaComponent(palette.highlight, 230)
            }
            canvas.drawRoundRect(previewBox, 16f, 16f, previewBorder)
            // Small red LIVE dot in preview corner
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFFF2D55") }
            canvas.drawCircle(previewBox.left + 16f, previewBox.top + 16f, 5.5f, dotPaint)
        }

        val textMaxRight = if (previewBox != null) previewBox.left - 20f else w - 28f

        // Circular glowing avatar on bottom-left
        val avatarSize = 86f
        val avatarLeft = 26f
        val avatarTop = h - 28f - avatarSize
        val avatarCenterX = avatarLeft + avatarSize / 2f
        val avatarCenterY = avatarTop + avatarSize / 2f
        val ringRadius = avatarSize / 2f + 4f

        val ringGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                avatarCenterX, avatarCenterY, ringRadius + 10f,
                ColorUtils.setAlphaComponent(palette.highlight, 180),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(avatarCenterX, avatarCenterY, ringRadius + 10f, ringGlowPaint)

        val avatarRect = RectF(avatarLeft, avatarTop, avatarLeft + avatarSize, avatarTop + avatarSize)
        if (avatarBitmap != null) {
            drawCircularBitmap(canvas, avatarBitmap, avatarRect)
        } else {
            val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.blendARGB(Color.parseColor("#181C2B"), palette.primary, 0.55f)
            }
            canvas.drawCircle(avatarCenterX, avatarCenterY, avatarSize / 2f, placeholderPaint)
            val initialPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 36f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
            }
            val fm = initialPaint.fontMetrics
            canvas.drawText(
                displayName.trim().take(1).uppercase(),
                avatarCenterX,
                avatarCenterY - (fm.ascent + fm.descent) / 2f,
                initialPaint,
            )
        }

        val avatarRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            shader = LinearGradient(
                avatarRect.left, avatarRect.top, avatarRect.right, avatarRect.bottom,
                palette.highlight,
                palette.primary,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(avatarCenterX, avatarCenterY, avatarSize / 2f + 2f, avatarRingPaint)

        // Streamer text block to the right of avatar
        val textLeft = avatarRect.right + 18f
        val availableTextWidth = (textMaxRight - textLeft).coerceAtLeast(120f)

        val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setShadowLayer(8f, 0f, 2f, Color.argb(220, 0, 0, 0))
        }
        val ellipsizedName = TextUtils.ellipsize(displayName, namePaint, availableTextWidth, TextUtils.TruncateAt.END)
        val nameY = avatarTop + 34f
        canvas.drawText(ellipsizedName, 0, ellipsizedName.length, textLeft, nameY, namePaint)

        val metaText = listOfNotNull(
            gameName?.trim()?.takeIf { it.isNotEmpty() },
            viewerText?.trim()?.takeIf { it.isNotEmpty() },
        ).joinToString(" · ")
        if (metaText.isNotEmpty()) {
            val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.highlight
                textSize = 20f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setShadowLayer(6f, 0f, 2f, Color.argb(210, 0, 0, 0))
            }
            val ellipsizedMeta = TextUtils.ellipsize(metaText, metaPaint, availableTextWidth, TextUtils.TruncateAt.END)
            canvas.drawText(ellipsizedMeta, 0, ellipsizedMeta.length, textLeft, nameY + 28f, metaPaint)
        }

        val cleanTitle = streamTitle?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanTitle != null) {
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(230, 240, 244, 255)
                textSize = 18f
                setShadowLayer(6f, 0f, 2f, Color.argb(210, 0, 0, 0))
            }
            val ellipsizedTitle = TextUtils.ellipsize(cleanTitle, titlePaint, availableTextWidth, TextUtils.TruncateAt.END)
            canvas.drawText(ellipsizedTitle, 0, ellipsizedTitle.length, textLeft, nameY + 54f, titlePaint)
        }

        return out
    }

    private fun drawCenterCroppedBitmap(canvas: Canvas, bitmap: Bitmap, dest: RectF, alpha: Int = 255) {
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val scale = maxOf(dest.width() / bw, dest.height() / bh)
        val dx = dest.centerX() - (bw * scale) / 2f
        val dy = dest.centerY() - (bh * scale) / 2f
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.alpha = alpha
        }
        canvas.save()
        canvas.clipRect(dest)
        canvas.drawBitmap(bitmap, matrix, paint)
        canvas.restore()
    }

    private fun drawRoundedBitmap(canvas: Canvas, bitmap: Bitmap, dest: RectF, radius: Float) {
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val scale = maxOf(dest.width() / bw, dest.height() / bh)
        val dx = dest.centerX() - (bw * scale) / 2f
        val dy = dest.centerY() - (bh * scale) / 2f
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        }
        val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(matrix)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
        }
        canvas.drawRoundRect(dest, radius, radius, paint)
    }

    private fun drawCircularBitmap(canvas: Canvas, bitmap: Bitmap, dest: RectF) {
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val scale = maxOf(dest.width() / bw, dest.height() / bh)
        val dx = dest.centerX() - (bw * scale) / 2f
        val dy = dest.centerY() - (bh * scale) / 2f
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        }
        val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(matrix)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
        }
        canvas.drawCircle(dest.centerX(), dest.centerY(), dest.width() / 2f, paint)
    }
}
