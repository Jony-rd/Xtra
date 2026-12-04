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
        )
        assertEquals(setOf("id:3"), eligible)
    }

    @Test
    fun dropsAndViewsModeAllowsAllFourMultiviewStreamsWithPriorityFirst() {
        val eligible = WatchCreditTracker.selectEligibleMultiviewKeys(
            streams = streams,
            mode = MultiviewWatchCreditMode.DROPS_AND_VIEWS,
            dropsFocusKey = "id:3",
            focusExplicitlyCleared = false,
        )
        assertEquals(listOf("id:3", "id:1", "id:2", "id:4"), eligible.toList())
    }

    @Test
    fun clearedStarPrioritySelectsAllFourStreamsInOrderForViews() {
        val eligible = WatchCreditTracker.selectEligibleMultiviewKeys(
            streams = streams,
            mode = MultiviewWatchCreditMode.DROPS_AND_VIEWS,
            dropsFocusKey = null,
            focusExplicitlyCleared = true,
        )
        assertEquals(listOf("id:1", "id:2", "id:3", "id:4"), eligible.toList())
    }

    @Test
    fun selectSignedInMultiviewKeysUsesOneForStarAndTwoWhenStarOff() {
        assertEquals(
            setOf("id:3"),
            WatchCreditTracker.selectSignedInMultiviewKeys(
                streams = streams,
                dropsFocusKey = "id:3",
            ),
        )
        assertEquals(
            emptySet<String>(),
            WatchCreditTracker.selectSignedInMultiviewKeys(
                streams = streams,
                dropsFocusKey = "id:3",
                candidateChannelKeys = setOf("id:1", "id:2", "id:4"),
            ),
        )
        assertEquals(
            setOf("id:1", "id:2"),
            WatchCreditTracker.selectSignedInMultiviewKeys(
                streams = streams,
                dropsFocusKey = null,
            ),
        )
        assertEquals(
            setOf("id:2", "id:3"),
            WatchCreditTracker.selectSignedInMultiviewKeys(
                streams = streams,
                dropsFocusKey = null,
                candidateChannelKeys = setOf("id:2", "id:3", "id:4"),
            ),
        )
    }

    @Test
    fun pausedOrUnavailablePriorityStreamAllowsNextOrderedStreamIntoCap() {
        val eligible = WatchCreditTracker.selectEligibleMultiviewKeys(
            streams = streams,
            mode = MultiviewWatchCreditMode.STRICT_DROPS,
            dropsFocusKey = "id:3",
            focusExplicitlyCleared = false,
            candidateChannelKeys = setOf("id:1", "id:2", "id:4"),
        )
        assertEquals(setOf("id:1"), eligible)
    }

    @Test
    fun multiviewPayloadFlagsKeepDropsPriorityVisibleAndSecondaryPeerHidden() {
        assertEquals(
            false to false,
            WatchCreditTracker.multiviewPayloadFlags(
                isDropsPriority = true,
                hasDropsFocus = true,
                isFirstActiveStream = false,
            ),
        )
        assertEquals(
            true to true,
            WatchCreditTracker.multiviewPayloadFlags(
                isDropsPriority = false,
                hasDropsFocus = true,
                isFirstActiveStream = true,
            ),
        )
        assertEquals(
            false to false,
            WatchCreditTracker.multiviewPayloadFlags(
                isDropsPriority = false,
                hasDropsFocus = false,
                isFirstActiveStream = true,
            ),
        )
        assertEquals(
            true to true,
            WatchCreditTracker.multiviewPayloadFlags(
                isDropsPriority = false,
                hasDropsFocus = false,
                isFirstActiveStream = false,
            ),
        )
    }

    @Test
    fun isMultiviewDropsTargetMatchesFocusedOrFirstStreamOnly() {
        assertEquals(
            true,
            WatchCreditTracker.isMultiviewDropsTarget(
                isDropsPriority = true,
                hasDropsFocus = true,
                isFirstActiveStream = false,
            ),
        )
        assertEquals(
            false,
            WatchCreditTracker.isMultiviewDropsTarget(
                isDropsPriority = false,
                hasDropsFocus = true,
                isFirstActiveStream = true,
            ),
        )
        assertEquals(
            true,
            WatchCreditTracker.isMultiviewDropsTarget(
                isDropsPriority = false,
                hasDropsFocus = false,
                isFirstActiveStream = true,
            ),
        )
        assertEquals(
            false,
            WatchCreditTracker.isMultiviewDropsTarget(
                isDropsPriority = false,
                hasDropsFocus = false,
                isFirstActiveStream = false,
            ),
        )
    }
}
