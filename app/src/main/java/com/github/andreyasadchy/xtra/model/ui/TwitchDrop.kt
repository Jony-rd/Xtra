package com.github.andreyasadchy.xtra.model.ui

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Twitch sometimes sends the plain word "Twitch" as a reward name. It tells the user nothing,
 * so the UI must fall back to the drop name or the campaign name instead.
 */
fun String?.isUsefulRewardName(): Boolean {
    val text = this?.trim() ?: return false
    return text.isNotEmpty() && !text.equals("Twitch", ignoreCase = true)
}

@Serializable
enum class TwitchDropImageSource {
    ORIGINAL,
    GAME_BOX_ART,
}

@Serializable
data class TwitchDropBenefit(
    val name: String?,
    val imageUrl: String?,
    val distributionType: String? = null,
) {
    val isBadge: Boolean
        get() = distributionType.equals("BADGE", ignoreCase = true) ||
            name?.contains("badge", ignoreCase = true) == true ||
            name?.contains("recap", ignoreCase = true) == true ||
            name?.contains("collection", ignoreCase = true) == true

    val isEmote: Boolean
        get() = distributionType.equals("EMOTE", ignoreCase = true)

    val isGameItem: Boolean
        get() = distributionType.equals("DIRECT_ENTITLEMENT", ignoreCase = true) ||
            (!isBadge && !isEmote && !name.isNullOrBlank())

    /** The name to show. Null when Twitch sent nothing useful (blank or just "Twitch"). */
    val displayName: String?
        get() = name?.trim()?.takeIf { it.isUsefulRewardName() }
}

@Serializable
data class TwitchDrop(
    val id: String,
    val campaignId: String?,
    val campaignName: String?,
    val gameName: String?,
    val name: String?,
    val rewardName: String?,
    val imageUrl: String?,
    // Claim IDs are session credentials returned by Twitch. Never persist them.
    @Transient
    val dropInstanceId: String? = null,
    // DropCurrentSessionContext can report progress before Inventory exposes the drop.
    // Such rows are presentation-only and must never be claimed or persisted as inventory.
    @Transient
    val sessionOnly: Boolean = false,
    val currentMinutesWatched: Int,
    val requiredMinutesWatched: Int,
    val isClaimed: Boolean,
    val benefits: List<TwitchDropBenefit> = emptyList(),
    val campaignStartTime: String? = null,
    val campaignEndTime: String? = null,
    val imageSource: TwitchDropImageSource = TwitchDropImageSource.ORIGINAL,
    @Transient
    val isRewardCampaign: Boolean = false,
    // Windows of this specific drop. A multi-day campaign has one window per day.
    val dropStartTime: String? = null,
    val dropEndTime: String? = null,
    // 1-based day of the campaign that this drop belongs to, from Twitch's own windows.
    val dayIndex: Int? = null,
    val requiredSubs: Int = 0,
    val isAccountConnected: Boolean = true,
    val accountLinkUrl: String? = null,
    val hasPreconditionsMet: Boolean = true,
    val preconditionDropNames: List<String> = emptyList(),
    val earnInstructions: String? = null,
    val requiredDays: Int? = null,
    val earnedDays: Int? = null,
    val awardedAt: String? = null,
) {
    val displayedCurrentMinutesWatched: Int
        get() = clampMinutesWatched(currentMinutesWatched, requiredMinutesWatched)

    val progressPercent: Int
        get() = if (requiredMinutesWatched <= 0) {
            0
        } else {
            ((displayedCurrentMinutesWatched * 100) / requiredMinutesWatched)
                .coerceIn(0, 100)
        }

    /** Best human name for the reward. Skips blank names and the placeholder word "Twitch". */
    val displayRewardName: String?
        get() = listOf(rewardName, name, campaignName)
            .mapNotNull { it?.trim() }
            .firstOrNull { it.isUsefulRewardName() }

    val isClaimable: Boolean
        get() = !sessionOnly &&
            !isClaimed &&
            !dropInstanceId.isNullOrBlank() &&
            requiredMinutesWatched > 0 &&
            currentMinutesWatched >= requiredMinutesWatched

    val isEmote: Boolean
        get() = benefits.any { it.isEmote }

    val isBadge: Boolean
        get() = isRewardCampaign ||
            benefits.any { it.isBadge } ||
            name?.contains("badge", ignoreCase = true) == true ||
            name?.contains("recap", ignoreCase = true) == true

    val isInGameItem: Boolean
        get() = !isBadge &&
            !isEmote &&
            (
                benefits.any { it.distributionType.equals("DIRECT_ENTITLEMENT", ignoreCase = true) } ||
                    (!isRewardCampaign && !gameName.isNullOrBlank()) ||
                    benefits.any { it.isGameItem }
                )

    val isSubscriptionDrop: Boolean
        get() = requiredSubs > 0

    val dropTypeLabel: String?
        get() = when {
            isBadge -> "Badge"
            isEmote -> "Emote"
            isInGameItem -> "In-Game Item"
            else -> null
        }

    val dayLabel: String?
        get() {
            dayIndex?.takeIf { it > 0 }?.let { return "Day $it" }
            val text = "${name.orEmpty()} ${campaignName.orEmpty()}"
            val regex = "Day\\s*(\\d+)".toRegex(RegexOption.IGNORE_CASE)
            val match = regex.find(text)
            return match?.let { "Day ${it.groupValues[1]}" }
        }

    /** Everything the user needs to know about one drop, in one short line. */
    val infoLabel: String
        get() = listOfNotNull(
            dayLabel,
            dropTypeLabel,
            if (isClaimed) "Claimed" else null,
        ).joinToString(" · ")
}

@Serializable
data class TwitchDropCampaign(
    val id: String,
    val name: String?,
    val gameName: String?,
    val imageUrl: String?,
    val startTime: String?,
    val endTime: String?,
    val isUpcoming: Boolean,
    val drops: List<TwitchDropCatalogItem>,
    val gameId: String? = null,
    val imageSource: TwitchDropImageSource = TwitchDropImageSource.ORIGINAL,
    val gameSlug: String? = null,
    val isAccountConnected: Boolean = true,
    val accountLinkUrl: String? = null,
    val earnInstructions: String? = null,
    val isRewardCampaign: Boolean = false,
)

@Serializable
data class TwitchDropCatalogItem(
    val id: String,
    val name: String?,
    val requiredMinutesWatched: Int,
    val benefits: List<TwitchDropBenefit>,
    val startTime: String? = null,
    val endTime: String? = null,
    val dayIndex: Int? = null,
    val requiredSubs: Int = 0,
    val hasPreconditionsMet: Boolean = true,
    val preconditionDropNames: List<String> = emptyList(),
) {
    val isEmote: Boolean
        get() = benefits.any { it.isEmote }

    val isBadge: Boolean
        get() = benefits.any { it.isBadge } ||
            name?.contains("badge", ignoreCase = true) == true ||
            name?.contains("recap", ignoreCase = true) == true

    val isInGameItem: Boolean
        get() = !isBadge &&
            !isEmote &&
            (
                benefits.any { it.distributionType.equals("DIRECT_ENTITLEMENT", ignoreCase = true) } ||
                    benefits.isNotEmpty()
                )

    val dropTypeLabel: String?
        get() = when {
            isBadge -> "Badge"
            isEmote -> "Emote"
            isInGameItem -> "In-Game Item"
            else -> null
        }

    val dayLabel: String?
        get() {
            dayIndex?.takeIf { it > 0 }?.let { return "Day $it" }
            val match = "Day\\s*(\\d+)".toRegex(RegexOption.IGNORE_CASE).find(name.orEmpty())
            return match?.let { "Day ${it.groupValues[1]}" }
        }
}

data class TwitchChannelDropCampaign(
    val id: String,
    val name: String?,
    val gameId: String?,
    val gameName: String?,
    val imageUrl: String?,
    val detailsUrl: String?,
    val startTime: String?,
    val endTime: String?,
    val includesWatchRequirement: Boolean,
    val includesSubscriptionRequirement: Boolean,
    val isSitewide: Boolean,
    val isRewardCampaign: Boolean,
    val localizedTitle: String?,
    val earnInstructions: String?,
    val drops: List<TwitchChannelDrop>,
    val isAccountConnected: Boolean = true,
    val accountLinkUrl: String? = null,
    val externalUrl: String? = null,
    val requiredDays: Int? = null,
)

data class TwitchChannelDrop(
    val id: String,
    val name: String?,
    val startTime: String?,
    val endTime: String?,
    val requiredMinutesWatched: Int,
    val requiredSubs: Int,
    val benefits: List<TwitchDropBenefit>,
    val isEventBased: Boolean,
    val dayIndex: Int? = null,
    val hasPreconditionsMet: Boolean = true,
    val preconditionDropNames: List<String> = emptyList(),
    val requiredDays: Int? = null,
) {
    val isWatchTimeDrop: Boolean
        get() = requiredMinutesWatched > 0 && requiredSubs == 0
    val isSubscriptionDrop: Boolean
        get() = requiredSubs > 0

    val isEmote: Boolean
        get() = benefits.any { it.isEmote }

    val isBadge: Boolean
        get() = benefits.any { it.isBadge } ||
            name?.contains("badge", ignoreCase = true) == true ||
            name?.contains("recap", ignoreCase = true) == true

    fun resolvedTypeLabel(campaign: TwitchChannelDropCampaign? = null): String? = when {
        isBadge || campaign?.isRewardCampaign == true -> "Badge"
        isEmote -> "Emote"
        benefits.any { it.distributionType.equals("DIRECT_ENTITLEMENT", ignoreCase = true) } -> "In-Game Item"
        campaign != null && !campaign.isRewardCampaign && !campaign.gameId.isNullOrBlank() -> "In-Game Item"
        !isBadge && !isEmote && benefits.isNotEmpty() -> "In-Game Item"
        else -> null
    }

    val dropTypeLabel: String?
        get() = resolvedTypeLabel(null)

    val dayLabel: String?
        get() {
            dayIndex?.takeIf { it > 0 }?.let { return "Day $it" }
            val match = "Day\\s*(\\d+)".toRegex(RegexOption.IGNORE_CASE).find(name.orEmpty())
            return match?.let { "Day ${it.groupValues[1]}" }
        }
}

fun clampMinutesWatched(current: Int, required: Int): Int {
    val nonNegative = current.coerceAtLeast(0)
    return if (required > 0) nonNegative.coerceAtMost(required) else nonNegative
}
