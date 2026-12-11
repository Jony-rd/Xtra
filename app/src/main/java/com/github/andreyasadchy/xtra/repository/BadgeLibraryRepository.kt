package com.github.andreyasadchy.xtra.repository

import android.content.Context
import com.github.andreyasadchy.xtra.model.ui.TwitchGlobalBadge
import com.github.andreyasadchy.xtra.util.prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.Instant

data class BadgeLibraryState(
    val badges: List<TwitchGlobalBadge> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: Throwable? = null,
)

/**
 * Reads Twitch's global chat badges from the free public JSON API of drops.sunkwi.com.
 * Only badges that can be earned right now are kept, so the list never shows an ended badge.
 */
class BadgeLibraryRepository(
    private val context: Context,
    private val okHttpClient: Lazy<OkHttpClient>,
) {
    private val _state = MutableStateFlow(BadgeLibraryState())
    val state: StateFlow<BadgeLibraryState> = _state.asStateFlow()
    private val refreshMutex = Mutex()

    suspend fun refresh(force: Boolean = true): BadgeLibraryState = refreshMutex.withLock {
        if (!force && _state.value.loaded) return _state.value
        _state.update { it.copy(loading = true) }
        try {
            val badges = withTimeout(25_000L) { fetch() }
            _state.update {
                it.copy(badges = badges, loading = false, loaded = true, error = null)
            }
        } catch (error: CancellationException) {
            _state.update { it.copy(loading = false) }
            throw error
        } catch (error: Exception) {
            _state.update { it.copy(loading = false, error = error) }
        }
        _state.value
    }

    /**
     * Badges this device has not seen before. The first successful read only saves the
     * current list, so a fresh install never sends one alert per existing badge.
     */
    fun newBadges(badges: List<TwitchGlobalBadge>): List<TwitchGlobalBadge> {
        if (badges.isEmpty()) return emptyList()
        val preferences = context.prefs()
        val ids = badges.mapTo(mutableSetOf()) { it.id }
        if (!preferences.getBoolean(KEY_INITIALIZED, false)) {
            preferences.edit().putStringSet(KEY_SEEN, ids).putBoolean(KEY_INITIALIZED, true).apply()
            return emptyList()
        }
        val seen = preferences.getStringSet(KEY_SEEN, emptySet()).orEmpty()
        val unseen = badges.filterNot { it.id in seen }
        preferences.edit().putStringSet(KEY_SEEN, ids).apply()
        return unseen
    }

    private suspend fun fetch(): List<TwitchGlobalBadge> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(URL)
            .header("Accept", "application/json")
            .build()
        okHttpClient.value.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("Badge list HTTP ${response.code}")
            parse(response.body.string())
        }
    }

    private fun parse(body: String): List<TwitchGlobalBadge> {
        val root = JSONObject(body)
        val array = root.optJSONArray("badges") ?: return emptyList()
        val now = Instant.now()
        return buildList {
            for (index in 0 until array.length()) {
                val badge = array.optJSONObject(index) ?: continue
                val setId = badge.stringOrNull("setId") ?: continue
                val versionId = badge.stringOrNull("versionId") ?: continue
                val requirement = badge.optJSONObject("requirement") ?: continue
                // Permanent badges (Twitch's own description) are not a live event.
                if (!requirement.stringOrNull("source").equals("DROPS", ignoreCase = true)) continue
                val start = requirement.stringOrNull("startAt").toInstantOrNull()
                val end = requirement.stringOrNull("endAt").toInstantOrNull()
                if (start != null && start > now) continue
                if (end != null && end <= now) continue
                val title = badge.stringOrNull("title") ?: continue
                val repeat = requirement.optJSONObject("repeat")
                add(
                    TwitchGlobalBadge(
                        id = "$setId/$versionId",
                        title = title,
                        imageUrl = badge.stringOrNull("imageUrl2x") ?: badge.stringOrNull("imageUrl1x"),
                        requiredMinutes = requirement.optInt("requiredMinutes").coerceAtLeast(0),
                        requiredSubs = requirement.optInt("requiredSubs").coerceAtLeast(0),
                        watchTimeOnly = requirement.optBoolean("watchTimeOnly", false),
                        channelCount = requirement.optInt("channelCount").coerceAtLeast(0),
                        channelLogin = requirement.optJSONArray("channels")
                            ?.takeIf { it.length() > 0 }
                            ?.optString(0)
                            ?.takeIf { it.isNotBlank() },
                        gameName = requirement.stringOrNull("gameName"),
                        campaignName = requirement.stringOrNull("campaignName"),
                        endAt = requirement.stringOrNull("endAt"),
                        isCollection = requirement.optJSONObject("collection") != null,
                        repeatTimes = repeat?.optInt("times")?.takeIf { it > 1 },
                    ),
                )
            }
        }.sortedWith(
            compareBy<TwitchGlobalBadge> { if (it.watchTimeOnly) 0 else 1 }
                .thenBy { it.endAt.toInstantOrNull() ?: Instant.MAX },
        ).distinctBy { it.id }
    }

    private fun JSONObject.stringOrNull(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

    private fun String?.toInstantOrNull(): Instant? = this?.let {
        runCatching { Instant.parse(it) }.getOrNull()
    }

    private companion object {
        const val URL = "https://drops.sunkwi.com/api/twitch/badges"
        const val KEY_SEEN = "badge_alert_seen_ids"
        const val KEY_INITIALIZED = "badge_alert_initialized"
    }
}
