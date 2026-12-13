package com.github.andreyasadchy.xtra.ui.chat

import com.github.andreyasadchy.xtra.ui.chat.v2.presentation.ChatPiece

/**
 * Counts emote uses from the messages that just arrived and ranks them.
 *
 * The tracker only looks at the last [windowMs]. An emote is returned when it was used at least
 * [minUses] times in that window. The most used emote comes first.
 */
class SpamEmoteTracker(
    private val windowMs: Long = 30_000L,
    private val minUses: Int = 5,
    private val maxEmotes: Int = 8,
) {
    data class SpamEmote(
        val name: String,
        val key: String,
        val count: Int,
    )

    private val uses = HashMap<String, ArrayDeque<Long>>()
    private val keys = HashMap<String, String>()

    /** Adds every emote of the given row pieces and returns the current ranking. */
    @Synchronized
    fun record(pieces: List<ChatPiece>, nowMs: Long = System.currentTimeMillis()): List<SpamEmote> {
        pieces.forEach { piece ->
            if (piece !is ChatPiece.Emote) return@forEach
            val name = piece.fallback.trim()
            if (name.isEmpty()) return@forEach
            val key = piece.asset.key.value.ifBlank { piece.interaction?.url.orEmpty() }
            if (key.isBlank()) return@forEach
            keys[name] = key
            uses.getOrPut(name) { ArrayDeque() }.addLast(nowMs)
        }
        return ranking(nowMs)
    }

    /** Returns the ranked emotes without adding new uses. */
    @Synchronized
    fun ranking(nowMs: Long = System.currentTimeMillis()): List<SpamEmote> {
        uses.values.forEach { times -> prune(times, nowMs) }
        return uses.entries
            .filter { it.value.size >= minUses }
            .sortedWith(compareByDescending<Map.Entry<String, ArrayDeque<Long>>> { it.value.size }.thenBy { it.key })
            .take(maxEmotes)
            .mapNotNull { entry ->
                val key = keys[entry.key] ?: return@mapNotNull null
                SpamEmote(entry.key, key, entry.value.size)
            }
    }

    @Synchronized
    fun clear() {
        uses.clear()
        keys.clear()
    }

    private fun prune(times: ArrayDeque<Long>, nowMs: Long) {
        while (times.isNotEmpty() && nowMs - times.first() > windowMs) times.removeFirst()
    }
}
