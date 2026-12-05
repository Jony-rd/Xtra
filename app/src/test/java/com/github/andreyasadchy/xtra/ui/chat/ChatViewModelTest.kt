package com.github.andreyasadchy.xtra.ui.chat

import com.github.andreyasadchy.xtra.model.chat.ChatMessage
import com.github.andreyasadchy.xtra.model.ui.ChannelPointReward
import com.github.andreyasadchy.xtra.model.ui.TwitchDrop
import com.github.andreyasadchy.xtra.util.watch.ChannelWatchCreditStatus
import com.github.andreyasadchy.xtra.repository.parseSTVEntitledEmoteSetIds
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatMessage as V2ChatMessage
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatMessageId
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatMessageKind
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatReply
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatUser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import com.github.andreyasadchy.xtra.ui.chat.v2.session.LiveChatSessionSpec

class ChatViewModelTest {

    @Test
    fun currentStreamIdWinsOverInitialLaunchArgument() {
        assertEquals("stream-b", resolveCurrentLiveStreamId("stream-b", "stream-a"))
        assertEquals("stream-a", resolveCurrentLiveStreamId(null, "stream-a"))
    }

    @Test
    fun pickerOnlyUsesTheMatchingV2ChannelSession() {
        val active = LiveChatSessionSpec("channel-a", "StreamerA")
        assertTrue(matchesV2PickerSession(active, "channel-a", "streamera"))
        assertFalse(matchesV2PickerSession(active, "channel-b", "streamerb"))
        assertFalse(matchesV2PickerSession(null, "channel-a", "streamera"))
    }

    @Test
    fun channelPointRedemptionIsBlockedWhenTheCatalogTurnsUnavailable() {
        val submittedReward = ChannelPointReward(
            id = "first",
            title = "First",
            cost = 69,
        )
        val refreshedReward = submittedReward.copy(isAvailable = false)

        assertTrue(isChannelPointRewardUnavailable(submittedReward, refreshedReward, catalogLoaded = true))
        assertTrue(isChannelPointRewardUnavailable(refreshedReward, submittedReward, catalogLoaded = true))
        assertTrue(isChannelPointRewardUnavailable(submittedReward, null, catalogLoaded = true))
        assertFalse(isChannelPointRewardUnavailable(submittedReward, null, catalogLoaded = false))
        assertFalse(isChannelPointRewardUnavailable(submittedReward, submittedReward, catalogLoaded = true))
    }

    @Test
    fun replayEntryDoesNotOverwriteTheSavedComposerState() {
        assertTrue(shouldCaptureReplayComposerState(ChatViewModel.ActiveChatMode.Live))
        assertFalse(
            shouldCaptureReplayComposerState(
                ChatViewModel.ActiveChatMode.VideoReplay("video", null),
            ),
        )
    }

    @Test
    fun canonicalChatHistoryStaysCappedAndOrdered() {
        val history = ArrayList<ChatMessage>()

        repeat(601) { index ->
            appendChatMessageToHistory(
                messages = history,
                message = ChatMessage(message = "message-$index"),
                messageLimit = 600,
            )
        }

        assertEquals(600, history.size)
        assertEquals("message-1", history.first().message)
        assertEquals("message-600", history.last().message)
    }

    @Test
    fun droppedIncrementalMutationsAreRecoverableFromCanonicalSnapshot() {
        val history = ArrayList<ChatMessage>()
        repeat(601) { index ->
            appendChatMessageToHistory(history, ChatMessage(message = "message-$index"), 600)
        }

        // The incremental event for the latest message may be dropped, but the canonical
        // history still contains it for the next snapshot recovery.
        val snapshot = ChatViewModel.ChatSnapshot(revision = 601L, messages = history.toList())

        assertEquals(601L, snapshot.revision)
        assertEquals(600, snapshot.messages.size)
        assertEquals("message-1", snapshot.messages.first().message)
        assertEquals("message-600", snapshot.messages.last().message)
    }

    @Test
    fun v2UserHistoryUsesIdAndIncludesOnlyMessagesBySelectedUser() {
        val selected = v2Message("selected", ChatUser("user-1", "alice", "Alice", null))
        val sameUser = v2Message("same", ChatUser("user-1", "different-login", "Alice", null))
        val otherUser = v2Message("other", ChatUser("user-2", "alice", "Alice", null))
        val replyToUser = v2Message(
            "reply",
            ChatUser("user-2", "bob", "Bob", null),
            ChatReply(
                parentMessageId = ChatMessageId("selected"),
                parentMessageBody = "hello",
                parentUserId = "user-1",
                parentUserName = "Alice",
                parentUserLogin = "alice",
                threadMessageId = null,
                threadUserId = null,
                threadUserName = null,
                threadUserLogin = null,
            ),
        )

        val history = listOf(selected, sameUser, otherUser, replyToUser)
        assertEquals(
            listOf("selected", "same"),
            history.filter { matchesV2MessageUser(it, selected) }.map { it.id.value },
        )
    }

    @Test
    fun v2UserHistoryFallsBackToLoginWhenSelectedIdIsMissing() {
        val selected = v2Message("selected", ChatUser(null, "Alice", "Alice", null))
        val sameLogin = v2Message("same", ChatUser("user-1", "alice", "Alice", null))
        val other = v2Message("other", ChatUser("user-2", "bob", "Bob", null))

        assertEquals(
            listOf("selected", "same"),
            listOf(selected, sameLogin, other)
                .filter { matchesV2MessageUser(it, selected) }
                .map { it.id.value },
        )
    }

    @Test
    fun personalSevenTvHydrationUsesEntitledSetIds() {
        val response = JSONObject(
            """
            {"data":{"userByConnection":{"emote_sets":[
              {"id":"personal-set"},{"id":"special-set"}
            ]}}}
            """.trimIndent(),
        ).toString()

        assertEquals(listOf("personal-set", "special-set"), parseSTVEntitledEmoteSetIds(response))
    }

    @Test
    fun trackDropsUiProgressResetsOnAdvanceOrDropChangeAndCountsStalledPings() {
        val drop = TwitchDrop(
            id = "drop-1",
            campaignId = "camp-1",
            campaignName = "Campaign",
            gameName = "Game",
            name = "Reward",
            rewardName = "Reward",
            imageUrl = null,
            currentMinutesWatched = 49,
            requiredMinutesWatched = 60,
            isClaimed = false,
        )
        val s0 = DropsUiState(drops = listOf(drop), lastDropAdvanceAtElapsedMs = 1_000L, pingsSinceDropAdvance = 0)
        val s1 = trackDropsUiProgress(
            previous = s0,
            updated = s0.copy(watchStatus = ChannelWatchCreditStatus(lastSuccessAtElapsedMs = 10_000L)),
            nowElapsedMs = 10_000L,
        )
        assertEquals(1, s1.pingsSinceDropAdvance)

        val s2 = trackDropsUiProgress(
            previous = s1,
            updated = s1.copy(watchStatus = ChannelWatchCreditStatus(lastSuccessAtElapsedMs = 70_000L)),
            nowElapsedMs = 70_000L,
        )
        assertEquals(2, s2.pingsSinceDropAdvance)

        val s3 = trackDropsUiProgress(
            previous = s2,
            updated = s2.copy(drops = listOf(drop.copy(currentMinutesWatched = 50))),
            nowElapsedMs = 75_000L,
        )
        assertEquals(0, s3.pingsSinceDropAdvance)
        assertEquals(75_000L, s3.lastDropAdvanceAtElapsedMs)
    }

    @Test
    fun nonPriorityMultiviewChatDoesNotOverwriteDropsAdvanceTracker() {
        val drop = TwitchDrop(
            id = "drop-2",
            campaignId = "camp-2",
            campaignName = "Other",
            gameName = "OtherGame",
            name = "OtherReward",
            rewardName = "OtherReward",
            imageUrl = null,
            currentMinutesWatched = 10,
            requiredMinutesWatched = 60,
            isClaimed = false,
        )
        assertEquals(false, shouldReconcileDropAdvanceTracker(isDropsPriority = false, drop = drop))
        assertEquals(true, shouldReconcileDropAdvanceTracker(isDropsPriority = true, drop = drop))
        assertEquals(false, shouldReconcileDropAdvanceTracker(isDropsPriority = true, drop = drop.copy(isClaimed = true)))
    }

    @Test
    fun pendingPostPingReconcileDelayCoversRecentPingBeforeChatSwitch() {
        assertEquals(
            5_000L,
            pendingPostPingReconcileDelayMillis(
                isDropsPriority = true,
                lastSuccessAtElapsedMs = 10_000L,
                lastHermesProgressAtElapsedMs = 9_000L,
                nowElapsedMs = 13_000L,
                reconcileDelayMillis = 8_000L,
            ),
        )
        assertEquals(
            null,
            pendingPostPingReconcileDelayMillis(
                isDropsPriority = true,
                lastSuccessAtElapsedMs = 10_000L,
                lastHermesProgressAtElapsedMs = 12_000L,
                nowElapsedMs = 13_000L,
                reconcileDelayMillis = 8_000L,
            ),
        )
        assertEquals(
            null,
            pendingPostPingReconcileDelayMillis(
                isDropsPriority = false,
                lastSuccessAtElapsedMs = 10_000L,
                lastHermesProgressAtElapsedMs = null,
                nowElapsedMs = 13_000L,
                reconcileDelayMillis = 8_000L,
            ),
        )
    }

    private fun v2Message(id: String, user: ChatUser, reply: ChatReply? = null) = V2ChatMessage(
        id = ChatMessageId(id),
        channelId = "channel",
        timestampMs = 1,
        user = user,
        badges = emptyList(),
        segments = emptyList(),
        kind = ChatMessageKind.CHAT,
        reply = reply,
    )
}
