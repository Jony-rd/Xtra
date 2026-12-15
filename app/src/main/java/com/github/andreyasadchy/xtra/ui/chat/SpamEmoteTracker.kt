package com.github.andreyasadchy.xtra.ui.chat

import com.github.andreyasadchy.xtra.ui.chat.v2.presentation.ChatPiece

/**
 * Counts emote uses from the messages that just arrived and keeps active emotes in stable slots.
 *
 * Emotes stay in their current slot once shown so buttons do not constantly swap places under the
 * user's thumb. When an emote expires, remaining emotes slide left without overtaking each other,
 * and a strong new wave only replaces the weakest slot after a hold window and clear lead.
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
    private val slots = ArrayList<String>()
    private val slotEnteredAtMs = HashMap<String, Long>()
    private var lastSlotSwapAtMs = 0L

    /** Adds every emote of the given row pieces and returns the current stable slots. */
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

    /** Returns the active emotes in stable slot order without adding new uses. */
    @Synchronized
    fun ranking(nowMs: Long = System.currentTimeMillis()): List<SpamEmote> {
        uses.values.forEach { times -> prune(times, nowMs) }

        // Keep surviving emotes in their existing relative order (slide left if an earlier one expires).
        val slotIterator = slots.iterator()
        while (slotIterator.hasNext()) {
            val name = slotIterator.next()
            val count = uses[name]?.size ?: 0
            if (count < minUses || keys[name].isNullOrBlank()) {
                slotIterator.remove()
                slotEnteredAtMs.remove(name)
            }
        }

        val candidates = uses.entries
            .asSequence()
            .filter { entry ->
                entry.value.size >= minUses &&
                    entry.key !in slotEnteredAtMs &&
                    !keys[entry.key].isNullOrBlank()
            }
            .sortedWith(
                compareByDescending<Map.Entry<String, ArrayDeque<Long>>> { it.value.size }
                    .thenBy { it.key },
            )
            .toList()

        var candidateIndex = 0
        while (slots.size < maxEmotes && candidateIndex < candidates.size) {
            val nextName = candidates[candidateIndex++].key
            slots.add(nextName)
            slotEnteredAtMs[nextName] = nowMs
        }

        if (slots.size == maxEmotes && candidateIndex < candidates.size && nowMs - lastSlotSwapAtMs >= SWAP_COOLDOWN_MS) {
            val challenger = candidates[candidateIndex]
            val challengerCount = challenger.value.size
            var replaceIdx = -1
            var weakestCount = Int.MAX_VALUE
            var oldestEntered = Long.MAX_VALUE
            for (idx in slots.indices) {
                val slotName = slots[idx]
                val enteredAt = slotEnteredAtMs[slotName] ?: 0L
                if (nowMs - enteredAt < MIN_SLOT_HOLD_MS) continue
                val slotCount = uses[slotName]?.size ?: 0
                if (slotCount + SWAP_MARGIN > challengerCount) continue
                if (slotCount < weakestCount || (slotCount == weakestCount && enteredAt < oldestEntered)) {
                    weakestCount = slotCount
                    oldestEntered = enteredAt
                    replaceIdx = idx
                }
            }
            if (replaceIdx >= 0) {
                val evictedName = slots[replaceIdx]
                slotEnteredAtMs.remove(evictedName)
                slots[replaceIdx] = challenger.key
                slotEnteredAtMs[challenger.key] = nowMs
                lastSlotSwapAtMs = nowMs
            }
        }

        return slots.mapNotNull { name ->
            val key = keys[name] ?: return@mapNotNull null
            val count = uses[name]?.size ?: return@mapNotNull null
            SpamEmote(name, key, count)
        }
    }

    @Synchronized
    fun clear() {
        uses.clear()
        keys.clear()
        slots.clear()
        slotEnteredAtMs.clear()
        lastSlotSwapAtMs = 0L
    }

    private fun prune(times: ArrayDeque<Long>, nowMs: Long) {
        while (times.isNotEmpty() && nowMs - times.first() > windowMs) times.removeFirst()
    }

    private companion object {
        const val MIN_SLOT_HOLD_MS = 5_000L
        const val SWAP_COOLDOWN_MS = 2_000L
        const val SWAP_MARGIN = 3
    }
}
