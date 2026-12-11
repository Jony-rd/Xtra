package com.github.andreyasadchy.xtra.ui.drops

import android.content.Context
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.model.ui.matchesDropCampaign
import com.github.andreyasadchy.xtra.model.ui.TwitchDrop
import com.github.andreyasadchy.xtra.model.ui.TwitchDropCampaign
import kotlin.time.Clock
import kotlin.time.Instant

/** A stream search is useful only while the campaign is active and has a game name. */
internal fun campaignCanFindLiveStreams(
    campaign: TwitchDropCampaign,
    now: Instant = Clock.System.now(),
): Boolean =
    !campaign.isUpcoming &&
        !campaign.gameName.isNullOrBlank() &&
        (campaign.endTime?.let { end -> Instant.parseOrNull(end)?.let { now < it } } ?: true)

internal fun dropCanFindLiveStreams(
    drop: TwitchDrop,
    now: Instant = Clock.System.now(),
): Boolean {
    if (drop.campaignId.isNullOrBlank() || drop.gameName.isNullOrBlank()) return false
    val endTime = drop.campaignEndTime?.let(Instant::parseOrNull) ?: return true
    return now < endTime
}

/** "Ends in 2d 4h" for a drop or campaign window, or null when it has no valid end. */
internal fun formatDropRemaining(
    context: Context,
    isoTimestamp: String?,
    nowMillis: Long = System.currentTimeMillis(),
): String? {
    val endsAt = isoTimestamp?.let(Instant::parseOrNull)?.toEpochMilliseconds() ?: return null
    val diffMs = endsAt - nowMillis
    if (diffMs <= 0L) return null
    val totalMinutes = (diffMs / 60_000L).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val days = hours / 24L
    val text = when {
        days >= 1L -> "${days}d ${hours % 24L}h"
        hours >= 1L -> "${hours}h ${totalMinutes % 60L}m"
        else -> "${totalMinutes}m"
    }
    return context.getString(R.string.drops_ends_in, text)
}

internal fun restoreDropsTab(savedTab: Int?): Int =
    savedTab?.coerceIn(0, 2) ?: 0

internal fun channelOffersCampaign(
    availableIds: Set<String>,
    campaignId: String,
    dropIds: Set<String>,
): Boolean = matchesDropCampaign(availableIds, campaignId, dropIds)
