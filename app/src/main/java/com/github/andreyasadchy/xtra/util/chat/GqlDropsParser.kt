package com.github.andreyasadchy.xtra.util.chat

import com.github.andreyasadchy.xtra.model.ui.TwitchDrop
import com.github.andreyasadchy.xtra.model.ui.TwitchDropBenefit
import com.github.andreyasadchy.xtra.model.ui.TwitchDropCampaign
import com.github.andreyasadchy.xtra.model.ui.TwitchDropCatalogItem
import com.github.andreyasadchy.xtra.model.ui.TwitchChannelDrop
import com.github.andreyasadchy.xtra.model.ui.TwitchChannelDropCampaign
import com.github.andreyasadchy.xtra.model.ui.TwitchDropImageSource
import com.github.andreyasadchy.xtra.model.ui.clampMinutesWatched
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.Locale

data class DropProgressUpdate(
    val dropId: String,
    val currentMinutesWatched: Int,
    val requiredMinutesWatched: Int? = null,
)

sealed interface CurrentDropSessionResult {
    data class Present(val progress: DropProgressUpdate) : CurrentDropSessionResult

    data object None : CurrentDropSessionResult

    data class Unavailable(val reason: Reason) : CurrentDropSessionResult {
        enum class Reason {
            QUERY_FAILED,
            SCHEMA_CHANGED,
        }
    }
}

data class DropClaimUpdate(
    val dropId: String?,
    val claimed: Boolean,
)

internal object GqlDropsParser {

    fun parseInventory(body: String): List<TwitchDrop>? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null

        if (root.optJSONArray("errors")?.length()?.let { it > 0 } == true) {
            return null
        }

        val inventory = root
            .optJSONObject("data")
            ?.optJSONObject("currentUser")
            ?.optJSONObject("inventory")
            ?: return null

        // Distinguish "valid empty inventory" from "Twitch changed the schema".
        if (!inventory.has("dropCampaignsInProgress")) {
            return null
        }

        val campaigns = inventory.optJSONArray("dropCampaignsInProgress")
            ?: return emptyList()

        return buildList {
            for (campaignIndex in 0 until campaigns.length()) {
                val campaign =
                    campaigns.optJSONObject(campaignIndex) ?: continue

                val campaignId = campaign.optionalString("id")
                val campaignName = campaign.optionalString("name")

                val game = campaign.optJSONObject("game")
                val gameName = game?.optionalString("displayName", "name")
                val gameImageUrl = game?.optionalString("boxArtURL")

                val drops = campaign.optJSONArray("timeBasedDrops") ?: continue
                val dropObjects = drops.objects()
                val dayStarts = dropWindowStarts(dropObjects)
                val campaignStart = campaign.optionalString("startTime", "startDate", "startAt")
                val campaignEnd = campaign.optionalString("endTime", "endDate", "endAt")

                for (drop in dropObjects) {
                    val id = drop.optionalString("id") ?: continue
                    val self = drop.optJSONObject("self")

                    val required =
                        drop.optionalInt("requiredMinutesWatched") ?: 0
                    val current =
                        self?.optionalInt("currentMinutesWatched") ?: 0

                    val benefits = parseBenefits(drop)
                    val benefit = benefits.firstOrNull()
                    val dropStart = drop.optionalString("startAt", "startTime", "startDate")
                    val dropEnd = drop.optionalString("endAt", "endTime", "endDate")

                    add(
                        TwitchDrop(
                            id = id,
                            campaignId = campaignId,
                            campaignName = campaignName,
                            gameName = gameName,
                            name = drop.optionalString("name"),
                            rewardName = benefit?.name,
                            imageUrl = benefit?.imageUrl ?: gameImageUrl,
                            imageSource = if (benefit?.imageUrl != null) {
                                TwitchDropImageSource.ORIGINAL
                            } else {
                                TwitchDropImageSource.GAME_BOX_ART
                            },
                            dropInstanceId =
                                self?.optionalString("dropInstanceID"),
                            currentMinutesWatched = clampMinutesWatched(current, required.coerceAtLeast(0)),
                            requiredMinutesWatched = required.coerceAtLeast(0),
                                isClaimed =
                                    self?.optBoolean("isClaimed", false) == true,
                                benefits = benefits,
                                campaignStartTime = campaignStart,
                                campaignEndTime = campaignEnd,
                                dropStartTime = dropStart,
                                dropEndTime = dropEnd,
                                dayIndex = dayIndexFor(dropStart, campaignStart, dayStarts),
                            ),
                    )
                }
            }
        }.mergeById(::mergeDrops)
    }

    fun parseDashboard(body: String): List<TwitchDropCampaign>? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (hasErrors(root)) return null
        val data = root.optJSONObject("data") ?: return null
        val currentUser = data.optJSONObject("currentUser")
        val dashboard = data.optJSONObject("viewerDropsDashboard")
            ?: currentUser?.optJSONObject("dropsDashboard")
            ?: currentUser?.optJSONObject("dropDashboard")
        val campaigns = when {
            dashboard?.has("campaigns") == true -> dashboard.optJSONArray("campaigns")
                ?: JSONArray()
            dashboard?.has("dropCampaigns") == true -> dashboard.optJSONArray("dropCampaigns")
                ?: JSONArray()
            currentUser?.has("dropCampaigns") == true -> currentUser.optJSONArray("dropCampaigns")
                ?: JSONArray()
            else -> return null
        }

        return buildList {
            for (index in 0 until campaigns.length()) {
                val campaign = campaigns.optJSONObject(index) ?: continue
                val id = campaign.optionalString("id") ?: continue
                val game = campaign.optJSONObject("game")
                val campaignImage = campaign.optionalString(
                    "imageURL",
                    "imageUrl",
                    "imageAssetURL",
                    "thumbnailURL",
                )
                val gameBoxArt = game?.optionalString("boxArtURL", "boxArtUrl")
                val gameImage = campaignImage ?: gameBoxArt ?: game?.optionalString(
                    "imageURL",
                    "imageUrl",
                    "imageAssetURL",
                )
                val drops = campaign.optJSONArray("timeBasedDrops")
                    ?: campaign.optJSONArray("drops")
                    ?: JSONArray()
                val catalog = parseCatalogDrops(
                    drops,
                    campaign.optionalString("startTime", "startDate", "startAt"),
                )
                add(
                    TwitchDropCampaign(
                        id = id,
                        name = campaign.optionalString("name"),
                        gameName = game?.optionalString("displayName", "name"),
                        imageUrl = gameImage,
                        startTime = campaign.optionalString("startTime", "startDate"),
                        endTime = campaign.optionalString("endTime", "endDate"),
                        isUpcoming = campaign.optBoolean(
                            "isUpcoming",
                            campaign.optionalString("status")?.equals("UPCOMING", true) == true,
                        ),
                        drops = catalog,
                        gameId = game?.optionalString("id"),
                        imageSource = if (campaignImage == null && gameBoxArt != null) {
                            TwitchDropImageSource.GAME_BOX_ART
                        } else TwitchDropImageSource.ORIGINAL,
                        gameSlug = game?.optionalString("slug", "urlSlug"),
                    ),
                )
            }
        }.mergeById(::mergeCampaigns)
    }

    /** Parses lazy campaign enrichment without assuming the private schema is stable. */
    fun parseCampaignDetails(body: String, fallbackCampaignId: String): TwitchDropCampaign? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (hasErrors(root)) return null
        val data = root.optJSONObject("data") ?: return null
        val campaign = findObject(data, "dropCampaign") ?: return null
        if (!campaign.has("timeBasedDrops")) return null

        val game = campaign.optJSONObject("game")
        val drops = campaign.optJSONArray("timeBasedDrops") ?: JSONArray()
        val campaignStart = campaign.optionalString("startTime", "startDate", "startAt")
        val catalog = parseCatalogDrops(drops, campaignStart)
        val campaignImage = campaign.optionalString(
            "imageURL",
            "imageUrl",
            "imageAssetURL",
            "thumbnailURL",
        )
        val gameBoxArt = game?.optionalString("boxArtURL", "boxArtUrl")
        val imageUrl = campaignImage ?: gameBoxArt ?: game?.optionalString(
            "imageURL",
            "imageUrl",
            "imageAssetURL",
        )

        return TwitchDropCampaign(
            id = campaign.optionalString("id") ?: fallbackCampaignId,
            name = campaign.optionalString("name"),
            gameName = game?.optionalString("displayName", "name"),
            imageUrl = imageUrl,
            startTime = campaign.optionalString("startTime", "startDate", "startAt"),
            endTime = campaign.optionalString("endTime", "endDate", "endAt"),
            isUpcoming = campaign.optBoolean(
                "isUpcoming",
                campaign.optionalString("status")?.equals("UPCOMING", true) == true,
            ),
            drops = catalog,
            gameId = game?.optionalString("id"),
            imageSource = if (campaignImage == null && gameBoxArt != null) {
                TwitchDropImageSource.GAME_BOX_ART
            } else TwitchDropImageSource.ORIGINAL,
            gameSlug = game?.optionalString("slug", "urlSlug"),
        )
    }

    private fun mergeDrops(first: TwitchDrop, second: TwitchDrop): TwitchDrop {
        val useFirstImage = first.imageUrl != null &&
            (first.imageSource == TwitchDropImageSource.ORIGINAL || second.imageUrl == null)
        return first.copy(
            campaignId = first.campaignId ?: second.campaignId,
            campaignName = first.campaignName ?: second.campaignName,
            gameName = first.gameName ?: second.gameName,
            name = first.name ?: second.name,
            rewardName = first.rewardName ?: second.rewardName,
            imageUrl = if (useFirstImage) first.imageUrl else second.imageUrl,
            imageSource = if (useFirstImage) first.imageSource else second.imageSource,
            dropInstanceId = when {
                second.isClaimed && !first.isClaimed -> second.dropInstanceId ?: first.dropInstanceId
                second.currentMinutesWatched > first.currentMinutesWatched ->
                    second.dropInstanceId ?: first.dropInstanceId
                else -> first.dropInstanceId ?: second.dropInstanceId
            },
            currentMinutesWatched = clampMinutesWatched(
                maxOf(first.currentMinutesWatched, second.currentMinutesWatched),
                maxOf(first.requiredMinutesWatched, second.requiredMinutesWatched),
            ),
            requiredMinutesWatched = maxOf(first.requiredMinutesWatched, second.requiredMinutesWatched),
            isClaimed = first.isClaimed || second.isClaimed,
            benefits = mergeBenefits(first.benefits, second.benefits),
            campaignStartTime = first.campaignStartTime ?: second.campaignStartTime,
            campaignEndTime = first.campaignEndTime ?: second.campaignEndTime,
            dropStartTime = first.dropStartTime ?: second.dropStartTime,
            dropEndTime = first.dropEndTime ?: second.dropEndTime,
            dayIndex = first.dayIndex ?: second.dayIndex,
            isRewardCampaign = first.isRewardCampaign || second.isRewardCampaign,
        )
    }

    private fun mergeCampaigns(
        first: TwitchDropCampaign,
        second: TwitchDropCampaign,
    ): TwitchDropCampaign {
        val useFirstImage = first.imageUrl != null &&
            (first.imageSource == TwitchDropImageSource.ORIGINAL || second.imageUrl == null)
        return first.copy(
            name = first.name ?: second.name,
            gameName = first.gameName ?: second.gameName,
            imageUrl = if (useFirstImage) first.imageUrl else second.imageUrl,
            imageSource = if (useFirstImage) first.imageSource else second.imageSource,
            startTime = first.startTime ?: second.startTime,
            endTime = first.endTime ?: second.endTime,
            isUpcoming = first.isUpcoming && second.isUpcoming,
            drops = (first.drops + second.drops).mergeById(::mergeCatalogDrops),
            gameId = first.gameId ?: second.gameId,
            gameSlug = first.gameSlug ?: second.gameSlug,
        )
    }

    private fun mergeCatalogDrops(
        first: TwitchDropCatalogItem,
        second: TwitchDropCatalogItem,
    ): TwitchDropCatalogItem = first.copy(
        name = first.name ?: second.name,
        requiredMinutesWatched = maxOf(first.requiredMinutesWatched, second.requiredMinutesWatched),
        benefits = mergeBenefits(first.benefits, second.benefits),
        startTime = first.startTime ?: second.startTime,
        endTime = first.endTime ?: second.endTime,
        dayIndex = first.dayIndex ?: second.dayIndex,
    )

    private fun mergeBenefits(
        first: List<TwitchDropBenefit>,
        second: List<TwitchDropBenefit>,
    ): List<TwitchDropBenefit> = (first + second).distinctBy { it.name to it.imageUrl }

    private fun <T> List<T>.mergeById(merge: (T, T) -> T): List<T> = buildList {
        val indexes = mutableMapOf<String, Int>()
        for (item in this@mergeById) {
            val id = when (item) {
                is TwitchDrop -> item.id
                is TwitchDropCampaign -> item.id
                is TwitchDropCatalogItem -> item.id
                else -> null
            } ?: continue
            val existingIndex = indexes[id]
            if (existingIndex == null) {
                indexes[id] = size
                add(item)
            } else {
                set(existingIndex, merge(this[existingIndex], item))
            }
        }
    }

    /** Returns null for a private-API/schema failure, and an empty set for valid no-results. */
    fun parseAvailableDropIds(body: String): Set<String>? {
        parseAvailableDrops(body)?.let { campaigns ->
            return campaigns.flatMap { campaign ->
                listOf(campaign.id) + campaign.drops.map(TwitchChannelDrop::id)
            }.toSet()
        }

        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (hasErrors(root)) return null
        val channel = root.optJSONObject("data")?.optJSONObject("channel")
        if (channel?.has("viewerDropCampaigns") == true) {
            val channelCampaigns = channel.optJSONArray("viewerDropCampaigns") ?: return emptySet()
            return channelCampaigns.objects()
                .flatMap { campaign ->
                    listOfNotNull(campaign.optionalString("id")) +
                        campaign.optJSONArray("timeBasedDrops").objects()
                            .mapNotNull { it.optionalString("id") }
                }
                .toSet()
        }
        return parseDropIds(body, "availableDrops")
    }

    fun parseAvailableDrops(body: String): List<TwitchChannelDropCampaign>? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (hasErrors(root)) return null
        val channel = root.optJSONObject("data")?.optJSONObject("channel") ?: return null
        if (!channel.has("viewerDropCampaigns")) return null

        val campaigns = channel.optJSONArray("viewerDropCampaigns") ?: return emptyList()
        return campaigns.objects().mapNotNull { campaign ->
            val id = campaign.optionalString("id") ?: return@mapNotNull null
            val game = campaign.optJSONObject("game")
            val summary = campaign.optJSONObject("summary")
            val localizedContent = campaign.optJSONObject("localizedContent")
            val dayStarts = dropWindowStarts(campaign.optJSONArray("timeBasedDrops").objects())
            val drops = buildList {
                listOf(
                    "timeBasedDrops" to false,
                    "eventBasedDrops" to true,
                ).forEach { (key, isEventBased) ->
                    campaign.optJSONArray(key).objects().forEach { drop ->
                        val dropId = drop.optionalString("id") ?: return@forEach
                        add(
                            TwitchChannelDrop(
                                id = dropId,
                                name = drop.optionalString("name"),
                                startTime = drop.optionalString("startAt", "startTime", "startDate"),
                                endTime = drop.optionalString("endAt", "endTime", "endDate"),
                                requiredMinutesWatched =
                                    (drop.optionalInt("requiredMinutesWatched") ?: 0).coerceAtLeast(0),
                                requiredSubs =
                                    (drop.optionalInt("requiredSubs") ?: 0).coerceAtLeast(0),
                                benefits = parseBenefits(drop),
                                isEventBased = isEventBased,
                                dayIndex = dayIndexFor(
                                    drop.optionalString("startAt", "startTime", "startDate"),
                                    campaign.optionalString("startAt", "startTime", "startDate"),
                                    dayStarts,
                                ),
                            ),
                        )
                    }
                }
            }.distinctBy(TwitchChannelDrop::id)

            TwitchChannelDropCampaign(
                id = id,
                name = campaign.optionalString("name"),
                gameId = game?.optionalString("id"),
                gameName = game?.optionalString("displayName", "name"),
                imageUrl = campaign.optionalString(
                    "imageURL",
                    "imageUrl",
                    "imageAssetURL",
                ) ?: game?.optionalString("boxArtURL", "boxArtUrl"),
                detailsUrl = campaign.optionalString("detailsURL", "detailsUrl"),
                startTime = campaign.optionalString("startAt", "startTime", "startDate"),
                endTime = campaign.optionalString("endAt", "endTime", "endDate"),
                includesWatchRequirement = summary?.optBoolean("includesMWRequirement", false) == true,
                includesSubscriptionRequirement = summary?.optBoolean("includesSubRequirement", false) == true,
                isSitewide = summary?.optBoolean("isSitewide", false) == true,
                isRewardCampaign = summary?.optBoolean("isRewardCampaign", false) == true,
                localizedTitle = localizedContent?.optionalString("title"),
                earnInstructions = localizedContent?.optionalString("earnInstructions"),
                drops = drops,
            )
        }
    }


    fun parseRewardCampaigns(
        body: String,
        now: Instant = Instant.now(),
    ): List<TwitchChannelDropCampaign>? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (hasErrors(root)) return null
        val data = root.optJSONObject("data") ?: return null
        if (!data.has("rewardCampaignsAvailableToUser")) return null

        val campaigns = data.optJSONArray("rewardCampaignsAvailableToUser") ?: return emptyList()
        return campaigns.objects().mapNotNull { campaign ->
            val id = campaign.optionalString("id") ?: return@mapNotNull null
            val status = campaign.optionalString("status")?.trim()?.uppercase(Locale.ROOT)
            if (status in setOf("EXPIRED", "ENDED", "COMPLETE", "COMPLETED")) return@mapNotNull null

            val startsAt = campaign.optionalString("startsAt", "startAt", "startTime", "startDate")
            val endsAt = campaign.optionalString("endsAt", "endAt", "endTime", "endDate")
            val startsInstant = startsAt?.toInstantOrNull()
            val endsInstant = endsAt?.toInstantOrNull()
            if (startsInstant != null && startsInstant > now) return@mapNotNull null
            if (endsInstant != null && endsInstant <= now) return@mapNotNull null

            val unlock = campaign.optJSONObject("unlockRequirements")
            val minuteWatchedGoal = (unlock?.optionalInt("minuteWatchedGoal") ?: 0).coerceAtLeast(0)
            val subsGoal = (unlock?.optionalInt("subsGoal") ?: 0).coerceAtLeast(0)
            if (minuteWatchedGoal <= 0 || subsGoal > 0) return@mapNotNull null

            val campaignName = campaign.optionalString("name", "brand")
            val game = campaign.optJSONObject("game")
            val campaignImage = campaign.optJSONObject("image")?.optionalString("image1xURL", "imageURL")
            val rewardsArray = campaign.optJSONArray("rewards").objects()
            val drops = if (rewardsArray.isNotEmpty()) {
                // Twitch runs multi-reward recap campaigns as one reward per day (Day 1, Day 2...).
                // A single reward, or a campaign with day windows, never gets a made-up day number.
                rewardsArray.mapIndexedNotNull { rewardIndex, reward ->
                    val rewardId = reward.optionalString("id") ?: return@mapIndexedNotNull null
                    val earnableUntil = reward.optionalString("earnableUntil")
                    val earnableInstant = earnableUntil?.toInstantOrNull()
                    if (earnableInstant != null && earnableInstant <= now) return@mapIndexedNotNull null

                    val rewardName = reward.optionalString("name") ?: campaignName
                    val rewardImage = reward.optJSONObject("thumbnailImage")?.optionalString("image1xURL", "imageURL")
                        ?: reward.optJSONObject("bannerImage")?.optionalString("image1xURL", "imageURL")
                        ?: campaignImage
                    val benefits = listOfNotNull(
                        rewardName?.let { name -> TwitchDropBenefit(name = name, imageUrl = rewardImage) }
                            ?: rewardImage?.let { url -> TwitchDropBenefit(name = null, imageUrl = url) },
                    )
                    TwitchChannelDrop(
                        id = rewardId,
                        name = rewardName,
                        startTime = startsAt,
                        endTime = earnableUntil ?: endsAt,
                        requiredMinutesWatched = minuteWatchedGoal,
                        requiredSubs = 0,
                        benefits = benefits,
                        isEventBased = false,
                        dayIndex = if (rewardsArray.size > 1) rewardIndex + 1 else null,
                    )
                }.distinctBy(TwitchChannelDrop::id)
            } else {
                val benefits = listOfNotNull(
                    campaignName?.let { name -> TwitchDropBenefit(name = name, imageUrl = campaignImage) }
                        ?: campaignImage?.let { url -> TwitchDropBenefit(name = null, imageUrl = url) },
                )
                listOf(
                    TwitchChannelDrop(
                        id = id,
                        name = campaignName,
                        startTime = startsAt,
                        endTime = endsAt,
                        requiredMinutesWatched = minuteWatchedGoal,
                        requiredSubs = 0,
                        benefits = benefits,
                        isEventBased = false,
                    ),
                )
            }
            if (drops.isEmpty()) return@mapNotNull null

            TwitchChannelDropCampaign(
                id = id,
                name = campaignName,
                gameId = game?.optionalString("id"),
                gameName = game?.optionalString("displayName", "name"),
                imageUrl = campaignImage ?: game?.optionalString("boxArtURL", "boxArtUrl"),
                detailsUrl = null,
                startTime = startsAt,
                endTime = endsAt,
                includesWatchRequirement = true,
                includesSubscriptionRequirement = false,
                isSitewide = campaign.optBoolean("isSitewide", false),
                isRewardCampaign = true,
                localizedTitle = campaign.optionalString("summary"),
                earnInstructions = campaign.optionalString("summary"),
                drops = drops,
            )
        }
    }

    fun parseCurrentDropIds(body: String): Set<String>? = parseDropIds(body, "currentDrop")

    fun parseCurrentDropSession(body: String): CurrentDropSessionResult {
        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: return CurrentDropSessionResult.Unavailable(
                CurrentDropSessionResult.Unavailable.Reason.SCHEMA_CHANGED,
            )
        if (hasErrors(root)) {
            return CurrentDropSessionResult.Unavailable(
                CurrentDropSessionResult.Unavailable.Reason.QUERY_FAILED,
            )
        }
        val data = root.optJSONObject("data")
            ?: return CurrentDropSessionResult.Unavailable(
                CurrentDropSessionResult.Unavailable.Reason.SCHEMA_CHANGED,
            )
        val user = data.optJSONObject("currentUser")
            ?: return CurrentDropSessionResult.Unavailable(
                CurrentDropSessionResult.Unavailable.Reason.SCHEMA_CHANGED,
            )
        if (!user.has("dropCurrentSession")) {
            return CurrentDropSessionResult.Unavailable(
                CurrentDropSessionResult.Unavailable.Reason.SCHEMA_CHANGED,
            )
        }
        val sessionValue = user.opt("dropCurrentSession")
        if (sessionValue == null || sessionValue == JSONObject.NULL) {
            return CurrentDropSessionResult.None
        }
        val session = sessionValue as? JSONObject
            ?: return CurrentDropSessionResult.Unavailable(
                CurrentDropSessionResult.Unavailable.Reason.SCHEMA_CHANGED,
            )
        val progress = parseDropProgress(
            dropId = session.optionalString("dropID", "dropId", "id"),
            current = session.optionalInt("currentMinutesWatched", "current_progress_min"),
            required = session.optionalInt("requiredMinutesWatched", "required_progress_min"),
        ) ?: return CurrentDropSessionResult.Unavailable(
            CurrentDropSessionResult.Unavailable.Reason.SCHEMA_CHANGED,
        )
        return CurrentDropSessionResult.Present(progress)
    }

    fun parseCurrentDropProgress(body: String): DropProgressUpdate? =
        (parseCurrentDropSession(body) as? CurrentDropSessionResult.Present)?.progress

    fun parseDropProgressMessage(message: JSONObject): DropProgressUpdate? {
        if (!message.optString("type").equals("drop-progress", ignoreCase = true)) {
            return null
        }
        val data = message.optJSONObject("data") ?: return null
        return parseDropProgress(
            dropId = message.optionalString("drop_id", "dropID", "dropId")
                ?: data.optionalString("drop_id", "dropID", "dropId"),
            current = data.optionalInt("current_progress_min", "currentMinutesWatched"),
            required = data.optionalInt("required_progress_min", "requiredMinutesWatched"),
        )
    }

    fun parseDropClaimMessage(message: JSONObject): DropClaimUpdate? {
        if (!message.optString("type").equals("drop-claim", ignoreCase = true)) return null
        val data = message.optJSONObject("data") ?: return null
        val dropId = message.optionalString("drop_id", "dropID", "dropId")
            ?: data.optionalString("drop_id", "dropID", "dropId")
        val claimed = when {
            data.has("claimed") -> data.optBoolean("claimed")
            data.has("success") -> data.optBoolean("success")
            else -> true
        }
        return DropClaimUpdate(dropId = dropId, claimed = claimed)
    }

    private fun parseDropProgress(
        dropId: String?,
        current: Int?,
        required: Int?,
    ): DropProgressUpdate? {
        val id = dropId?.takeIf { it.isNotBlank() } ?: return null
        val currentMinutes = current?.takeIf { it >= 0 } ?: return null
        val requiredMinutes = required?.takeIf { it > 0 }
        return DropProgressUpdate(
            dropId = id,
            currentMinutesWatched = clampMinutesWatched(currentMinutes, requiredMinutes ?: 0),
            requiredMinutesWatched = requiredMinutes,
        )
    }

    private fun parseDropIds(body: String, preferredKey: String): Set<String>? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (hasErrors(root)) return null
        val data = root.optJSONObject("data") ?: return null
        val node = findObject(data, preferredKey)
            ?: findObject(data, "dropCurrentSession")
            ?: findObject(data, "drops")
            ?: return null
        val arrays = listOf("drops", "availableDrops", "dropCampaigns", "campaigns")
            .mapNotNull { node.optJSONArray(it) }
        val hasIdentity = node.has("id") ||
            node.has("dropID") ||
            node.has("dropId")
        if (arrays.isEmpty() && !hasIdentity) return null
        return buildSet {
            val items = arrays.flatMap { array ->
                (0 until array.length()).mapNotNull { index -> array.optJSONObject(index) }
            } + listOfNotNull(node.takeIf { arrays.isEmpty() && hasIdentity })
            for (item in items) {
                item.optionalString("id", "dropID", "dropId")?.let(::add)
                item.optJSONArray("timeBasedDrops").objects().forEach { drop ->
                    drop.optionalString("id")?.let(::add)
                }
            }
        }
    }

    private fun hasErrors(root: JSONObject): Boolean =
        root.optJSONArray("errors")?.length()?.let { it > 0 } == true

    private fun parseBenefits(drop: JSONObject): List<TwitchDropBenefit> =
        drop.optJSONArray("benefitEdges")
            .objects()
            .mapNotNull { it.optJSONObject("benefit") }
            .map {
                TwitchDropBenefit(
                    name = it.optionalString("name"),
                    imageUrl = it.optionalString("imageAssetURL", "imageURL"),
                )
            }

    private fun parseCatalogDrops(
        drops: JSONArray,
        campaignStart: String? = null,
    ): List<TwitchDropCatalogItem> {
        val objects = drops.objects()
        val dayStarts = dropWindowStarts(objects)
        return objects.mapNotNull { drop ->
            val id = drop.optionalString("id") ?: return@mapNotNull null
            val startTime = drop.optionalString("startAt", "startTime", "startDate")
            TwitchDropCatalogItem(
                id = id,
                name = drop.optionalString("name"),
                requiredMinutesWatched =
                    (drop.optionalInt("requiredMinutesWatched") ?: 0).coerceAtLeast(0),
                benefits = parseBenefits(drop),
                startTime = startTime,
                endTime = drop.optionalString("endAt", "endTime", "endDate"),
                dayIndex = dayIndexFor(startTime, campaignStart, dayStarts),
            )
        }
    }

    /** Distinct drop window starts of one campaign, in order. Each start is one campaign day. */
    private fun dropWindowStarts(drops: List<JSONObject>): List<Instant> =
        drops.mapNotNull {
            it.optionalString("startAt", "startTime", "startDate")?.toInstantOrNull()
        }.distinct().sorted()

    private fun dayIndexFor(
        startAt: String?,
        campaignStart: String?,
        dayStarts: List<Instant>,
    ): Int? {
        val start = startAt?.toInstantOrNull() ?: return null
        // Several day windows present: their order in the campaign is the day number.
        if (dayStarts.size >= 2) {
            val index = dayStarts.indexOf(start)
            if (index >= 0) return index + 1
        }
        // One window only: fall back to the campaign start plus full 24-hour days.
        val campaign = campaignStart?.toInstantOrNull() ?: return null
        val seconds = java.time.Duration.between(campaign, start).seconds
        if (seconds < 0L) return null
        return (seconds / 86_400L).toInt() + 1
    }

    private fun findObject(root: JSONObject, key: String): JSONObject? {
        if (root.has(key)) return root.optJSONObject(key)
        val keys = root.keys()
        while (keys.hasNext()) {
            val value = root.opt(keys.next())
            when (value) {
                is JSONObject -> findObject(value, key)?.let { return it }
                is JSONArray -> {
                    for (index in 0 until value.length()) {
                        value.optJSONObject(index)?.let { findObject(it, key)?.let { found -> return found } }
                    }
                }
            }
        }
        return null
    }

    fun claimSucceeded(body: String): Boolean {
        val root = runCatching { JSONObject(body) }.getOrNull()
            ?: return false

        if (root.optJSONArray("errors")?.length()?.let { it > 0 } == true) {
            return false
        }

        val data = root.optJSONObject("data") ?: return false

        if (data.optJSONArray("errors")?.length()?.let { it > 0 } == true) {
            return false
        }

        val status = data
            .optJSONObject("claimDropRewards")
            ?.optionalString("status")
            ?.uppercase()
            ?: return false

        return status == "ELIGIBLE_FOR_ALL" ||
            status == "DROP_INSTANCE_ALREADY_CLAIMED"
    }

    private fun JSONObject.optionalString(
        vararg keys: String,
    ): String? = keys.firstNotNullOfOrNull { key ->
        if (!has(key) || isNull(key)) {
            null
        } else {
            optString(key).takeIf { it.isNotBlank() }
        }
    }

    private fun JSONObject.optionalInt(
        vararg keys: String,
    ): Int? = keys.firstNotNullOfOrNull { key ->
        if (!has(key) || isNull(key)) {
            null
        } else {
            opt(key)?.toString()?.toDoubleOrNull()?.toInt()
        }
    }

    private fun String.toInstantOrNull(): Instant? =
        runCatching { Instant.parse(this) }.getOrNull()

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else buildList {
            for (index in 0 until length()) optJSONObject(index)?.let(::add)
        }
}
