package com.github.andreyasadchy.xtra.ui.main

import android.content.Context
import androidx.core.content.edit
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.prefs
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class VipStreamerEntry(
    val channelId: String,
    val channelLogin: String? = null,
    val channelName: String? = null,
    val channelImageUrl: String? = null,
    val bannerImageUrl: String? = null,
    val addedAtMs: Long = 0L,
) {
    fun displayTitle(): String {
        val name = channelName?.trim()?.takeIf { it.isNotEmpty() }
        val login = channelLogin?.trim()?.takeIf { it.isNotEmpty() }
        return name ?: login ?: channelId
    }
}

sealed interface VipUpsertResult {
    data class Success(val entries: List<VipStreamerEntry>) : VipUpsertResult
    data class LimitReached(val existing: List<VipStreamerEntry>) : VipUpsertResult
}

object VipStreamerStore {
    const val MAX_VIP_STREAMERS = 3

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    internal fun parseVipStreamers(raw: String?): List<VipStreamerEntry> {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        return runCatching {
            json.decodeFromString<List<VipStreamerEntry>>(trimmed)
                .mapNotNull { entry ->
                    val cleanId = entry.channelId.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    entry.copy(
                        channelId = cleanId,
                        channelLogin = entry.channelLogin?.trim()?.takeIf { it.isNotEmpty() },
                        channelName = entry.channelName?.trim()?.takeIf { it.isNotEmpty() },
                        channelImageUrl = entry.channelImageUrl?.trim()?.takeIf { it.isNotEmpty() },
                        bannerImageUrl = entry.bannerImageUrl?.trim()?.takeIf { it.isNotEmpty() },
                    )
                }
                .distinctBy { it.channelId }
                .take(MAX_VIP_STREAMERS)
        }.getOrDefault(emptyList())
    }

    internal fun encodeVipStreamers(entries: List<VipStreamerEntry>): String =
        json.encodeToString(entries.distinctBy { it.channelId }.take(MAX_VIP_STREAMERS))

    internal fun findMatchingVip(
        entries: List<VipStreamerEntry>,
        channelId: String?,
        channelLogin: String? = null,
    ): VipStreamerEntry? {
        val cleanId = channelId?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanId != null) {
            entries.firstOrNull { it.channelId == cleanId }?.let { return it }
        }
        val cleanLogin = channelLogin?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanLogin != null) {
            entries.firstOrNull { it.channelLogin?.equals(cleanLogin, ignoreCase = true) == true }?.let { return it }
        }
        return null
    }

    internal fun isVipChannel(
        entries: List<VipStreamerEntry>,
        channelId: String?,
        channelLogin: String? = null,
    ): Boolean = findMatchingVip(entries, channelId, channelLogin) != null

    internal fun upsertVipStreamer(
        entries: List<VipStreamerEntry>,
        entry: VipStreamerEntry,
    ): VipUpsertResult {
        val cleanId = entry.channelId.trim()
        if (cleanId.isEmpty()) return VipUpsertResult.Success(entries)
        val normalized = normalizeEntry(entry)
        val existingIndex = entries.indexOfFirst {
            it.channelId == cleanId ||
                (!normalized.channelLogin.isNullOrBlank() &&
                    it.channelLogin?.equals(normalized.channelLogin, ignoreCase = true) == true)
        }
        if (existingIndex >= 0) {
            val prev = entries[existingIndex]
            val merged = mergeEntries(prev, normalized)
            val updated = entries.toMutableList().apply { set(existingIndex, merged) }
            return VipUpsertResult.Success(updated)
        }
        if (entries.size >= MAX_VIP_STREAMERS) {
            return VipUpsertResult.LimitReached(entries)
        }
        return VipUpsertResult.Success(entries + normalized)
    }

    internal fun replaceVipStreamer(
        entries: List<VipStreamerEntry>,
        replaceChannelId: String,
        newEntry: VipStreamerEntry,
    ): List<VipStreamerEntry> {
        val normalized = normalizeEntry(newEntry)
        val filtered = entries.filterNot {
            it.channelId == replaceChannelId ||
                it.channelId == normalized.channelId ||
                (!normalized.channelLogin.isNullOrBlank() &&
                    it.channelLogin?.equals(normalized.channelLogin, ignoreCase = true) == true)
        }
        return (filtered + normalized).take(MAX_VIP_STREAMERS)
    }

    internal fun removeVipStreamer(
        entries: List<VipStreamerEntry>,
        channelId: String?,
        channelLogin: String? = null,
    ): List<VipStreamerEntry> {
        val cleanId = channelId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanLogin = channelLogin?.trim()?.takeIf { it.isNotEmpty() }
        return entries.filterNot { entry ->
            (cleanId != null && entry.channelId == cleanId) ||
                (cleanLogin != null && entry.channelLogin?.equals(cleanLogin, ignoreCase = true) == true)
        }
    }

    private fun normalizeEntry(entry: VipStreamerEntry): VipStreamerEntry = entry.copy(
        channelId = entry.channelId.trim(),
        channelLogin = entry.channelLogin?.trim()?.takeIf { it.isNotEmpty() },
        channelName = entry.channelName?.trim()?.takeIf { it.isNotEmpty() },
        channelImageUrl = entry.channelImageUrl?.trim()?.takeIf { it.isNotEmpty() },
        bannerImageUrl = entry.bannerImageUrl?.trim()?.takeIf { it.isNotEmpty() },
        addedAtMs = entry.addedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
    )

    private fun mergeEntries(prev: VipStreamerEntry, incoming: VipStreamerEntry): VipStreamerEntry =
        VipStreamerEntry(
            channelId = incoming.channelId.ifBlank { prev.channelId },
            channelLogin = incoming.channelLogin ?: prev.channelLogin,
            channelName = incoming.channelName ?: prev.channelName,
            channelImageUrl = incoming.channelImageUrl ?: prev.channelImageUrl,
            bannerImageUrl = incoming.bannerImageUrl ?: prev.bannerImageUrl,
            addedAtMs = prev.addedAtMs.takeIf { it > 0L } ?: incoming.addedAtMs,
        )

    fun getAll(context: Context): List<VipStreamerEntry> =
        parseVipStreamers(context.prefs().getString(C.LIVE_NOTIFICATION_VIP_STREAMERS, null))

    fun getChannelIds(context: Context): Set<String> =
        getAll(context).mapTo(linkedSetOf()) { it.channelId }

    fun find(context: Context, channelId: String?, channelLogin: String? = null): VipStreamerEntry? =
        findMatchingVip(getAll(context), channelId, channelLogin)

    fun isVip(context: Context, channelId: String?, channelLogin: String? = null): Boolean =
        isVipChannel(getAll(context), channelId, channelLogin)

    fun addOrUpdate(context: Context, entry: VipStreamerEntry): VipUpsertResult {
        val current = getAll(context)
        val result = upsertVipStreamer(current, entry)
        if (result is VipUpsertResult.Success) {
            saveAll(context, result.entries)
        }
        return result
    }

    fun replace(context: Context, replaceChannelId: String, newEntry: VipStreamerEntry): List<VipStreamerEntry> {
        val updated = replaceVipStreamer(getAll(context), replaceChannelId, newEntry)
        saveAll(context, updated)
        return updated
    }

    fun remove(context: Context, channelId: String?, channelLogin: String? = null): List<VipStreamerEntry> {
        val updated = removeVipStreamer(getAll(context), channelId, channelLogin)
        saveAll(context, updated)
        return updated
    }

    fun updateProfileMetadata(
        context: Context,
        channelId: String?,
        channelLogin: String?,
        channelName: String?,
        channelImageUrl: String?,
        bannerImageUrl: String?,
    ) {
        val current = getAll(context)
        val existing = findMatchingVip(current, channelId, channelLogin) ?: return
        val updatedEntry = mergeEntries(
            existing,
            VipStreamerEntry(
                channelId = channelId?.takeIf { it.isNotBlank() } ?: existing.channelId,
                channelLogin = channelLogin,
                channelName = channelName,
                channelImageUrl = channelImageUrl,
                bannerImageUrl = bannerImageUrl,
                addedAtMs = existing.addedAtMs,
            ),
        )
        if (updatedEntry != existing) {
            val next = current.map { if (it.channelId == existing.channelId) updatedEntry else it }
            saveAll(context, next)
        }
    }

    private fun saveAll(context: Context, entries: List<VipStreamerEntry>) {
        context.prefs().edit {
            if (entries.isEmpty()) {
                remove(C.LIVE_NOTIFICATION_VIP_STREAMERS)
            } else {
                putString(C.LIVE_NOTIFICATION_VIP_STREAMERS, encodeVipStreamers(entries))
            }
        }
    }
}
