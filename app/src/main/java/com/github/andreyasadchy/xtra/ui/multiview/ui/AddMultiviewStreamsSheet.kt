package com.github.andreyasadchy.xtra.ui.multiview.ui

import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.paging.LoadState
import androidx.recyclerview.widget.LinearLayoutManager
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.databinding.FragmentAddMultiviewStreamsBinding
import com.github.andreyasadchy.xtra.model.ui.Stream
import com.github.andreyasadchy.xtra.repository.streamfeed.RefreshReason
import com.github.andreyasadchy.xtra.ui.common.StreamsCompactAdapter
import com.github.andreyasadchy.xtra.ui.following.streams.FollowedStreamsViewModel
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class AddMultiviewStreamsSheet : BottomSheetDialogFragment() {
    private var _binding: FragmentAddMultiviewStreamsBinding? = null
    private val binding get() = _binding!!
    private val followedStreamsViewModel: FollowedStreamsViewModel by viewModels {
        FollowedStreamsViewModel.FollowedStreamsViewModelFactory
    }
    private val selected = linkedMapOf<String, Stream>()
    private lateinit var adapter: StreamsCompactAdapter
    private var excluded: Set<String> = emptySet()
    private var maxSelection = 1
    private var anchorSide: String = SIDE_CENTER
    private var submitted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        excluded = requireArguments().getStringArrayList(ARG_EXCLUDED).orEmpty().toSet()
        maxSelection = requireArguments().getInt(ARG_MAX_SELECTION, 1).coerceAtLeast(1)
        anchorSide = requireArguments().getString(ARG_SIDE, SIDE_CENTER) ?: SIDE_CENTER
        @Suppress("DEPRECATION")
        savedInstanceState?.getParcelableArrayList<Stream>(KEY_SELECTED)?.forEach { stream ->
            stableIdentity(stream)?.let { identity -> selected[identity] = stream }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        _binding = FragmentAddMultiviewStreamsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = StreamsCompactAdapter(
            fragment = this,
            selectTag = {},
            showGame = true,
            onStreamClick = ::toggleSelection,
            recordSearchHistory = false,
            isStreamExcluded = { stableIdentity(it) in excluded },
            isStreamSelected = { stableIdentity(it) in selected },
        )
        binding.streamList.apply {
            layoutManager = LinearLayoutManager(requireContext())
            itemAnimator = null
            isNestedScrollingEnabled = true
            setHasFixedSize(false)
            setItemViewCacheSize(12)
            this.adapter = this@AddMultiviewStreamsSheet.adapter
        }
        binding.cancelButton.setOnClickListener { dismiss() }
        binding.addButton.setOnClickListener { submitSelection() }
        binding.errorState.setOnClickListener { adapter.retry() }
        updateSelectionUi()

        followedStreamsViewModel.syncCurrentAccount()
        followedStreamsViewModel.refreshCurrent(RefreshReason.SCREEN_VISIBLE)

        viewLifecycleOwner.lifecycleScope.launch {
            followedStreamsViewModel.pagingFlow.collectLatest { adapter.submitData(it) }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            adapter.loadStateFlow.collectLatest { states ->
                val loading = states.refresh is LoadState.Loading
                val error = states.refresh is LoadState.Error
                binding.loading.isVisible = loading && adapter.itemCount == 0
                binding.errorState.isVisible = error && adapter.itemCount == 0
                binding.emptyState.isVisible = !loading && !error && states.refresh is LoadState.NotLoading && adapter.itemCount == 0
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.setOnShowListener { configureBottomSheet() }
        configureBottomSheet()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        configureBottomSheet()
    }

    private fun configureBottomSheet() {
        val dlg = dialog ?: return
        val sheet = dlg.findViewById<View>(MaterialR.id.design_bottom_sheet) ?: return
        val dm = resources.displayMetrics
        val density = dm.density
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        if (isLandscape) {
            val targetHeight = (dm.heightPixels * 0.98f).roundToInt()
            val targetWidth = when (anchorSide) {
                SIDE_LEFT, SIDE_RIGHT -> (dm.widthPixels * 0.42f).roundToInt()
                    .coerceIn((310f * density).roundToInt(), (460f * density).roundToInt())
                    .coerceAtMost(dm.widthPixels)
                else -> (dm.widthPixels * 0.60f).roundToInt()
                    .coerceIn((360f * density).roundToInt(), (640f * density).roundToInt())
                    .coerceAtMost(dm.widthPixels)
            }
            val gravity = when (anchorSide) {
                SIDE_LEFT -> Gravity.LEFT or Gravity.CENTER_VERTICAL
                SIDE_RIGHT -> Gravity.RIGHT or Gravity.CENTER_VERTICAL
                else -> Gravity.CENTER
            }
            dlg.window?.apply {
                setLayout(targetWidth, targetHeight)
                setGravity(gravity)
            }
            _binding?.root?.minimumHeight = targetHeight
            sheet.layoutParams = sheet.layoutParams.apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = targetHeight
            }
            sheet.requestLayout()
            BottomSheetBehavior.from(sheet).apply {
                skipCollapsed = true
                isFitToContents = true
                maxWidth = targetWidth
                peekHeight = targetHeight
                isHideable = true
                state = BottomSheetBehavior.STATE_EXPANDED
            }
            sheet.post {
                if (!isAdded) return@post
                val currentSheet = dialog?.findViewById<View>(MaterialR.id.design_bottom_sheet) ?: return@post
                BottomSheetBehavior.from(currentSheet).state = BottomSheetBehavior.STATE_EXPANDED
            }
        } else {
            val targetHeight = (dm.heightPixels * 0.88f).roundToInt()
            dlg.window?.apply {
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setGravity(Gravity.BOTTOM)
            }
            _binding?.root?.minimumHeight = targetHeight
            if (sheet.layoutParams.height != targetHeight) {
                sheet.layoutParams = sheet.layoutParams.apply { height = targetHeight }
                sheet.requestLayout()
            }
            BottomSheetBehavior.from(sheet).apply {
                skipCollapsed = true
                isFitToContents = true
                peekHeight = targetHeight
                isHideable = true
                state = BottomSheetBehavior.STATE_EXPANDED
            }
            sheet.post {
                if (!isAdded) return@post
                val currentSheet = dialog?.findViewById<View>(MaterialR.id.design_bottom_sheet) ?: return@post
                BottomSheetBehavior.from(currentSheet).state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
    }

    private fun toggleSelection(stream: Stream) {
        val identity = stableIdentity(stream) ?: return
        if (identity in excluded) return
        if (selected.remove(identity) == null) {
            if (selected.size >= maxSelection) return
            selected[identity] = stream
        }
        adapter.refreshSelection()
        updateSelectionUi()
    }

    private fun updateSelectionUi() {
        if (_binding == null) return
        binding.addButton.text = getString(R.string.multiview_picker_add, selected.size)
        binding.addButton.isEnabled = selected.isNotEmpty()
    }

    private fun submitSelection() {
        if (selected.isEmpty()) return
        submitted = true
        parentFragmentManager.setFragmentResult(RESULT_KEY, Bundle().apply {
            putParcelableArrayList(RESULT_STREAMS, ArrayList(selected.values))
        })
        dismiss()
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        if (!submitted) {
            parentFragmentManager.setFragmentResult(DISMISSED_KEY, Bundle())
        }
        super.onDismiss(dialog)
    }

    override fun onDestroyView() {
        _binding?.streamList?.adapter = null
        _binding = null
        super.onDestroyView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putParcelableArrayList(KEY_SELECTED, ArrayList(selected.values))
        super.onSaveInstanceState(outState)
    }

    private fun stableIdentity(stream: Stream): String? {
        return stream.channelId?.takeIf { it.isNotBlank() }?.let { "id:${it.lowercase()}" }
            ?: stream.channelLogin?.takeIf { it.isNotBlank() }?.let { "login:${it.lowercase()}" }
            ?: stream.id?.takeIf { it.isNotBlank() }?.let { "stream:${it.lowercase()}" }
    }

    companion object {
        const val TAG = "multiview_add_streams"
        const val RESULT_KEY = "multiview_add_streams_result"
        const val RESULT_STREAMS = "multiview_added_streams"
        const val DISMISSED_KEY = "multiview_add_streams_dismissed"
        const val SIDE_LEFT = "left"
        const val SIDE_RIGHT = "right"
        const val SIDE_CENTER = "center"
        private const val ARG_EXCLUDED = "multiview_excluded_streams"
        private const val ARG_MAX_SELECTION = "multiview_max_selection"
        private const val ARG_SIDE = "multiview_anchor_side"
        private const val KEY_SELECTED = "multiview_selected_streams"

        fun newInstance(
            excluded: List<String>,
            maxSelection: Int,
            side: String = SIDE_CENTER,
        ): AddMultiviewStreamsSheet {
            return AddMultiviewStreamsSheet().apply {
                arguments = Bundle().apply {
                    putStringArrayList(ARG_EXCLUDED, ArrayList(excluded))
                    putInt(ARG_MAX_SELECTION, maxSelection)
                    putString(ARG_SIDE, side)
                }
            }
        }
    }
}
