package com.github.andreyasadchy.xtra.ui.player

import kotlin.math.roundToInt

internal const val LANDSCAPE_EMOTE_PICKER_MIN_WIDTH_PERCENT = 36

internal fun clampLandscapeChatWidth(
    configuredWidth: Int,
    availableWidth: Int,
): Int {
    if (configuredWidth <= 0) return 0
    return if (availableWidth > 0) configuredWidth.coerceAtMost(availableWidth) else configuredWidth
}

internal fun effectiveLandscapeChatPercent(
    configuredPercent: Int,
    emoteMenuOpen: Boolean,
    minEmoteMenuPercent: Int = LANDSCAPE_EMOTE_PICKER_MIN_WIDTH_PERCENT,
): Int = if (emoteMenuOpen) {
    maxOf(configuredPercent, minEmoteMenuPercent)
} else {
    configuredPercent
}

internal fun landscapeChatWidthForAvailableWidth(
    availableWidth: Int,
    percentage: Int,
): Int {
    if (availableWidth <= 0 || percentage <= 0) return 0
    return (availableWidth * percentage / 100f)
        .roundToInt()
        .coerceIn(1, availableWidth)
}
