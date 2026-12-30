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
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.core.graphics.ColorUtils
import org.json.JSONObject

/**
 * Shared visual & HyperOS Super Island / Android 16 Dynamic Island helpers for
 * colorful punch-hole live updates (both Drops progress and VIP live alerts).
 */
internal object LiveIslandHelper {

    private const val MIUI_FOCUS_PARAM = "miui.focus.param"
    private const val MIUI_FOCUS_PICS = "miui.focus.pics"
    private const val MIUI_FOCUS_PIC_AVATAR = "miui.focus.pic_avatar"
    private const val MIUI_FOCUS_PIC_DROP = "miui.focus.pic_drop"
    private const val MIUI_FOCUS_PIC_BADGE = "miui.focus.pic_badge"

    /**
     * Renders a vibrant circular icon with a gradient neon ring in the streamer's or
     * reward's accent palette. Optionally draws a live progress arc (for Drops) or a
     * glowing LIVE dot (for VIP alerts).
     */
    fun renderColorfulIslandIcon(
        artwork: Bitmap?,
        accentPrimary: Int,
        accentHighlight: Int,
        accentSecondary: Int = accentPrimary,
        fallbackLetter: String? = null,
        progressPercent: Int? = null,
        showLiveDot: Boolean = false,
        sizePx: Int = 144,
    ): Bitmap {
        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val size = sizePx.toFloat()
        val cx = size / 2f
        val cy = size / 2f
        val outerR = size * 0.48f
        val strokeW = (size * 0.085f).coerceAtLeast(6f)
        val innerR = outerR - strokeW - size * 0.02f

        // Subtle ambient glow inside the circular tile
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx,
                cy,
                outerR,
                ColorUtils.setAlphaComponent(accentPrimary, 210),
                ColorUtils.blendARGB(Color.parseColor("#FF0B0E18"), accentSecondary, 0.35f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, outerR, glowPaint)

        // Artwork fill or vibrant monogram fallback
        val artRect = RectF(cx - innerR, cy - innerR, cx + innerR, cy + innerR)
        if (artwork != null) {
            val safeBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && artwork.config == Bitmap.Config.HARDWARE) {
                null
            } else {
                artwork
            }
            if (safeBitmap != null) {
                drawCircularBitmap(canvas, safeBitmap, artRect)
            } else {
                drawMonogram(canvas, cx, cy, innerR, accentPrimary, accentSecondary, fallbackLetter)
            }
        } else {
            drawMonogram(canvas, cx, cy, innerR, accentPrimary, accentSecondary, fallbackLetter)
        }

        // Track ring + colorful gradient arc
        val ringRect = RectF(cx - outerR + strokeW / 2f, cy - outerR + strokeW / 2f, cx + outerR - strokeW / 2f, cy + outerR - strokeW / 2f)
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = strokeW
            strokeCap = Paint.Cap.ROUND
            if (progressPercent != null) {
                color = ColorUtils.setAlphaComponent(Color.WHITE, 55)
            } else {
                shader = LinearGradient(
                    0f, 0f, size, size,
                    accentHighlight,
                    accentSecondary,
                    Shader.TileMode.CLAMP,
                )
            }
        }
        canvas.drawOval(ringRect, ringPaint)

        if (progressPercent != null) {
            val sweep = (progressPercent.coerceIn(0, 100) / 100f) * 360f
            val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
                strokeCap = Paint.Cap.ROUND
                shader = LinearGradient(
                    0f, 0f, size, size,
                    accentHighlight,
                    accentPrimary,
                    Shader.TileMode.CLAMP,
                )
            }
            if (sweep > 0f) {
                canvas.drawArc(ringRect, -90f, sweep.coerceAtLeast(8f), false, arcPaint)
            }
        }

        // Optional vibrant LIVE indicator dot
        if (showLiveDot) {
            val dotR = size * 0.125f
            val dotX = cx + outerR * 0.66f
            val dotY = cy + outerR * 0.66f
            val dotOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FF090B12")
            }
            canvas.drawCircle(dotX, dotY, dotR + size * 0.03f, dotOutline)
            val dotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FFFF2D55")
            }
            canvas.drawCircle(dotX, dotY, dotR, dotFill)
        }

        return out
    }

    /**
     * Attaches Xiaomi HyperOS Focus / Super Island extras for a VIP live alert.
     * Harmlessly ignored on non-Xiaomi devices while staying 100% compatible with
     * Android 16 promoted ongoing notifications (no BigPictureStyle, no colorized).
     */
    fun applyHyperOsVipIslandExtras(
        extras: Bundle,
        title: String,
        subtitle: String,
        chipLabel: String,
        accentPrimary: Int,
        accentHighlight: Int,
        avatarBitmap: Bitmap?,
        accentSecondary: Int = accentPrimary,
    ) {
        runCatching {
            val blendedAccent = ColorUtils.blendARGB(accentPrimary, accentSecondary, 0.35f)
            val barBgColor = ColorUtils.blendARGB(blendedAccent, Color.parseColor("#FF0B0E18"), 0.24f)
            val primaryHex = LiveUpdateLogic.formatAccentHex(accentPrimary)
            val highlightHex = LiveUpdateLogic.formatAccentHex(accentHighlight)
            val barBgHex = LiveUpdateLogic.formatAccentHex(barBgColor)
            val islandObj = JSONObject().apply {
                put("islandProperty", 1)
                put("bgColor", barBgHex)
                put("highlightColor", primaryHex)
                put(
                    "bigIslandArea",
                    JSONObject().apply {
                        put("bgColor", barBgHex)
                        put(
                            "imageTextInfoLeft",
                            JSONObject().apply {
                                put("type", 1)
                                put(
                                    "picInfo",
                                    JSONObject().apply {
                                        put("type", 1)
                                        put("pic", MIUI_FOCUS_PIC_AVATAR)
                                    },
                                )
                                put(
                                    "textInfo",
                                    JSONObject().apply {
                                        put("title", chipLabel)
                                        put("color", "#FFFFFF")
                                    },
                                )
                            },
                        )
                        put(
                            "imageTextInfoRight",
                            JSONObject().apply {
                                put("type", 2)
                                put(
                                    "textInfo",
                                    JSONObject().apply {
                                        put("title", "LIVE")
                                        put("color", highlightHex)
                                    },
                                )
                            },
                        )
                    },
                )
                put(
                    "smallIslandArea",
                    JSONObject().apply {
                        put("bgColor", barBgHex)
                        put("highlightColor", primaryHex)
                        put(
                            "picInfo",
                            JSONObject().apply {
                                put("type", 1)
                                put("pic", MIUI_FOCUS_PIC_AVATAR)
                            },
                        )
                    },
                )
            }
            val paramV2 = JSONObject().apply {
                put("protocol", 1)
                put("business", "xtra_vip_live")
                put("updatable", true)
                put("ticker", title)
                put("aodTitle", chipLabel)
                put("enableFloat", true)
                put("bgColor", barBgHex)
                put("param_island", islandObj)
                put(
                    "baseInfo",
                    JSONObject().apply {
                        put("type", 2)
                        put("title", title)
                        put("content", subtitle)
                        put("bgColor", barBgHex)
                        put("subContentColor", highlightHex)
                        put("colorTitle", "#FFFFFF")
                        put("picture", MIUI_FOCUS_PIC_AVATAR)
                    },
                )
                put(
                    "hintInfo",
                    JSONObject().apply {
                        put("type", 1)
                        put("title", "LIVE")
                        put("colorTitle", "#FFFFFF")
                        put("colorBg", primaryHex)
                    },
                )
            }
            extras.putString(MIUI_FOCUS_PARAM, JSONObject().put("param_v2", paramV2).toString())
            if (avatarBitmap != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val icon = Icon.createWithBitmap(avatarBitmap)
                val picsBundle = (extras.getBundle(MIUI_FOCUS_PICS) ?: Bundle()).apply {
                    putParcelable(MIUI_FOCUS_PIC_AVATAR, icon)
                }
                extras.putBundle(MIUI_FOCUS_PICS, picsBundle)
            }
        }
    }

    /**
     * Attaches Xiaomi HyperOS Focus / Super Island extras for a new free Twitch badge alert,
     * coloring the whole bar with a vibrant badge palette (no star icon).
     */
    fun applyHyperOsBadgeIslandExtras(
        extras: Bundle,
        title: String,
        subtitle: String,
        chipLabel: String,
        accentPrimary: Int,
        accentSecondary: Int,
        accentHighlight: Int,
        badgeBitmap: Bitmap?,
    ) {
        runCatching {
            val blendedAccent = ColorUtils.blendARGB(accentPrimary, accentSecondary, 0.38f)
            val barBgColor = ColorUtils.blendARGB(blendedAccent, Color.parseColor("#FF0B0E18"), 0.22f)
            val primaryHex = LiveUpdateLogic.formatAccentHex(accentPrimary)
            val highlightHex = LiveUpdateLogic.formatAccentHex(accentHighlight)
            val barBgHex = LiveUpdateLogic.formatAccentHex(barBgColor)
            val islandObj = JSONObject().apply {
                put("islandProperty", 1)
                put("bgColor", barBgHex)
                put("highlightColor", primaryHex)
                put(
                    "bigIslandArea",
                    JSONObject().apply {
                        put("bgColor", barBgHex)
                        put(
                            "imageTextInfoLeft",
                            JSONObject().apply {
                                put("type", 1)
                                put(
                                    "picInfo",
                                    JSONObject().apply {
                                        put("type", 1)
                                        put("pic", MIUI_FOCUS_PIC_BADGE)
                                    },
                                )
                                put(
                                    "textInfo",
                                    JSONObject().apply {
                                        put("title", chipLabel)
                                        put("color", "#FFFFFF")
                                    },
                                )
                            },
                        )
                        put(
                            "imageTextInfoRight",
                            JSONObject().apply {
                                put("type", 2)
                                put(
                                    "textInfo",
                                    JSONObject().apply {
                                        put("title", "NEW")
                                        put("color", highlightHex)
                                    },
                                )
                            },
                        )
                    },
                )
                put(
                    "smallIslandArea",
                    JSONObject().apply {
                        put("bgColor", barBgHex)
                        put("highlightColor", primaryHex)
                        put(
                            "picInfo",
                            JSONObject().apply {
                                put("type", 1)
                                put("pic", MIUI_FOCUS_PIC_BADGE)
                            },
                        )
                    },
                )
            }
            val paramV2 = JSONObject().apply {
                put("protocol", 1)
                put("business", "xtra_badge_alert")
                put("updatable", true)
                put("ticker", title)
                put("aodTitle", chipLabel)
                put("enableFloat", true)
                put("bgColor", barBgHex)
                put("param_island", islandObj)
                put(
                    "baseInfo",
                    JSONObject().apply {
                        put("type", 2)
                        put("title", title)
                        put("content", subtitle)
                        put("bgColor", barBgHex)
                        put("subContentColor", highlightHex)
                        put("colorTitle", "#FFFFFF")
                        put("picture", MIUI_FOCUS_PIC_BADGE)
                    },
                )
                put(
                    "hintInfo",
                    JSONObject().apply {
                        put("type", 1)
                        put("title", "FREE BADGE")
                        put("colorTitle", "#FFFFFF")
                        put("colorBg", primaryHex)
                    },
                )
            }
            extras.putString(MIUI_FOCUS_PARAM, JSONObject().put("param_v2", paramV2).toString())
            if (badgeBitmap != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val icon = Icon.createWithBitmap(badgeBitmap)
                val picsBundle = (extras.getBundle(MIUI_FOCUS_PICS) ?: Bundle()).apply {
                    putParcelable(MIUI_FOCUS_PIC_BADGE, icon)
                }
                extras.putBundle(MIUI_FOCUS_PICS, picsBundle)
            }
        }
    }

    /**
     * Attaches Xiaomi HyperOS Focus / Super Island extras for a Drops progress update.
     */
    fun applyHyperOsDropIslandExtras(
        extras: Bundle,
        title: String,
        subtitle: String,
        chipText: String,
        percent: Int,
        accentPrimary: Int,
        accentHighlight: Int,
        rewardBitmap: Bitmap?,
    ) {
        runCatching {
            val primaryHex = LiveUpdateLogic.formatAccentHex(accentPrimary)
            val highlightHex = LiveUpdateLogic.formatAccentHex(accentHighlight)
            val clampedPercent = percent.coerceIn(0, 100)
            val islandObj = JSONObject().apply {
                put("islandProperty", 1)
                put(
                    "bigIslandArea",
                    JSONObject().apply {
                        put(
                            "imageTextInfoLeft",
                            JSONObject().apply {
                                put("type", 1)
                                put(
                                    "picInfo",
                                    JSONObject().apply {
                                        put("type", 1)
                                        put("pic", MIUI_FOCUS_PIC_DROP)
                                    },
                                )
                                put(
                                    "textInfo",
                                    JSONObject().apply {
                                        put("title", chipText)
                                        put("color", highlightHex)
                                    },
                                )
                            },
                        )
                        put(
                            "progressTextInfo",
                            JSONObject().apply {
                                put(
                                    "progressInfo",
                                    JSONObject().apply {
                                        put("progress", clampedPercent)
                                        put("colorReach", primaryHex)
                                        put("colorUnReach", "#40FFFFFF")
                                    },
                                )
                                put(
                                    "textInfo",
                                    JSONObject().apply {
                                        put("title", "$clampedPercent%")
                                        put("color", "#FFFFFF")
                                    },
                                )
                            },
                        )
                    },
                )
                put(
                    "smallIslandArea",
                    JSONObject().apply {
                        put(
                            "picInfo",
                            JSONObject().apply {
                                put("type", 1)
                                put("pic", MIUI_FOCUS_PIC_DROP)
                            },
                        )
                    },
                )
            }
            val paramV2 = JSONObject().apply {
                put("protocol", 1)
                put("business", "xtra_drops_progress")
                put("updatable", true)
                put("ticker", title)
                put("aodTitle", chipText)
                put("enableFloat", false)
                put("param_island", islandObj)
                put(
                    "progressInfo",
                    JSONObject().apply {
                        put("progress", clampedPercent)
                        put("colorProgress", primaryHex)
                        put("colorProgressEnd", highlightHex)
                    },
                )
                put(
                    "baseInfo",
                    JSONObject().apply {
                        put("type", 1)
                        put("title", title)
                        put("content", subtitle)
                        put("subContentColor", highlightHex)
                        put("picture", MIUI_FOCUS_PIC_DROP)
                    },
                )
            }
            extras.putString(MIUI_FOCUS_PARAM, JSONObject().put("param_v2", paramV2).toString())
            if (rewardBitmap != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val icon = Icon.createWithBitmap(rewardBitmap)
                val picsBundle = (extras.getBundle(MIUI_FOCUS_PICS) ?: Bundle()).apply {
                    putParcelable(MIUI_FOCUS_PIC_DROP, icon)
                }
                extras.putBundle(MIUI_FOCUS_PICS, picsBundle)
            }
        }
    }

    private fun drawMonogram(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        primary: Int,
        secondary: Int,
        letter: String?,
    ) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cx - radius, cy - radius, cx + radius, cy + radius,
                primary,
                secondary,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy, radius, fill)
        val ch = letter?.trim()?.take(1)?.uppercase().orEmpty()
        if (ch.isNotEmpty()) {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = radius * 1.15f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                setShadowLayer(4f, 0f, 1.5f, Color.argb(180, 0, 0, 0))
            }
            val fm = textPaint.fontMetrics
            canvas.drawText(ch, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
        }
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
