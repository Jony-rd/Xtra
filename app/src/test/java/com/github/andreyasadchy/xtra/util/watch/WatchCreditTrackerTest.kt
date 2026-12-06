package com.github.andreyasadchy.xtra.util.watch

import com.github.andreyasadchy.xtra.model.ui.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun selectSignedInMultiviewKeysForStatusesKeepsFirstTwoAndRecoversAfterResume() {
        val allLive = mapOf(
            "mv:id:1" to ChannelWatchCreditStatus(channelId = "1", channelLogin = "alpha", inMultiview = true, mode = WatchCreditStatusMode.COUNTING),
            "mv:id:2" to ChannelWatchCreditStatus(channelId = "2", channelLogin = "bravo", inMultiview = true, mode = WatchCreditStatusMode.COUNTING),
            "mv:id:3" to ChannelWatchCreditStatus(channelId = "3", channelLogin = "charlie", inMultiview = true, mode = WatchCreditStatusMode.COUNTING),
            "mv:id:4" to ChannelWatchCreditStatus(channelId = "4", channelLogin = "delta", inMultiview = true, mode = WatchCreditStatusMode.COUNTING),
        )
        assertEquals(
            setOf("id:1", "id:2"),
            WatchCreditTracker.selectSignedInMultiviewKeysForStatuses(
                streams = streams,
                statuses = allLive,
                dropsFocusKey = null,
            ),
        )

        val firstPaused = allLive + (
            "mv:id:1" to ChannelWatchCreditStatus(channelId = "1", channelLogin = "alpha", inMultiview = true, mode = WatchCreditStatusMode.PAUSED_USER)
        )
        assertEquals(
            setOf("id:2", "id:3"),
            WatchCreditTracker.selectSignedInMultiviewKeysForStatuses(
                streams = streams,
                statuses = firstPaused,
                dropsFocusKey = null,
            ),
        )

        val firstRecovered = firstPaused + (
            "mv:id:1" to ChannelWatchCreditStatus(channelId = "1", channelLogin = "alpha", inMultiview = true, mode = WatchCreditStatusMode.STARTING)
        )
        assertEquals(
            setOf("id:1", "id:2"),
            WatchCreditTracker.selectSignedInMultiviewKeysForStatuses(
                streams = streams,
                statuses = firstRecovered,
                dropsFocusKey = null,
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

    @Test
    fun dropAdvanceSnapshotSurvivesTransientNullDropsAndResetsOnAdvanceOrAccountSwitch() {
        val t0 = WatchCreditTracker.reconcileDropAdvanceSnapshot(
            current = null,
            accountId = "user-1",
            dropId = "drop-fast53",
            currentMinutesWatched = 122,
            nowElapsedMs = 1_000L,
        )
        assertEquals(122, t0?.lastMinutesWatched)
        assertEquals(0, t0?.pingsSinceAdvance)

        val afterPing1 = WatchCreditTracker.recordDropAdvancePriorityPing(t0, "user-1")
        val afterPing2 = WatchCreditTracker.recordDropAdvancePriorityPing(afterPing1, "user-1")
        assertEquals(2, afterPing2?.pingsSinceAdvance)

        // Switching chat tabs or encountering a transient empty drop list keeps the stall state intact.
        val transientNull = WatchCreditTracker.reconcileDropAdvanceSnapshot(
            current = afterPing2,
            accountId = "user-1",
            dropId = null,
            currentMinutesWatched = null,
            nowElapsedMs = 130_000L,
        )
        assertEquals(2, transientNull?.pingsSinceAdvance)
        assertEquals(1_000L, transientNull?.lastAdvanceAtElapsedMs)

        // Observing the same minute preserves stalled ping count.
        val sameMinute = WatchCreditTracker.reconcileDropAdvanceSnapshot(
            current = transientNull,
            accountId = "user-1",
            dropId = "drop-fast53",
            currentMinutesWatched = 122,
            nowElapsedMs = 135_000L,
        )
        assertEquals(2, sameMinute?.pingsSinceAdvance)

        // Advancing by +1 minute resets stalled ping count and updates lastAdvanceAtElapsedMs.
        val advanced = WatchCreditTracker.reconcileDropAdvanceSnapshot(
            current = sameMinute,
            accountId = "user-1",
            dropId = "drop-fast53",
            currentMinutesWatched = 123,
            nowElapsedMs = 140_000L,
        )
        assertEquals(123, advanced?.lastMinutesWatched)
        assertEquals(0, advanced?.pingsSinceAdvance)
        assertEquals(140_000L, advanced?.lastAdvanceAtElapsedMs)

        // Switching account clears previous account's drop stall snapshot.
        assertNull(
            WatchCreditTracker.reconcileDropAdvanceSnapshot(
                current = advanced,
                accountId = "user-2",
                dropId = null,
                currentMinutesWatched = null,
                nowElapsedMs = 150_000L,
            ),
        )
    }
}
