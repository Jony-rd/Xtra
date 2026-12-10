package com.github.andreyasadchy.xtra.ui.chat

internal fun effectiveEmotePickerMinChatHeight(
    hostHeight: Int,
    fixedContentHeight: Int,
    tabHeight: Int,
    pickerMargins: Int,
    desiredMinChatHeight: Int,
): Int {
    if (desiredMinChatHeight <= 0) return 0
    val remaining = (hostHeight - fixedContentHeight - tabHeight - pickerMargins).coerceAtLeast(0)
    return minOf(desiredMinChatHeight, remaining / 2)
}

internal fun calculateEmotePickerPagerHeight(
    hostHeight: Int,
    fixedContentHeight: Int,
    tabHeight: Int,
    pickerMargins: Int,
    maxHeight: Int,
    minChatHeight: Int = 0,
): Int {
    return (hostHeight - fixedContentHeight - tabHeight - pickerMargins - minChatHeight.coerceAtLeast(0))
        .coerceIn(0, maxHeight)
}
