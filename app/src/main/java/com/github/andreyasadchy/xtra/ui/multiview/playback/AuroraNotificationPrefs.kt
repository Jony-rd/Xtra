package com.github.andreyasadchy.xtra.ui.multiview.playback

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.edit
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.prefs
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Editable numeric tuning for the Studio Dual-Key Aurora notification and floating expand mode,
 * plus optional custom background photo stored safely inside app-private storage.
 */
internal object AuroraNotificationPrefs {
    const val DEFAULT_BAR_HEIGHT_DP = 5.0f
    const val DEFAULT_STREAM_BTN_HEIGHT_DP = 34.0f
    const val DEFAULT_MASTER_BTN_HEIGHT_DP = 30.0f
    const val DEFAULT_MASTER_BTN_WIDTH_DP = 44.0f
    const val DEFAULT_AVATAR_SIZE_DP = 40.0f
    const val DEFAULT_GLOW_PERCENT = 75
    const val DEFAULT_GLITTER_PERCENT = 120
    const val DEFAULT_MASTER_STEP_PCT = 10
    const val DEFAULT_CUSTOM_BG_DIM_PCT = 52
    const val DEFAULT_OPEN_FLOATING = false

    private const val CUSTOM_BG_FILENAME = "aurora_custom_bg.jpg"

    data class Config(
        val barHeightDp: Float = DEFAULT_BAR_HEIGHT_DP,
        val streamBtnHeightDp: Float = DEFAULT_STREAM_BTN_HEIGHT_DP,
        val masterBtnHeightDp: Float = DEFAULT_MASTER_BTN_HEIGHT_DP,
        val masterBtnWidthDp: Float = DEFAULT_MASTER_BTN_WIDTH_DP,
        val avatarSizeDp: Float = DEFAULT_AVATAR_SIZE_DP,
        val glowStrength: Float = DEFAULT_GLOW_PERCENT / 100f,
        val glitterScale: Float = DEFAULT_GLITTER_PERCENT / 100f,
        val masterStepPct: Int = DEFAULT_MASTER_STEP_PCT,
        val customBgDim: Float = DEFAULT_CUSTOM_BG_DIM_PCT / 100f,
        val openInFloatingWindow: Boolean = DEFAULT_OPEN_FLOATING,
    )

    fun read(context: Context): Config = read(context.prefs())

    fun read(prefs: SharedPreferences): Config {
        return Config(
            barHeightDp = readFloat(prefs, C.AURORA_BAR_HEIGHT_DP, DEFAULT_BAR_HEIGHT_DP, 2f, 18f),
            streamBtnHeightDp = readFloat(prefs, C.AURORA_STREAM_BTN_HEIGHT_DP, DEFAULT_STREAM_BTN_HEIGHT_DP, 20f, 52f),
            masterBtnHeightDp = readFloat(prefs, C.AURORA_MASTER_BTN_HEIGHT_DP, DEFAULT_MASTER_BTN_HEIGHT_DP, 18f, 48f),
            masterBtnWidthDp = readFloat(prefs, C.AURORA_MASTER_BTN_WIDTH_DP, DEFAULT_MASTER_BTN_WIDTH_DP, 28f, 72f),
            avatarSizeDp = readFloat(prefs, C.AURORA_AVATAR_SIZE_DP, DEFAULT_AVATAR_SIZE_DP, 24f, 64f),
            glowStrength = readFloat(prefs, C.AURORA_GLOW_PERCENT, DEFAULT_GLOW_PERCENT.toFloat(), 0f, 150f) / 100f,
            glitterScale = readFloat(prefs, C.AURORA_GLITTER_PERCENT, DEFAULT_GLITTER_PERCENT.toFloat(), 0f, 250f) / 100f,
            masterStepPct = readFloat(prefs, C.AURORA_MASTER_STEP_PCT, DEFAULT_MASTER_STEP_PCT.toFloat(), 1f, 25f)
                .roundToInt()
                .coerceIn(1, 25),
            customBgDim = readFloat(prefs, C.AURORA_CUSTOM_BG_DIM_PCT, DEFAULT_CUSTOM_BG_DIM_PCT.toFloat(), 0f, 92f) / 100f,
            openInFloatingWindow = prefs.getBoolean(C.MULTIVIEW_OPEN_IN_FLOATING, DEFAULT_OPEN_FLOATING),
        )
    }

    fun resetToStock(context: Context) {
        context.prefs().edit {
            putString(C.AURORA_BAR_HEIGHT_DP, DEFAULT_BAR_HEIGHT_DP.toString())
            putString(C.AURORA_STREAM_BTN_HEIGHT_DP, DEFAULT_STREAM_BTN_HEIGHT_DP.toString())
            putString(C.AURORA_MASTER_BTN_HEIGHT_DP, DEFAULT_MASTER_BTN_HEIGHT_DP.toString())
            putString(C.AURORA_MASTER_BTN_WIDTH_DP, DEFAULT_MASTER_BTN_WIDTH_DP.toString())
            putString(C.AURORA_AVATAR_SIZE_DP, DEFAULT_AVATAR_SIZE_DP.toString())
            putString(C.AURORA_GLOW_PERCENT, DEFAULT_GLOW_PERCENT.toString())
            putString(C.AURORA_GLITTER_PERCENT, DEFAULT_GLITTER_PERCENT.toString())
            putString(C.AURORA_MASTER_STEP_PCT, DEFAULT_MASTER_STEP_PCT.toString())
            putString(C.AURORA_CUSTOM_BG_DIM_PCT, DEFAULT_CUSTOM_BG_DIM_PCT.toString())
        }
    }

    fun customBgFile(context: Context): File = File(context.applicationContext.filesDir, CUSTOM_BG_FILENAME)

    fun hasCustomBg(context: Context): Boolean {
        val file = customBgFile(context)
        return file.exists() && file.length() > 0L
    }

    fun customBgVersion(context: Context): Long {
        val file = customBgFile(context)
        return if (file.exists() && file.length() > 0L) file.lastModified() else 0L
    }

    fun loadCustomBgBitmap(context: Context): Bitmap? {
        val file = customBgFile(context)
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            BitmapFactory.decodeFile(file.absolutePath)
        }.getOrNull()
    }

    fun saveCustomBgFromUri(context: Context, uri: Uri): Boolean {
        val appContext = context.applicationContext
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false

            var sample = 1
            while ((bounds.outWidth / sample) > 1280 || (bounds.outHeight / sample) > 1280) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return false

            val maxSide = 640f
            val scale = minOf(maxSide / max(decoded.width, 1), maxSide / max(decoded.height, 1), 1f)
            val scaled = if (scale < 0.99f) {
                val targetW = (decoded.width * scale).roundToInt().coerceAtLeast(1)
                val targetH = (decoded.height * scale).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val outFile = customBgFile(appContext)
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 90, fos)
            }
            scaled.recycle()
            true
        }.getOrDefault(false)
    }

    fun clearCustomBg(context: Context): Boolean {
        val file = customBgFile(context)
        return !file.exists() || file.delete()
    }

    fun stepStreamVolumeFine(currentPct: Int, deltaPct: Int): Int {
        val cur = currentPct.coerceIn(0, 100)
        if (deltaPct < 0) {
            return if (cur <= 5) {
                (cur - 1).coerceAtLeast(0)
            } else {
                (cur + deltaPct).coerceAtLeast(0)
            }
        }
        if (deltaPct > 0) {
            return if (cur < 5) {
                (cur + 1).coerceAtMost(100)
            } else {
                (cur + deltaPct).coerceAtMost(100)
            }
        }
        return cur
    }

    private fun readFloat(
        prefs: SharedPreferences,
        key: String,
        defaultValue: Float,
        min: Float,
        max: Float,
    ): Float {
        val raw = runCatching { prefs.getString(key, null) }.getOrNull()?.trim()
        val parsed = raw?.replace(',', '.')?.toFloatOrNull()
        return if (parsed != null && parsed.isFinite()) {
            parsed.coerceIn(min, max)
        } else {
            defaultValue
        }
    }
}
