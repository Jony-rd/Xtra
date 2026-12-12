package com.github.andreyasadchy.xtra.repository

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsCategory
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsField
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsFieldKey
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsLogger
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsSeverity
import com.github.andreyasadchy.xtra.diagnostics.DiagnosticsTransport
import com.github.andreyasadchy.xtra.model.ui.TwitchChannelDropCampaign
import com.github.andreyasadchy.xtra.model.ui.TwitchChannelDrop
import com.github.andreyasadchy.xtra.model.ui.TwitchDrop
import com.github.andreyasadchy.xtra.model.ui.TwitchDropCampaign
import com.github.andreyasadchy.xtra.model.ui.TwitchDropImageSource
import com.github.andreyasadchy.xtra.model.ui.clampMinutesWatched
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.TwitchApiHelper
import com.github.andreyasadchy.xtra.util.chat.CurrentDropSessionResult
import com.github.andreyasadchy.xtra.util.chat.DropProgressUpdate
import com.github.andreyasadchy.xtra.util.chat.GqlDropsParser
import com.github.andreyasadchy.xtra.util.prefs
import com.github.andreyasadchy.xtra.util.tokenPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.io.IOException

data class DropsInventoryState(
    val drops: List<TwitchDrop> = emptyList(),
    val gameEventDrops: List<TwitchDrop> = emptyList(),
    val completedRewardCampaignIds: Set<String> = emptySet(),
    val completedRewardDrops: Map<String, TwitchDrop> = emptyMap(),
    val loaded: Boolean = false,
    val refreshing: Boolean = false,
    val error: Throwable? = null,
    val authenticated: Boolean = false,
)

data class ChannelDropsSummary(
    val drops: List<TwitchDrop> = emptyList(),
    val totalWatchDrops: Int = 0,
    val claimedWatchDrops: Int = 0,
    val allChannelDropsClaimed: Boolean = false,
    val categoryMismatchGameName: String? = null,
    val activeCampaignEndTime: String? = null,
    val tierIndex: Int = 0,
    val tierTotal: Int = 0,
)

interface DropsPageRepository {
    val inventory: StateFlow<DropsInventoryState>
    val dashboard: StateFlow<List<TwitchDropCampaign>>
    val dashboardError: StateFlow<Throwable?>

    suspend fun refreshInventory(force: Boolean = false): DropsInventoryState
    suspend fun refreshDashboard(force: Boolean = false): List<TwitchDropCampaign>
    suspend fun autoClaimCompletedDropsIfEnabled(): Int
    suspend fun claim(drop: TwitchDrop): Boolean
    suspend fun loadCampaignDetails(campaignId: String): TwitchDropCampaign?
}

class DropsRepository(
    private val context: Context,
    private val graphQLRepository: GraphQLRepository,
    private val metadataCache: MetadataCache,
    private val diagnosticsLogger: DiagnosticsLogger? = null,
    private val badgeLibraryRepository: BadgeLibraryRepository? = null,
) : DropsPageRepository {
    private val inventoryRefreshMutex = Mutex()
    private val dashboardRefreshMutex = Mutex()
    private val claimMutex = Mutex()
    private val progressMutex = Mutex()
    private val cacheMutex = Mutex()
    private val cacheWriteMutex = Mutex()
    private val completedClaims = mutableSetOf<String>()
    private val claimedDropIds = ConcurrentHashMap.newKeySet<String>()
    private val channelLastGameId = ConcurrentHashMap<String, String>()
    private val channelEmptyCatalogAt = ConcurrentHashMap<String, Long>()
    private val channelDropScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO,
    )
    private val channelDropSemaphore = Semaphore(MAX_CHANNEL_DROP_REQUESTS)
    private val campaignDetailsSemaphore = Semaphore(1)
    private val channelDropCatalog = ExpiringSingleFlightCache<String, List<TwitchChannelDropCampaign>>(
        ttlMillis = CHANNEL_CATALOG_CACHE_MILLIS,
        scope = channelDropScope,
        loadSemaphore = channelDropSemaphore,
    )
    private val rewardDropCatalog = ExpiringSingleFlightCache<String, List<TwitchChannelDropCampaign>>(
        ttlMillis = REWARD_CATALOG_CACHE_MILLIS,
        scope = channelDropScope,
        loadSemaphore = channelDropSemaphore,
    )
    private val campaignDetails = ExpiringSingleFlightCache<CampaignDetailsCacheKey, TwitchDropCampaign>(
        ttlMillis = CAMPAIGN_DETAILS_CACHE_MILLIS,
        scope = channelDropScope,
        loadSemaphore = campaignDetailsSemaphore,
        maxEntries = MAX_CAMPAIGN_DETAILS_CACHE_ENTRIES,
    )
    private val channelCatalogReconcileAttempts = ConcurrentHashMap<String, String>()
    private val _inventory = MutableStateFlow(DropsInventoryState())
    private val _dashboard = MutableStateFlow<List<TwitchDropCampaign>>(emptyList())
    private val _dashboardError = MutableStateFlow<Throwable?>(null)

    private inline fun logDiagnostics(block: DiagnosticsLogger.() -> Unit) {
        val logger = diagnosticsLogger ?: return
        if (logger.isEnabled) logger.block()
    }

    @Volatile
    private var lastInventoryRefreshElapsed = 0L

    @Volatile
    private var lastDashboardRefreshElapsed = 0L

    private var dashboardLoaded = false
    private var cacheAccountId: String? = null

    override val inventory: StateFlow<DropsInventoryState> = _inventory.asStateFlow()
    override val dashboard: StateFlow<List<TwitchDropCampaign>> = _dashboard.asStateFlow()
    override val dashboardError: StateFlow<Throwable?> = _dashboardError.asStateFlow()

    fun lastInventoryRefreshAgeMillis(nowElapsed: Long = SystemClock.elapsedRealtime()): Long {
        val refreshedAt = lastInventoryRefreshElapsed
        if (refreshedAt <= 0L) return Long.MAX_VALUE
        return (nowElapsed - refreshedAt).coerceAtLeast(0L)
    }

    override suspend fun refreshInventory(force: Boolean): DropsInventoryState =
        refreshInventory(force = force, maxCacheAgeMillis = INVENTORY_CACHE_MILLIS)

    suspend fun refreshInventory(
        force: Boolean,
        maxCacheAgeMillis: Long,
    ): DropsInventoryState =
        inventoryRefreshMutex.withLock {
            val headers = TwitchApiHelper.getGQLHeaders(context, true)
            if (headers[C.HEADER_TOKEN].isNullOrBlank()) {
                clearUnauthenticatedState()
                return@withLock _inventory.value
            }

            val userId = currentUserId()
            loadCachedState(userId)

            val now = SystemClock.elapsedRealtime()
            if (!force &&
                _inventory.value.loaded &&
                now - lastInventoryRefreshElapsed < maxCacheAgeMillis
            ) {
                return@withLock _inventory.value
            }

            _inventory.value = _inventory.value.copy(
                refreshing = true,
                error = null,
                authenticated = true,
            )
            try {
                val body = graphQLRepository.loadDropsInventory(
                    context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP),
                    headers,
                )
                val extras = GqlDropsParser.parseInventoryExtras(body)
                    ?: error("Twitch Drops inventory response changed or failed")
                val drops = extras.drops.filterNot(TwitchDrop::isSubscriptionDrop)
                val gameEvents = extras.gameEventDrops.filterNot(TwitchDrop::isSubscriptionDrop)
                val completedRewardDrops = extras.completedRewardDrops.filterValues { !it.isSubscriptionDrop }
                drops.filter { it.isClaimed }.forEach { claimedDropIds += it.id }
                gameEvents.forEach { claimedDropIds += it.id }
                badgeLibraryRepository?.reapplyOwnershipState(extras.completedRewardCampaignIds)
                lastInventoryRefreshElapsed = SystemClock.elapsedRealtime()
                _inventory.value = DropsInventoryState(
                    drops = drops,
                    gameEventDrops = gameEvents,
                    completedRewardCampaignIds = extras.completedRewardCampaignIds,
                    completedRewardDrops = completedRewardDrops,
                    loaded = true,
                    refreshing = false,
                    authenticated = true,
                )
                logDiagnostics {
                    event(
                    category = DiagnosticsCategory.DROPS,
                    transport = DiagnosticsTransport.LOCAL,
                    operation = "DropsRepository",
                    event = "inventory_updated",
                    fields = listOf(DiagnosticsField(DiagnosticsFieldKey.COUNT, drops.size.toString())),
                    )
                }
                persistCachedState(userId)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logDiagnostics {
                    event(
                    category = DiagnosticsCategory.DROPS,
                    severity = DiagnosticsSeverity.ERROR,
                    transport = DiagnosticsTransport.LOCAL,
                    operation = "DropsRepository",
                    event = "inventory_refresh_failed",
                    code = "refresh_failed",
                    )
                }
                _inventory.value = _inventory.value.copy(
                    refreshing = false,
                    error = error,
                    authenticated = true,
                )
            } finally {
                // A timeout or lifecycle cancellation can interrupt the request before the
                // normal success/error state is written. Never leave the UI stuck loading.
                if (_inventory.value.refreshing) {
                    _inventory.value = _inventory.value.copy(refreshing = false)
                }
            }
            _inventory.value
        }

    override suspend fun refreshDashboard(force: Boolean): List<TwitchDropCampaign> =
        dashboardRefreshMutex.withLock {
            val headers = TwitchApiHelper.getGQLHeaders(context, true)
            if (headers[C.HEADER_TOKEN].isNullOrBlank()) {
                clearUnauthenticatedState()
                return@withLock emptyList()
            }
            val userId = currentUserId()
            loadCachedState(userId)
            val now = SystemClock.elapsedRealtime()
            if (!force &&
                dashboardLoaded &&
                now - lastDashboardRefreshElapsed < INVENTORY_CACHE_MILLIS
            ) {
                return@withLock _dashboard.value
            }
            try {
                val body = graphQLRepository.loadDropsDashboard(
                    context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP),
                    headers,
                )
                GqlDropsParser.parseDashboard(body)
                    ?.also {
                        logDiagnostics {
                            event(
                            category = DiagnosticsCategory.DROPS,
                            transport = DiagnosticsTransport.LOCAL,
                            operation = "DropsRepository",
                            event = "dashboard_updated",
                            fields = listOf(DiagnosticsField(DiagnosticsFieldKey.COUNT, it.size.toString())),
                            )
                        }
                        _dashboard.value = it
                        _dashboardError.value = null
                        dashboardLoaded = true
                        lastDashboardRefreshElapsed = SystemClock.elapsedRealtime()
                        persistCachedState(userId)
                    }
                    ?: error("Twitch Drops dashboard response changed or failed")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                logDiagnostics {
                    event(
                        category = DiagnosticsCategory.DROPS,
                        severity = DiagnosticsSeverity.ERROR,
                        transport = DiagnosticsTransport.LOCAL,
                        operation = "DropsRepository",
                        event = "dashboard_refresh_failed",
                        code = "refresh_failed",
                    )
                }
                _dashboardError.value = error
                _dashboard.value
            }
        }

    override suspend fun loadCampaignDetails(campaignId: String): TwitchDropCampaign? {
        if (campaignId.isBlank()) return null

        val account = currentCampaignDetailsAccount() ?: return null
        val headers = TwitchApiHelper.getGQLHeaders(context, true)
        if (headers[C.HEADER_TOKEN].isNullOrBlank() || currentCampaignDetailsAccount() != account) return null

        val details = campaignDetails.get(CampaignDetailsCacheKey(account.userId, campaignId)) {
            try {
                val body = graphQLRepository.loadDropCampaignDetails(
                    context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP),
                    headers,
                    account.login,
                    campaignId,
                )
                if (currentCampaignDetailsAccount() == account) {
                    GqlDropsParser.parseCampaignDetails(body, campaignId)
                } else {
                    null
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }
        return details?.takeIf { currentCampaignDetailsAccount() == account }
    }

    suspend fun refreshChannelDropCatalog(
        channelId: String?,
        force: Boolean = false,
    ): List<TwitchChannelDropCampaign>? {
        val id = channelId?.takeIf { it.isNotBlank() } ?: return null
        val headers = TwitchApiHelper.getGQLHeaders(context, true)
        if (headers[C.HEADER_TOKEN].isNullOrBlank()) return null

        val cacheKey = channelCacheKey(id)
        val networkLibrary = context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP)
        return channelDropCatalog.get(cacheKey, force) {
            val body = try {
                graphQLRepository.loadAvailableDrops(networkLibrary, headers, id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Unable to load channel Drops (${error::class.simpleName})")
                return@get null
            }
            if (body.contains("PersistedQueryNotFound", ignoreCase = true) ||
                body.contains("Persisted query not found", ignoreCase = true)
            ) {
                Log.w(TAG, "Twitch AvailableDrops persisted query was not found")
            }
            val result = GqlDropsParser.parseAvailableDrops(body)
            if (result != null) {
                logDiagnostics {
                    event(
                        category = DiagnosticsCategory.DROPS,
                        transport = DiagnosticsTransport.LOCAL,
                        operation = "DropsRepository",
                        event = "channel_catalog_updated",
                        fields = listOf(
                            DiagnosticsField(DiagnosticsFieldKey.CHANNEL_ID, id),
                            DiagnosticsField(DiagnosticsFieldKey.COUNT, result.sumOf { it.drops.size }.toString()),
                        ),
                    )
                }
            } else {
                logDiagnostics {
                    event(
                        category = DiagnosticsCategory.DROPS,
                        severity = DiagnosticsSeverity.ERROR,
                        transport = DiagnosticsTransport.LOCAL,
                        operation = "DropsRepository",
                        event = "channel_catalog_parse_failed",
                        code = "schema_changed",
                    )
                }
                Log.w(TAG, "Twitch AvailableDrops response schema changed")
            }
            result
        }
    }

    private suspend fun refreshRewardDropCampaigns(force: Boolean = false): List<TwitchChannelDropCampaign> {
        val headers = TwitchApiHelper.getGQLHeaders(context, true)
        if (headers[C.HEADER_TOKEN].isNullOrBlank()) return emptyList()
        val key = currentUserId() ?: "viewer"
        val networkLibrary = context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP)
        return rewardDropCatalog.get(key, force) {
            try {
                val body = graphQLRepository.executeRawOperation(
                    networkLibrary = networkLibrary,
                    headers = headers,
                    operationName = "ViewerDropsDashboard",
                    query = CHAT_IDENTITY_CAMPAIGNS_QUERY,
                    variables = buildJsonObject {
                        put("fetchRewardCampaigns", true)
                    },
                ).toString()
                GqlDropsParser.parseRewardCampaigns(body)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Unable to load reward Drop campaigns (${error::class.simpleName})")
                null
            }
        } ?: emptyList()
    }

    suspend fun refreshStreamDropsSheetCatalog(
        channelId: String?,
        channelGameId: String? = null,
        force: Boolean = false,
    ): List<TwitchChannelDropCampaign>? {
        val available = refreshChannelDropCatalog(channelId, force = force)
            ?.mapNotNull { campaign ->
                val watchDrops = campaign.drops.filter { !it.isSubscriptionDrop }
                if (campaign.drops.isNotEmpty() && watchDrops.isEmpty()) null else campaign.copy(drops = watchDrops)
            }
            ?: return null
        val normalizedGameId = channelGameId?.takeIf { it.isNotBlank() } ?: return available
        val matchingRewards = refreshRewardDropCampaigns(force = force)
            .filter { campaign -> channelCampaignMatchesGame(campaign, normalizedGameId) }
            .mapNotNull { campaign ->
                val watchDrops = campaign.drops.filter { !it.isSubscriptionDrop }
                if (campaign.drops.isNotEmpty() && watchDrops.isEmpty()) null else campaign.copy(drops = watchDrops)
            }
        if (matchingRewards.isEmpty()) return available
        return (available + matchingRewards).distinctBy(TwitchChannelDropCampaign::id)
    }

    suspend fun refreshChannelDropsSummary(
        channelId: String?,
        currentSession: CurrentDropSessionResult? = null,
        currentSessionKey: String? = null,
        isSessionCurrent: () -> Boolean = { true },
        channelGameId: String? = null,
        completedRewardIds: Set<String> = emptySet(),
    ): ChannelDropsSummary {
        val id = channelId?.takeIf { it.isNotBlank() } ?: return ChannelDropsSummary()
        val headers = TwitchApiHelper.getGQLHeaders(context, true)
        if (headers[C.HEADER_TOKEN].isNullOrBlank()) return ChannelDropsSummary()

        val cacheKey = channelCacheKey(id)
        val normalizedGameId = channelGameId?.takeIf { it.isNotBlank() }
        val previousGameId = if (normalizedGameId != null) channelLastGameId.put(cacheKey, normalizedGameId) else null
        val gameSwitched = previousGameId != null && normalizedGameId != null && previousGameId != normalizedGameId
        val emptyFetchedAt = channelEmptyCatalogAt[cacheKey]
        val emptyCatalogStale = emptyFetchedAt != null &&
            (SystemClock.elapsedRealtime() - emptyFetchedAt) >= CHANNEL_EMPTY_CATALOG_RETRY_MILLIS

        var available = refreshChannelDropCatalog(id, force = gameSwitched || emptyCatalogStale)
            ?: throw IOException("Channel Drops are temporarily unavailable")
        if (available.isEmpty()) {
            channelEmptyCatalogAt[cacheKey] = SystemClock.elapsedRealtime()
        } else {
            channelEmptyCatalogAt.remove(cacheKey)
        }

        val rewardCampaigns = refreshRewardDropCampaigns(force = gameSwitched)
        val combinedCatalog = (available + rewardCampaigns).distinctBy(TwitchChannelDropCampaign::id)
        val matchingGameCampaigns = combinedCatalog.filter { campaign ->
            channelCampaignMatchesGame(campaign, normalizedGameId)
        }
        val catalogWatchEntries = matchingGameCampaigns.flatMap { campaign ->
            campaign.drops.filter(TwitchChannelDrop::isWatchTimeDrop).map { campaign to it }
        }

        if (catalogWatchEntries.isEmpty()) {
            val mismatchGame = if (normalizedGameId != null) {
                available.firstOrNull { campaign ->
                    !campaign.gameName.isNullOrBlank() &&
                        campaign.drops.any(TwitchChannelDrop::isWatchTimeDrop)
                }?.gameName
            } else {
                null
            }
            return ChannelDropsSummary(categoryMismatchGameName = mismatchGame)
        }

        val effectiveSession = currentSession.takeIf { currentSession == null || isSessionCurrent() }
        val sessionProgress = (effectiveSession as? CurrentDropSessionResult.Present)?.progress

        val invState = inventory.value
        val inventoryById = invState.drops.associateBy { it.id }
        val completedRewardDrops = invState.completedRewardDrops
        val mergedCompletedRewardIds = completedRewardIds + invState.completedRewardCampaignIds
        val dashboardByDropId = _dashboard.value.flatMap { camp ->
            camp.drops.map { it.id to (camp to it) }
        }.toMap()

        var builtDrops = catalogWatchEntries
            .distinctBy { (_, drop) -> drop.id }
            .map { (campaign, catalogDrop) ->
                val inv = inventoryById[catalogDrop.id]
                val completedReward = completedRewardDrops[catalogDrop.id]
                    ?: completedRewardDrops[campaign.id]
                val dashPair = dashboardByDropId[catalogDrop.id]
                val benefit = catalogDrop.benefits.firstOrNull()
                    ?: inv?.benefits?.firstOrNull()
                    ?: dashPair?.second?.benefits?.firstOrNull()
                    ?: completedReward?.benefits?.firstOrNull()
                val requiredMinutes = catalogDrop.requiredMinutesWatched.takeIf { it > 0 }
                    ?: inv?.requiredMinutesWatched
                    ?: 0
                val sessionMinutes = if (sessionProgress?.dropId == catalogDrop.id) {
                    clampMinutesWatched(sessionProgress.currentMinutesWatched, requiredMinutes)
                } else {
                    0
                }
                val isClaimed = (inv?.isClaimed == true) ||
                    (catalogDrop.id in claimedDropIds) ||
                    (campaign.isRewardCampaign && (campaign.id in mergedCompletedRewardIds || catalogDrop.id in mergedCompletedRewardIds))
                val baseMinutes = clampMinutesWatched(
                    maxOf(inv?.currentMinutesWatched ?: 0, sessionMinutes),
                    requiredMinutes,
                )
                val finalMinutes = if (isClaimed && requiredMinutes > 0) requiredMinutes else baseMinutes
                val requiredDays = catalogDrop.requiredDays
                    ?: campaign.requiredDays
                    ?: inv?.requiredDays
                    ?: badgeLibraryRepository?.repeatTimesFor(
                        campaign.name,
                        campaign.localizedTitle,
                        catalogDrop.name,
                        benefit?.name,
                    )
                TwitchDrop(
                    id = catalogDrop.id,
                    campaignId = campaign.id,
                    campaignName = campaign.name ?: campaign.localizedTitle ?: inv?.campaignName ?: dashPair?.first?.name,
                    gameName = campaign.gameName ?: inv?.gameName ?: dashPair?.first?.gameName,
                    name = catalogDrop.name ?: inv?.name ?: completedReward?.name,
                    rewardName = benefit?.name ?: inv?.rewardName ?: completedReward?.rewardName,
                    imageUrl = benefit?.imageUrl ?: inv?.imageUrl ?: completedReward?.imageUrl ?: campaign.imageUrl ?: dashPair?.first?.imageUrl,
                    dropInstanceId = if (isClaimed) null else inv?.dropInstanceId,
                    sessionOnly = inv == null,
                    currentMinutesWatched = finalMinutes,
                    requiredMinutesWatched = requiredMinutes,
                    isClaimed = isClaimed,
                    benefits = catalogDrop.benefits.ifEmpty { inv?.benefits.orEmpty().ifEmpty { dashPair?.second?.benefits.orEmpty() } },
                    campaignStartTime = campaign.startTime ?: inv?.campaignStartTime ?: dashPair?.first?.startTime,
                    campaignEndTime = campaign.endTime ?: inv?.campaignEndTime ?: dashPair?.first?.endTime,
                    imageSource = inv?.imageSource ?: TwitchDropImageSource.ORIGINAL,
                    isRewardCampaign = campaign.isRewardCampaign,
                    dropStartTime = catalogDrop.startTime ?: dashPair?.second?.startTime ?: inv?.dropStartTime,
                    dropEndTime = catalogDrop.endTime ?: dashPair?.second?.endTime ?: inv?.dropEndTime,
                    dayIndex = catalogDrop.dayIndex ?: inv?.dayIndex ?: dashPair?.second?.dayIndex,
                    requiredSubs = catalogDrop.requiredSubs,
                    isAccountConnected = inv?.isAccountConnected
                        ?: dashPair?.first?.isAccountConnected
                        ?: campaign.isAccountConnected,
                    accountLinkUrl = inv?.accountLinkUrl
                        ?: dashPair?.first?.accountLinkUrl
                        ?: campaign.accountLinkUrl,
                    hasPreconditionsMet = inv?.hasPreconditionsMet
                        ?: dashPair?.second?.hasPreconditionsMet
                        ?: catalogDrop.hasPreconditionsMet,
                    preconditionDropNames = inv?.preconditionDropNames?.takeIf { it.isNotEmpty() }
                        ?: dashPair?.second?.preconditionDropNames?.takeIf { it.isNotEmpty() }
                        ?: catalogDrop.preconditionDropNames,
                    earnInstructions = inv?.earnInstructions
                        ?: dashPair?.first?.earnInstructions
                        ?: campaign.earnInstructions,
                    requiredDays = requiredDays,
                    earnedDays = inv?.earnedDays ?: completedReward?.earnedDays,
                    awardedAt = inv?.awardedAt ?: completedReward?.awardedAt,
                )
            }
            .sortedWith(
                compareBy<TwitchDrop> { if (it.isRewardCampaign) 1 else 0 }
                    .thenBy { it.dayIndex ?: Int.MAX_VALUE }
                    .thenBy { it.requiredMinutesWatched }
                    .thenBy { it.name.orEmpty() },
            )

        // Reconcile once if CurrentDropSessionContext reports a drop missing from matching catalog.
        if (sessionProgress != null && builtDrops.none { it.id == sessionProgress.dropId }) {
            val reconciliationKey = "${channelCacheKey(id)}:${sessionProgress.dropId}"
            val sessionKey = currentSessionKey.orEmpty()
            var shouldReconcile = false
            channelCatalogReconcileAttempts.compute(reconciliationKey) { _, prev ->
                if (prev == sessionKey) prev else {
                    shouldReconcile = true
                    sessionKey
                }
            }
            if (shouldReconcile) {
                refreshChannelDropCatalog(id, force = true)?.let { refreshed ->
                    val refreshedCampaigns = refreshed.filter { channelCampaignMatchesGame(it, normalizedGameId) }
                    val extra = refreshedCampaigns.flatMap { c ->
                        c.drops.filter { it.id == sessionProgress.dropId && it.isWatchTimeDrop }.map { c to it }
                    }.firstOrNull()
                    if (extra != null) {
                        val (campaign, catalogDrop) = extra
                        val benefit = catalogDrop.benefits.firstOrNull()
                        val requiredDays = catalogDrop.requiredDays
                            ?: campaign.requiredDays
                            ?: badgeLibraryRepository?.repeatTimesFor(
                                campaign.name,
                                campaign.localizedTitle,
                                catalogDrop.name,
                                benefit?.name,
                            )
                        builtDrops = (builtDrops + TwitchDrop(
                            id = catalogDrop.id,
                            campaignId = campaign.id,
                            campaignName = campaign.name ?: campaign.localizedTitle,
                            gameName = campaign.gameName,
                            name = catalogDrop.name,
                            rewardName = benefit?.name,
                            imageUrl = benefit?.imageUrl ?: campaign.imageUrl,
                            dropInstanceId = null,
                            sessionOnly = true,
                            currentMinutesWatched = clampMinutesWatched(
                                sessionProgress.currentMinutesWatched,
                                catalogDrop.requiredMinutesWatched,
                            ),
                            requiredMinutesWatched = catalogDrop.requiredMinutesWatched,
                            isClaimed = false,
                            benefits = catalogDrop.benefits,
                            campaignStartTime = campaign.startTime,
                            campaignEndTime = campaign.endTime,
                            imageSource = TwitchDropImageSource.ORIGINAL,
                            isRewardCampaign = campaign.isRewardCampaign,
                            dropStartTime = catalogDrop.startTime,
                            dropEndTime = catalogDrop.endTime,
                            dayIndex = catalogDrop.dayIndex,
                            requiredSubs = catalogDrop.requiredSubs,
                            isAccountConnected = campaign.isAccountConnected,
                            accountLinkUrl = campaign.accountLinkUrl,
                            hasPreconditionsMet = catalogDrop.hasPreconditionsMet,
                            preconditionDropNames = catalogDrop.preconditionDropNames,
                            earnInstructions = campaign.earnInstructions,
                            requiredDays = requiredDays,
                        )).sortedWith(
                            compareBy<TwitchDrop> { if (it.isRewardCampaign) 1 else 0 }
                                .thenBy { it.dayIndex ?: Int.MAX_VALUE }
                                .thenBy { it.requiredMinutesWatched }
                                .thenBy { it.name.orEmpty() },
                        )
                    }
                }
            }
        }

        val totalWatch = builtDrops.size
        val claimedCount = builtDrops.count { it.isClaimed }
        val allClaimed = totalWatch > 0 && claimedCount >= totalWatch
        val nowInstant = java.time.Instant.now()
        val unClaimed = builtDrops.filter { !it.isClaimed }
        val activeUnClaimed = unClaimed.filter { drop ->
            val start = drop.dropStartTime?.let { runCatching { java.time.Instant.parse(it) }.getOrNull() }
            val end = drop.dropEndTime?.let { runCatching { java.time.Instant.parse(it) }.getOrNull() }
            (start == null || !start.isAfter(nowInstant)) && (end == null || end.isAfter(nowInstant))
        }.ifEmpty { unClaimed }
        val activeDrop = builtDrops.firstOrNull { it.isClaimable }
            ?: activeUnClaimed.sortedWith(
                compareBy<TwitchDrop> { if (it.isRewardCampaign) 1 else 0 }
                    .thenBy { if (it.hasPreconditionsMet) 0 else 1 }
                    .thenByDescending { it.currentMinutesWatched }
                    .thenBy { it.requiredMinutesWatched },
            ).firstOrNull()
        val tierDrops = activeDrop?.campaignId?.let { cid ->
            builtDrops.filter { it.campaignId == cid }
        }.orEmpty().ifEmpty { builtDrops }
        val tierTotal = tierDrops.size
        val tierIdx = if (activeDrop != null) (tierDrops.indexOfFirst { it.id == activeDrop.id } + 1).coerceAtLeast(1) else tierTotal
        return ChannelDropsSummary(
            drops = builtDrops,
            totalWatchDrops = totalWatch,
            claimedWatchDrops = claimedCount,
            allChannelDropsClaimed = allClaimed,
            categoryMismatchGameName = null,
            activeCampaignEndTime = activeDrop?.dropEndTime ?: activeDrop?.campaignEndTime ?: matchingGameCampaigns.firstOrNull()?.endTime,
            tierIndex = tierIdx,
            tierTotal = tierTotal,
        )
    }

    suspend fun refreshChannelDrops(
        channelId: String?,
        currentSession: CurrentDropSessionResult? = null,
        currentSessionKey: String? = null,
        isSessionCurrent: () -> Boolean = { true },
        channelGameId: String? = null,
    ): List<TwitchDrop> {
        val id = channelId?.takeIf { it.isNotBlank() } ?: return emptyList()
        val gameId = channelGameId?.takeIf { it.isNotBlank() } ?: return emptyList()
        val headers = TwitchApiHelper.getGQLHeaders(context, true)
        if (headers[C.HEADER_TOKEN].isNullOrBlank()) return emptyList()

        var available = refreshChannelDropCatalog(id)
            ?: throw IOException("Channel Drops are temporarily unavailable")
        val matchingGameCampaigns = available.filter { campaign -> channelCampaignMatchesGame(campaign, gameId) }
        val availableIds = matchingGameCampaigns
            .flatMap { campaign -> campaign.drops.filter(TwitchChannelDrop::isWatchTimeDrop) }
            .mapTo(mutableSetOf(), TwitchChannelDrop::id)
        val effectiveSession = currentSession.takeIf { currentSession == null || isSessionCurrent() }
        val sessionProgress = (effectiveSession as? CurrentDropSessionResult.Present)?.progress
        // CurrentDropSessionContext is account scoped: Twitch ignores its channel variables.
        // Use it only to update a drop the channel catalog independently confirms as a
        // watch-time drop. Never let a session ID expand the channel's eligible drops.
        val projected = projectDropsForChannel(inventory.value.drops, availableIds)
        val progress = sessionProgress ?: return projected
        val inventoryDrop = projected.firstOrNull { it.id == progress.dropId }
        if (inventoryDrop != null) {
            if (!isSessionCurrent()) return projected
            return projected.map { drop ->
                if (drop.id == progress.dropId) {
                    drop.copy(
                        currentMinutesWatched = clampMinutesWatched(
                            maxOf(drop.currentMinutesWatched, progress.currentMinutesWatched),
                            drop.requiredMinutesWatched,
                        ),
                    )
                } else {
                    drop
                }
            }
        }

        fun matchingCatalogDrops(campaigns: List<TwitchChannelDropCampaign>): List<Pair<TwitchChannelDropCampaign, TwitchChannelDrop>> =
            campaigns.flatMap { campaign ->
                campaign.drops
                    .filter { it.id == progress.dropId && it.isWatchTimeDrop }
                    .map { campaign to it }
            }

        var catalogMatches = matchingCatalogDrops(matchingGameCampaigns)
        val reconciliationKey = "${channelCacheKey(id)}:${progress.dropId}"
        val sessionKey = currentSessionKey.orEmpty()
        var shouldReconcileCatalog = false
        if (catalogMatches.isEmpty()) {
            channelCatalogReconcileAttempts.compute(reconciliationKey) { _, previousSession ->
                if (previousSession == sessionKey) {
                    previousSession
                } else {
                    shouldReconcileCatalog = true
                    sessionKey
                }
            }
        }
        if (shouldReconcileCatalog) {
            logDiagnostics {
                event(
                    category = DiagnosticsCategory.DROPS,
                    transport = DiagnosticsTransport.LOCAL,
                    operation = "DropsRepository",
                    event = "session_drop_catalog_refreshed",
                    fields = listOf(
                        DiagnosticsField(DiagnosticsFieldKey.CHANNEL_ID, id),
                        DiagnosticsField(DiagnosticsFieldKey.DROP_ID, progress.dropId),
                    ),
                )
            }
            refreshChannelDropCatalog(id, force = true)?.let { refreshed ->
                available = refreshed
                catalogMatches = matchingCatalogDrops(refreshed.filter { campaign -> channelCampaignMatchesGame(campaign, gameId) })
            }
        }

        if (!isSessionCurrent()) return projected

        if (catalogMatches.isEmpty()) {
            logDiagnostics {
                event(
                    category = DiagnosticsCategory.DROPS,
                    transport = DiagnosticsTransport.LOCAL,
                    operation = "DropsRepository",
                    event = "session_drop_unmatched",
                    fields = listOf(
                        DiagnosticsField(DiagnosticsFieldKey.CHANNEL_ID, id),
                        DiagnosticsField(DiagnosticsFieldKey.DROP_ID, progress.dropId),
                        DiagnosticsField(DiagnosticsFieldKey.COUNT, available.sumOf { it.drops.size }.toString()),
                    ),
                )
            }
            return projected
        }

        val distinctMatches = catalogMatches.distinct()
        if (distinctMatches.size != 1) {
            logDiagnostics {
                event(
                    category = DiagnosticsCategory.DROPS,
                    severity = DiagnosticsSeverity.WARN,
                    transport = DiagnosticsTransport.LOCAL,
                    operation = "DropsRepository",
                    event = "session_drop_ambiguous",
                    fields = listOf(
                        DiagnosticsField(DiagnosticsFieldKey.CHANNEL_ID, id),
                        DiagnosticsField(DiagnosticsFieldKey.DROP_ID, progress.dropId),
                        DiagnosticsField(DiagnosticsFieldKey.COUNT, distinctMatches.size.toString()),
                    ),
                )
            }
            return projected
        }

        val (campaign, catalogDrop) = distinctMatches.single()
        val benefit = catalogDrop.benefits.firstOrNull()
        if (progress.requiredMinutesWatched != null &&
            progress.requiredMinutesWatched != catalogDrop.requiredMinutesWatched
        ) {
            logDiagnostics {
                event(
                    category = DiagnosticsCategory.DROPS,
                    severity = DiagnosticsSeverity.WARN,
                    transport = DiagnosticsTransport.LOCAL,
                    operation = "DropsRepository",
                    event = "session_drop_requirement_mismatch",
                    fields = listOf(
                        DiagnosticsField(DiagnosticsFieldKey.DROP_ID, progress.dropId),
                        DiagnosticsField(
                            DiagnosticsFieldKey.PROGRESS,
                            "${progress.currentMinutesWatched}/${progress.requiredMinutesWatched}",
                        ),
                        DiagnosticsField(DiagnosticsFieldKey.COUNT, catalogDrop.requiredMinutesWatched.toString()),
                    ),
                )
            }
        }
        val sessionDrop = TwitchDrop(
            id = catalogDrop.id,
            campaignId = campaign.id,
            campaignName = campaign.name ?: campaign.localizedTitle,
            gameName = campaign.gameName,
            name = catalogDrop.name,
            rewardName = benefit?.name,
            imageUrl = benefit?.imageUrl ?: campaign.imageUrl,
            dropInstanceId = null,
            sessionOnly = true,
            currentMinutesWatched = clampMinutesWatched(
                progress.currentMinutesWatched,
                catalogDrop.requiredMinutesWatched,
            ),
            requiredMinutesWatched = catalogDrop.requiredMinutesWatched,
            isClaimed = false,
            benefits = catalogDrop.benefits,
            campaignStartTime = campaign.startTime,
            campaignEndTime = campaign.endTime,
            imageSource = TwitchDropImageSource.ORIGINAL,
            isRewardCampaign = campaign.isRewardCampaign,
            dropStartTime = catalogDrop.startTime,
            dropEndTime = catalogDrop.endTime,
            dayIndex = catalogDrop.dayIndex,
            requiredSubs = catalogDrop.requiredSubs,
            isAccountConnected = campaign.isAccountConnected,
            accountLinkUrl = campaign.accountLinkUrl,
            hasPreconditionsMet = catalogDrop.hasPreconditionsMet,
            preconditionDropNames = catalogDrop.preconditionDropNames,
            earnInstructions = campaign.earnInstructions,
            requiredDays = catalogDrop.requiredDays ?: campaign.requiredDays ?: badgeLibraryRepository?.repeatTimesFor(
                campaign.name,
                campaign.localizedTitle,
                catalogDrop.name,
                benefit?.name,
            ),
        )
        logDiagnostics {
            event(
                category = DiagnosticsCategory.DROPS,
                transport = DiagnosticsTransport.LOCAL,
                operation = "DropsRepository",
                event = "session_drop_projected",
                fields = listOf(
                    DiagnosticsField(DiagnosticsFieldKey.CHANNEL_ID, id),
                    DiagnosticsField(DiagnosticsFieldKey.DROP_ID, progress.dropId),
                    DiagnosticsField(
                        DiagnosticsFieldKey.PROGRESS,
                        "${progress.currentMinutesWatched}/${catalogDrop.requiredMinutesWatched}",
                    ),
                ),
            )
        }
        return projected + sessionDrop
    }

    suspend fun refreshCurrentDropProgress(
        channelId: String?,
    ): CurrentDropSessionResult {
        val id = channelId?.takeIf { it.isNotBlank() }
            ?: return CurrentDropSessionResult.Unavailable(
                CurrentDropSessionResult.Unavailable.Reason.QUERY_FAILED,
            )
        val headers = TwitchApiHelper.getGQLHeaders(context, true)
        if (headers[C.HEADER_TOKEN].isNullOrBlank()) {
            return CurrentDropSessionResult.Unavailable(
                CurrentDropSessionResult.Unavailable.Reason.QUERY_FAILED,
            )
        }

        logCurrentDropSessionEvent("current_session_poll", id)
        val result = try {
            val body = channelDropSemaphore.withPermit {
                graphQLRepository.loadCurrentDrop(
                    networkLibrary = context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP),
                    headers = headers,
                    channelId = id,
                )
            }
            GqlDropsParser.parseCurrentDropSession(body)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            CurrentDropSessionResult.Unavailable(
                CurrentDropSessionResult.Unavailable.Reason.QUERY_FAILED,
            )
        }
        when (result) {
            is CurrentDropSessionResult.Present -> logDiagnostics {
                event(
                    category = DiagnosticsCategory.PROGRESSION,
                    transport = DiagnosticsTransport.LOCAL,
                    operation = "DropsRepository",
                    event = "current_session_present",
                    fields = listOf(
                        DiagnosticsField(DiagnosticsFieldKey.CHANNEL_ID, id),
                        DiagnosticsField(DiagnosticsFieldKey.DROP_ID, result.progress.dropId),
                        DiagnosticsField(
                            DiagnosticsFieldKey.PROGRESS,
                            "${result.progress.currentMinutesWatched}/${result.progress.requiredMinutesWatched ?: "?"}",
                        ),
                    ),
                )
            }
            CurrentDropSessionResult.None -> logCurrentDropSessionEvent("current_session_none", id)
            is CurrentDropSessionResult.Unavailable -> logDiagnostics {
                event(
                    category = DiagnosticsCategory.PROGRESSION,
                    severity = DiagnosticsSeverity.WARN,
                    transport = DiagnosticsTransport.LOCAL,
                    operation = "DropsRepository",
                    event = if (result.reason == CurrentDropSessionResult.Unavailable.Reason.SCHEMA_CHANGED) {
                        "current_session_schema_failed"
                    } else {
                        "current_session_request_failed"
                    },
                    code = result.reason.name.lowercase(),
                    fields = listOf(DiagnosticsField(DiagnosticsFieldKey.CHANNEL_ID, id)),
                )
            }
        }
        return result
    }

    suspend fun applyDropProgress(
        update: DropProgressUpdate,
        expectedUserId: String? = currentUserId(),
        isStillCurrent: () -> Boolean = { true },
    ): Boolean = progressMutex.withLock {
        if (currentUserId() != expectedUserId || !isStillCurrent()) return@withLock false
        val current = _inventory.value
        var changed = false
        val drops = current.drops.map { drop ->
            if (drop.id != update.dropId) {
                drop
            } else {
                val requiredMinutes = drop.requiredMinutesWatched.takeIf { it > 0 }
                    ?: update.requiredMinutesWatched
                    ?: drop.requiredMinutesWatched
                val currentMinutes = clampMinutesWatched(
                    maxOf(drop.currentMinutesWatched, update.currentMinutesWatched),
                    requiredMinutes,
                )
                if (currentMinutes != drop.currentMinutesWatched ||
                    requiredMinutes != drop.requiredMinutesWatched
                ) {
                    changed = true
                    drop.copy(
                        currentMinutesWatched = currentMinutes,
                        requiredMinutesWatched = requiredMinutes,
                    )
                } else {
                    drop
                }
            }
        }
        if (changed) {
            if (currentUserId() != expectedUserId || !isStillCurrent()) return@withLock false
            logDiagnostics {
                event(
                category = DiagnosticsCategory.PROGRESSION,
                transport = DiagnosticsTransport.LOCAL,
                operation = "DropsRepository",
                event = "progress_applied",
                fields = listOf(
                    DiagnosticsField(DiagnosticsFieldKey.DROP_ID, update.dropId),
                    DiagnosticsField(
                        DiagnosticsFieldKey.PROGRESS,
                        "${update.currentMinutesWatched}/${update.requiredMinutesWatched ?: "?"}",
                    ),
                ),
                )
            }
            // Session progress does not validate the Inventory claim identifiers or
            // claimed state, so it must not clear an Inventory refresh failure.
            _inventory.value = current.copy(drops = drops)
            persistCachedState(expectedUserId)
        }
        changed
    }

    override suspend fun claim(drop: TwitchDrop): Boolean {
        val success = claimMutex.withLock { claimWithoutReconciliation(drop) }
        if (success) refreshInventory(force = true)
        return success
    }

    private suspend fun claimWithoutReconciliation(drop: TwitchDrop): Boolean {
        if (!drop.isClaimable) return false
        val claimId = drop.dropInstanceId?.takeIf { it.isNotBlank() }
            ?: return false
        if (claimId in completedClaims) {
            removeClaimedDrop(claimId)
            return true
        }

        val headers = TwitchApiHelper.getGQLHeaders(context, true)
        if (headers[C.HEADER_TOKEN].isNullOrBlank()) return false
        logDiagnostics {
            event(
            category = DiagnosticsCategory.DROPS,
            transport = DiagnosticsTransport.LOCAL,
            operation = "DropsRepository",
            event = "claim_request",
            fields = listOf(DiagnosticsField(DiagnosticsFieldKey.DROP_ID, drop.id)),
            )
        }
        val body = graphQLRepository.claimDrop(
            context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP),
            headers,
            claimId,
        )
        val success = GqlDropsParser.claimSucceeded(body)
        if (success) {
            completedClaims += claimId
            claimedDropIds += drop.id
            removeClaimedDrop(claimId)
        }
        logDiagnostics {
            event(
            category = DiagnosticsCategory.DROPS,
            severity = if (success) DiagnosticsSeverity.INFO else DiagnosticsSeverity.WARN,
            transport = DiagnosticsTransport.LOCAL,
            operation = "DropsRepository",
            event = "claim_result",
            code = if (success) "success" else "claim_failed",
            fields = listOf(
                DiagnosticsField(DiagnosticsFieldKey.DROP_ID, drop.id),
                DiagnosticsField(DiagnosticsFieldKey.CLAIMED, success.toString()),
            ),
            )
        }
        return success
    }

    suspend fun autoClaimCompletedDrops(maxClaims: Int = MAX_AUTO_CLAIMS): Int {
        val snapshot = inventory.value.drops.filter(TwitchDrop::isClaimable).take(maxClaims)
        val claimed = claimMutex.withLock {
            var count = 0
            for (drop in snapshot) {
                if (claimWithoutReconciliation(drop)) count++
            }
            count
        }
        if (claimed > 0) refreshInventory(force = true)
        logDiagnostics {
            event(
            category = DiagnosticsCategory.DROPS,
            transport = DiagnosticsTransport.LOCAL,
            operation = "DropsRepository",
            event = "auto_claim_completed",
            fields = listOf(DiagnosticsField(DiagnosticsFieldKey.COUNT, claimed.toString())),
            )
        }
        return claimed
    }

    override suspend fun autoClaimCompletedDropsIfEnabled(): Int =
        autoClaimCompletedDropsIfEnabled(MAX_AUTO_CLAIMS)

    private suspend fun autoClaimCompletedDropsIfEnabled(maxClaims: Int): Int {
        val current = inventory.value
        if (!context.prefs().getBoolean(C.CHAT_DROPS_AUTO_CLAIM, false) ||
            !current.authenticated ||
            !current.loaded ||
            current.error != null
        ) {
            return 0
        }
        return autoClaimCompletedDrops(maxClaims)
    }

    private suspend fun removeClaimedDrop(claimId: String) {
        val current = _inventory.value
        val updated = current.drops.filterNot { it.dropInstanceId == claimId }
        if (updated != current.drops) {
            _inventory.value = current.copy(drops = updated, error = null)
            persistCachedState(currentUserId())
        }
    }

    private suspend fun loadCachedState(userId: String?) {
        if (userId.isNullOrBlank()) return
        cacheMutex.withLock {
            if (!dropsCacheMustReload(cacheAccountId, userId)) return@withLock
            cacheAccountId = userId
            claimedDropIds.clear()
            channelLastGameId.clear()
            channelEmptyCatalogAt.clear()
            channelCatalogReconcileAttempts.clear()
            val cached = runCatching { metadataCache.readDrops(userId) }.getOrNull()
            _inventory.value = if (cached == null) {
                DropsInventoryState(authenticated = true)
            } else {
                val restoredDrops = cached.drops
                    .filterNot(TwitchDrop::isSubscriptionDrop)
                    .map {
                        it.copy(
                            dropInstanceId = null,
                            currentMinutesWatched = clampMinutesWatched(
                                it.currentMinutesWatched,
                                it.requiredMinutesWatched,
                            ),
                        )
                    }
                val restoredEvents = cached.gameEventDrops
                    .filterNot(TwitchDrop::isSubscriptionDrop)
                    .map { it.copy(dropInstanceId = null) }
                val restoredRewardDrops = cached.completedRewardDrops
                    .filterNot(TwitchDrop::isSubscriptionDrop)
                    .map { it.copy(dropInstanceId = null) }
                    .associateBy { it.id }
                badgeLibraryRepository?.reapplyOwnershipState(cached.completedRewardCampaignIds)
                DropsInventoryState(
                    drops = restoredDrops,
                    gameEventDrops = restoredEvents,
                    completedRewardCampaignIds = cached.completedRewardCampaignIds,
                    completedRewardDrops = restoredRewardDrops,
                    loaded = true,
                    authenticated = true,
                )
            }
            _dashboard.value = cached?.campaigns.orEmpty()
            dashboardLoaded = false
            lastInventoryRefreshElapsed = 0L
            lastDashboardRefreshElapsed = 0L
        }
    }

    private suspend fun clearUnauthenticatedState() {
        cacheMutex.withLock {
            cacheAccountId = null
            _inventory.value = DropsInventoryState()
            _dashboard.value = emptyList()
            _dashboardError.value = null
            dashboardLoaded = false
            channelDropCatalog.clear()
            rewardDropCatalog.clear()
            claimedDropIds.clear()
            channelLastGameId.clear()
            channelEmptyCatalogAt.clear()
            campaignDetails.clear()
            channelCatalogReconcileAttempts.clear()
            lastInventoryRefreshElapsed = 0L
            lastDashboardRefreshElapsed = 0L
        }
    }

    private suspend fun persistCachedState(userId: String?) {
        if (userId.isNullOrBlank()) return
        val snapshot = DropsCacheSnapshot(
            drops = _inventory.value.drops.map { it.copy(dropInstanceId = null) },
            campaigns = _dashboard.value,
            gameEventDrops = _inventory.value.gameEventDrops.map { it.copy(dropInstanceId = null) },
            completedRewardCampaignIds = _inventory.value.completedRewardCampaignIds,
            completedRewardDrops = _inventory.value.completedRewardDrops.values.map { it.copy(dropInstanceId = null) },
        )
        cacheWriteMutex.withLock {
            runCatching { metadataCache.writeDrops(userId, snapshot) }
        }
    }

    private fun currentUserId(): String? =
        context.tokenPrefs().getString(C.USER_ID, null)?.takeIf { it.isNotBlank() }

    private fun currentCampaignDetailsAccount(): CampaignDetailsAccount? {
        val tokenPrefs = context.tokenPrefs()
        val login = tokenPrefs.getString(C.USERNAME, null)?.takeIf { it.isNotBlank() } ?: return null
        val userId = tokenPrefs.getString(C.USER_ID, null)?.takeIf { it.isNotBlank() } ?: login.lowercase()
        return CampaignDetailsAccount(userId, login)
    }

    private fun logCurrentDropSessionEvent(eventName: String, channelId: String) {
        logDiagnostics {
            event(
                category = DiagnosticsCategory.PROGRESSION,
                transport = DiagnosticsTransport.LOCAL,
                operation = "DropsRepository",
                event = eventName,
                fields = listOf(DiagnosticsField(DiagnosticsFieldKey.CHANNEL_ID, channelId)),
            )
        }
    }

    private fun channelCacheKey(channelId: String): String =
        "${currentUserId().orEmpty()}:$channelId"

    companion object {
        private const val INVENTORY_CACHE_MILLIS = 45_000L
        private const val CHANNEL_CATALOG_CACHE_MILLIS = 5 * 60_000L
        private const val REWARD_CATALOG_CACHE_MILLIS = 3 * 60_000L
        private const val CHANNEL_EMPTY_CATALOG_RETRY_MILLIS = 15_000L
        private const val CAMPAIGN_DETAILS_CACHE_MILLIS = 5 * 60_000L
        private const val MAX_CAMPAIGN_DETAILS_CACHE_ENTRIES = 64
        private const val MAX_CHANNEL_DROP_REQUESTS = 3
        private const val MAX_AUTO_CLAIMS = 10
        private const val TAG = "DropsRepository"
    }
}

private data class CampaignDetailsCacheKey(
    val userId: String,
    val campaignId: String,
)

private data class CampaignDetailsAccount(
    val userId: String,
    val login: String,
)

internal fun projectDropsForChannel(
    drops: List<TwitchDrop>,
    availableIds: Set<String>,
): List<TwitchDrop> = drops.filter { it.id in availableIds }

internal fun mergeDropsWithDashboard(
    drops: List<TwitchDrop>,
    campaigns: List<TwitchDropCampaign>,
): List<TwitchDrop> = drops.map { drop ->
    val campaign = campaigns.firstOrNull { it.id == drop.campaignId }
    val catalog = campaign?.drops?.firstOrNull { it.id == drop.id }
    val catalogImage = catalog?.benefits?.firstOrNull()?.imageUrl
    val useCatalogImage = drop.imageSource == TwitchDropImageSource.GAME_BOX_ART && catalogImage != null
    val dashboardImage = if (useCatalogImage) catalogImage else drop.imageUrl ?: catalogImage ?: campaign?.imageUrl
    drop.copy(
        campaignName = drop.campaignName ?: campaign?.name,
        gameName = drop.gameName ?: campaign?.gameName,
        imageUrl = dashboardImage,
        imageSource = when {
            drop.imageUrl != null && !useCatalogImage -> drop.imageSource
            catalogImage != null -> TwitchDropImageSource.ORIGINAL
            campaign?.imageUrl != null -> campaign.imageSource
            else -> drop.imageSource
        },
        benefits = drop.benefits.ifEmpty { catalog?.benefits.orEmpty() },
        campaignStartTime = drop.campaignStartTime ?: campaign?.startTime,
        campaignEndTime = drop.campaignEndTime ?: campaign?.endTime,
        isRewardCampaign = drop.isRewardCampaign || (campaign?.isRewardCampaign == true),
        dropStartTime = drop.dropStartTime ?: catalog?.startTime,
        dropEndTime = drop.dropEndTime ?: catalog?.endTime,
        dayIndex = drop.dayIndex ?: catalog?.dayIndex,
        isAccountConnected = drop.isAccountConnected && (campaign?.isAccountConnected != false),
        accountLinkUrl = drop.accountLinkUrl ?: campaign?.accountLinkUrl,
        hasPreconditionsMet = drop.hasPreconditionsMet && (catalog?.hasPreconditionsMet != false),
        preconditionDropNames = drop.preconditionDropNames.ifEmpty { catalog?.preconditionDropNames.orEmpty() },
        earnInstructions = drop.earnInstructions ?: campaign?.earnInstructions,
    )
}

internal fun dropsCacheMustReload(
    cachedAccountId: String?,
    userId: String?,
): Boolean = !userId.isNullOrBlank() && cachedAccountId != userId

internal fun channelCampaignMatchesGame(
    campaign: TwitchChannelDropCampaign,
    normalizedGameId: String?,
): Boolean {
    if (normalizedGameId.isNullOrBlank()) return true
    if (campaign.gameId == normalizedGameId) return true
    return campaign.gameId.isNullOrBlank() && campaign.isSitewide
}
