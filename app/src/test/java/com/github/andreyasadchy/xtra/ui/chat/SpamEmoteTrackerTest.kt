package com.github.andreyasadchy.xtra.ui.chat

import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatAssetKey
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatAssetSpec
import com.github.andreyasadchy.xtra.ui.chat.v2.presentation.ChatPiece
import org.junit.Assert.assertEquals
import org.junit.Test

class SpamEmoteTrackerTest {

    private fun emotePiece(name: String): List<ChatPiece> = listOf(
        ChatPiece.Emote(
            asset = ChatAssetSpec(
                key = ChatAssetKey("https://example.com/$name.png"),
                sourceWidth = 28,
                sourceHeight = 28,
                targetHeight = 28,
            ),
            fallback = name,
            animated = false,
        ),
    )

    @Test
    fun `cooling down an earlier slot does not shift later emotes sideways`() {
        val tracker = SpamEmoteTracker(windowMs = 10_000L, minUses = 2, maxEmotes = 4)
        listOf("W", "X", "Y", "Z").forEach { name ->
            tracker.record(emotePiece(name), nowMs = 1_000L)
            tracker.record(emotePiece(name), nowMs = 1_500L)
        }
        val initial = tracker.ranking(nowMs = 2_000L).map { it.name }
        assertEquals(listOf("W", "X", "Y", "Z"), initial)

        // Keep X, Y, Z fresh at t=8_000L while W expires at t=12_000L.
        listOf("X", "Y", "Z").forEach { name ->
            tracker.record(emotePiece(name), nowMs = 8_000L)
            tracker.record(emotePiece(name), nowMs = 8_500L)
        }

        // After W expires at t=12_000L with no replacement yet, X/Y/Z must NOT slide left.
        val afterWExpired = tracker.ranking(nowMs = 12_000L).map { it.name }
        assertEquals(listOf("W", "X", "Y", "Z"), afterWExpired)

        // When challenger K qualifies, K replaces W's spot (index 0) in-place; X, Y, Z never move.
        tracker.record(emotePiece("K"), nowMs = 12_500L)
        val afterK = tracker.record(emotePiece("K"), nowMs = 13_000L).map { it.name }
        assertEquals(listOf("K", "X", "Y", "Z"), afterK)
    }
}
