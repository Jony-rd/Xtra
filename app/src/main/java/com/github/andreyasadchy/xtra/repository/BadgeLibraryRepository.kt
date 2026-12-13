package com.github.andreyasadchy.xtra.repository

import android.content.Context
import com.github.andreyasadchy.xtra.model.ui.TwitchGlobalBadge
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.TwitchApiHelper
import com.github.andreyasadchy.xtra.util.prefs
import com.github.andreyasadchy.xtra.util.tokenPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
 * Only free badges that can be earned right now are kept (subscription-gated and ended badges are omitted).
 */
class BadgeLibraryRepository(
    private val context: Context,
    private val okHttpClient: Lazy<OkHttpClient>,
    private val graphQLRepository: GraphQLRepository? = null,
) {
    private val _state = MutableStateFlow(BadgeLibraryState())
    val state: StateFlow<BadgeLibraryState> = _state.asStateFlow()
    private val refreshMutex = Mutex()

    @Volatile
    private var ownedTwitchIds: Set<String> = emptySet()

    @Volatile
    private var completedCampaignIds: Set<String> = emptySet()

    suspend fun refresh(force: Boolean = true): BadgeLibraryState = refreshMutex.withLock {
        if (!force && _state.value.loaded) return _state.value
        _state.update { it.copy(loading = true) }
        try {
            val (rawBadges, ownedIds) = withTimeout(25_000L) {
                coroutineScope {
                    val badgesDeferred = async { fetch() }
                    val ownedDeferred = async { fetchOwnedGlobalBadgeIds() }
                    val badges = badgesDeferred.await()
                    val owned = ownedDeferred.await()
                    badges to owned
                }
            }
            if (ownedIds != null) {
                ownedTwitchIds = ownedIds
            }
            val updated = applyOwnership(rawBadges)
            _state.update {
                it.copy(badges = updated, loading = false, loaded = true, error = null)
            }
        } catch (error: CancellationException) {
            _state.update { it.copy(loading = false) }
            throw error
        } catch (error: Exception) {
            _state.update { it.copy(loading = false, error = error) }
        }
        _state.value
    }

    fun reapplyOwnershipState(completedRewardCampaignIds: Set<String> = emptySet()) {
        completedCampaignIds = completedRewardCampaignIds
        val current = _state.value
        if (current.badges.isEmpty()) return
        val updated = applyOwnership(current.badges)
        if (updated != current.badges) {
            _state.update { it.copy(badges = updated) }
        }
    }

    fun toggleManualChecked(badgeId: String) {
        if (badgeId.isBlank()) return
        val userKey = manualCheckedKey()
        val preferences = context.prefs()
        val currentSet = preferences.getStringSet(userKey, emptySet()).orEmpty().toMutableSet()
        if (!currentSet.add(badgeId)) {
            currentSet.remove(badgeId)
        }
        preferences.edit().putStringSet(userKey, currentSet).apply()
        _state.update { state ->
            state.copy(
                badges = state.badges.map { badge ->
                    if (badge.id == badgeId) {
                        badge.copy(isManuallyChecked = badgeId in currentSet)
                    } else {
                        badge
                    }
                },
            )
        }
    }

    fun isRewardBadgeOwned(campaignId: String?, vararg names: String?): Boolean {
        val candidates = names.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        val normalizedCampaignId = campaignId?.trim()?.takeIf(String::isNotEmpty)
        if (normalizedCampaignId != null && normalizedCampaignId in completedCampaignIds) {
            return true
        }
        val badges = _state.value.badges
        return badges.any { badge ->
            if (!badge.isOwnedOnTwitch) return@any false
            val matchesCampaign = normalizedCampaignId != null && badge.campaignId == normalizedCampaignId
            val matchesName = candidates.any { candidate ->
                badge.title.equals(candidate, ignoreCase = true) ||
                    badge.campaignName.equals(candidate, ignoreCase = true)
            }
            matchesCampaign || matchesName
        }
    }

    fun isSingleRewardOwned(vararg names: String?): Boolean {
        val candidates = names.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        if (candidates.isEmpty()) return false
        return _state.value.badges.any { badge ->
            badge.isOwnedOnTwitch && candidates.any { candidate ->
                badge.title.equals(candidate, ignoreCase = true)
            }
        }
    }

    fun ownedBadgeTitlesMatching(campaignId: String?, vararg names: String?): List<String> {
        val candidates = names.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        val normalizedCampaignId = campaignId?.trim()?.takeIf(String::isNotEmpty)
        return _state.value.badges
            .asSequence()
            .filter { it.isOwnedOnTwitch }
            .filter { badge ->
                (normalizedCampaignId != null && badge.campaignId == normalizedCampaignId) ||
                    candidates.any { candidate ->
                        badge.campaignName.equals(candidate, ignoreCase = true) ||
                            badge.title.equals(candidate, ignoreCase = true)
                    }
            }
            .map { it.title }
            .distinct()
            .toList()
    }

    fun repeatTimesFor(vararg names: String?): Int? {
        val candidates = names.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
        if (candidates.isEmpty()) return null
        val badges = _state.value.badges
        return badges.firstOrNull { badge ->
            candidates.any { candidate ->
                badge.campaignName.equals(candidate, ignoreCase = true) ||
                    badge.title.equals(candidate, ignoreCase = true)
            }
        }?.repeatTimes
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
        val unseen = badges.filterNot { it.id in seen || it.isOwnedOnTwitch }
        preferences.edit().putStringSet(KEY_SEEN, ids).apply()
        return unseen
    }

    private fun applyOwnership(badges: List<TwitchGlobalBadge>): List<TwitchGlobalBadge> {
        val owned = ownedTwitchIds
        val completedCampaigns = completedCampaignIds
        val manualChecked = context.prefs().getStringSet(manualCheckedKey(), emptySet()).orEmpty()
        return badges.map { badge ->
            val ownedOnTwitch = badge.id in owned ||
                (!badge.campaignId.isNullOrBlank() && badge.campaignId in completedCampaigns)
            badge.copy(
                isOwnedOnTwitch = ownedOnTwitch,
                isManuallyChecked = badge.id in manualChecked,
            )
        }
    }

    private fun currentUserId(): String? =
        context.tokenPrefs().getString(C.USER_ID, null)?.takeIf { it.isNotBlank() }

    private fun manualCheckedKey(): String =
        "$KEY_MANUAL_CHECKED_PREFIX${currentUserId() ?: "anon"}"

    private suspend fun fetchOwnedGlobalBadgeIds(): Set<String>? {
        val repo = graphQLRepository ?: return null
        val headers = TwitchApiHelper.getGQLHeaders(context, true)
        if (headers[C.HEADER_TOKEN].isNullOrBlank()) return null
        return runCatching {
            repo.loadViewerOwnedGlobalBadgeIds(
                context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP),
                headers,
            )
        }.getOrNull()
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
                val requiredSubs = requirement.optInt("requiredSubs").coerceAtLeast(0)
                // Hide subscription-gated badges completely.
                if (requiredSubs > 0) continue
                val start = requirement.stringOrNull("startAt").toInstantOrNull()
                val end = requirement.stringOrNull("endAt").toInstantOrNull()
                if (start != null && start > now) continue
                if (end != null && end <= now) continue
                val title = badge.stringOrNull("title") ?: continue
                val repeat = requirement.optJSONObject("repeat")
                val campaignId = requirement.stringOrNull("campaignId")
                    ?: badge.stringOrNull("campaignId")
                    ?: requirement.optJSONObject("campaign")?.stringOrNull("id")
                add(
                    TwitchGlobalBadge(
                        id = "$setId/$versionId",
                        title = title,
                        imageUrl = badge.stringOrNull("imageUrl2x") ?: badge.stringOrNull("imageUrl1x"),
                        requiredMinutes = requirement.optInt("requiredMinutes").coerceAtLeast(0),
                        requiredSubs = requiredSubs,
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
                        campaignId = campaignId,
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
        const val KEY_MANUAL_CHECKED_PREFIX = "badge_manual_checked_ids_"
    }
}
