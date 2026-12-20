package com.github.andreyasadchy.xtra.ui.drops

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.databinding.DialogStreamDropsBinding
import com.github.andreyasadchy.xtra.databinding.ItemDropRewardBinding
import com.github.andreyasadchy.xtra.databinding.ItemStreamDropBinding
import com.github.andreyasadchy.xtra.databinding.ItemStreamDropCampaignBinding
import com.github.andreyasadchy.xtra.model.ui.DropStreamFilter
import com.github.andreyasadchy.xtra.model.ui.Stream
import com.github.andreyasadchy.xtra.model.ui.TwitchChannelDrop
import com.github.andreyasadchy.xtra.model.ui.TwitchChannelDropCampaign
import com.github.andreyasadchy.xtra.model.ui.TwitchDrop
import com.github.andreyasadchy.xtra.model.ui.TwitchDropImageSource
import com.github.andreyasadchy.xtra.model.ui.clampMinutesWatched
import com.github.andreyasadchy.xtra.model.ui.isUsefulRewardName
import com.github.andreyasadchy.xtra.repository.DropsInventoryState
import com.github.andreyasadchy.xtra.ui.search.SearchPagerFragment
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Instant

@Serializable
private data class LiveDropProgressSnapshot(
    val id: String,
    val currentMinutesWatched: Int,
    val requiredMinutesWatched: Int,
    val isClaimed: Boolean,
    val isRewardCampaign: Boolean = false,
    val requiredDays: Int? = null,
    val earnedDays: Int? = null,
    val isAccountConnected: Boolean = true,
    val accountLinkUrl: String? = null,
    val hasPreconditionsMet: Boolean = true,
    val preconditionDropNames: List<String> = emptyList(),
    val earnInstructions: String? = null,
)

class StreamDropsBottomSheet : BottomSheetDialogFragment() {
    private var _binding: DialogStreamDropsBinding? = null
    private val binding get() = _binding!!
    private lateinit var stream: Stream
    private lateinit var adapter: StreamDropsAdapter
    private var catalog: List<TwitchChannelDropCampaign>? = null
    private var inventoryState: DropsInventoryState = DropsInventoryState()
    private var liveSnapshots: Map<String, LiveDropProgressSnapshot> = emptyMap()
    private var loading = true
    private var claimingId: String? = null

    private val repository
        get() = (requireContext().applicationContext as XtraApp).xtraModule.dropsRepository

    private val badgeLibraryRepository
        get() = (requireContext().applicationContext as XtraApp).xtraModule.badgeLibraryRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        stream = requireArguments().parcelable<Stream>(ARG_STREAM) ?: Stream()
        liveSnapshots = arguments?.getString(ARG_LIVE_PROGRESS_JSON)
            ?.let { raw ->
                runCatching { sheetJson.decodeFromString<List<LiveDropProgressSnapshot>>(raw) }.getOrNull()
            }
            ?.associateBy { it.id }
            .orEmpty()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        return super.onCreateDialog(savedInstanceState).also { dialog ->
            dialog.setOnShowListener {
                dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
                    BottomSheetBehavior.from(sheet).apply {
                        skipCollapsed = true
                        isFitToContents = false
                        expandedOffset = 0
                        peekHeight = resources.displayMetrics.heightPixels
                        sheet.post { state = BottomSheetBehavior.STATE_EXPANDED }
                    }
                }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = DialogStreamDropsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        adapter = StreamDropsAdapter(
            onClaim = ::claimDrop,
            onImageClick = ::showDropImage,
            isRewardDropEarned = ::isRewardDropEarned,
            onOpenWatchDrops = ::openWatchDrops,
        )
        binding.dropsList.layoutManager = LinearLayoutManager(requireContext())
        binding.dropsList.adapter = adapter
        binding.title.text = getString(R.string.sd2_title)
        val streamerName = stream.channelName ?: stream.channelLogin ?: getString(R.string.live)
        val gameName = stream.gameName?.takeIf { it.isNotBlank() }
        binding.subtitle.text = if (gameName != null) {
            getString(R.string.sd2_subtitle, streamerName, gameName)
        } else {
            getString(R.string.sd2_subtitle_no_game, streamerName)
        }
        binding.subtitle.isVisible = true
        binding.infoButton.setOnClickListener { showInfoDialog() }
        binding.filterButton.setOnClickListener { openDropsSearch() }
        binding.viewDropsButton.setOnClickListener { openDropsPage() }
        binding.watchDropsCard.setOnClickListener { openWatchDrops() }
        binding.retryButton.setOnClickListener {
            if (loading) return@setOnClickListener
            loading = true
            catalog = null
            render()
            viewLifecycleOwner.lifecycleScope.launch { load() }
        }
        inventoryState = repository.inventory.value
        render()

        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    repository.inventory.collectLatest { state ->
                        inventoryState = state
                        render()
                    }
                }
                launch {
                    badgeLibraryRepository.state.collectLatest {
                        render()
                    }
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            load()
        }
    }

    private suspend fun load() {
        val channelId = stream.channelId?.takeIf { it.isNotBlank() }
        if (channelId == null) {
            loading = false
            catalog = null
            render()
            return
        }

        try {
            supervisorScope {
                val inventoryRequest = async {
                    loadWithTimeout { repository.refreshInventory() }
                }
                val catalogRequest = async {
                    loadWithTimeout { repository.refreshStreamDropsSheetCatalog(channelId, stream.gameId) }
                }
                val badgeRequest = async {
                    loadWithTimeout { badgeLibraryRepository.refresh(force = false) }
                }
                inventoryRequest.await()?.let { inventoryState = it }
                catalog = catalogRequest.await()
                badgeRequest.await()
            }
        } catch (error: CancellationException) {
            throw error
        } finally {
            loading = false
            render()
        }
    }

    private suspend fun <T> loadWithTimeout(block: suspend () -> T): T? = try {
        withTimeout(30_000L) { block() }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    private fun render() {
        if (_binding == null) return
        binding.loading.isVisible = loading
        if (loading) {
            binding.accountLinkCard.isVisible = false
            binding.dropSummaryCard.isVisible = false
            binding.watchDropsCard.isVisible = false
            binding.empty.isVisible = false
            binding.retryButton.isVisible = false
            binding.filterButton.isVisible = false
            binding.viewDropsButton.isVisible = false
            binding.dropsList.isVisible = false
            return
        }

        val rawCampaigns = catalog
        if (rawCampaigns == null) {
            binding.accountLinkCard.isVisible = false
            binding.dropSummaryCard.isVisible = false
            binding.watchDropsCard.isVisible = false
            binding.dropsList.isVisible = false
            binding.empty.isVisible = true
            binding.filterButton.isVisible = false
            binding.viewDropsButton.isVisible = false
            val authenticated = repository.inventory.value.authenticated
            binding.retryButton.isVisible = authenticated && stream.channelId?.isNotBlank() == true
            binding.empty.text = getString(
                if (authenticated) R.string.drops_load_failed else R.string.drops_sign_in_required,
            )
            return
        }

        val campaigns = rawCampaigns.filter { it.drops.isNotEmpty() }
        if (campaigns.isEmpty()) {
            binding.accountLinkCard.isVisible = false
            binding.dropSummaryCard.isVisible = false
            binding.watchDropsCard.isVisible = false
            binding.dropsList.isVisible = false
            binding.empty.isVisible = true
            binding.retryButton.isVisible = false
            binding.filterButton.isVisible = false
            binding.viewDropsButton.isVisible = false
            binding.empty.text = getString(R.string.stream_drops_empty)
            return
        }

        val mergedInventoryById = buildMergedInventory(campaigns)
        val unlinkedCampaign = campaigns.firstOrNull { !it.isRewardCampaign && !it.isAccountConnected }
            ?: campaigns.firstOrNull { campaign ->
                !campaign.isRewardCampaign && campaign.drops.any { drop ->
                    mergedInventoryById[drop.id]?.isAccountConnected == false
                }
            }
        binding.accountLinkCard.isVisible = unlinkedCampaign != null
        if (unlinkedCampaign != null) {
            val linkUrl = unlinkedCampaign.accountLinkUrl
                ?: unlinkedCampaign.drops.firstNotNullOfOrNull { mergedInventoryById[it.id]?.accountLinkUrl }
                ?: TWITCH_DROPS_CAMPAIGNS_URL
            binding.accountLinkButton.setOnClickListener {
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(linkUrl)))
                }
            }
        }

        binding.dropSummaryCard.isVisible = true
        binding.empty.isVisible = false
        binding.dropsList.isVisible = true
        val totalDrops = campaigns.sumOf { it.drops.size }
        val inProgress = campaigns.sumOf { campaign ->
            campaign.drops.count { drop ->
                mergedInventoryById[drop.id]?.let { accountDrop ->
                    !accountDrop.isClaimed &&
                        (accountDrop.displayedCurrentMinutesWatched > 0 || accountDrop.isClaimable)
                } == true
            }
        }
        val ready = campaigns.sumOf { campaign ->
            campaign.drops.count { drop ->
                mergedInventoryById[drop.id]?.isClaimable == true
            }
        }
        binding.summary.text = when {
            ready > 0 -> getString(R.string.sd2_available_ready, totalDrops, inProgress, ready)
            inProgress > 0 -> getString(R.string.sd2_available_in_progress, totalDrops, inProgress)
            totalDrops == 1 -> getString(R.string.sd2_available_one)
            else -> getString(R.string.sd2_available_many, totalDrops)
        }

        val previewItems = buildList {
            val seenUrls = mutableSetOf<String>()
            val orderedCampaigns = campaigns.sortedBy { if (it.isRewardCampaign) 1 else 0 }
            for (campaign in orderedCampaigns) {
                for (drop in campaign.drops) {
                    val url = drop.benefits.firstOrNull()?.imageUrl?.takeIf(String::isNotBlank)
                    if (url != null && seenUrls.add(url)) {
                        val label = drop.name?.takeIf { it.isUsefulRewardName() }
                            ?: drop.benefits.firstOrNull()?.displayName
                            ?: campaign.name
                            ?: campaign.gameName
                            ?: getString(R.string.drops)
                        add(url to label)
                        if (size >= 3) break
                    }
                }
                if (size >= 3) break
                val campaignUrl = campaign.imageUrl?.takeIf(String::isNotBlank)
                if (campaignUrl != null && seenUrls.add(campaignUrl)) {
                    val label = campaign.name ?: campaign.localizedTitle ?: campaign.gameName ?: getString(R.string.drops)
                    add(campaignUrl to label)
                    if (size >= 3) break
                }
            }
        }
        val heroViews = listOf(binding.heroImage, binding.heroImage2, binding.heroImage3)
        heroViews.forEachIndexed { index, imageView ->
            val item = previewItems.getOrNull(index)
            if (item != null) {
                val (url, label) = item
                imageView.isVisible = true
                imageView.loadDropImage(url, TwitchDropImageSource.ORIGINAL)
                imageView.contentDescription = getString(R.string.stream_drops_drop_image, label)
                imageView.isClickable = true
                imageView.isFocusable = true
                imageView.setOnClickListener {
                    showDropImage(url, label, TwitchDropImageSource.ORIGINAL)
                }
            } else if (index == 0) {
                imageView.isVisible = true
                imageView.setImageResource(R.drawable.ic_drops)
                imageView.contentDescription = getString(
                    R.string.stream_drops_campaign_image,
                    campaigns.firstNotNullOfOrNull { it.name ?: it.gameName } ?: getString(R.string.drops),
                )
                imageView.isClickable = false
                imageView.isFocusable = false
                imageView.setOnClickListener(null)
            } else {
                imageView.isVisible = false
                imageView.setOnClickListener(null)
            }
        }

        val showWatchDrops = campaigns.any { it.isRewardCampaign } || !stream.channelLogin.isNullOrBlank()
        binding.watchDropsCard.isVisible = showWatchDrops
        if (showWatchDrops) {
            val ownedTitles = campaigns
                .filter { it.isRewardCampaign }
                .flatMap { campaign ->
                    val candidateNames = buildList {
                        add(campaign.name)
                        add(campaign.localizedTitle)
                        campaign.drops.forEach { drop ->
                            add(drop.name)
                            drop.benefits.forEach { benefit ->
                                add(benefit.displayName)
                                add(benefit.name)
                            }
                        }
                    }
                    badgeLibraryRepository.ownedBadgeTitlesMatching(campaign.id, *candidateNames.toTypedArray())
                }
                .distinct()
            binding.watchDropsSubtitle.text = if (ownedTitles.isNotEmpty()) {
                getString(R.string.sd2_watch_drops_unlocked, ownedTitles.joinToString(", "))
            } else {
                getString(R.string.sd2_watch_drops_hint)
            }
        }

        binding.filterButton.isVisible = campaigns.isNotEmpty()
        binding.viewDropsButton.isVisible = campaigns.isNotEmpty()
        adapter.submitList(campaigns, mergedInventoryById, claimingId)
    }

    private fun isRewardDropEarned(campaignId: String?, names: List<String?>): Boolean =
        badgeLibraryRepository.isRewardBadgeOwned(campaignId, *names.toTypedArray())

    private fun buildMergedInventory(
        campaigns: List<TwitchChannelDropCampaign>,
    ): Map<String, TwitchDrop> {
        val result = inventoryState.drops.associateBy { it.id }.toMutableMap()
        val completedRewardDrops = inventoryState.completedRewardDrops
        val completedCampaignIds = inventoryState.completedRewardCampaignIds

        for (campaign in campaigns) {
            for (catalogDrop in campaign.drops) {
                val inv = result[catalogDrop.id]
                val live = liveSnapshots[catalogDrop.id]
                val completedReward = completedRewardDrops[catalogDrop.id]
                    ?: completedRewardDrops[campaign.id]
                val ownedRewardBadge = campaign.isRewardCampaign &&
                    isRewardDropEarned(
                        campaign.id,
                        listOf(
                            campaign.name,
                            campaign.localizedTitle,
                            catalogDrop.name,
                            catalogDrop.benefits.firstOrNull()?.name,
                        ),
                    )
                val rewardDone = completedReward != null ||
                    (campaign.isRewardCampaign && (campaign.id in completedCampaignIds || catalogDrop.id in completedCampaignIds)) ||
                    ownedRewardBadge
                val requiredMinutes = catalogDrop.requiredMinutesWatched.takeIf { it > 0 }
                    ?: inv?.requiredMinutesWatched
                    ?: live?.requiredMinutesWatched
                    ?: 0
                val isClaimed = (inv?.isClaimed == true) || (live?.isClaimed == true) || rewardDone
                val watched = if (isClaimed && requiredMinutes > 0) {
                    requiredMinutes
                } else {
                    clampMinutesWatched(
                        maxOf(
                            inv?.currentMinutesWatched ?: 0,
                            live?.currentMinutesWatched ?: 0,
                        ),
                        requiredMinutes,
                    )
                }
                val base = inv ?: completedReward
                if (base != null || live != null || rewardDone) {
                    val benefit = catalogDrop.benefits.firstOrNull() ?: base?.benefits?.firstOrNull()
                    result[catalogDrop.id] = TwitchDrop(
                        id = catalogDrop.id,
                        campaignId = campaign.id,
                        campaignName = base?.campaignName ?: campaign.name ?: campaign.localizedTitle,
                        gameName = base?.gameName ?: campaign.gameName,
                        name = catalogDrop.name ?: base?.name,
                        rewardName = benefit?.name ?: base?.rewardName,
                        imageUrl = benefit?.imageUrl ?: base?.imageUrl ?: campaign.imageUrl,
                        dropInstanceId = if (isClaimed) null else base?.dropInstanceId,
                        sessionOnly = base == null,
                        currentMinutesWatched = watched,
                        requiredMinutesWatched = requiredMinutes,
                        isClaimed = isClaimed,
                        benefits = catalogDrop.benefits.ifEmpty { base?.benefits.orEmpty() },
                        campaignStartTime = campaign.startTime ?: base?.campaignStartTime,
                        campaignEndTime = campaign.endTime ?: base?.campaignEndTime,
                        imageSource = base?.imageSource ?: TwitchDropImageSource.ORIGINAL,
                        isRewardCampaign = campaign.isRewardCampaign || (live?.isRewardCampaign == true),
                        dropStartTime = catalogDrop.startTime ?: base?.dropStartTime,
                        dropEndTime = catalogDrop.endTime ?: base?.dropEndTime,
                        dayIndex = catalogDrop.dayIndex ?: base?.dayIndex,
                        requiredSubs = catalogDrop.requiredSubs,
                        isAccountConnected = (base?.isAccountConnected ?: campaign.isAccountConnected) &&
                            (live?.isAccountConnected != false),
                        accountLinkUrl = base?.accountLinkUrl ?: live?.accountLinkUrl ?: campaign.accountLinkUrl,
                        hasPreconditionsMet = (base?.hasPreconditionsMet ?: catalogDrop.hasPreconditionsMet) &&
                            (live?.hasPreconditionsMet != false),
                        preconditionDropNames = base?.preconditionDropNames?.takeIf { it.isNotEmpty() }
                            ?: live?.preconditionDropNames?.takeIf { it.isNotEmpty() }
                            ?: catalogDrop.preconditionDropNames,
                        earnInstructions = base?.earnInstructions ?: live?.earnInstructions ?: campaign.earnInstructions,
                        requiredDays = catalogDrop.requiredDays ?: campaign.requiredDays ?: base?.requiredDays ?: live?.requiredDays,
                        earnedDays = base?.earnedDays ?: live?.earnedDays,
                        awardedAt = base?.awardedAt,
                    )
                }
            }
        }
        return result
    }

    private fun claimDrop(drop: TwitchDrop) {
        if (claimingId != null) return
        claimingId = drop.id
        render()
        viewLifecycleOwner.lifecycleScope.launch {
            val success = try {
                repository.claim(drop)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
            claimingId = null
            inventoryState = repository.inventory.value
            render()
            if (!success && isAdded) {
                Toast.makeText(requireContext(), R.string.drops_claim_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showInfoDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.sd2_info_title)
            .setMessage(
                "${getString(R.string.stream_drops_info)}\n\n${getString(R.string.stream_drops_image_hint)}",
            )
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun openWatchDrops() {
        startActivity(
            TwitchWatchDropsActivity.createIntent(
                context = requireContext(),
                channelLogin = stream.channelLogin,
                channelName = stream.channelName,
            ),
        )
    }

    private fun openDropsSearch() {
        val filters = catalog.orEmpty().map { campaign ->
            DropStreamFilter(
                campaignId = campaign.id,
                campaignName = campaign.name ?: campaign.gameName.orEmpty(),
                gameId = campaign.gameId,
                gameName = campaign.gameName.orEmpty(),
                dropIds = campaign.drops.map { it.id }.toSet(),
                dropNames = campaign.drops.mapNotNull { it.name },
            )
        }
        if (filters.isEmpty()) return
        dismiss()
        findNavController().navigate(
            R.id.action_global_searchPagerFragment,
            SearchPagerFragment.dropsSearchArguments(filters),
        )
    }

    private fun showDropImage(
        url: String,
        name: String?,
        source: TwitchDropImageSource,
    ) {
        if (!isAdded || childFragmentManager.isStateSaved) return
        DropImageDialog.newInstance(url, name, source)
            .show(childFragmentManager, DropImageDialog.TAG)
    }

    private fun openDropsPage() {
        val campaignId = catalog.orEmpty().firstOrNull { !it.isRewardCampaign }?.id
            ?: catalog.orEmpty().firstOrNull()?.id
            ?: return
        requireActivity().supportFragmentManager
            .findFragmentById(R.id.navHostFragment)
            ?.childFragmentManager
            ?.setFragmentResult(
                DropsFragment.FOCUS_RESULT,
                Bundle().apply { putString(DropsFragment.FOCUS_CAMPAIGN_ID, campaignId) },
            )
        dismiss()
        findNavController().navigate(
            R.id.action_global_dropsDetailFragment,
            Bundle().apply { putString("campaignId", campaignId) },
        )
    }

    override fun onDestroyView() {
        binding.dropsList.adapter = null
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val ARG_STREAM = "stream"
        private const val ARG_LIVE_PROGRESS_JSON = "live_progress_json"
        private const val TAG = "streamDrops"
        private const val TWITCH_DROPS_CAMPAIGNS_URL = "https://www.twitch.tv/drops/campaigns"
        private val sheetJson = Json { ignoreUnknownKeys = true }

        fun show(
            fragment: Fragment,
            stream: Stream,
            liveProgress: List<TwitchDrop> = emptyList(),
        ) {
            if (!fragment.isAdded || fragment.childFragmentManager.isStateSaved) return
            if (fragment.childFragmentManager.findFragmentByTag(TAG) != null) return
            newInstance(stream, liveProgress).show(fragment.childFragmentManager, TAG)
        }

        private fun newInstance(
            stream: Stream,
            liveProgress: List<TwitchDrop>,
        ) = StreamDropsBottomSheet().apply {
            arguments = Bundle().apply {
                putParcelable(ARG_STREAM, stream)
                if (liveProgress.isNotEmpty()) {
                    val snapshots = liveProgress.map { drop ->
                        LiveDropProgressSnapshot(
                            id = drop.id,
                            currentMinutesWatched = drop.currentMinutesWatched,
                            requiredMinutesWatched = drop.requiredMinutesWatched,
                            isClaimed = drop.isClaimed,
                            isRewardCampaign = drop.isRewardCampaign,
                            requiredDays = drop.requiredDays,
                            earnedDays = drop.earnedDays,
                            isAccountConnected = drop.isAccountConnected,
                            accountLinkUrl = drop.accountLinkUrl,
                            hasPreconditionsMet = drop.hasPreconditionsMet,
                            preconditionDropNames = drop.preconditionDropNames,
                            earnInstructions = drop.earnInstructions,
                        )
                    }
                    putString(ARG_LIVE_PROGRESS_JSON, sheetJson.encodeToString(snapshots))
                }
            }
        }
    }
}

private sealed interface StreamDropsRow {
    data class Campaign(
        val value: TwitchChannelDropCampaign,
        val completedDays: Int,
        val totalDays: Int,
        val dropCount: Int,
    ) : StreamDropsRow

    data class Drop(
        val campaign: TwitchChannelDropCampaign,
        val value: TwitchChannelDrop,
        val accountDrop: TwitchDrop?,
        val days: List<Int>,
        val claimedDays: Set<Int>,
    ) : StreamDropsRow
}

private class StreamDropsAdapter(
    private val onClaim: (TwitchDrop) -> Unit,
    private val onImageClick: (String, String?, TwitchDropImageSource) -> Unit,
    private val isRewardDropEarned: (String?, List<String?>) -> Boolean,
    private val onOpenWatchDrops: () -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var rows: List<StreamDropsRow> = emptyList()
    private var claimingId: String? = null
    private val expandedCampaigns = mutableSetOf<String>()

    fun submitList(
        campaigns: List<TwitchChannelDropCampaign>,
        inventoryById: Map<String, TwitchDrop>,
        claimingId: String? = null,
    ) {
        this.claimingId = claimingId
        rows = campaigns
            .sortedWith(
                compareBy<TwitchChannelDropCampaign> { campaignPriority(it, inventoryById) }
                    .thenBy { if (it.isRewardCampaign) 1 else 0 },
            )
            .flatMap { campaign ->
                val days = campaign.drops.mapNotNull { it.dayIndex }.distinct().sorted()
                val claimedDays = campaign.drops.mapNotNull { drop ->
                    val day = drop.dayIndex ?: return@mapNotNull null
                    if (inventoryById[drop.id]?.isClaimed == true) day else null
                }.toSet()
                val totalDays = maxOf(days.size, campaign.requiredDays ?: 0)
                listOf(
                    StreamDropsRow.Campaign(
                        value = campaign,
                        completedDays = claimedDays.size,
                        totalDays = totalDays,
                        dropCount = campaign.drops.size,
                    ),
                ) + campaign.drops
                    .sortedWith(
                        compareBy<TwitchChannelDrop> { if (inventoryById[it.id]?.isClaimable == true) 0 else 1 }
                            .thenBy { if (inventoryById[it.id]?.isClaimed == true) 1 else 0 }
                            .thenBy { it.dayIndex ?: Int.MAX_VALUE }
                            .thenBy { it.requiredMinutesWatched }
                            .thenBy { it.name.orEmpty() },
                    )
                    .map { drop ->
                        StreamDropsRow.Drop(
                            campaign = campaign,
                            value = drop,
                            accountDrop = inventoryById[drop.id],
                            days = days,
                            claimedDays = claimedDays,
                        )
                    }
            }
        notifyDataSetChanged()
    }

    /** Ready first, then counting, then channel unstarted, then reward badges, claimed last. */
    private fun campaignPriority(
        campaign: TwitchChannelDropCampaign,
        inventoryById: Map<String, TwitchDrop>,
    ): Int {
        val states = campaign.drops.mapNotNull { inventoryById[it.id] }
        val allClaimed = campaign.drops.isNotEmpty() &&
            campaign.drops.all { inventoryById[it.id]?.isClaimed == true }
        return when {
            states.any { it.isClaimable } -> 0
            states.any { !it.isClaimed && it.displayedCurrentMinutesWatched > 0 } -> 1
            allClaimed -> 4
            !campaign.isRewardCampaign -> 2
            else -> 3
        }
    }

    private fun toggleCampaign(campaignId: String) {
        if (!expandedCampaigns.add(campaignId)) expandedCampaigns.remove(campaignId)
        val index = rows.indexOfFirst { it is StreamDropsRow.Campaign && it.value.id == campaignId }
        if (index >= 0) notifyItemChanged(index)
    }

    override fun getItemViewType(position: Int): Int =
        if (rows[position] is StreamDropsRow.Campaign) CAMPAIGN else DROP

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        if (viewType == CAMPAIGN) {
            CampaignViewHolder(
                ItemStreamDropCampaignBinding.inflate(LayoutInflater.from(parent.context), parent, false),
            )
        } else {
            DropViewHolder(ItemStreamDropBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is StreamDropsRow.Campaign -> (holder as CampaignViewHolder).bind(
                row,
                row.value.id in expandedCampaigns,
            ) { id -> toggleCampaign(id) }
            is StreamDropsRow.Drop -> (holder as DropViewHolder).bind(
                row = row,
                claimingId = claimingId,
                onClaim = onClaim,
                onImageClick = onImageClick,
                isRewardDropEarned = isRewardDropEarned,
                onOpenWatchDrops = onOpenWatchDrops,
            )
        }
    }

    override fun getItemCount(): Int = rows.size

    private class CampaignViewHolder(
        private val binding: ItemStreamDropCampaignBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(
            row: StreamDropsRow.Campaign,
            expanded: Boolean,
            onToggle: (String) -> Unit,
        ) {
            val campaign = row.value
            val context = binding.root.context
            val title = campaign.name
                ?: campaign.localizedTitle
                ?: campaign.gameName
                ?: context.getString(R.string.drops)
            binding.campaignTitle.text = title
            val countText = if (row.dropCount == 1) {
                context.getString(R.string.sd2_drop_one)
            } else {
                context.getString(R.string.sd2_drops_many, row.dropCount)
            }
            val showDays = row.totalDays > 1 && (!campaign.isRewardCampaign || row.completedDays > 0)
            binding.campaignMeta.text = listOfNotNull(
                campaign.gameName?.takeIf { it.isNotBlank() && !it.equals(title, ignoreCase = true) },
                countText,
                if (showDays) {
                    context.getString(
                        R.string.stream_drops_days_complete,
                        row.completedDays,
                        row.totalDays,
                    )
                } else null,
                if (!campaign.isRewardCampaign && !campaign.isAccountConnected) {
                    context.getString(R.string.drops_account_link_required)
                } else null,
                campaign.endTime?.formatCampaignEnd(context),
            ).joinToString(" · ")

            val instructions = campaign.earnInstructions?.trim()?.takeIf { it.isNotEmpty() }
            binding.campaignToggle.isVisible = instructions != null
            binding.campaignInstructions.isVisible = instructions != null && expanded
            if (instructions != null) {
                binding.campaignInstructions.text = instructions
                binding.campaignToggle.setText(
                    if (expanded) R.string.sd2_hide_details_toggle else R.string.sd2_how_to_earn_toggle,
                )
                binding.campaignToggle.setOnClickListener { onToggle(campaign.id) }
            } else {
                binding.campaignToggle.setOnClickListener(null)
            }
        }
    }

    private class DropViewHolder(private val binding: ItemStreamDropBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(
            row: StreamDropsRow.Drop,
            claimingId: String?,
            onClaim: (TwitchDrop) -> Unit,
            onImageClick: (String, String?, TwitchDropImageSource) -> Unit,
            isRewardDropEarned: (String?, List<String?>) -> Boolean,
            onOpenWatchDrops: () -> Unit,
        ) {
            val context = binding.root.context
            val drop = row.value
            val accountDrop = row.accountDrop
            val rewardNames = drop.benefits.mapNotNull { it.displayName }.distinct()
            val title = listOfNotNull(drop.name, rewardNames.firstOrNull())
                .map { it.trim() }
                .firstOrNull { it.isUsefulRewardName() }
                ?: context.getString(R.string.drops)
            binding.title.text = title
            binding.reward.text = rewardNames.filterNot { it == title }.joinToString(", ")
            binding.reward.isVisible = binding.reward.text.isNotBlank()

            val typeLabel = drop.resolvedTypeLabel(row.campaign)
            binding.typeBadge.text = typeLabel?.uppercase().orEmpty()
            binding.typeBadge.isVisible = !typeLabel.isNullOrBlank()

            val isClaimed = accountDrop?.isClaimed == true
            val isClaimable = accountDrop?.isClaimable == true
            val isUnverifiedRewardCampaign = row.campaign.isRewardCampaign && accountDrop == null
            val earnedOnTwitch = if (isUnverifiedRewardCampaign) {
                val candidateNames = buildList {
                    add(drop.name)
                    addAll(rewardNames)
                    drop.benefits.forEach { add(it.name) }
                }
                isRewardDropEarned(row.campaign.id, candidateNames)
            } else {
                false
            }
            val nowMs = System.currentTimeMillis()
            val startMs = drop.startTime?.let(Instant::parseOrNull)?.toEpochMilliseconds()
            val endMs = drop.endTime?.let(Instant::parseOrNull)?.toEpochMilliseconds()
            val isFuture = startMs != null && startMs > nowMs
            val isEnded = endMs != null && endMs <= nowMs

            val windowText = when {
                isClaimed || earnedOnTwitch -> context.getString(R.string.drops_completed_badge)
                isClaimable -> context.getString(R.string.stream_drops_ready)
                isEnded -> context.getString(R.string.drops_window_ended)
                isFuture -> formatDurationShort(startMs!! - nowMs)?.let {
                    context.getString(R.string.drops_window_unlocks_in, it)
                }
                startMs != null || endMs != null -> context.getString(R.string.drops_window_active_now)
                else -> null
            }
            // Claimed, ready, earned and unlocking states already show in the status text on the right.
            val showWindow = !windowText.isNullOrBlank() &&
                !isClaimed &&
                !earnedOnTwitch &&
                !isClaimable &&
                !isFuture
            binding.windowBadge.text = if (showWindow) windowText else ""
            binding.windowBadge.isVisible = showWindow

            val preconditionsMet = accountDrop?.hasPreconditionsMet ?: drop.hasPreconditionsMet
            val preconditionNames = accountDrop?.preconditionDropNames?.takeIf { it.isNotEmpty() }
                ?: drop.preconditionDropNames
            val preconditionText = if (!preconditionsMet && !isClaimed) {
                if (preconditionNames.isNotEmpty()) {
                    context.getString(R.string.drops_precondition_locked, preconditionNames.joinToString(", "))
                } else {
                    context.getString(R.string.drops_status_precondition_locked)
                }
            } else null
            binding.preconditionText.text = preconditionText.orEmpty()
            binding.preconditionText.isVisible = !preconditionText.isNullOrBlank()

            val requirementParts = buildList {
                if (drop.isEventBased) add(context.getString(R.string.stream_drops_event_requirement))
                formatDropRemaining(context, drop.endTime ?: row.campaign.endTime)?.let { add(it) }
            }
            binding.requirement.text = requirementParts.joinToString(" · ")
            binding.requirement.isVisible = requirementParts.isNotEmpty()

            if (drop.isSubscriptionDrop) {
                // Sub drops have no watch time. Twitch does not give us a live sub counter here.
                binding.dayBar.isVisible = false
                binding.progressText.isVisible = false
                binding.dayLabel.text = if (drop.requiredSubs == 1) {
                    context.getString(R.string.sd2_sub_one)
                } else {
                    context.getString(R.string.sd2_sub_many, drop.requiredSubs)
                }
                binding.status.text = context.getString(
                    if (isClaimed) R.string.drops_completed_badge else R.string.sd2_sub_to_earn,
                )
                binding.status.isClickable = false
                binding.status.isFocusable = false
                binding.status.setOnClickListener(null)
                binding.dayRow.isVisible = true
            } else if (isUnverifiedRewardCampaign) {
                // Twitch's RewardCampaign GQL payload omits live per-user progress and evolution swaps.
                // Show honest requirement + real Twitch ownership/swap entry instead of fake 0 / 20 min.
                val requiredMinutes = drop.requiredMinutesWatched.takeIf { it > 0 } ?: 0
                val dailyRule = (drop.requiredDays ?: row.campaign.requiredDays)?.takeIf { it > 1 }
                binding.dayBar.isVisible = false
                binding.progressText.isVisible = false
                binding.dayLabel.text = when {
                    dailyRule != null && requiredMinutes > 0 ->
                        context.getString(R.string.sd2_watch_requirement_days, requiredMinutes, dailyRule)
                    requiredMinutes > 0 ->
                        context.getString(R.string.stream_drops_watch_requirement, requiredMinutes)
                    else -> ""
                }
                binding.status.text = context.getString(
                    if (earnedOnTwitch) R.string.sd2_earned_on_twitch else R.string.sd2_track_swap_twitch,
                )
                binding.status.isClickable = true
                binding.status.isFocusable = true
                binding.status.setOnClickListener { onOpenWatchDrops() }
                binding.dayRow.isVisible = binding.dayLabel.text.isNotBlank() || binding.status.text.isNotBlank()
            } else {
                val requiredMinutes = drop.requiredMinutesWatched.takeIf { it > 0 }
                    ?: accountDrop?.requiredMinutesWatched
                    ?: 0
                val hasWatchRequirement = requiredMinutes > 0
                val watched = accountDrop?.displayedCurrentMinutesWatched ?: 0
                val watchedComplete = hasWatchRequirement && watched >= requiredMinutes

                // Days: either one drop per day, or one drop that needs several days.
                val multiDrop = row.days.size > 1
                val dailyRule = (drop.requiredDays ?: row.campaign.requiredDays ?: accountDrop?.requiredDays)
                    ?.takeIf { it > 1 }
                val totalDays = when {
                    multiDrop -> maxOf(row.days.size, row.campaign.requiredDays ?: 0)
                    dailyRule != null -> dailyRule
                    else -> 1
                }
                val completedDays = when {
                    multiDrop -> row.claimedDays.size
                    dailyRule != null -> if (isClaimed) dailyRule else (accountDrop?.earnedDays ?: 0)
                    else -> if (isClaimed) 1 else 0
                }.coerceIn(0, totalDays)
                val todayFraction = if (isClaimed || !hasWatchRequirement) {
                    0f
                } else {
                    (watched.toFloat() / requiredMinutes).coerceIn(0f, 1f)
                }
                val fill = if (isClaimed && !multiDrop) {
                    1f
                } else {
                    ((completedDays + todayFraction) / totalDays).coerceIn(0f, 1f)
                }

                binding.dayBar.isVisible = hasWatchRequirement || totalDays > 1
                binding.dayBar.setProgress(totalDays, fill)
                binding.dayBar.contentDescription = context.getString(
                    R.string.sd2_bar_description,
                    completedDays,
                    totalDays,
                )

                val currentDay = when {
                    multiDrop -> drop.dayIndex ?: (completedDays + 1)
                    else -> completedDays + 1
                }.coerceIn(1, totalDays)
                binding.dayLabel.text = when {
                    totalDays > 1 && completedDays >= totalDays ->
                        context.getString(R.string.sd2_days_done, totalDays)
                    totalDays > 1 -> context.getString(R.string.sd2_day_of, currentDay, totalDays)
                    hasWatchRequirement -> context.getString(R.string.stream_drops_watch_requirement, requiredMinutes)
                    else -> ""
                }
                binding.progressText.isVisible = hasWatchRequirement
                binding.progressText.text = context.getString(
                    if (totalDays > 1) R.string.sd2_minutes_today else R.string.stream_drops_progress_minutes,
                    if (isClaimed) requiredMinutes else watched,
                    requiredMinutes,
                )
                binding.status.text = when {
                    isClaimed && drop.dayIndex != null -> context.getString(R.string.stream_drops_day_complete)
                    isClaimed -> context.getString(R.string.drops_claimed)
                    isClaimable -> context.getString(R.string.stream_drops_ready)
                    isFuture -> windowText.orEmpty()
                    watchedComplete && totalDays > 1 -> context.getString(R.string.stream_drops_day_complete)
                    watchedComplete -> context.getString(R.string.stream_drops_watching)
                    hasWatchRequirement && watched > 0 -> context.getString(
                        R.string.stream_drops_minutes_left,
                        (requiredMinutes - watched).coerceAtLeast(1),
                    )
                    hasWatchRequirement -> context.getString(R.string.stream_drops_not_started)
                    else -> ""
                }
                binding.status.isClickable = false
                binding.status.isFocusable = false
                binding.status.setOnClickListener(null)
                binding.dayRow.isVisible = binding.dayLabel.text.isNotBlank() || binding.status.text.isNotBlank()
            }

            binding.claimButton.isVisible = isClaimable
            binding.claimButton.isEnabled = claimingId == null
            binding.claimButton.text = if (claimingId == drop.id) {
                context.getString(R.string.drops_claiming)
            } else {
                context.getString(R.string.drops_tap_to_claim)
            }
            binding.claimButton.setOnClickListener {
                accountDrop?.takeIf { it.isClaimable }?.let(onClaim)
            }

            val image = drop.benefits.firstOrNull()?.imageUrl ?: row.campaign.imageUrl
            val imageName = drop.name?.takeIf { it.isUsefulRewardName() }
                ?: rewardNames.firstOrNull()
                ?: context.getString(R.string.drops)
            binding.image.contentDescription = context.getString(R.string.stream_drops_drop_image, imageName)
            binding.image.isClickable = !image.isNullOrBlank()
            binding.image.isFocusable = binding.image.isClickable
            binding.image.setOnClickListener {
                image?.takeIf(String::isNotBlank)?.let {
                    onImageClick(it, imageName, TwitchDropImageSource.ORIGINAL)
                }
            }
            binding.image.loadDropImage(image, TwitchDropImageSource.ORIGINAL)

            // Every reward of this drop gets its own image, so a badge and an item are both visible.
            val rewardImages = drop.benefits.distinctBy { it.imageUrl }
            val showStrip = rewardImages.size > 1 && rewardImages.any { !it.imageUrl.isNullOrBlank() }
            binding.rewardStrip.removeAllViews()
            binding.rewardScroll.isVisible = showStrip
            if (showStrip) {
                rewardImages.forEach { reward ->
                    val rewardBinding = ItemDropRewardBinding.inflate(
                        LayoutInflater.from(context),
                        binding.rewardStrip,
                        false,
                    )
                    val rewardName = reward.displayName ?: imageName
                    rewardBinding.title.text = reward.displayName ?: context.getString(R.string.drops)
                    rewardBinding.root.contentDescription = context.getString(
                        R.string.drops_view_image,
                        rewardName,
                    )
                    rewardBinding.root.isClickable = !reward.imageUrl.isNullOrBlank()
                    rewardBinding.root.isFocusable = rewardBinding.root.isClickable
                    rewardBinding.root.setOnClickListener {
                        reward.imageUrl?.takeIf { it.isNotBlank() }?.let {
                            onImageClick(it, reward.displayName, TwitchDropImageSource.ORIGINAL)
                        }
                    }
                    rewardBinding.image.contentDescription = rewardName
                    rewardBinding.image.loadDropImage(reward.imageUrl, TwitchDropImageSource.ORIGINAL)
                    binding.rewardStrip.addView(rewardBinding.root)
                }
            }
        }
    }

    private companion object {
        const val CAMPAIGN = 0
        const val DROP = 1
    }
}

private fun formatDurationShort(diffMs: Long): String? {
    if (diffMs <= 0L) return null
    val totalMinutes = (diffMs / 60_000L).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val days = hours / 24L
    return when {
        days >= 1L -> "${days}d ${hours % 24L}h"
        hours >= 1L -> "${hours}h ${totalMinutes % 60L}m"
        else -> "${totalMinutes}m"
    }
}

private fun String.formatCampaignEnd(context: Context): String? {
    val timestamp = Instant.parseOrNull(this)?.toEpochMilliseconds()
        ?: return null
    return context.getString(
        R.string.stream_drops_ends,
        DateUtils.formatDateTime(
            context,
            timestamp,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL,
        ),
    )
}

private inline fun <reified T : Parcelable> Bundle.parcelable(key: String): T? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelable(key, T::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelable(key)
    }
