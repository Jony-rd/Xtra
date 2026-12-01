package com.github.andreyasadchy.xtra.util.watch

import com.github.andreyasadchy.xtra.model.ui.Stream
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchCreditTrackerTest {
    private val streams = listOf(
        Stream(id = "s1", channelId = "1", channelLogin = "alpha", channelName = "Alpha"),
        Stream(id = "s2", channelId = "2", channelLogin = "bravo", channelName = "Bravo"),
        Stream(id = "s3", channelId = "3", channelLogin = "charlie", channelName = "Charlie"),
        Stream(id = "s4", channelId = "4", channelLogin = "delta", channelName = "Delta"),
    )

    @Test
    fun strictDropsModeSelectsOnlyPriorityChannelFromFourStreams() {
        val eligible = WatchCreditTracker.selectEligibleMultiviewKeys(
            streams = streams,
            mode = MultiviewWatchCreditMode.STRICT_DROPS,
            dropsFocusKey = "id:3",
            focusExplicitlyCleared = false,
            activeIdentity = "id:1",
            focusedIdentity = "id:2",
            audioVolumes = mapOf("id:1" to 1f),
        )
        assertEquals(setOf("id:3"), eligible)
    }

    @Test
    fun dropsAndViewsModeCapsMultiviewToTwoStreamsWithPriorityFirst() {
        val eligible = WatchCreditTracker.selectEligibleMultiviewKeys(
            streams = streams,
            mode = MultiviewWatchCreditMode.DROPS_AND_VIEWS,
            dropsFocusKey = "id:3",
            focusExplicitlyCleared = false,
            activeIdentity = "id:2",
            focusedIdentity = "id:4",
            audioVolumes = emptyMap(),
        )
        assertEquals(setOf("id:3", "id:4"), eligible)
    }

    @Test
    fun clearedStarPriorityUsesFocusedOrAudioStreamsUpToCap() {
        val eligible = WatchCreditTracker.selectEligibleMultiviewKeys(
            streams = streams,
            mode = MultiviewWatchCreditMode.DROPS_AND_VIEWS,
            dropsFocusKey = null,
            focusExplicitlyCleared = true,
            activeIdentity = "id:4",
            focusedIdentity = null,
            audioVolumes = mapOf("id:2" to 0.8f),
        )
        assertEquals(setOf("id:4", "id:2"), eligible)
    }

    @Test
    fun pausedOrUnavailablePriorityStreamAllowsNextActiveStreamIntoCap() {
        val eligible = WatchCreditTracker.selectEligibleMultiviewKeys(
            streams = streams,
            mode = MultiviewWatchCreditMode.STRICT_DROPS,
            dropsFocusKey = "id:3",
            focusExplicitlyCleared = false,
            activeIdentity = "id:2",
            focusedIdentity = null,
            audioVolumes = emptyMap(),
            candidateChannelKeys = setOf("id:1", "id:2", "id:4"),
        )
        assertEquals(setOf("id:2"), eligible)
    }
}
