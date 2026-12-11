package com.github.andreyasadchy.xtra.ui.drops

import android.app.Dialog
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.databinding.DialogStreamDropsBinding
import com.github.andreyasadchy.xtra.databinding.ItemDropRewardBinding
import com.github.andreyasadchy.xtra.databinding.ItemStreamDropBinding
import com.github.andreyasadchy.xtra.model.ui.DropStreamFilter
import com.github.andreyasadchy.xtra.model.ui.Stream
import com.github.andreyasadchy.xtra.model.ui.TwitchChannelDrop
import com.github.andreyasadchy.xtra.model.ui.TwitchChannelDropCampaign
import com.github.andreyasadchy.xtra.model.ui.TwitchDrop
import com.github.andreyasadchy.xtra.model.ui.TwitchDropImageSource
import com.github.andreyasadchy.xtra.model.ui.isUsefulRewardName
import com.github.andreyasadchy.xtra.ui.search.SearchPagerFragment
import androidx.navigation.fragment.findNavController
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import kotlin.time.Instant

class StreamDropsBottomSheet : BottomSheetDialogFragment() {
    private var _binding: DialogStreamDropsBinding? = null
    private val binding get() = _binding!!
    private lateinit var stream: Stream
    private lateinit var adapter: StreamDropsAdapter
    private var catalog: List<TwitchChannelDropCampaign>? = null
    private var inventory: List<TwitchDrop> = emptyList()
    private var loading = true
    private var claimingId: String? = null

    private val repository
        get() = (requireContext().applicationContext as XtraApp).xtraModule.dropsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        stream = requireArguments().parcelable<Stream>(ARG_STREAM) ?: Stream()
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

        adapter = StreamDropsAdapter(::claimDrop, ::showDropImage)
        binding.dropsList.layoutManager = LinearLayoutManager(requireContext())
        binding.dropsList.adapter = adapter
        binding.title.text = getString(
            R.string.stream_drops_title,
            stream.channelName ?: stream.channelLogin ?: getString(R.string.live),
        )
        binding.subtitle.text = stream.gameName.orEmpty()
        binding.subtitle.isVisible = binding.subtitle.text.isNotBlank()
        binding.filterButton.setOnClickListener { openDropsSearch() }
        binding.viewDropsButton.setOnClickListener { openDropsPage() }
        binding.retryButton.setOnClickListener {
            if (loading) return@setOnClickListener
            loading = true
            catalog = null
            render()
            viewLifecycleOwner.lifecycleScope.launch { load() }
        }
        render()

        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    repository.inventory.collectLatest { state ->
                        inventory = state.drops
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
                inventoryRequest.await()?.let { inventory = it.drops }
                catalog = catalogRequest.await()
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
            binding.dropSummaryCard.isVisible = false
            binding.empty.isVisible = false
            binding.retryButton.isVisible = false
            binding.filterButton.isVisible = false
            binding.viewDropsButton.isVisible = false
            binding.dropsList.isVisible = false
            return
        }

        val campaigns = catalog
        if (campaigns == null) {
            binding.dropSummaryCard.isVisible = false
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
        if (campaigns.isEmpty()) {
            binding.dropSummaryCard.isVisible = false
            binding.dropsList.isVisible = false
            binding.empty.isVisible = true
            binding.retryButton.isVisible = false
            binding.filterButton.isVisible = false
            binding.viewDropsButton.isVisible = false
            binding.empty.text = getString(R.string.stream_drops_empty)
            return
        }

        binding.dropSummaryCard.isVisible = true
        binding.empty.isVisible = false
        binding.dropsList.isVisible = true
        val inProgress = campaigns.sumOf { campaign ->
            campaign.drops.count { drop ->
                inventory.firstOrNull { it.id == drop.id }?.let { accountDrop ->
                    !accountDrop.isClaimed &&
                        (accountDrop.displayedCurrentMinutesWatched > 0 || accountDrop.isClaimable)
                } == true
            }
        }
        val ready = campaigns.sumOf { campaign ->
            campaign.drops.count { drop ->
                inventory.firstOrNull { it.id == drop.id }?.isClaimable == true
            }
        }
        binding.summary.text = if (ready > 0) {
            getString(
                R.string.stream_drops_available_summary_ready,
                campaigns.sumOf { it.drops.size },
                inProgress,
                ready,
            )
        } else {
            getString(
                R.string.stream_drops_available_summary,
                campaigns.sumOf { it.drops.size },
                inProgress,
            )
        }
        campaigns.firstOrNull()?.imageUrl?.takeIf(String::isNotBlank)?.let { image ->
            binding.heroImage.loadDropImage(image, TwitchDropImageSource.ORIGINAL)
            binding.heroImage.isClickable = true
            binding.heroImage.isFocusable = true
            binding.heroImage.setOnClickListener {
                showDropImage(
                    image,
                    campaigns.firstNotNullOfOrNull { it.name ?: it.localizedTitle ?: it.gameName },
                    TwitchDropImageSource.ORIGINAL,
                )
            }
        } ?: run {
            binding.heroImage.setImageResource(R.drawable.ic_drops)
            binding.heroImage.isClickable = false
            binding.heroImage.isFocusable = false
            binding.heroImage.setOnClickListener(null)
        }
        binding.heroImage.contentDescription = getString(
            R.string.stream_drops_campaign_image,
            campaigns.firstNotNullOfOrNull { it.name ?: it.gameName } ?: getString(R.string.drops),
        )
        binding.filterButton.isVisible = campaigns.isNotEmpty()
        binding.viewDropsButton.isVisible = campaigns.isNotEmpty()
        adapter.submitList(campaigns, inventory, claimingId)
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
            inventory = repository.inventory.value.drops
            render()
            if (!success && isAdded) {
                Toast.makeText(requireContext(), R.string.drops_claim_failed, Toast.LENGTH_SHORT).show()
            }
        }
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
        private const val TAG = "streamDrops"

        fun show(fragment: Fragment, stream: Stream) {
            if (!fragment.isAdded || fragment.childFragmentManager.isStateSaved) return
            if (fragment.childFragmentManager.findFragmentByTag(TAG) != null) return
            newInstance(stream).show(fragment.childFragmentManager, TAG)
        }

        private fun newInstance(stream: Stream) = StreamDropsBottomSheet().apply {
            arguments = Bundle().apply { putParcelable(ARG_STREAM, stream) }
        }
    }
}

private sealed interface StreamDropsRow {
    data class Campaign(
        val value: TwitchChannelDropCampaign,
        val completedDays: Int,
        val totalDays: Int,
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
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    private var rows: List<StreamDropsRow> = emptyList()
    private var claimingId: String? = null

    fun submitList(
        campaigns: List<TwitchChannelDropCampaign>,
        inventory: List<TwitchDrop>,
        claimingId: String? = null,
    ) {
        this.claimingId = claimingId
        val inventoryById = inventory.associateBy { it.id }
        rows = campaigns
            .sortedBy { campaignPriority(it, inventoryById) }
            .flatMap { campaign ->
                val days = campaign.drops.mapNotNull { it.dayIndex }.distinct().sorted()
                val claimedDays = campaign.drops.mapNotNull { drop ->
                    val day = drop.dayIndex ?: return@mapNotNull null
                    if (inventoryById[drop.id]?.isClaimed == true) day else null
                }.toSet()
                listOf(
                    StreamDropsRow.Campaign(
                        value = campaign,
                        completedDays = claimedDays.size,
                        totalDays = days.size,
                    ),
                ) + campaign.drops
                    .sortedWith(
                        compareBy<TwitchChannelDrop> { it.dayIndex ?: Int.MAX_VALUE }
                            .thenBy { inventoryById[it.id]?.isClaimed == true }
                            .thenBy { it.requiredMinutesWatched },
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

    /** Ready first, then counting, then unstarted, claimed campaigns last. */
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
            // No inventory row yet means not started, not finished.
            allClaimed -> 3
            else -> 2
        }
    }

    override fun getItemViewType(position: Int): Int =
        if (rows[position] is StreamDropsRow.Campaign) CAMPAIGN else DROP

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        if (viewType == CAMPAIGN) {
            CampaignViewHolder(TextView(parent.context).apply {
                setPadding(4, 18, 4, 6)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
            })
        } else {
            DropViewHolder(ItemStreamDropBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is StreamDropsRow.Campaign -> (holder as CampaignViewHolder).bind(row)
            is StreamDropsRow.Drop -> (holder as DropViewHolder).bind(row, claimingId, onClaim, onImageClick)
        }
    }

    override fun getItemCount(): Int = rows.size

    private class CampaignViewHolder(private val view: TextView) : RecyclerView.ViewHolder(view) {
        fun bind(row: StreamDropsRow.Campaign) {
            val campaign = row.value
            view.text = listOfNotNull(
                campaign.name ?: campaign.localizedTitle,
                campaign.gameName,
                if (row.totalDays > 1) {
                    view.context.getString(
                        R.string.stream_drops_days_complete,
                        row.completedDays,
                        row.totalDays,
                    )
                } else null,
                campaign.endTime?.formatCampaignEnd(view.context),
            ).joinToString(" · ")
        }
    }

    private class DropViewHolder(private val binding: ItemStreamDropBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(
            row: StreamDropsRow.Drop,
            claimingId: String?,
            onClaim: (TwitchDrop) -> Unit,
            onImageClick: (String, String?, TwitchDropImageSource) -> Unit,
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
            binding.reward.text = rewardNames
                .filterNot { it == binding.title.text }
                .joinToString(", ")
            binding.reward.isVisible = binding.reward.text.isNotBlank()
            val showDayStrip = row.days.size > 1
            binding.requirement.text = requirementText(context, drop, showDay = !showDayStrip)
            binding.dayStrip.isVisible = showDayStrip
            if (showDayStrip) {
                binding.dayStrip.text = row.days.joinToString("   ") { day ->
                    val mark = when {
                        day in row.claimedDays -> "✓"
                        day == drop.dayIndex -> "●"
                        else -> "○"
                    }
                    "Day $day $mark"
                }
                binding.dayStrip.contentDescription = binding.dayStrip.text
            }

            val requiredMinutes = drop.requiredMinutesWatched.takeIf { it > 0 }
                ?: accountDrop?.requiredMinutesWatched
                ?: 0
            val hasWatchRequirement = requiredMinutes > 0
            val isClaimed = accountDrop?.isClaimed == true
            val isClaimable = accountDrop?.isClaimable == true
            val watched = accountDrop?.displayedCurrentMinutesWatched ?: 0

            // Always show the bar, even at zero. A hidden bar looks like missing info.
            binding.progress.isVisible = hasWatchRequirement
            binding.progressText.isVisible = hasWatchRequirement
            binding.progress.progress = when {
                isClaimed -> 100
                requiredMinutes <= 0 -> 0
                else -> (watched * 100 / requiredMinutes).coerceIn(0, 100)
            }
            binding.progressText.text = getStringProgress(
                context,
                watched = if (isClaimed) requiredMinutes else watched,
                required = requiredMinutes,
            )
            binding.status.text = when {
                isClaimed && drop.dayIndex != null -> context.getString(R.string.stream_drops_day_complete)
                isClaimed -> context.getString(R.string.drops_claimed)
                isClaimable -> context.getString(R.string.stream_drops_ready)
                hasWatchRequirement && watched >= requiredMinutes ->
                    context.getString(R.string.stream_drops_watching)
                hasWatchRequirement && watched > 0 -> context.getString(
                    R.string.stream_drops_minutes_left,
                    (requiredMinutes - watched).coerceAtLeast(1),
                )
                hasWatchRequirement -> context.getString(R.string.stream_drops_not_started)
                else -> ""
            }
            binding.status.isVisible = binding.status.text.isNotBlank()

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
            if (image.isNullOrBlank()) binding.image.setImageResource(R.drawable.ic_drops) else binding.image.load(image)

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

        private fun getStringProgress(context: Context, watched: Int, required: Int): String =
            context.getString(R.string.stream_drops_progress_minutes, watched, required)

        private fun requirementText(
            context: Context,
            drop: TwitchChannelDrop,
            showDay: Boolean,
        ): String = buildList {
            drop.dropTypeLabel?.let { add(it) }
            if (showDay) drop.dayLabel?.let { add(it) }
            if (drop.requiredSubs > 0) {
                add(context.resources.getQuantityString(R.plurals.stream_drops_sub_requirement, drop.requiredSubs, drop.requiredSubs))
            }
            if (isEmpty() && drop.isEventBased) add(context.getString(R.string.stream_drops_event_requirement))
            formatDropRemaining(context, drop.endTime)?.let { add(it) }
        }.joinToString(" · ")
    }

    private companion object {
        const val CAMPAIGN = 0
        const val DROP = 1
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
