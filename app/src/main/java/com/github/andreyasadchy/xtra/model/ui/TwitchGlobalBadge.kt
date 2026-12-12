package com.github.andreyasadchy.xtra.model.ui

/** One global Twitch chat badge that can be earned right now. */
data class TwitchGlobalBadge(
    val id: String,
    val title: String,
    val imageUrl: String?,
    val requiredMinutes: Int,
    val requiredSubs: Int,
    val watchTimeOnly: Boolean,
    val channelCount: Int,
    val channelLogin: String?,
    val gameName: String?,
    val campaignName: String?,
    val endAt: String?,
    val isCollection: Boolean,
    val repeatTimes: Int?,
    val campaignId: String? = null,
    val isOwnedOnTwitch: Boolean = false,
    val isManuallyChecked: Boolean = false,
) {
    val isGot: Boolean
        get() = isOwnedOnTwitch || isManuallyChecked

    val searchableText: String
        get() = listOfNotNull(title, gameName, campaignName, channelLogin).joinToString(" ")
}
