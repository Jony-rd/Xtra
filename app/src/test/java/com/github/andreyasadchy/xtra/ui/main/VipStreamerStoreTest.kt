package com.github.andreyasadchy.xtra.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VipStreamerStoreTest {

    @Test
    fun upsertSupportsUpToSixVipsAndReturnsLimitReachedForSeventh() {
        var list = emptyList<VipStreamerEntry>()

        for (i in 1..6) {
            val added = VipStreamerStore.upsertVipStreamer(
                list,
                VipStreamerEntry(
                    channelId = i.toString(),
                    channelLogin = "streamer$i",
                    channelName = "Streamer $i",
                    addedAtMs = i * 100L,
                ),
            )
            assertTrue(added is VipUpsertResult.Success)
            list = (added as VipUpsertResult.Success).entries
        }
        assertEquals(6, list.size)

        val seventh = VipStreamerStore.upsertVipStreamer(
            list,
            VipStreamerEntry(channelId = "7", channelLogin = "lirik", channelName = "LIRIK", addedAtMs = 700L),
        )
        assertTrue(seventh is VipUpsertResult.LimitReached)
        assertEquals(list, (seventh as VipUpsertResult.LimitReached).existing)
    }

    @Test
    fun upsertMergesExistingMetadataWithoutDuplicatingSlot() {
        val initial = listOf(
            VipStreamerEntry(
                channelId = "71092938",
                channelLogin = "xqc",
                channelName = "xQc",
                channelImageUrl = "https://example.com/avatar.png",
                addedAtMs = 1000L,
            ),
        )
        val mergedResult = VipStreamerStore.upsertVipStreamer(
            initial,
            VipStreamerEntry(
                channelId = "71092938",
                channelLogin = "XQC",
                bannerImageUrl = "https://example.com/banner.png",
                addedAtMs = 2000L,
            ),
        ) as VipUpsertResult.Success

        assertEquals(1, mergedResult.entries.size)
        val entry = mergedResult.entries.single()
        assertEquals("https://example.com/avatar.png", entry.channelImageUrl)
        assertEquals("https://example.com/banner.png", entry.bannerImageUrl)
        assertEquals(1000L, entry.addedAtMs)
    }

    @Test
    fun replaceAndRemoveWorkByChannelIdAndCaseInsensitiveLogin() {
        val list = listOf(
            VipStreamerEntry(channelId = "1", channelLogin = "xqc", channelName = "xQc", addedAtMs = 10L),
            VipStreamerEntry(channelId = "2", channelLogin = "forsen", channelName = "forsen", addedAtMs = 20L),
            VipStreamerEntry(channelId = "3", channelLogin = "caedrel", channelName = "Caedrel", addedAtMs = 30L),
        )

        assertTrue(VipStreamerStore.isVipChannel(list, channelId = null, channelLogin = "XQC"))
        assertNotNull(VipStreamerStore.findMatchingVip(list, channelId = "2", channelLogin = null))
        assertFalse(VipStreamerStore.isVipChannel(list, channelId = "999", channelLogin = "unknown"))

        val replaced = VipStreamerStore.replaceVipStreamer(
            list,
            replaceChannelId = "2",
            newEntry = VipStreamerEntry(channelId = "4", channelLogin = "lirik", channelName = "LIRIK", addedAtMs = 40L),
        )
        assertEquals(listOf("1", "3", "4"), replaced.map { it.channelId })

        val removed = VipStreamerStore.removeVipStreamer(replaced, channelId = null, channelLogin = "CAEDREL")
        assertEquals(listOf("1", "4"), removed.map { it.channelId })
        assertNull(VipStreamerStore.findMatchingVip(removed, channelId = "3", channelLogin = "caedrel"))
    }

    @Test
    fun jsonRoundTripPreservesVipsAndHandlesCorruptInput() {
        val entries = listOf(
            VipStreamerEntry(
                channelId = "71092938",
                channelLogin = "xqc",
                channelName = "xQc",
                channelImageUrl = "https://example.com/a.png",
                bannerImageUrl = "https://example.com/b.png",
                addedAtMs = 123456L,
            ),
        )
        val encoded = VipStreamerStore.encodeVipStreamers(entries)
        assertEquals(entries, VipStreamerStore.parseVipStreamers(encoded))
        assertEquals(emptyList<VipStreamerEntry>(), VipStreamerStore.parseVipStreamers(null))
        assertEquals(emptyList<VipStreamerEntry>(), VipStreamerStore.parseVipStreamers("{broken json"))
    }

    @Test
    fun vipCardHelpersFormatNotchChipAndTopSortKey() {
        assertEquals("LIVE · xQc", VipNotificationCardRenderer.vipShortCriticalText("  xQc  "))
        assertEquals("LIVE · VIP", VipNotificationCardRenderer.vipShortCriticalText("   "))
        assertEquals("LIVE · 123456789012", VipNotificationCardRenderer.vipShortCriticalText("1234567890123456"))

        val newer = VipNotificationCardRenderer.vipSortKey(2_000L)
        val older = VipNotificationCardRenderer.vipSortKey(1_000L)
        assertTrue(newer.startsWith("0000_vip_"))
        assertTrue(newer < older)
    }
}
