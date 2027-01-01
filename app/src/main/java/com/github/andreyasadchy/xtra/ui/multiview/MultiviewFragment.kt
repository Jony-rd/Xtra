package com.github.andreyasadchy.xtra.ui.multiview

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ClipData
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.provider.Settings
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.databinding.FragmentMultiviewBinding
import com.github.andreyasadchy.xtra.databinding.PlayerVolumeBinding
import com.github.andreyasadchy.xtra.model.ui.Stream
import com.github.andreyasadchy.xtra.ui.chat.ChatFragment
import com.github.andreyasadchy.xtra.ui.main.MainActivity
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewBackgroundControlBridge
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewBackgroundPlaybackService
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewPlaybackSnapshot
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewQualityMode
import com.github.andreyasadchy.xtra.ui.multiview.ui.AddMultiviewStreamsSheet
import com.github.andreyasadchy.xtra.ui.multiview.ui.MultiviewLayoutManager
import com.github.andreyasadchy.xtra.ui.multiview.ui.MultiviewLayoutMode
import com.github.andreyasadchy.xtra.ui.multiview.ui.MultiviewLayoutPlan
import com.github.andreyasadchy.xtra.ui.multiview.ui.MultiviewOverlayPipController
import com.github.andreyasadchy.xtra.ui.multiview.ui.MultiviewSlotView
import com.github.andreyasadchy.xtra.ui.multiview.ui.MultiviewStreamDeckDialog
import com.github.andreyasadchy.xtra.ui.multiview.ui.StreamDeckKnobSide
import com.github.andreyasadchy.xtra.ui.player.SleepTimerDialog
import com.github.andreyasadchy.xtra.ui.player.PlayerSwipeBrightnessViewModel
import com.github.andreyasadchy.xtra.ui.player.PlayerSwipeGestureController
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.prefs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MultiviewFragment : Fragment(R.layout.fragment_multiview) {
    private var _binding: FragmentMultiviewBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MultiviewViewModel by activityViewModels { MultiviewViewModel.MultiviewViewModelFactory }
    private val slotViews = linkedMapOf<String, MultiviewSlotView>()
    private val controlsHandler = Handler(Looper.getMainLooper())
    private val hideControls = Runnable {
        if (controlsLockCount > 0) return@Runnable
        if (_binding?.controlsOverlay?.parent !== _binding?.chatHeader) {
            setControlsOverlayVisible(false)
        }
        slotViews.values.forEach { it.setControlsVisible(false) }
    }
    private val healthTickerRunnable = object : Runnable {
        override fun run() {
            updateChatHealthPill()
            controlsHandler.postDelayed(this, 1000L)
        }
    }
    private var latestState = MultiviewSessionState()
    private var latestPlayback: Map<String, MultiviewPlaybackSnapshot> = emptyMap()
    private var renderedChatKey: String? = null
    private var renderedLayoutKey: String? = null
    private var previousNavBarVisibility = View.VISIBLE
    private var controlsLockCount = 0
    private var suppressBackgroundOnNextStop = false
    private var previousCutoutMode: Int? = null
    private var lastImeBottom = 0
    private var lastRootWidth = 0
    private var lastRootHeight = 0
    private var lastContentWidth = 0
    private var lastContentHeight = 0
    private var isChatEmoteMenuOpen = false
    private var isUpdatingChat = false
    private var controlsVisibleAtTouchDown = false
    private val tmpTouchRect = android.graphics.Rect()
    private var pipEnteredFromPortrait = false

    // Brightness/volume swipe, main stream only. Same shared settings and
    // brightness state as the single-stream player (activityViewModels).
    private val swipeBrightnessViewModel: PlayerSwipeBrightnessViewModel by activityViewModels()
    private var swipeGestureController: PlayerSwipeGestureController? = null
    private var swipeControllerIdentity: String? = null
    private var floatingClipPreview: com.github.andreyasadchy.xtra.ui.multiview.ui.MultiviewFloatingClipPreview? = null

    // Toolbar buttons meant to hold your own artwork: full button = full
    // image, no padding. Add a button's id here to make it swap-only too.
    private val CUSTOM_ICON_BUTTON_IDS = setOf(
        R.id.backButton,
        R.id.orientationButton,
        R.id.pipButton,
        R.id.chatButton,
        R.id.seekToLiveButton,
        R.id.streamDeckLeftButton,
        R.id.streamDeckButton,
        R.id.streamDeckRightButton,
        R.id.fillButton,
        R.id.addStreamButton,
        R.id.layoutButton,
    )
    private var previousRequestedOrientation: Int? = null

    private val bindingOrNull: FragmentMultiviewBinding?
        get() = _binding

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentMultiviewBinding.bind(view)

        requireActivity().findViewById<View>(R.id.navBarContainer)?.let { navBar ->
            previousNavBarVisibility = navBar.visibility
            navBar.visibility = View.GONE
        }

        // Full-immersive multiview: never pad for system bars or the display
        // cutout — the streams own the whole screen. Only the IME may push
        // content up so the chat input stays visible while typing.
        ViewCompat.setOnApplyWindowInsetsListener(binding.multiviewRoot) { root, insets ->
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            root.updatePadding(top = 0, bottom = ime.bottom, left = 0, right = 0)
            if (ime.bottom != lastImeBottom) {
                lastImeBottom = ime.bottom
                root.post { if (_binding != null) updateOrientationLayout() }
            }
            insets
        }

        // Portrait heights depend on the real screen width/height, so redo the
        // sizing whenever the root actually changes size (rotation, split screen).
        binding.multiviewRoot.addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
            val width = right - left
            val height = bottom - top
            if (width != lastRootWidth || height != lastRootHeight) {
                lastRootWidth = width
                lastRootHeight = height
                v.post { if (_binding != null) updateOrientationLayout() }
            }
        }

        binding.multiviewContent.addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
            val width = right - left
            val height = bottom - top
            if (width != lastContentWidth || height != lastContentHeight) {
                lastContentWidth = width
                lastContentHeight = height
                v.post { if (_binding != null) renderTileBounds() }
            }
        }

        enterImmersiveMode()

        binding.backButton.setOnClickListener { findNavController().popBackStack() }
        binding.orientationButton.setOnClickListener { toggleMultiviewOrientation() }
        binding.addStreamButton.setOnClickListener { showAddStreamSheet() }
        binding.chatButton.setOnClickListener { toggleChat() }
        binding.layoutButton.setOnClickListener { toggleLayoutMode() }
        binding.flipChatLeftButton.setOnClickListener {
            viewModel.toggleChatSide()
            revealControls()
        }
        binding.flipChatRightButton.setOnClickListener {
            viewModel.toggleChatSide()
            revealControls()
        }
        binding.videoGrid.setOnClickListener {
            if (binding.controlsOverlay.parent !== binding.chatHeader && binding.controlsOverlay.isVisible) {
                hideControlsOverlayNow()
            } else {
                revealControls()
            }
        }
        binding.multiviewScreenRoot.onDispatchTouchListener = { ev ->
            val currentBinding = _binding
            if (currentBinding != null) {
                val overlay = currentBinding.controlsOverlay
                val floatingToolbar = overlay.parent !== currentBinding.chatHeader
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        controlsVisibleAtTouchDown = floatingToolbar && overlay.isVisible
                        if (controlsVisibleAtTouchDown && controlsLockCount == 0) {
                            val x = ev.rawX.toInt()
                            val y = ev.rawY.toInt()
                            val onToolbar = overlay.getGlobalVisibleRect(tmpTouchRect) &&
                                tmpTouchRect.contains(x, y)
                            if (onToolbar) {
                                controlsHandler.removeCallbacks(hideControls)
                                controlsHandler.postDelayed(hideControls, CONTROLS_TIMEOUT_MS)
                            } else if (currentBinding.chatContainer.isVisible &&
                                currentBinding.chatContainer.getGlobalVisibleRect(tmpTouchRect) &&
                                tmpTouchRect.contains(x, y)
                            ) {
                                hideControlsOverlayNow()
                            }
                        }
                    }
                }
            }
        }
        binding.fillButton.setOnClickListener { viewModel.setFillVideo(!latestState.fillVideo) }
        binding.pipButton.setOnClickListener { launchMultiviewPip() }
        binding.seekToLiveButton.setOnClickListener { seekAllToLive(forceReload = false) }
        binding.seekToLiveButton.setOnLongClickListener {
            seekAllToLive(forceReload = true)
            Toast.makeText(requireContext(), R.string.multiview_refreshing_live, Toast.LENGTH_SHORT).show()
            true
        }
        binding.streamDeckLeftButton.setOnClickListener {
            showStreamDeckPanel(
                knobSide = StreamDeckKnobSide.LEFT,
                toggleButton = binding.streamDeckLeftButton,
            )
        }
        binding.streamDeckRightButton.setOnClickListener {
            showStreamDeckPanel(
                knobSide = StreamDeckKnobSide.RIGHT,
                toggleButton = binding.streamDeckRightButton,
            )
        }
        binding.streamDeckButton.setOnClickListener {
            showStreamDeckPanel(
                knobSide = StreamDeckKnobSide.NONE,
                toggleButton = binding.streamDeckButton,
            )
        }
        binding.chatHeader.apply {
            minimumHeight = dp(CHAT_HEADER_DP)
            updatePadding(top = 0, bottom = 0)
        }
        floatingClipPreview = com.github.andreyasadchy.xtra.ui.multiview.ui.MultiviewFloatingClipPreview(
            context = requireContext(),
            host = binding.chatContent,
            scope = viewLifecycleOwner.lifecycleScope,
        )
        com.github.andreyasadchy.xtra.ui.chat.InlineClipPreviewHost.onClipSelected = { url ->
            val currentBinding = _binding
            val preview = floatingClipPreview
            if (currentBinding != null && preview != null &&
                !isEffectiveLandscape() && currentBinding.chatContainer.isVisible
            ) {
                preview.show(url)
                true
            } else {
                false
            }
        }

        childFragmentManager.setFragmentResultListener(
            AddMultiviewStreamsSheet.RESULT_KEY,
            viewLifecycleOwner,
        ) { _, result ->
            unlockControls()
            result.parcelableArrayList<Stream>(AddMultiviewStreamsSheet.RESULT_STREAMS)?.let(viewModel::addStreams)
        }
        childFragmentManager.setFragmentResultListener(
            AddMultiviewStreamsSheet.DISMISSED_KEY,
            viewLifecycleOwner,
        ) { _, _ ->
            unlockControls()
        }

        val initialStreams = arguments?.parcelableArrayList<Stream>(ARG_STREAMS)
        val initialStream = arguments?.parcelable<Stream>(ARG_STREAM)
        val streamsToInit = if (!initialStreams.isNullOrEmpty()) initialStreams else listOfNotNull(initialStream)
        if (streamsToInit.isNotEmpty()) {
            viewModel.initialize(streamsToInit.firstOrNull())
        }
        streamsToInit.forEach { stream ->
            val identity = MultiviewSessionReducer.stableIdentity(stream)
            if (identity != null && viewModel.state.value.streams.none {
                    MultiviewSessionReducer.stableIdentity(it).equals(identity, true)
                }
            ) {
                if (viewModel.state.value.streams.size >= 4) {
                    val targetIdentity = viewModel.state.value.identities.lastOrNull()
                    if (targetIdentity != null) {
                        viewModel.replaceStream(targetIdentity, stream)
                    }
                } else {
                    viewModel.addStreams(listOf(stream))
                }
            }
        }
        viewModel.startRaidMonitoring()
        updateOrientationLayout()
        binding.multiviewRoot.doOnLayout { updateOrientationLayout() }
        revealControls()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.state.collectLatest { state ->
                        latestState = state
                        render()
                    }
                }
                launch {
                    viewModel.playback.collectLatest { playback ->
                        latestPlayback = playback
                        render()
                    }
                }
            }
        }

        requireActivity().onBackPressedDispatcher.addCallback(
            viewLifecycleOwner,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (MultiviewStreamDeckDialog.dismiss()) {
                        return
                    }
                    if (latestState.focusedIdentity != null) {
                        viewModel.setFocus(null)
                        revealControls()
                    } else {
                        isEnabled = false
                        requireActivity().onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        )
    }

    override fun onStart() {
        super.onStart()
        controlsHandler.post(healthTickerRunnable)
        if ((activity as? MainActivity)?.playerFragment != null) return
        (requireContext().applicationContext as XtraApp).xtraModule.streamPreviewCoordinator.apply {
            setMultiviewPlaybackActive(true)
            setMultiviewPickerActive(false)
        }
        enterImmersiveMode()
        (activity as? MainActivity)?.prepareMultiviewPictureInPicture()
        if (MultiviewOverlayPipController.isActive) {
            MultiviewOverlayPipController.dismiss(stopPlayback = false)
        }
        viewModel.onStart()
        // Always re-attach every live slot TextureView unconditionally so returning from
        // overlay PiP (even if the overlay already detached first) never shows a black screen.
        renderedLayoutKey = null
        slotViews.forEach { (identity, slotView) ->
            viewModel.playbackCoordinator.attach(identity, slotView.playerView)
        }
        render()
        _binding?.videoGrid?.post {
            if (_binding == null || !isAdded) return@post
            slotViews.forEach { (identity, slotView) ->
                viewModel.playbackCoordinator.attach(identity, slotView.playerView)
            }
        }
    }

    override fun onStop() {
        if (activity?.isChangingConfigurations != true) {
            swipeGestureController?.endSession(restoreBrightness = true)
        }
        controlsHandler.removeCallbacks(healthTickerRunnable)
        MultiviewStreamDeckDialog.dismiss()
        (requireContext().applicationContext as XtraApp).xtraModule.streamPreviewCoordinator.apply {
            setMultiviewPickerActive(false)
            setMultiviewPlaybackActive(false)
        }
        exitImmersiveMode()
        if ((activity as? MainActivity)?.playerFragment != null) {
            suppressBackgroundOnNextStop = false
            super.onStop()
            return
        }
        val inPictureInPicture = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            requireActivity().isInPictureInPictureMode) || MultiviewOverlayPipController.isActive
        val allowBackground = !suppressBackgroundOnNextStop
        suppressBackgroundOnNextStop = false
        viewModel.onStop(allowBackground = allowBackground, inPictureInPicture = inPictureInPicture)
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        MultiviewStreamDeckDialog.dismiss()
        val currentBinding = _binding ?: return
        activity?.findViewById<View>(R.id.navBarContainer)?.visibility = View.GONE
        enterImmersiveMode()
        currentBinding.root.post {
            if (_binding == null || !isAdded) return@post
            activity?.findViewById<View>(R.id.navBarContainer)?.visibility = View.GONE
            enterImmersiveMode()
        }
        updateOrientationLayout()
        render()
    }

    private fun enterImmersiveMode() {
        val mainActivity = activity as? MainActivity ?: return
        val window = mainActivity.window
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (previousCutoutMode == null) {
                previousCutoutMode = window.attributes.layoutInDisplayCutoutMode
            }
            // SHORT_EDGES lets content render into the camera cutout area,
            // which removes the black bar beside the camera in landscape.
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        // Re-dispatch insets so the activity clears the navHostFragment
        // cutout margins while multiview is open.
        window.decorView.requestApplyInsets()
    }

    private fun exitImmersiveMode() {
        val mainActivity = activity ?: return
        val window = mainActivity.window
        WindowCompat.getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
        val cutoutMode = previousCutoutMode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && cutoutMode != null) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = cutoutMode
            }
            previousCutoutMode = null
        }
        window.decorView.requestApplyInsets()
    }

    override fun onDestroyView() {
        isChatEmoteMenuOpen = false
        (context?.applicationContext as? XtraApp)?.xtraModule?.streamPreviewCoordinator?.apply {
            setMultiviewPickerActive(false)
            setMultiviewPlaybackActive(false)
        }
        _binding?.multiviewScreenRoot?.onDispatchTouchListener = null
        com.github.andreyasadchy.xtra.ui.chat.InlineClipPreviewHost.onClipSelected = null
        floatingClipPreview?.release()
        floatingClipPreview = null
        MultiviewStreamDeckDialog.dismiss()
        viewModel.stopRaidMonitoring()
        swipeGestureController?.release(restoreBrightness = true)
        swipeGestureController = null
        swipeControllerIdentity = null
        previousRequestedOrientation?.let { activity?.requestedOrientation = it }
        previousRequestedOrientation = null
        controlsHandler.removeCallbacks(hideControls)
        controlsHandler.removeCallbacks(healthTickerRunnable)
        if (activity?.isChangingConfigurations == false && activity?.isInPictureInPictureMode == false) {
            viewModel.playbackCoordinator.markReopenRefreshRequired()
        }
        controlsLockCount = 0
        slotViews.forEach { (identity, slotView) ->
            viewModel.playbackCoordinator.detach(identity, slotView.playerView)
            (slotView.parent as? ViewGroup)?.removeView(slotView)
        }
        slotViews.clear()
        childFragmentManager.fragments
            .filter { it.id == R.id.chatContent }
            .forEach(::releaseChatFragment)
        renderedChatKey = null
        renderedLayoutKey = null
        (activity as? MainActivity)?.clearMultiviewPictureInPicture()
        activity?.findViewById<View>(R.id.navBarContainer)?.visibility = previousNavBarVisibility
        exitImmersiveMode()
        _binding = null
        super.onDestroyView()
    }

    private fun render() {
        val binding = _binding ?: return
        val state = latestState
        val desired = state.streams.mapNotNull { stream ->
            MultiviewSessionReducer.stableIdentity(stream)?.let { it to stream }
        }.toMap()

        slotViews.keys.toList().filterNot(desired::containsKey).forEach { identity ->
            slotViews.remove(identity)?.let { slotView ->
                viewModel.playbackCoordinator.detach(identity, slotView.playerView)
                (slotView.parent as? ViewGroup)?.removeView(slotView)
            }
        }
        desired.forEach { (identity, stream) ->
            if (identity !in slotViews) {
                slotViews[identity] = createSlotView(identity)
            }
            slotViews.getValue(identity).bind(
                identity = identity,
                stream = stream,
                snapshot = latestPlayback[identity],
                audioVolume = viewModel.audioVolume(identity),
                focused = identity.equals(state.focusedIdentity, true),
                fillVideo = state.fillVideo,
            )
        }
        updateMainStreamSwipeControls(state)

        viewModel.playbackCoordinator.sync(
            streams = state.streams,
            activeIdentity = state.activeIdentity,
            focusedIdentity = state.focusedIdentity,
            qualityMode = state.qualityMode,
            qualityOverrides = state.qualityOverrides,
            audioVolumes = state.audioVolumes,
        )
        applyLayout(state)
        updateOrientationLayout()
        updateToolbar(state)
        updateChat(state)
        binding.videoGrid.doOnLayout {
            if (_binding != null) renderTileBounds()
        }
    }

    /**
     * Attaches brightness/volume swipe to whichever stream currently counts as
     * "main" (focused, else audio-active, else the first stream) and detaches
     * it from anywhere else. Skips the work entirely when the main stream
     * hasn't changed, so this is safe to call on every render().
     */
    private fun updateMainStreamSwipeControls(state: MultiviewSessionState) {
        if (_binding == null) return
        if (swipeGestureController == null) {
            val controller = PlayerSwipeGestureController(
                context = requireContext(),
                window = requireActivity().window,
                brightness = swipeBrightnessViewModel,
                host = binding.multiviewContent,
                getSpeed = { null },
                setSpeed = { },
            )
            swipeGestureController = controller
        }
        slotViews.values.forEach { it.swipeController = swipeGestureController }
    }

    /**
     * Forces multiview into whichever orientation it isn't currently in, ignoring
     * the phone's own rotation-lock setting (same thing video apps do). Uses the
     * "sensor" variants so the phone can still flip between the two landscape
     * directions (or upright/upside-down portrait) once forced into that plane.
     * Whatever the orientation was before the first tap is restored when you leave
     * multiview, so the rest of the app goes back to normal.
     */
    private fun toggleMultiviewOrientation() {
        val currentBinding = _binding ?: return
        val hostActivity = activity ?: return
        if (previousRequestedOrientation == null) {
            previousRequestedOrientation = hostActivity.requestedOrientation
        }
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        hostActivity.requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        currentBinding.root.postDelayed({
            if (_binding == null || !isAdded) return@postDelayed
            activity?.findViewById<View>(R.id.navBarContainer)?.visibility = View.GONE
            enterImmersiveMode()
        }, 150)
    }

    private fun createSlotView(identity: String): MultiviewSlotView {
        return MultiviewSlotView(requireContext()).apply {
            onTap = {
                val floatingToolbar = _binding?.controlsOverlay?.parent !== _binding?.chatHeader
                if (floatingToolbar && !controlsVisibleAtTouchDown) {
                    revealControls(this)
                } else {
                    viewModel.setActive(identity)
                    if (latestState.chatVisible || isSpecialSideChatLayout()) {
                        // keep the toggle as it is (on or off), only switch whose chat is shown
                        viewModel.setChat(latestState.chatVisible, identity = identity)
                    }
                    if (controlsVisibleAtTouchDown && floatingToolbar && controlsLockCount == 0) {
                        hideControlsOverlayNow()
                    } else {
                        revealControls(this)
                    }
                }
            }
            onDoubleTap = {
                val unfocus = latestState.focusedIdentity.equals(identity, true)
                viewModel.setFocus(if (unfocus) null else identity)
                if (!unfocus) followChatInSpecialSideChatLayout(identity)
                revealControls(this)
            }
            onLongPress = {
                revealControls(this)
                showSlotMenu(this)
            }
            onOverflow = {
                revealControls(this)
                showSlotMenu(this)
            }
            onAudioClick = {
                viewModel.toggleAudio(identity)
                revealControls(this)
            }
            onRemove = {
                viewModel.remove(identity)
            }
            onRetry = { viewModel.playbackCoordinator.retry(identity) }
        }
    }

    private var latestLayoutPlan: MultiviewLayoutPlan = MultiviewLayoutPlan(
        placements = emptyList(),
        portraitHeightWidthRatio = 9f / 16f,
    )

    private fun isEffectiveLandscape(): Boolean {
        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && (activity?.isInPictureInPictureMode == true)
        return if (inPip) !pipEnteredFromPortrait else resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    private fun applyLayout(state: MultiviewSessionState) {
        val landscape = isEffectiveLandscape()
        val plan = MultiviewLayoutManager.plan(
            identities = state.identities,
            activeIdentity = state.activeIdentity,
            mode = state.layoutMode,
            focusedIdentity = state.focusedIdentity,
            landscape = landscape,
            chatVisible = state.chatVisible,
            fillVideo = state.fillVideo,
        )
        latestLayoutPlan = plan

        val layoutKey = plan.placements.joinToString("|") {
            "${it.identity}:${it.left},${it.top},${it.right},${it.bottom}"
        }
        if (layoutKey == renderedLayoutKey && binding.videoGrid.childCount == plan.placements.size) {
            renderTileBounds()
            return
        }

        renderedLayoutKey = layoutKey
        val desiredViews = plan.placements.mapNotNull { placement ->
            slotViews[placement.identity]?.let { placement to it }
        }
        val currentOrderMatches = binding.videoGrid.childCount == desiredViews.size &&
            desiredViews.indices.all { index -> binding.videoGrid.getChildAt(index) === desiredViews[index].second }

        if (!currentOrderMatches) {
            // Detach active players before removing/reordering views so TextureView surfaces
            // are never torn down while ExoPlayer is still bound to them.
            for (i in 0 until binding.videoGrid.childCount) {
                val child = binding.videoGrid.getChildAt(i) as? MultiviewSlotView ?: continue
                val targetIndex = desiredViews.indexOfFirst { it.second === child }
                if (targetIndex != i) {
                    viewModel.playbackCoordinator.detach(child.identity, child.playerView)
                }
            }
            for (i in binding.videoGrid.childCount - 1 downTo 0) {
                val child = binding.videoGrid.getChildAt(i) as? MultiviewSlotView
                val targetIndex = desiredViews.indexOfFirst { it.second === child }
                if (child == null || targetIndex != i) {
                    binding.videoGrid.removeViewAt(i)
                }
            }
            desiredViews.forEachIndexed { index, (_, slotView) ->
                if (index >= binding.videoGrid.childCount || binding.videoGrid.getChildAt(index) !== slotView) {
                    if (slotView.parent != null) {
                        viewModel.playbackCoordinator.detach(slotView.identity, slotView.playerView)
                        (slotView.parent as? ViewGroup)?.removeView(slotView)
                    }
                    binding.videoGrid.addView(
                        slotView,
                        index,
                        FrameLayout.LayoutParams(1, 1),
                    )
                }
            }
        }

        desiredViews.forEach { (placement, slotView) ->
            slotView.dragHandle.setOnTouchListener { v, event ->
                if (event.action == MotionEvent.ACTION_DOWN) {
                    val clipData = ClipData.newPlainText("slot_identity", placement.identity)
                    val shadow = View.DragShadowBuilder(slotView)
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        slotView.startDragAndDrop(clipData, shadow, placement.identity, 0)
                    } else {
                        @Suppress("DEPRECATION")
                        slotView.startDrag(clipData, shadow, placement.identity, 0)
                    }
                    true
                } else false
            }
            slotView.setOnDragListener { _, dragEvent ->
                when (dragEvent.action) {
                    DragEvent.ACTION_DRAG_STARTED -> true
                    DragEvent.ACTION_DRAG_ENTERED -> {
                        slotView.setDragHighlight(true)
                        true
                    }
                    DragEvent.ACTION_DRAG_EXITED -> {
                        slotView.setDragHighlight(false)
                        true
                    }
                    DragEvent.ACTION_DROP -> {
                        slotView.setDragHighlight(false)
                        val draggedIdentity = dragEvent.localState as? String
                            ?: dragEvent.clipData?.getItemAt(0)?.text?.toString()
                        if (draggedIdentity != null && draggedIdentity != placement.identity) {
                            val targetIndex = latestState.identities.indexOf(placement.identity)
                            if (targetIndex >= 0) {
                                viewModel.reorder(draggedIdentity, targetIndex)
                            }
                        }
                        true
                    }
                    DragEvent.ACTION_DRAG_ENDED -> {
                        slotView.setDragHighlight(false)
                        true
                    }
                    else -> true
                }
            }
            viewModel.playbackCoordinator.attach(placement.identity, slotView.playerView)
            slotView.doOnLayout {
                if (_binding == null || !isAdded) return@doOnLayout
                viewModel.playbackCoordinator.attach(placement.identity, slotView.playerView)
                viewModel.playbackCoordinator.updateTileBounds(
                    placement.identity,
                    slotView.width,
                    slotView.height,
                )
            }
        }

        if (binding.videoGrid.width > 0 && binding.videoGrid.height > 0) {
            renderTileBounds()
        }
        binding.videoGrid.doOnLayout {
            if (_binding != null) renderTileBounds()
        }
    }

    private fun renderTileBounds() {
        val binding = _binding ?: return
        val parentWidth = binding.videoGrid.width
        val parentHeight = binding.videoGrid.height
        if (parentWidth <= 0 || parentHeight <= 0) return

        val landscape = isEffectiveLandscape()
        val specialSideChat = isSpecialSideChatLayout()
        val placements = latestLayoutPlan.placements
        val firstIdentity = placements.firstOrNull()?.identity

        // Landscape: the main stream and the right-hand stack must never cross the
        // column split, whatever the plan says. Chat on keeps exactly 20% of the
        // screen for the stack (25% of the 80% video area); chat off keeps 20% of
        // the full screen. 2 streams with chat on and Fill split the video 50/50.
        val specialSideFraction = if (isChatEmoteMenuOpen) {
            LANDSCAPE_EMOTE_SIDE_WEIGHT
        } else {
            LANDSCAPE_SIDE_WEIGHT
        }
        val sideFraction = when {
            !landscape || placements.size < 2 -> null
            specialSideChat -> specialSideFraction
            placements.size == 2 && latestState.chatVisible && latestState.fillVideo -> 0.5f
            latestState.chatVisible -> 0.25f
            else -> LANDSCAPE_SIDE_WEIGHT
        }
        val sideWidth = sideFraction?.let { (it * parentWidth).roundToInt() }
        val sideStart = sideFraction?.let { ((1f - it) * parentWidth).roundToInt() }
        val specialSideCount = (placements.size - 1).coerceAtLeast(1)
        val specialCompactTileWidth = parentWidth - (LANDSCAPE_MAIN_FRACTION * parentWidth).roundToInt()
        val specialTotalSideHeight = if (specialSideChat) {
            specialSideVideoTotalHeight(specialCompactTileWidth, parentHeight, specialSideCount)
        } else {
            0
        }

        // Portrait "line" layout: a straight stack of full-width rows.
        val portraitStack = !landscape && placements.size > 1 &&
            placements.all { it.left == 0f && it.right == 1f }

        placements.forEachIndexed { index, placement ->
            val slotView = slotViews[placement.identity] ?: return@forEachIndexed
            slotView.useLocalSwipeBounds = placement.identity == firstIdentity
            slotView.showMetadata = !landscape || placement.identity == firstIdentity

            var left = (placement.left * parentWidth).roundToInt()
            var top = (placement.top * parentHeight).roundToInt()
            var right = (placement.right * parentWidth).roundToInt()
            var bottom = (placement.bottom * parentHeight).roundToInt()
            if (specialSideChat && placement.identity != firstIdentity) {
                // 2 or 3 streams, landscape, chat off: stack the secondary stream(s) vertically
                // at top-right so widening chat for the emote picker does not steal vertical space.
                val sideIndex = (index - 1).coerceAtLeast(0)
                top = (sideIndex.toFloat() * specialTotalSideHeight / specialSideCount).roundToInt()
                bottom = ((sideIndex + 1).toFloat() * specialTotalSideHeight / specialSideCount).roundToInt()
            }
            if (sideStart != null && sideWidth != null) {
                if (specialSideChat && latestState.chatOnLeft) {
                    if (placement.identity == firstIdentity) {
                        left = sideWidth
                        right = parentWidth
                    } else {
                        left = 0
                        right = sideWidth
                    }
                } else {
                    if (placement.identity == firstIdentity) {
                        left = 0
                        right = sideStart
                    } else {
                        left = sideStart
                        right = parentWidth
                    }
                }
            }
            if (portraitStack) {
                // Every stream gets exactly the same row height, so Fill mode can
                // never leave one tile fat and another one thin.
                top = (index.toFloat() * parentHeight / placements.size).roundToInt()
                bottom = ((index + 1).toFloat() * parentHeight / placements.size).roundToInt()
            }

            val width = (right - left).coerceAtLeast(1)
            val height = (bottom - top).coerceAtLeast(1)

            val current = slotView.layoutParams as? FrameLayout.LayoutParams
            if (current == null ||
                current.width != width ||
                current.height != height ||
                current.leftMargin != left ||
                current.topMargin != top
            ) {
                slotView.layoutParams = FrameLayout.LayoutParams(width, height).apply {
                    leftMargin = left
                    topMargin = top
                }
            }

            if (slotView.width > 0 && slotView.height > 0) {
                viewModel.playbackCoordinator.updateTileBounds(
                    placement.identity,
                    slotView.width,
                    slotView.height,
                )
            }
        }
    }

    private fun isSpecialSideChatLayout(state: MultiviewSessionState = latestState): Boolean {
        return isEffectiveLandscape() &&
            !state.chatVisible &&
            state.streams.size in 2..3
    }

    /** 2 or 3 streams, landscape, chat toggle off: chat still shows, so keep it on the stream the user picked. */
    private fun followChatInSpecialSideChatLayout(identity: String) {
        if (isSpecialSideChatLayout()) {
            viewModel.setChat(false, identity = identity)
        }
    }

    private fun seekAllToLive(forceReload: Boolean = false) {
        val currentBinding = _binding ?: return
        viewModel.playbackCoordinator.seekAllToLive(forceReload)
        currentBinding.seekToLiveButton.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        currentBinding.seekToLiveButton.setColorFilter(Color.parseColor("#00F5D4"))
        currentBinding.seekToLiveButton.animate().scaleX(1.25f).scaleY(1.25f).setDuration(150L).withEndAction {
            _binding?.seekToLiveButton?.let { button ->
                button.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150L).withEndAction {
                    _binding?.seekToLiveButton?.clearColorFilter()
                }.start()
            }
        }.start()
        revealControls()
    }

    private fun updateToolbar(state: MultiviewSessionState) {
        val binding = _binding ?: return
        val ctx = context ?: return
        val active = state.streams.firstOrNull { stream ->
            MultiviewSessionReducer.stableIdentity(stream).equals(state.activeIdentity, true)
        }
        val specialSideChat = isSpecialSideChatLayout(state)

        binding.addStreamButton.isVisible = state.streams.size < MAX_STREAMS
        binding.pipButton.isVisible = (activity as? MainActivity)?.canMinimizeMultiview() == true &&
            !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity?.isInPictureInPictureMode == true)
        binding.chatButton.isVisible = !ctx.prefs().getBoolean(C.CHAT_DISABLE, false) && active != null
        binding.seekToLiveButton.isVisible = state.streams.isNotEmpty()
        binding.streamDeckButton.isVisible = state.streams.isNotEmpty()
        binding.fillButton.setImageResource(R.drawable.ic_hw_spiderweb_fill)
        binding.fillButton.contentDescription = getString(
            if (state.fillVideo) R.string.multiview_fit else R.string.multiview_fill
        )
        binding.chatContainer.isVisible = state.chatVisible || specialSideChat
        if (isEffectiveLandscape() || !binding.chatContainer.isVisible) {
            floatingClipPreview?.dismiss()
        } else {
            floatingClipPreview?.updateSize()
        }
        val identity = state.chatIdentity ?: state.activeIdentity
        binding.chatTitle.text =
            identity?.let { chatIdentity ->
                state.streams.firstOrNull {
                    MultiviewSessionReducer.stableIdentity(it).equals(chatIdentity, true)
                }
            }?.let(::displayName) ?: getString(R.string.multiview_chat)
        binding.chatButton.contentDescription = getString(
            if (state.chatVisible) R.string.multiview_hide_chat else R.string.multiview_chat,
        )
        val showFlipButtons = isEffectiveLandscape() &&
            binding.controlsOverlay.parent !== binding.chatHeader &&
            (state.chatVisible || specialSideChat)
        binding.flipChatLeftButton.isVisible = showFlipButtons
        binding.flipChatRightButton.isVisible = showFlipButtons
        if (showFlipButtons) {
            binding.flipChatLeftButton.alpha = if (state.chatOnLeft) 1f else 0.82f
            binding.flipChatRightButton.alpha = if (!state.chatOnLeft) 1f else 0.82f
        }
        val showSideDeckButtons = isEffectiveLandscape() &&
            binding.controlsOverlay.parent !== binding.chatHeader &&
            state.streams.isNotEmpty()
        binding.streamDeckLeftButton.isVisible = showSideDeckButtons
        binding.streamDeckRightButton.isVisible = showSideDeckButtons
        updateChatHealthPill()
    }

    private fun updateChatHealthPill() {
        val binding = _binding ?: return
        val currentChatIdentity = latestState.chatIdentity ?: latestState.activeIdentity
        if (!binding.chatContainer.isVisible || currentChatIdentity == null) {
            binding.chatHealthPill.isVisible = false
            return
        }
        val health = viewModel.playbackCoordinator.liveHealthSnapshot()[currentChatIdentity]
        val isRedAlert: Boolean
        val label: String
        val textHex: String
        val strokeHex: String
        val fillHex: String
        when {
            health == null -> {
                isRedAlert = false
                label = "--/--"
                textHex = "#CBD5E1"
                strokeHex = "#7764748B"
                fillHex = "#800E1322"
            }
            health.isBuffering || health.liveOffsetSeconds >= 7 || (health.bufferSeconds == 0 && !health.isLiveReady) -> {
                isRedAlert = true
                label = if (health.isBuffering && health.liveOffsetSeconds <= 0) {
                    "BUF"
                } else {
                    "${health.bufferSeconds}/${health.liveOffsetSeconds}s"
                }
                textHex = "#FF4D6D"
                strokeHex = "#FFFF1E4D"
                fillHex = "#C83B0512"
            }
            health.liveOffsetSeconds >= 5 || health.bufferSeconds <= 1 -> {
                isRedAlert = false
                val arrow = if (health.isDecreasing && health.bufferSeconds <= 1) "↓" else ""
                label = "${health.bufferSeconds}$arrow/${health.liveOffsetSeconds}s"
                textHex = "#FCD34D"
                strokeHex = "#CCF59E0B"
                fillHex = "#8C241604"
            }
            else -> {
                isRedAlert = false
                label = "${health.bufferSeconds}/${health.liveOffsetSeconds}s"
                textHex = "#5EEAD4"
                strokeHex = "#B300E5FF"
                fillHex = "#8C041A22"
            }
        }
        binding.chatHealthPill.apply {
            isVisible = true
            text = label
            setTextColor(Color.parseColor(textHex))
            if (isRedAlert) {
                setShadowLayer(dp(7).toFloat(), 0f, 0f, Color.parseColor("#FFFF1E4D"))
            } else {
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
            background = GradientDrawable().apply {
                setColor(Color.parseColor(fillHex))
                cornerRadius = dp(4.5f).toFloat()
                setStroke(dp(if (isRedAlert) 1.5f else 1f), Color.parseColor(strokeHex))
            }
            setOnClickListener {
                viewModel.playbackCoordinator.seekToLive(currentChatIdentity)
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                text = "LIVE"
                setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                setTextColor(Color.parseColor("#5EEAD4"))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#7A04181E"))
                    cornerRadius = dp(4.5f).toFloat()
                    setStroke(dp(1), Color.parseColor("#9900E5FF"))
                }
            }
            setOnLongClickListener {
                viewModel.playbackCoordinator.seekToLive(currentChatIdentity, forceReload = true)
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                context?.let { ctx ->
                    Toast.makeText(ctx, R.string.multiview_refreshing_live, Toast.LENGTH_SHORT).show()
                }
                true
            }
        }
    }

    private fun commitChatTransaction(block: androidx.fragment.app.FragmentTransaction.() -> Unit) {
        if (!isAdded || childFragmentManager.isDestroyed) return
        val transaction = childFragmentManager.beginTransaction().apply(block)
        if (childFragmentManager.isStateSaved) {
            transaction.commitAllowingStateLoss()
        } else {
            try {
                transaction.commitNowAllowingStateLoss()
            } catch (_: IllegalStateException) {
                if (isAdded && !childFragmentManager.isDestroyed) {
                    childFragmentManager.beginTransaction().apply(block).commitAllowingStateLoss()
                }
            }
        }
    }

    private fun updateChat(state: MultiviewSessionState) {
        if (!isAdded || childFragmentManager.isDestroyed || _binding == null) return
        val specialSideChat = isSpecialSideChatLayout(state)
        val showChat = state.chatVisible || specialSideChat

        if (!showChat) {
            val emoteWasOpen = isChatEmoteMenuOpen
            isChatEmoteMenuOpen = false
            val toRemove = childFragmentManager.fragments.filter { it.id == R.id.chatContent }
            if (renderedChatKey == null && toRemove.isEmpty()) {
                if (emoteWasOpen) updateOrientationLayout()
                return
            }
            renderedChatKey = null
            isUpdatingChat = true
            try {
                toRemove.forEach(::releaseChatFragment)
                if (toRemove.isNotEmpty()) {
                    commitChatTransaction {
                        toRemove.forEach(::remove)
                    }
                }
            } finally {
                isUpdatingChat = false
            }
            if (emoteWasOpen && _binding != null) {
                updateOrientationLayout()
            }
            return
        }

        val chatIdentity = state.chatIdentity ?: state.activeIdentity
        val singleStream = state.streams.firstOrNull {
            MultiviewSessionReducer.stableIdentity(it).equals(chatIdentity, true)
        } ?: run {
            renderedChatKey = null
            return
        }

        val key = "single:$chatIdentity"
        val existing = childFragmentManager.findFragmentById(R.id.chatContent)
        val targetTag = "$SINGLE_CHAT_TAG$chatIdentity"
        if (key == renderedChatKey && existing != null && existing.tag == targetTag) return

        val emoteWasOpen = isChatEmoteMenuOpen
        isChatEmoteMenuOpen = false
        renderedChatKey = key

        isUpdatingChat = true
        try {
            childFragmentManager.fragments
                .filter { it.id == R.id.chatContent }
                .forEach { fragment ->
                    releaseChatFragment(fragment)
                }

            val fragment = ChatFragment.newInstance(
                singleStream.channelId,
                singleStream.channelLogin,
                displayName(singleStream),
                singleStream.id,
            )
            commitChatTransaction {
                replace(R.id.chatContent, fragment, targetTag)
            }
            _binding?.chatContent?.post { floatingClipPreview?.bringToFront() }
        } finally {
            isUpdatingChat = false
        }
        if ((emoteWasOpen || specialSideChat) && _binding != null) {
            updateOrientationLayout()
            _binding?.multiviewRoot?.post {
                if (_binding != null && isAdded && isSpecialSideChatLayout()) {
                    _binding?.chatContainer?.requestLayout()
                    _binding?.chatContent?.requestLayout()
                }
            }
        }
    }

    private fun releaseChatFragment(fragment: Fragment) {
        if (fragment is ChatFragment) {
            // Hiding a Fragment does not call onStop. Explicitly disconnect
            // before removing it so switching channels cannot leave hidden IRC sessions running.
            fragment.disconnect()
        }
    }

    private fun toggleChat() {
        if (latestState.chatVisible) {
            viewModel.setChat(false)
        } else {
            val identity = latestState.activeIdentity ?: latestState.identities.firstOrNull() ?: return
            viewModel.setChat(true, identity = identity)
        }
        revealControls()
    }

    private fun showAddStreamSheet(side: String = AddMultiviewStreamsSheet.SIDE_CENTER) {
        if (childFragmentManager.findFragmentByTag(AddMultiviewStreamsSheet.TAG) != null) return
        MultiviewStreamDeckDialog.dismiss()
        val freeSlots = MAX_STREAMS - latestState.streams.size
        if (freeSlots <= 0) {
            Toast.makeText(requireContext(), R.string.multiview_max_streams, Toast.LENGTH_SHORT).show()
            return
        }
        revealControls()
        lockControls()
        AddMultiviewStreamsSheet.newInstance(latestState.identities, freeSlots, side)
            .show(childFragmentManager, AddMultiviewStreamsSheet.TAG)
    }

    private fun toggleLayoutMode() {
        val state = latestState
        val streamCount = state.streams.size
        val newMode = when {
            streamCount >= 4 -> {
                when (state.layoutMode) {
                    MultiviewLayoutMode.FOCUS -> MultiviewLayoutMode.TIERED
                    MultiviewLayoutMode.TIERED -> MultiviewLayoutMode.AUTO
                    else -> MultiviewLayoutMode.FOCUS
                }
            }
            else -> {
                if (state.layoutMode == MultiviewLayoutMode.FOCUS) MultiviewLayoutMode.AUTO else MultiviewLayoutMode.FOCUS
            }
        }
        if (newMode == MultiviewLayoutMode.FOCUS && state.focusedIdentity == null) {
            viewModel.setFocus(state.activeIdentity ?: state.identities.firstOrNull())
        }
        viewModel.setLayoutMode(newMode)
    }

    private fun showLayoutMenu() {
        revealControls()
        lockControls()
        val modes = MultiviewLayoutMode.entries
        val labels = modes.map { mode -> getString(mode.labelRes()) }.toTypedArray()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.multiview_layout)
            .setSingleChoiceItems(labels, modes.indexOf(latestState.layoutMode)) { dialog, which ->
                val selected = modes[which]
                if (selected == MultiviewLayoutMode.FOCUS && latestState.focusedIdentity == null) {
                    viewModel.setFocus(latestState.activeIdentity ?: latestState.identities.firstOrNull())
                }
                viewModel.setLayoutMode(selected)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { unlockControls() }
            .show()
    }

    private fun computeStreamDeckAnchorBottomPx(): Int? {
        val binding = _binding ?: return null
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) return null
        val anchorView = when {
            binding.chatContainer.isVisible && binding.chatHeader.isShown -> binding.chatHeader
            !latestState.fillVideo && binding.videoGrid.isShown -> binding.videoGrid
            else -> return null
        }
        val loc = IntArray(2)
        anchorView.getLocationOnScreen(loc)
        val bottom = loc[1] + anchorView.height
        return bottom.takeIf { it > 0 }
    }

    private fun showStreamDeckPanel(
        knobSide: StreamDeckKnobSide = StreamDeckKnobSide.NONE,
        toggleButton: View? = null,
    ) {
        val binding = _binding ?: return
        val resolvedSide = if (isEffectiveLandscape()) knobSide else StreamDeckKnobSide.NONE
        if (MultiviewStreamDeckDialog.isShowing()) {
            val sameSide = MultiviewStreamDeckDialog.activeKnobSide() == resolvedSide
            MultiviewStreamDeckDialog.dismiss()
            if (sameSide) return
        }
        val context = context ?: return
        if (latestState.streams.isEmpty()) return
        lockControls()
        val config = resources.configuration
        val isFloatingWindow = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity?.isInMultiWindowMode == true) ||
            (config.orientation != Configuration.ORIENTATION_LANDSCAPE && config.screenHeightDp < 520)
        val anchorBottomPx = computeStreamDeckAnchorBottomPx()
        MultiviewStreamDeckDialog.show(
            context = context,
            hostContainer = binding.streamDeckHost,
            toolbarView = binding.controlsOverlay,
            toggleButton = toggleButton ?: binding.streamDeckButton,
            knobSide = resolvedSide,
            isFloatingWindow = isFloatingWindow,
            anchorBottomPx = anchorBottomPx,
            stateProvider = { latestState },
            playbackProvider = { latestPlayback },
            healthProvider = { viewModel.playbackCoordinator.liveHealthSnapshot() },
            viewModel = viewModel,
            onOpenSleepTimer = {
                SleepTimerDialog.newInstance((activity as? MainActivity)?.getSleepTimerTimeLeft() ?: 0)
                    .show(childFragmentManager, null)
            },
            onOpenNormalPlayer = ::openNormalPlayer,
            onUnlockControls = { unlockControls() },
            onReadBrightness = {
                activity?.window?.let(swipeBrightnessViewModel::currentBrightness) ?: 0.5f
            },
            onSetBrightness = { value ->
                activity?.window?.let { swipeBrightnessViewModel.setBrightness(it, value) }
            },
            onAddStream = {
                val side = when (resolvedSide) {
                    StreamDeckKnobSide.LEFT -> AddMultiviewStreamsSheet.SIDE_LEFT
                    StreamDeckKnobSide.RIGHT -> AddMultiviewStreamsSheet.SIDE_RIGHT
                    StreamDeckKnobSide.NONE -> AddMultiviewStreamsSheet.SIDE_CENTER
                }
                showAddStreamSheet(side)
            },
        )
    }

    private fun showSlotQualityMenu(identity: String, slot: MultiviewSlotView) {
        val stream = slot.stream ?: return
        val autoLabel = getString(R.string.multiview_quality_auto)
        val qualities = listOf(autoLabel) + latestPlayback[identity]
            ?.availableQualities.orEmpty()
        lockControls()
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.multiview_quality_for, displayName(stream)))
            .setItems(qualities.toTypedArray()) { _, which ->
                viewModel.setQualityOverride(identity, qualities[which].takeUnless { it == autoLabel })
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { unlockControls(slot) }
            .show()
    }

    private fun showSlotMenu(slot: MultiviewSlotView) {
        val identity = slot.identity
        val stream = slot.stream ?: return
        lockControls()
        PopupMenu(requireContext(), slot.actionsAnchor, Gravity.END).apply {
            menu.add(R.string.multiview_quality).setOnMenuItemClickListener {
                showSlotQualityMenu(identity, slot)
                true
            }
            menu.add(R.string.multiview_volume).setOnMenuItemClickListener {
                showVolumeDialog(identity, stream)
                true
            }
            menu.add(
                if (viewModel.audioVolume(identity) > 0f) R.string.multiview_mute
                else R.string.multiview_unmute,
            ).setOnMenuItemClickListener {
                viewModel.toggleAudio(identity)
                true
            }
            menu.add(R.string.multiview_refresh_live).setOnMenuItemClickListener {
                viewModel.playbackCoordinator.seekToLive(identity, forceReload = true)
                true
            }
            menu.add(R.string.multiview_open_player).setOnMenuItemClickListener {
                openNormalPlayer(identity)
                true
            }
            menu.add(R.string.multiview_remove_stream).setOnMenuItemClickListener {
                viewModel.remove(identity)
                true
            }
            setOnDismissListener { unlockControls(slot) }
            show()
        }
    }

    private fun showVolumeDialog(identity: String, stream: Stream) {
        lockControls()
        val volumeBinding = PlayerVolumeBinding.inflate(layoutInflater)
        var currentVolume = viewModel.audioVolume(identity)
        fun renderVolume(volume: Float) {
            currentVolume = volume.coerceIn(0f, 1f)
            val percent = (currentVolume * 100f).toInt()
            volumeBinding.volumeText.text = percent.toString()
            volumeBinding.volumeMute.setImageResource(
                if (currentVolume == 0f) R.drawable.baseline_volume_off_black_24
                else R.drawable.baseline_volume_up_black_24,
            )
        }

        volumeBinding.volumeBar.value = currentVolume * 100f
        renderVolume(currentVolume)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.multiview_volume_for, displayName(stream)))
            .setView(volumeBinding.root)
            .setNegativeButton(R.string.multiview_close, null)
            .create()
        volumeBinding.volumeBar.addOnChangeListener { _, value, _ ->
            renderVolume(value / 100f)
            viewModel.setAudioVolume(identity, currentVolume, persist = false)
        }
        volumeBinding.volumeBar.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit

            override fun onStopTrackingTouch(slider: Slider) {
                viewModel.persistSession()
            }
        })
        volumeBinding.volumeMute.setOnClickListener {
            val next = if (currentVolume > 0f) {
                0f
            } else {
                viewModel.defaultAudioVolume().takeIf { it > 0f } ?: 1f
            }
            volumeBinding.volumeBar.value = next * 100f
            renderVolume(next)
            viewModel.setAudioVolume(identity, next)
        }
        dialog.setOnDismissListener {
            viewModel.persistSession()
            unlockControls()
        }
        dialog.show()
    }

    private fun openNormalPlayer(identity: String) {
        val stream = latestState.streams.firstOrNull {
            MultiviewSessionReducer.stableIdentity(it).equals(identity, true)
        } ?: return
        (activity as? MainActivity)?.let { mainActivity ->
            pauseForExternalPlayer()
            mainActivity.startStream(stream)
        }
    }

    private fun hideControlsOverlayNow() {
        val binding = _binding ?: return
        controlsHandler.removeCallbacks(hideControls)
        if (binding.controlsOverlay.parent !== binding.chatHeader) {
            setControlsOverlayVisible(false)
        }
        slotViews.values.forEach { it.setControlsVisible(false) }
    }

    private fun revealControls(slot: MultiviewSlotView? = null) {
        val binding = _binding ?: return
        setControlsOverlayVisible(true)
        slotViews.values.forEach { it.setControlsVisible(it === slot) }
        controlsHandler.removeCallbacks(hideControls)
        if (controlsLockCount == 0) {
            controlsHandler.postDelayed(hideControls, CONTROLS_TIMEOUT_MS)
        }
    }

    private fun setControlsOverlayVisible(visible: Boolean) {
        val binding = _binding ?: return
        val targetVisible = if (binding.controlsOverlay.parent === binding.chatHeader) true else visible
        if (binding.controlsOverlay.isVisible != targetVisible) {
            binding.controlsOverlay.isVisible = targetVisible
        }
        if (binding.videoGrid.paddingLeft != 0 ||
            binding.videoGrid.paddingTop != 0 ||
            binding.videoGrid.paddingRight != 0 ||
            binding.videoGrid.paddingBottom != 0
        ) {
            binding.videoGrid.updatePadding(0, 0, 0, 0)
            binding.multiviewContent.doOnLayout {
                if (_binding != null) renderTileBounds()
            }
        }
    }

    private fun lockControls() {
        controlsLockCount++
        revealControls()
    }

    private fun unlockControls(slot: MultiviewSlotView? = null) {
        controlsLockCount = (controlsLockCount - 1).coerceAtLeast(0)
        if (controlsLockCount == 0) revealControls(slot)
    }

    private fun moveControlsToChatHeader() {
        val targetHeight = dp(CHAT_HEADER_DP)
        if (binding.controlsOverlay.parent !== binding.chatHeader) {
            (binding.controlsOverlay.parent as? ViewGroup)?.removeView(binding.controlsOverlay)
            binding.chatHeader.addView(
                binding.controlsOverlay,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    targetHeight,
                ).apply {
                    gravity = Gravity.CENTER_VERTICAL
                },
            )
        }
        if (binding.controlsOverlay.background != null) {
            binding.controlsOverlay.background = null
        }
        if (binding.controlsOverlay.minimumHeight != targetHeight) {
            binding.controlsOverlay.minimumHeight = targetHeight
        }
        val backLp = binding.backButton.layoutParams as? ViewGroup.MarginLayoutParams
        if (backLp != null && backLp.marginEnd != dp(4)) {
            backLp.marginEnd = dp(4)
            binding.backButton.layoutParams = backLp
        }
        setToolbarButtonSize(CHAT_HEADER_DP)
        setControlsOverlayVisible(true)
    }

    private fun moveControlsToVideo() {
        val ctx = context ?: return
        val binding = _binding ?: return
        val targetHeight = dp(56)
        if (binding.controlsOverlay.parent !== binding.multiviewScreenRoot) {
            (binding.controlsOverlay.parent as? ViewGroup)?.removeView(binding.controlsOverlay)
            val insertIndex = binding.multiviewScreenRoot.indexOfChild(binding.streamDeckHost)
                .takeIf { it >= 0 } ?: binding.multiviewScreenRoot.childCount
            binding.multiviewScreenRoot.addView(
                binding.controlsOverlay,
                insertIndex,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    targetHeight,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                ),
            )
            binding.controlsOverlay.background =
                ContextCompat.getDrawable(ctx, R.drawable.bg_multiview_toolbar)
        }
        if (binding.controlsOverlay.minimumHeight != targetHeight) {
            binding.controlsOverlay.minimumHeight = targetHeight
        }
        val backLp = binding.backButton.layoutParams as? ViewGroup.MarginLayoutParams
        if (backLp != null && backLp.marginEnd != 0) {
            backLp.marginEnd = 0
            binding.backButton.layoutParams = backLp
        }
        val showFlipButtons = isEffectiveLandscape() &&
            (latestState.chatVisible || isSpecialSideChatLayout(latestState))
        binding.flipChatLeftButton.isVisible = showFlipButtons
        binding.flipChatRightButton.isVisible = showFlipButtons
        val showSideDeckButtons = isEffectiveLandscape() && latestState.streams.isNotEmpty()
        binding.streamDeckLeftButton.isVisible = showSideDeckButtons
        binding.streamDeckRightButton.isVisible = showSideDeckButtons
        setToolbarButtonSize(56)
        positionVideoToolbar()
    }

    private fun positionVideoToolbar() {
        val targetHeight = dp(56)
        val margin = dp(8)
        val bottomMargin = margin + lastImeBottom
        val targetGravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        val existing = binding.controlsOverlay.layoutParams as? FrameLayout.LayoutParams
        if (existing != null &&
            existing.width == ViewGroup.LayoutParams.WRAP_CONTENT &&
            existing.height == targetHeight &&
            existing.gravity == targetGravity &&
            existing.leftMargin == 0 &&
            existing.bottomMargin == bottomMargin &&
            existing.topMargin == 0 &&
            existing.rightMargin == 0
        ) {
            return
        }
        binding.controlsOverlay.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            targetHeight,
            targetGravity,
        ).apply {
            setMargins(0, 0, 0, bottomMargin)
        }
    }

    private fun setToolbarButtonSize(sizeDp: Int) {
        val sizePx = dp(sizeDp)
        val flipWidthPx = (sizePx * 0.43f).roundToInt()
        val sdSideWidthPx = (sizePx * 0.72f).roundToInt()
        val p = dp(if (sizeDp >= 56) 3 else 2)
        val inChatHeader = sizeDp < 56
        if (inChatHeader) {
            binding.flipChatLeftButton.isVisible = false
            binding.flipChatRightButton.isVisible = false
            binding.streamDeckLeftButton.isVisible = false
            binding.streamDeckRightButton.isVisible = false
        }
        for (index in 0 until binding.controlsOverlay.childCount) {
            val child = binding.controlsOverlay.getChildAt(index)
            val isFlipButton = child === binding.flipChatLeftButton || child === binding.flipChatRightButton
            val isSideDeckButton = child === binding.streamDeckLeftButton || child === binding.streamDeckRightButton
            val targetWidth = when {
                isFlipButton -> flipWidthPx
                isSideDeckButton -> sdSideWidthPx
                else -> sizePx
            }
            val targetPadding = if (isFlipButton || isSideDeckButton) 0 else p
            val lp = child.layoutParams
            if (lp.width != targetWidth || lp.height != sizePx) {
                lp.width = targetWidth
                lp.height = sizePx
                child.layoutParams = lp
            }
            if (child.paddingLeft != targetPadding || child.paddingTop != targetPadding ||
                child.paddingRight != targetPadding || child.paddingBottom != targetPadding
            ) {
                child.setPadding(targetPadding, targetPadding, targetPadding, targetPadding)
            }
        }
    }

    private fun updateOrientationLayout() {
        val binding = _binding ?: return
        if (!isAdded) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity?.isInPictureInPictureMode == true) {
            binding.chatContainer.isVisible = false
            binding.specialRightColumn.isVisible = false
            binding.controlsOverlay.visibility = View.GONE
            binding.multiviewRoot.orientation = if (pipEnteredFromPortrait) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            (binding.multiviewContent.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT
                lp.weight = 1f
                binding.multiviewContent.layoutParams = lp
            }
            binding.videoGrid.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            renderTileBounds()
            return
        }
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val specialSideChat = isSpecialSideChatLayout(latestState)

        fun moveChatToRoot(chatOnLeftInLandscape: Boolean): Boolean {
            val targetIndex = if (landscape && chatOnLeftInLandscape) 0 else 1
            if (binding.chatContainer.parent === binding.multiviewRoot &&
                binding.multiviewRoot.indexOfChild(binding.chatContainer) == targetIndex
            ) {
                return false
            }
            (binding.chatContainer.parent as? ViewGroup)?.removeView(binding.chatContainer)
            binding.multiviewRoot.addView(
                binding.chatContainer,
                targetIndex.coerceAtMost(binding.multiviewRoot.childCount),
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                ),
            )
            return true
        }

        fun moveChatToSpecialColumn(): Boolean {
            if (binding.chatContainer.parent === binding.specialRightColumn) return false
            (binding.chatContainer.parent as? ViewGroup)?.removeView(binding.chatContainer)
            binding.specialRightColumn.addView(
                binding.chatContainer,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    Gravity.BOTTOM or Gravity.START,
                ),
            )
            return true
        }

        if (landscape) {
            binding.multiviewRoot.orientation = LinearLayout.HORIZONTAL

            if (specialSideChat) {
                val reparented = moveChatToSpecialColumn()
                val wasSpecialHidden = !binding.specialRightColumn.isVisible

                (binding.multiviewContent.layoutParams as? LinearLayout.LayoutParams)?.apply {
                    width = ViewGroup.LayoutParams.MATCH_PARENT
                    height = ViewGroup.LayoutParams.MATCH_PARENT
                    weight = 0f
                }?.also { binding.multiviewContent.layoutParams = it }

                binding.chatContainer.isVisible = true
                binding.specialRightColumn.isVisible = true
                moveControlsToVideo()

                val rightFraction = if (isChatEmoteMenuOpen) {
                    LANDSCAPE_EMOTE_SIDE_WEIGHT
                } else {
                    LANDSCAPE_SIDE_WEIGHT
                }
                val sideCount = (latestState.streams.size - 1).coerceAtLeast(1)
                fun layoutSpecialRightColumn(totalWidth: Int, totalHeight: Int) {
                    val rightWidth = (totalWidth * rightFraction).roundToInt()
                    val columnGravity = if (latestState.chatOnLeft) Gravity.START else Gravity.END
                    val currentGridLp = binding.videoGrid.layoutParams as? FrameLayout.LayoutParams
                    if (currentGridLp == null ||
                        currentGridLp.width != ViewGroup.LayoutParams.MATCH_PARENT ||
                        currentGridLp.height != ViewGroup.LayoutParams.MATCH_PARENT
                    ) {
                        binding.videoGrid.layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    }
                    val currentColLp = binding.specialRightColumn.layoutParams as? FrameLayout.LayoutParams
                    if (currentColLp == null ||
                        currentColLp.width != rightWidth ||
                        currentColLp.height != ViewGroup.LayoutParams.MATCH_PARENT ||
                        currentColLp.gravity != columnGravity
                    ) {
                        binding.specialRightColumn.layoutParams = FrameLayout.LayoutParams(
                            rightWidth,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            columnGravity,
                        )
                    }
                    val sideVideoHeight = specialSideVideoTotalHeight(
                        totalWidth - (LANDSCAPE_MAIN_FRACTION * totalWidth).roundToInt(),
                        totalHeight,
                        sideCount,
                    )
                    val chatHeight = (totalHeight - sideVideoHeight).coerceAtLeast(1)
                    val chatGravity = Gravity.BOTTOM or Gravity.START
                    val currentChatLp = binding.chatContainer.layoutParams as? FrameLayout.LayoutParams
                    if (currentChatLp == null ||
                        currentChatLp.width != ViewGroup.LayoutParams.MATCH_PARENT ||
                        currentChatLp.height != chatHeight ||
                        currentChatLp.gravity != chatGravity ||
                        currentChatLp.leftMargin != 0 ||
                        currentChatLp.topMargin != 0 ||
                        currentChatLp.rightMargin != 0 ||
                        currentChatLp.bottomMargin != 0
                    ) {
                        binding.chatContainer.layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            chatHeight,
                            chatGravity,
                        )
                    }
                    positionVideoToolbar()
                    renderTileBounds()
                }
                // Measure from multiviewRoot so dropping from chat-ON or transitioning into
                // special mode never sizes the right column off a stale narrower content width.
                val rootAvailableW = binding.multiviewRoot.width -
                    binding.multiviewRoot.paddingLeft - binding.multiviewRoot.paddingRight
                val rootAvailableH = binding.multiviewRoot.height -
                    binding.multiviewRoot.paddingTop - binding.multiviewRoot.paddingBottom
                val laidOutW = if (rootAvailableW > 0) rootAvailableW else binding.multiviewContent.width
                val laidOutH = if (rootAvailableH > 0) rootAvailableH else binding.multiviewContent.height
                if (laidOutW > 0 && laidOutH > 0) {
                    layoutSpecialRightColumn(laidOutW, laidOutH)
                }
                if (reparented || wasSpecialHidden || laidOutW <= 0 || laidOutH <= 0) {
                    binding.specialRightColumn.requestLayout()
                    binding.chatContainer.requestLayout()
                    binding.chatContent.requestLayout()
                    binding.multiviewRoot.post {
                        val currentBinding = _binding ?: return@post
                        if (!isAdded || !isSpecialSideChatLayout()) return@post
                        val totalWidth = currentBinding.multiviewRoot.width -
                            currentBinding.multiviewRoot.paddingLeft - currentBinding.multiviewRoot.paddingRight
                        val totalHeight = currentBinding.multiviewRoot.height -
                            currentBinding.multiviewRoot.paddingTop - currentBinding.multiviewRoot.paddingBottom
                        if (totalWidth > 0 && totalHeight > 0) {
                            layoutSpecialRightColumn(totalWidth, totalHeight)
                            currentBinding.specialRightColumn.requestLayout()
                            currentBinding.chatContainer.requestLayout()
                            currentBinding.chatContent.requestLayout()
                        }
                    }
                }
            } else {
                moveChatToRoot(latestState.chatOnLeft)
                binding.specialRightColumn.isVisible = false

                (binding.multiviewContent.layoutParams as? LinearLayout.LayoutParams)?.apply {
                    if (latestState.chatVisible) {
                        width = 0
                        height = ViewGroup.LayoutParams.MATCH_PARENT
                        weight = 1f
                    } else {
                        width = ViewGroup.LayoutParams.MATCH_PARENT
                        height = ViewGroup.LayoutParams.MATCH_PARENT
                        weight = 0f
                    }
                }?.also { binding.multiviewContent.layoutParams = it }

                val chatWeight = if (isChatEmoteMenuOpen) {
                    LANDSCAPE_EMOTE_CHAT_WEIGHT
                } else {
                    LANDSCAPE_CHAT_WEIGHT
                }
                (binding.chatContainer.layoutParams as? LinearLayout.LayoutParams)?.apply {
                    if (latestState.chatVisible) {
                        width = 0
                        height = ViewGroup.LayoutParams.MATCH_PARENT
                        weight = chatWeight
                    } else {
                        width = 0
                        height = 0
                        weight = 0f
                    }
                }?.also { binding.chatContainer.layoutParams = it }

                binding.videoGrid.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                moveControlsToVideo()
                binding.multiviewContent.doOnLayout {
                    if (_binding != null) renderTileBounds()
                }
            }
        } else {
            moveChatToRoot(false)
            binding.specialRightColumn.isVisible = false
            binding.multiviewRoot.orientation = LinearLayout.VERTICAL

            // Compact portrait: the video area is only as tall as the streams need
            // (16:9 tiles, no letterbox). Everything left over goes to chat.
            val root = binding.multiviewRoot
            val dm = resources.displayMetrics
            // During synchronous onConfigurationChanged, root may still have landscape dimensions;
            // fall back to displayMetrics so portrait sizing never uses stale landscape width/height.
            val hasPortraitRootBounds = root.width > 0 && root.height > 0 && root.height >= root.width
            val effectiveWidth = if (hasPortraitRootBounds) root.width else dm.widthPixels
            val rawHeight = if (hasPortraitRootBounds) root.height else dm.heightPixels
            val availableHeight = (rawHeight - root.paddingTop - root.paddingBottom).coerceAtLeast(1)
            val chatOn = latestState.chatVisible
            val videoHeight = portraitVideoHeight(effectiveWidth, availableHeight, chatOn)

            if (chatOn) {
                setLinearParams(binding.multiviewContent, ViewGroup.LayoutParams.MATCH_PARENT, videoHeight, 0f)
                setLinearParams(binding.chatContainer, ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                setFrameParams(binding.videoGrid, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                moveControlsToChatHeader()
            } else {
                setLinearParams(binding.multiviewContent, ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                setLinearParams(binding.chatContainer, ViewGroup.LayoutParams.MATCH_PARENT, 0, 0f)
                // streams stuck to the very top, nothing above them
                val gridH = if (latestState.fillVideo) ViewGroup.LayoutParams.MATCH_PARENT else videoHeight
                setFrameParams(binding.videoGrid, ViewGroup.LayoutParams.MATCH_PARENT, gridH)
                moveControlsToVideo()
            }

            binding.multiviewRoot.doOnLayout {
                val currentBinding = _binding ?: return@doOnLayout
                currentBinding.videoGrid.doOnLayout {
                    if (_binding != null) renderTileBounds()
                }
            }
        }
    }

    /** Height (px) the portrait video area needs so every tile is a true 16:9. */
    fun onChatEmoteMenuVisibilityChanged(visible: Boolean) {
        if (visible && controlsLockCount == 0) {
            hideControlsOverlayNow()
        }
        if (isChatEmoteMenuOpen == visible) return
        isChatEmoteMenuOpen = visible
        if (!isUpdatingChat && _binding != null) {
            updateOrientationLayout()
        }
    }

    private fun portraitVideoHeight(width: Int, availableHeight: Int, chatOn: Boolean): Int {
        if (width <= 0 || availableHeight <= 0) return ViewGroup.LayoutParams.MATCH_PARENT
        val wanted = (width * latestLayoutPlan.portraitHeightWidthRatio).roundToInt()
        val maxHeight = if (chatOn) {
            val minChatHeight = if (isChatEmoteMenuOpen) {
                maxOf(dp(PORTRAIT_EMOTE_MIN_CHAT_DP), (availableHeight * 0.56f).roundToInt())
            } else {
                dp(PORTRAIT_MIN_CHAT_DP)
            }
            (availableHeight - minChatHeight).coerceAtLeast(availableHeight / 3)
        } else {
            availableHeight
        }
        return wanted.coerceIn(1, maxHeight.coerceAtLeast(1))
    }

    /** Total height (px) of the stacked small streams in the 2- or 3-stream landscape chat-off layout. */
    private fun specialSideVideoTotalHeight(tileWidth: Int, totalHeight: Int, sideCount: Int): Int {
        val count = sideCount.coerceAtLeast(1)
        val wanted = (tileWidth * 9f / 16f).roundToInt() * count
        return wanted.coerceIn(1, (totalHeight * 0.6f).roundToInt().coerceAtLeast(1))
    }

    private fun setLinearParams(view: View, width: Int, height: Int, weight: Float) {
        val params = view.layoutParams as? LinearLayout.LayoutParams ?: return
        if (params.width != width || params.height != height || params.weight != weight) {
            params.width = width
            params.height = height
            params.weight = weight
            view.layoutParams = params
        }
    }

    private fun setFrameParams(view: View, width: Int, height: Int) {
        val gravity = Gravity.TOP or Gravity.START
        val params = view.layoutParams as? FrameLayout.LayoutParams
        if (params == null || params.width != width || params.height != height || params.gravity != gravity) {
            view.layoutParams = FrameLayout.LayoutParams(width, height, gravity)
        }
    }

    private fun displayName(stream: Stream): String {
        return stream.channelName?.takeIf { it.isNotBlank() }
            ?: stream.channelLogin?.takeIf { it.isNotBlank() }
            ?: stream.id.orEmpty()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()

    suspend fun resolveManualStream(login: String): Stream? = viewModel.resolveLiveStream(login)

    fun updateViewingMetadata(
        channelId: String?,
        channelLogin: String?,
        title: String?,
        categoryId: String?,
        categoryName: String?,
    ) {
        viewModel.playbackCoordinator.updateStreamMetadataForChannel(
            channelId = channelId,
            channelLogin = channelLogin,
            title = title,
            categoryId = categoryId,
            categoryName = categoryName,
        )
    }

    fun pauseForExternalPlayer() {
        suppressBackgroundOnNextStop = true
        viewModel.onStop(allowBackground = false)
    }
    fun resumeAfterExternalPlayer() {
        suppressBackgroundOnNextStop = false
        if (_binding != null) {
            enterImmersiveMode()
            (activity as? MainActivity)?.prepareMultiviewPictureInPicture()
            viewModel.onStart()
        }
    }

    fun calculateGridAspectRatio(): android.util.Rational {
        if (latestState.streams.isNotEmpty()) {
            val plan = MultiviewLayoutManager.plan(
                identities = latestState.identities,
                activeIdentity = latestState.activeIdentity,
                mode = latestState.layoutMode,
                focusedIdentity = latestState.focusedIdentity,
                landscape = false,
                chatVisible = false,
                fillVideo = latestState.fillVideo,
            )
            val heightToWidth = plan.portraitHeightWidthRatio
            if (heightToWidth > 0f && heightToWidth.isFinite()) {
                val widthToHeight = (1f / heightToWidth).coerceIn(1f / 2.38f, 2.38f)
                return android.util.Rational((widthToHeight * 1000).toInt(), 1000)
            }
        }
        val vg = _binding?.videoGrid
        val w = vg?.width ?: 0
        val h = vg?.height ?: 0
        if (w > 0 && h > 0) {
            val ratio = (w.toFloat() / h.toFloat()).coerceIn(1f / 2.38f, 2.38f)
            return android.util.Rational((ratio * 1000).toInt(), 1000)
        }
        val streamCount = latestState.streams.size
        return if (streamCount == 1) android.util.Rational(16, 9) else android.util.Rational(1, 1)
    }

    fun getVideoGridRect(): android.graphics.Rect? {
        val vg = _binding?.videoGrid ?: return null
        if (vg.width <= 0 || vg.height <= 0) return null
        // Skip sourceRectHint when entering PiP from a mismatched container ratio
        // (e.g. wide landscape or square floating window) so Android doesn't crop
        // or animate around letterbox black bars.
        val currentRatio = vg.width.toFloat() / vg.height.toFloat()
        val targetRatio = calculateGridAspectRatio().toFloat()
        if (targetRatio <= 0f || kotlin.math.abs(currentRatio - targetRatio) / targetRatio > 0.10f) {
            return null
        }
        val location = IntArray(2)
        vg.getLocationOnScreen(location)
        return android.graphics.Rect(location[0], location[1], location[0] + vg.width, location[1] + vg.height)
    }

    private fun launchMultiviewPip() {
        val mainActivity = activity as? MainActivity ?: return
        val appContext = mainActivity.applicationContext
        val prefs = appContext.prefs()
        val useOverlayPip = prefs.getBoolean(C.MULTIVIEW_OVERLAY_PIP, true)
        if (!useOverlayPip || latestState.streams.isEmpty()) {
            mainActivity.launchFloatingWindowOrPip()
            return
        }
        if (!MultiviewOverlayPipController.canDrawOverlays(appContext)) {
            Toast.makeText(
                mainActivity,
                R.string.multiview_overlay_pip_permission_prompt,
                Toast.LENGTH_LONG,
            ).show()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching {
                    mainActivity.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${appContext.packageName}"),
                        ),
                    )
                }
            }
            return
        }
        MultiviewStreamDeckDialog.dismiss()
        swipeGestureController?.endSession(restoreBrightness = true)
        val landscape = isEffectiveLandscape()
        val ratioHint = if (landscape) {
            val vg = _binding?.videoGrid
            if (vg != null && vg.width > 0 && vg.height > 0) {
                (vg.width.toFloat() / vg.height.toFloat()).coerceIn(0.42f, 2.4f)
            } else {
                16f / 9f
            }
        } else {
            calculateGridAspectRatio().toFloat()
        }
        MultiviewBackgroundPlaybackService.start(appContext)
        val shown = MultiviewOverlayPipController.show(
            context = appContext,
            coordinator = viewModel.playbackCoordinator,
            state = latestState,
            isLandscape = landscape,
            aspectRatioHint = ratioHint,
            isAnyAudible = {
                val streams = MultiviewBackgroundControlBridge.snapshot()
                streams.any { (it.volume * 100f).roundToInt() > 0 }
            },
            onToggleMuteAll = {
                MultiviewBackgroundControlBridge.toggleMuteAll()
            },
            onExpand = {
                val intent = Intent(appContext, MainActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                    )
                }
                val pi = PendingIntent.getActivity(
                    appContext,
                    2099,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val sent = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val opts = ActivityOptions.makeBasic()
                            .setPendingIntentBackgroundActivityStartMode(
                                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                            )
                            .toBundle()
                        pi.send(appContext, 0, null, null, null, null, opts)
                    } else {
                        pi.send()
                    }
                    true
                }.getOrDefault(false)
                if (!sent) {
                    runCatching { appContext.startActivity(intent) }
                }
            },
            onClose = {
                val keepPlaying = appContext.prefs().getBoolean(C.PLAYER_KEEP_PLAYING_AFTER_PIP_CLOSED, false)
                viewModel.onStop(allowBackground = keepPlaying, inPictureInPicture = false)
            },
        )
        if (shown) {
            mainActivity.moveTaskToBack(true)
        } else {
            mainActivity.launchFloatingWindowOrPip()
        }
    }

    fun prepareForPictureInPicture() {
        if (_binding == null) return
        MultiviewStreamDeckDialog.dismiss()
        swipeGestureController?.endSession(restoreBrightness = true)
        pipEnteredFromPortrait = latestState.streams.isNotEmpty()
        setControlsOverlayVisible(false)
        slotViews.values.forEach { it.setControlsVisible(false) }
        binding.chatContainer.isVisible = false
        binding.controlsOverlay.visibility = View.GONE
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode)
        if (_binding == null) return
        controlsHandler.removeCallbacks(hideControls)
        controlsLockCount = 0
        if (isInPictureInPictureMode) {
            MultiviewStreamDeckDialog.dismiss()
            swipeGestureController?.endSession(restoreBrightness = true)
            if (latestState.streams.isNotEmpty()) {
                pipEnteredFromPortrait = true
            }
            viewModel.onStart()
            setControlsOverlayVisible(false)
            slotViews.values.forEach { it.setControlsVisible(false) }
            binding.chatContainer.isVisible = false
            binding.controlsOverlay.visibility = View.GONE
            renderedLayoutKey = null
            updateOrientationLayout()
            applyLayout(latestState)
            binding.videoGrid.doOnLayout {
                if (_binding != null) renderTileBounds()
            }
        } else {
            pipEnteredFromPortrait = false
            binding.controlsOverlay.visibility = View.VISIBLE
            renderedLayoutKey = null
            updateOrientationLayout()
            applyLayout(latestState)
            updateToolbar(latestState)
            updateChat(latestState)
            binding.multiviewRoot.doOnLayout {
                if (_binding != null) renderTileBounds()
            }
            revealControls()
        }
    }

    companion object {
        const val ARG_STREAM = "multiview_stream"
        const val ARG_STREAMS = "multiview_streams"
        fun arguments(stream: Stream): Bundle = Bundle().apply { putParcelable(ARG_STREAM, stream) }
        fun arguments(streams: List<Stream>): Bundle = Bundle().apply {
            putParcelableArrayList(ARG_STREAMS, ArrayList(streams))
            if (streams.isNotEmpty()) putParcelable(ARG_STREAM, streams.first())
        }
        private const val SINGLE_CHAT_TAG = "multiview_single_chat_"
        private const val MAX_STREAMS = 4
        private const val CONTROLS_TIMEOUT_MS = 2_500L
        private const val LANDSCAPE_CHAT_WEIGHT = 0.25f
        private const val LANDSCAPE_EMOTE_CHAT_WEIGHT = 0.56f
        private const val LANDSCAPE_SIDE_WEIGHT = 0.20f
        private const val LANDSCAPE_EMOTE_SIDE_WEIGHT = 0.36f
        // Height of the chat header (streamer name, and the toolbar icons in portrait).
        private const val CHAT_HEADER_DP = 40
        // Keeps at least this much chat visible in portrait (e.g. with the keyboard open).
        private const val PORTRAIT_MIN_CHAT_DP = 160
        private const val PORTRAIT_EMOTE_MIN_CHAT_DP = 360
        // Must match mainRight in MultiviewLayoutManager for 2 streams with chat off.
        private const val LANDSCAPE_MAIN_FRACTION = 0.80f

    }
}

private fun MultiviewLayoutMode.labelRes(): Int = when (this) {
    MultiviewLayoutMode.AUTO -> R.string.multiview_layout_auto
    MultiviewLayoutMode.GRID -> R.string.multiview_layout_grid
    MultiviewLayoutMode.FOCUS -> R.string.multiview_layout_focus
    MultiviewLayoutMode.TIERED -> R.string.multiview_layout_tiered
}

private fun MultiviewQualityMode.labelRes(): Int = when (this) {
    MultiviewQualityMode.AUTO -> R.string.multiview_quality_auto
    MultiviewQualityMode.QUALITY_360P -> R.string.multiview_quality_360p
    MultiviewQualityMode.QUALITY_480P -> R.string.multiview_quality_480p
    MultiviewQualityMode.QUALITY_720P -> R.string.multiview_quality_720p
    MultiviewQualityMode.QUALITY_1080P -> R.string.multiview_quality_1080p
}

private inline fun <reified T : Parcelable> Bundle.parcelable(key: String): T? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelable(key, T::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelable(key)
    }
}

private inline fun <reified T : Parcelable> Bundle.parcelableArrayList(key: String): ArrayList<T>? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableArrayList(key, T::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableArrayList(key)
    }
}
