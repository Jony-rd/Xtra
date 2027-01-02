package com.github.andreyasadchy.xtra.ui.multiview.playback

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.prefs
import kotlin.math.roundToInt

/**
 * Editable numeric tuning for the Studio Dual-Key Aurora notification and floating expand mode.
 * Stored as strings in EditTextPreference so decimal values like "5.1" work cleanly.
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
    const val DEFAULT_OPEN_FLOATING = false

    data class Config(
        val barHeightDp: Float = DEFAULT_BAR_HEIGHT_DP,
        val streamBtnHeightDp: Float = DEFAULT_STREAM_BTN_HEIGHT_DP,
        val masterBtnHeightDp: Float = DEFAULT_MASTER_BTN_HEIGHT_DP,
        val masterBtnWidthDp: Float = DEFAULT_MASTER_BTN_WIDTH_DP,
        val avatarSizeDp: Float = DEFAULT_AVATAR_SIZE_DP,
        val glowStrength: Float = DEFAULT_GLOW_PERCENT / 100f,
        val glitterScale: Float = DEFAULT_GLITTER_PERCENT / 100f,
        val masterStepPct: Int = DEFAULT_MASTER_STEP_PCT,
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
        }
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
