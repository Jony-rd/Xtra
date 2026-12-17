package com.github.andreyasadchy.xtra.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveNotificationNotifierTest {

    @Test
    fun avatarUpdateOnlyAppliesToTheActiveNotificationGeneration() {
        assertTrue(isLiveNotificationGenerationCurrent("channel:100", "channel:100"))
        assertFalse(isLiveNotificationGenerationCurrent("channel:200", "channel:100"))
        assertFalse(isLiveNotificationGenerationCurrent(null, "channel:100"))
    }

    @Test
    fun tappingLiveNotificationAlwaysTargetsMultiview() {
        assertEquals(MainActivity.INTENT_LIVE_NOTIFICATION_MULTIVIEW, liveNotificationContentAction())
    }

    @Test
    fun notificationCardIncludesWatchListenAndMultiviewActionsWhenEnabled() {
        assertEquals(
            listOf(
                LiveNotificationActionType.WATCH,
                LiveNotificationActionType.LISTEN,
                LiveNotificationActionType.MULTIVIEW,
            ),
            resolveLiveNotificationActions(
                showWatch = true,
                showListen = true,
                showMultiview = true,
            ),
        )
        assertEquals(
            listOf(LiveNotificationActionType.WATCH, LiveNotificationActionType.LISTEN),
            resolveLiveNotificationActions(
                showWatch = true,
                showListen = true,
                showMultiview = false,
            ),
        )
    }

    @Test
    fun vipNotificationCardAppendsUnpinAndCapsActionsAtThree() {
        assertEquals(
            listOf(
                LiveNotificationActionType.WATCH,
                LiveNotificationActionType.LISTEN,
                LiveNotificationActionType.UNPIN,
            ),
            resolveLiveNotificationActions(
                showWatch = true,
                showListen = true,
                showMultiview = true,
                isVip = true,
            ),
        )
        assertEquals(
            listOf(LiveNotificationActionType.WATCH, LiveNotificationActionType.UNPIN),
            resolveLiveNotificationActions(
                showWatch = true,
                showListen = false,
                showMultiview = false,
                isVip = true,
            ),
        )
        assertEquals(
            listOf(LiveNotificationActionType.UNPIN),
            resolveLiveNotificationActions(
                showWatch = false,
                showListen = false,
                showMultiview = false,
                isVip = true,
            ),
        )
    }
}
