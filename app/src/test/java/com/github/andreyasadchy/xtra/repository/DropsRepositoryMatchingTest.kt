package com.github.andreyasadchy.xtra.repository

import com.github.andreyasadchy.xtra.model.ui.TwitchChannelDropCampaign
import com.github.andreyasadchy.xtra.model.ui.TwitchDrop
import com.github.andreyasadchy.xtra.model.ui.clampMinutesWatched
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DropsRepositoryMatchingTest {
    @Test
    fun `channelCampaignMatchesGame distinguishes sitewide with explicit gameId from global`() {
        val explicitGameSitewide = campaign(id = "c1", gameId = "dnd", isSitewide = true)
        val trueSitewide = campaign(id = "c2", gameId = null, isSitewide = true)
        val regularGame = campaign(id = "c3", gameId = "arc", isSitewide = false)

        assertTrue(channelCampaignMatchesGame(explicitGameSitewide, "dnd"))
        assertFalse(channelCampaignMatchesGame(explicitGameSitewide, "arc"))

        assertTrue(channelCampaignMatchesGame(trueSitewide, "dnd"))
        assertTrue(channelCampaignMatchesGame(trueSitewide, "arc"))

        assertTrue(channelCampaignMatchesGame(regularGame, "arc"))
        assertFalse(channelCampaignMatchesGame(regularGame, "dnd"))
        assertTrue(channelCampaignMatchesGame(regularGame, null))
    }

    @Test
    fun `clampMinutesWatched and TwitchDrop displayedCurrentMinutesWatched never exceed required`() {
        assertEquals(30, clampMinutesWatched(31, 30))
        assertEquals(0, clampMinutesWatched(-5, 30))
        assertEquals(12, clampMinutesWatched(12, 0))

        val drop = TwitchDrop(
            id = "d1",
            campaignId = "c1",
            campaignName = "Campaign",
            gameName = "DnD",
            name = "Badge",
            rewardName = "Badge",
            imageUrl = null,
            currentMinutesWatched = 35,
            requiredMinutesWatched = 30,
            isClaimed = false,
            isRewardCampaign = true,
        )
        assertEquals(30, drop.displayedCurrentMinutesWatched)
        assertEquals(100, drop.progressPercent)
        assertTrue(drop.isRewardCampaign)
    }

    private fun campaign(
        id: String,
        gameId: String?,
        isSitewide: Boolean,
    ) = TwitchChannelDropCampaign(
        id = id,
        name = "Campaign",
        gameId = gameId,
        gameName = null,
        imageUrl = null,
        detailsUrl = null,
        startTime = null,
        endTime = null,
        includesWatchRequirement = true,
        includesSubscriptionRequirement = false,
        isSitewide = isSitewide,
        isRewardCampaign = true,
        localizedTitle = null,
        earnInstructions = null,
        drops = emptyList(),
    )
}
