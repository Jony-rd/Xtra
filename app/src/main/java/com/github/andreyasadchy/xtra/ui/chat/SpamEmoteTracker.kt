package com.github.andreyasadchy.xtra.ui.chat

import com.github.andreyasadchy.xtra.ui.chat.v2.presentation.ChatPiece

/**
 * Counts emote uses from recent messages and tracks up to [maxEmotes] active slots.
 *
 * Emotes stay in their current slot once shown so buttons do not play musical chairs on ties.
 * When a new emote clearly beats an active slot, it swaps into that slot in-place (triggering the
 * UI's 1-second dim cooldown on that single slot) so new spam appears right away.
 */
class SpamEmoteTracker(
    private val windowMs: Long = 12_000L,
    private val minUses: Int = 3,
    maxEmotes: Int = 8,
) {
    data class SpamEmote(
        val name: String,
        val key: String,
        val count: Int,
    )

    private var maxEmotes: Int = maxEmotes.coerceAtLeast(1)
    private val uses = HashMap<String, ArrayDeque<Long>>()
    private val keys = HashMap<String, String>()
    private val slots = ArrayList<String>()
    private val slotEnteredAtMs = HashMap<String, Long>()

    @Synchronized
    fun setMaxEmotes(limit: Int, nowMs: Long = System.currentTimeMillis()): List<SpamEmote> {
        maxEmotes = limit.coerceAtLeast(1)
        return ranking(nowMs)
    }

    /** Adds every emote of the given row pieces without pruning yet (useful for initial seed). */
    @Synchronized
    fun addPieces(pieces: List<ChatPiece>, messageTimeMs: Long) {
        pieces.forEach { piece ->
            if (piece !is ChatPiece.Emote) return@forEach
            val name = piece.fallback.trim()
            if (name.isEmpty()) return@forEach
            val key = piece.asset.key.value.ifBlank { piece.interaction?.url.orEmpty() }
            if (key.isBlank()) return@forEach
            keys[name] = key
            uses.getOrPut(name) { ArrayDeque() }.addLast(messageTimeMs)
        }
    }

    /** Adds every emote of the given row pieces and returns the current active slots. */
    @Synchronized
    fun record(pieces: List<ChatPiece>, nowMs: Long = System.currentTimeMillis()): List<SpamEmote> {
        addPieces(pieces, nowMs)
        return ranking(nowMs)
    }

    /** Returns the active emotes in stable slot order without adding new uses. */
    @Synchronized
    fun ranking(nowMs: Long = System.currentTimeMillis()): List<SpamEmote> {
        uses.values.forEach { times -> prune(times, nowMs) }

        val slotIterator = slots.iterator()
        while (slotIterator.hasNext()) {
            val name = slotIterator.next()
            val count = uses[name]?.size ?: 0
            if (count < minUses || keys[name].isNullOrBlank()) {
                slotIterator.remove()
                slotEnteredAtMs.remove(name)
            }
        }

        // If maxEmotes shrunk (e.g. portrait 8 -> landscape 4), keep the highest-count surviving slots
        // in their relative left-to-right order.
        while (slots.size > maxEmotes) {
            var dropIdx = 0
            var weakestCount = Int.MAX_VALUE
            var oldestEntered = Long.MAX_VALUE
            for (idx in slots.indices) {
                val name = slots[idx]
                val count = uses[name]?.size ?: 0
                val entered = slotEnteredAtMs[name] ?: 0L
                if (count < weakestCount || (count == weakestCount && entered < oldestEntered)) {
                    weakestCount = count
                    oldestEntered = entered
                    dropIdx = idx
                }
            }
            val dropped = slots.removeAt(dropIdx)
            slotEnteredAtMs.remove(dropped)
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
                    .thenByDescending { it.value.lastOrNull() ?: 0L }
                    .thenBy { it.key },
            )
            .toList()

        var candidateIndex = 0
        while (slots.size < maxEmotes && candidateIndex < candidates.size) {
            val nextName = candidates[candidateIndex++].key
            slots.add(nextName)
            slotEnteredAtMs[nextName] = nowMs
        }

        // Replace weakest visible slots in-place when a new spammed emote clearly beats them.
        while (slots.size == maxEmotes && candidateIndex < candidates.size) {
            val challenger = candidates[candidateIndex]
            val challengerCount = challenger.value.size
            var replaceIdx = -1
            var weakestCount = Int.MAX_VALUE
            var oldestEntered = Long.MAX_VALUE
            for (idx in slots.indices) {
                val slotName = slots[idx]
                val enteredAt = slotEnteredAtMs[slotName] ?: 0L
                val slotCount = uses[slotName]?.size ?: 0
                val requiredLead = if (nowMs - enteredAt < MIN_SLOT_HOLD_MS) 2 else 1
                if (challengerCount < slotCount + requiredLead) continue
                if (slotCount < weakestCount || (slotCount == weakestCount && enteredAt < oldestEntered)) {
                    weakestCount = slotCount
                    oldestEntered = enteredAt
                    replaceIdx = idx
                }
            }
            if (replaceIdx < 0) break
            val evictedName = slots[replaceIdx]
            slotEnteredAtMs.remove(evictedName)
            slots[replaceIdx] = challenger.key
            slotEnteredAtMs[challenger.key] = nowMs
            candidateIndex++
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
    }

    private fun prune(times: ArrayDeque<Long>, nowMs: Long) {
        while (times.isNotEmpty() && nowMs - times.first() > windowMs) times.removeFirst()
    }

    private companion object {
        const val MIN_SLOT_HOLD_MS = 1_500L
    }
}
