package com.github.andreyasadchy.xtra.ui.chat

import com.github.andreyasadchy.xtra.ui.chat.v2.presentation.ChatPiece

/**
 * Counts emote uses from recent messages and tracks up to [maxEmotes] fixed positional slots.
 *
 * Positional stability invariant:
 * - An emote stays pinned to its slot index and never slides sideways into a neighbor's spot.
 * - When a slot cools down below [minUses], a qualifying candidate replaces that exact slot in-place
 *   instead of deleting earlier slots and shifting later emotes left under the user's thumb.
 * - Active-slot displacements are rate-limited and require both a hold duration and a clear lead.
 */
class SpamEmoteTracker(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val minUses: Int = DEFAULT_MIN_USES,
    maxEmotes: Int = 8,
) {
    data class SpamEmote(
        val name: String,
        val key: String,
        val count: Int,
    )

    private var maxEmotes: Int = maxEmotes.coerceAtLeast(1)
    private val uses = HashMap<String, ArrayDeque<Long>>()
    private val lastSeenAtMs = HashMap<String, Long>()
    private val keys = HashMap<String, String>()
    private val slots = ArrayList<String>()
    private val slotEnteredAtMs = HashMap<String, Long>()
    private var lastActiveSwapAtMs: Long = 0L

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
            val prevLastSeen = lastSeenAtMs[name]
            if (prevLastSeen == null || messageTimeMs > prevLastSeen) {
                lastSeenAtMs[name] = messageTimeMs
            }
        }
    }

    /** Adds every emote of the given row pieces and returns the current fixed-position slots. */
    @Synchronized
    fun record(
        pieces: List<ChatPiece>,
        nowMs: Long = System.currentTimeMillis(),
        allowedNames: Set<String>? = null,
    ): List<SpamEmote> {
        addPieces(pieces, nowMs)
        return ranking(nowMs, allowedNames)
    }

    /** Returns the active emotes in fixed positional order without adding new uses. */
    @Synchronized
    fun ranking(
        nowMs: Long = System.currentTimeMillis(),
        allowedNames: Set<String>? = null,
    ): List<SpamEmote> {
        val usesIter = uses.entries.iterator()
        while (usesIter.hasNext()) {
            val entry = usesIter.next()
            prune(entry.value, nowMs)
            val recent = lastSeenAtMs[entry.key] ?: 0L
            if (entry.value.isEmpty() && nowMs - recent > windowMs + STALE_GRACE_MS && entry.key !in slotEnteredAtMs) {
                usesIter.remove()
                lastSeenAtMs.remove(entry.key)
            }
        }

        // Remove entries with missing asset keys or emotes the user can no longer send so locked
        // sub-only emotes never appear in the quick-send strip or send as plain text.
        val keyCheckIter = slots.listIterator()
        while (keyCheckIter.hasNext()) {
            val name = keyCheckIter.next()
            if (keys[name].isNullOrBlank() || (allowedNames != null && name !in allowedNames)) {
                keyCheckIter.remove()
                slotEnteredAtMs.remove(name)
            }
        }

        // If maxEmotes shrunk (e.g. portrait 8 -> landscape 4), keep the strongest surviving slots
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
                    !keys[entry.key].isNullOrBlank() &&
                    (allowedNames == null || entry.key in allowedNames)
            }
            .sortedWith(
                compareByDescending<Map.Entry<String, ArrayDeque<Long>>> { it.value.size }
                    .thenByDescending { it.value.lastOrNull() ?: 0L }
                    .thenBy { it.key },
            )
            .toList()

        var candidateIndex = 0

        // 1) Replace any cooled-down slots in-place FIRST so qualifying spam fills quiet spots
        //    without shifting active neighbors left or right.
        for (idx in slots.indices) {
            if (candidateIndex >= candidates.size) break
            val existingName = slots[idx]
            val existingCount = uses[existingName]?.size ?: 0
            if (existingCount < minUses) {
                val replacement = candidates[candidateIndex++]
                slotEnteredAtMs.remove(existingName)
                slots[idx] = replacement.key
                slotEnteredAtMs[replacement.key] = nowMs
            }
        }

        // 2) Fill remaining empty slots up to maxEmotes.
        while (slots.size < maxEmotes && candidateIndex < candidates.size) {
            val nextName = candidates[candidateIndex++].key
            slots.add(nextName)
            slotEnteredAtMs[nextName] = nowMs
        }

        // 3) Trim cold trailing slots only from the end once stale, or clear everything when chat is quiet.
        while (slots.isNotEmpty()) {
            val tailName = slots[slots.lastIndex]
            val tailCount = uses[tailName]?.size ?: 0
            val tailLastSeen = lastSeenAtMs[tailName] ?: 0L
            if (tailCount >= minUses) break
            if (nowMs - tailLastSeen < windowMs) break
            val allCold = slots.all { (uses[it]?.size ?: 0) < minUses }
            val staleEnough = nowMs - tailLastSeen >= STALE_TAIL_TRIM_MS || allCold
            if (!staleEnough) break
            slots.removeAt(slots.lastIndex)
            slotEnteredAtMs.remove(tailName)
        }

        // If every remaining slot is completely stale past grace, clear the strip cleanly.
        if (slots.isNotEmpty() && slots.all { name ->
                val count = uses[name]?.size ?: 0
                val lastSeen = lastSeenAtMs[name] ?: 0L
                count < minUses && nowMs - lastSeen >= windowMs + STALE_GRACE_MS
            }
        ) {
            slots.clear()
            slotEnteredAtMs.clear()
        }

        // 4) Rate-limited in-place displacement when all slots are active and a new emote clearly dominates.
        if (slots.size == maxEmotes &&
            candidateIndex < candidates.size &&
            nowMs - lastActiveSwapAtMs >= SWAP_COOLDOWN_MS
        ) {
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
                if (challengerCount < slotCount + ACTIVE_SWAP_MIN_LEAD) continue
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
                lastActiveSwapAtMs = nowMs
            }
        }

        return slots.mapNotNull { name ->
            val key = keys[name] ?: return@mapNotNull null
            val count = uses[name]?.size ?: 0
            SpamEmote(name, key, count)
        }
    }

    @Synchronized
    fun clear() {
        uses.clear()
        lastSeenAtMs.clear()
        keys.clear()
        slots.clear()
        slotEnteredAtMs.clear()
        lastActiveSwapAtMs = 0L
    }

    private fun prune(times: ArrayDeque<Long>, nowMs: Long) {
        while (times.isNotEmpty() && nowMs - times.first() > windowMs) times.removeFirst()
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 15_000L
        const val DEFAULT_MIN_USES = 3
        private const val MIN_SLOT_HOLD_MS = 4_000L
        private const val SWAP_COOLDOWN_MS = 2_000L
        private const val ACTIVE_SWAP_MIN_LEAD = 2
        private const val STALE_TAIL_TRIM_MS = 20_000L
        private const val STALE_GRACE_MS = 10_000L
    }
}
