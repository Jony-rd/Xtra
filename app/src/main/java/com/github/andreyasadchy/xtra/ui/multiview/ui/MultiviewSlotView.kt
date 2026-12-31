package com.github.andreyasadchy.xtra.ui.multiview.ui

import android.annotation.SuppressLint
import android.os.Build
import android.content.Context
import android.view.GestureDetector
import android.view.LayoutInflater
import android.graphics.Rect
import android.view.MotionEvent
import android.view.TouchDelegate
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.databinding.MultiviewSlotBinding
import com.github.andreyasadchy.xtra.model.ui.Stream
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewPlaybackSnapshot
import com.github.andreyasadchy.xtra.ui.multiview.playback.MultiviewSlotStatus
import android.util.TypedValue
import com.github.andreyasadchy.xtra.ui.player.PlayerSwipeGestureController
import com.github.andreyasadchy.xtra.ui.player.SwipeMoveResult
import com.github.andreyasadchy.xtra.util.TwitchApiHelper
import kotlin.math.ceil

/** A stable tile shell. The coordinator owns the player; this view only owns presentation and gestures. */
@OptIn(UnstableApi::class)
class MultiviewSlotView(context: Context) : FrameLayout(context) {
    private val binding = MultiviewSlotBinding.inflate(LayoutInflater.from(context), this, true)
    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            this@MultiviewSlotView.performClick()
            return true
        }

        override fun onDoubleTap(event: MotionEvent): Boolean {
            onDoubleTap?.invoke()
            return true
        }

        override fun onLongPress(event: MotionEvent) {
            onLongPress?.invoke()
        }
    })
    private var qualityLabelAvailable = false
    private var metadataAvailable = false

    val playerView: PlayerView
        get() = binding.playerView

    val actionsAnchor: View
        get() = binding.overflowButton
    val dragHandle: View
        get() = binding.dragHandle

    fun setDragHighlight(active: Boolean) {
        if (active) {
            val bg = android.graphics.drawable.GradientDrawable().apply {
                setColor(android.graphics.Color.parseColor("#4400F5D4"))
                setStroke(dp(3), android.graphics.Color.parseColor("#00F5D4"))
            }
            binding.activeBorder.background = bg
        } else {
            binding.activeBorder.background = null
        }
    }

    var identity: String = ""
        private set

    var stream: Stream? = null
        private set

    var onTap: (() -> Unit)? = null
    var onDoubleTap: (() -> Unit)? = null
    var onLongPress: (() -> Unit)? = null
    var onOverflow: (() -> Unit)? = null
    var onAudioClick: (() -> Unit)? = null
    var onRemove: (() -> Unit)? = null
    var onRetry: (() -> Unit)? = null

    /**
     * Brightness/volume swipe support for this tile. Only the fragment's
     * chosen "main" stream ever has one attached; every other tile stays
     * null and behaves exactly as before (unchanged tap/double-tap/long-press).
     */
    internal var swipeController: PlayerSwipeGestureController? = null
    internal var useLocalSwipeBounds: Boolean = false
    internal var showMetadata: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            updateResponsiveControls()
        }
    private var activeSwipeLocal: Boolean = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        isClickable = true
        isFocusable = true
        clipChildren = true
        clipToPadding = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            val rectOutlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRect(0, 0, view.width, view.height)
                }
            }
            outlineProvider = rectOutlineProvider
            clipToOutline = true
            binding.playerView.outlineProvider = rectOutlineProvider
            binding.playerView.clipToOutline = true
        }
        setOnClickListener { onTap?.invoke() }
        installPlayerTouchListener()
        binding.overflowButton.setOnClickListener { onOverflow?.invoke() }
        binding.removeButton.setOnClickListener { onRemove?.invoke() }
        binding.audioIcon.setOnClickListener { onAudioClick?.invoke() }
        binding.statusMessage.setOnClickListener { onRetry?.invoke() }
        binding.infoBar.addOnLayoutChangeListener { bar, _, _, _, _, _, _, _, _ ->
            if (!binding.removeButton.isVisible) {
                bar.touchDelegate = null
                return@addOnLayoutChangeListener
            }
            val hit = Rect()
            binding.removeButton.getHitRect(hit)
            hit.top = 0
            hit.bottom = bar.height
            hit.right = bar.width
            hit.left = (hit.left - dp(4)).coerceAtLeast(0)
            bar.touchDelegate = TouchDelegate(hit, binding.removeButton)
        }
        setControlsVisible(false)
    }

    @SuppressLint("ClickableViewAccessibility") // GestureDetector forwards confirmed clicks to the outer slot.
    private fun installPlayerTouchListener() {
        binding.playerView.setOnTouchListener { _, event ->
            val swipe = swipeController
            if (swipe != null) {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    activeSwipeLocal = useLocalSwipeBounds
                }
                val swipeEvent = if (activeSwipeLocal) {
                    MotionEvent.obtain(event)
                } else {
                    MotionEvent.obtain(event).apply {
                        offsetLocation(this@MultiviewSlotView.left.toFloat(), this@MultiviewSlotView.top.toFloat())
                    }
                }
                try {
                    when (swipeEvent.actionMasked) {
                        MotionEvent.ACTION_DOWN -> swipe.begin(
                            swipeEvent,
                            canHandle = true,
                            interactionLocked = false,
                            boundsWidth = if (activeSwipeLocal) this@MultiviewSlotView.width else -1,
                            boundsHeight = if (activeSwipeLocal) this@MultiviewSlotView.height else -1,
                        )
                        MotionEvent.ACTION_MOVE -> when (swipe.onMove(swipeEvent, touchSlop)) {
                            SwipeMoveResult.STARTED -> {
                                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                                gestureDetector.onTouchEvent(cancel)
                                cancel.recycle()
                                return@setOnTouchListener true
                            }
                            SwipeMoveResult.PENDING, SwipeMoveResult.ACTIVE, SwipeMoveResult.CONSUMED -> {
                                return@setOnTouchListener true
                            }
                            SwipeMoveResult.NONE, SwipeMoveResult.REJECTED -> Unit
                        }
                        MotionEvent.ACTION_UP -> {
                            val handled = swipe.onUp(swipeEvent)
                            activeSwipeLocal = false
                            if (handled) return@setOnTouchListener true
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            val handled = swipe.onCancel()
                            activeSwipeLocal = false
                            if (handled) return@setOnTouchListener true
                        }
                    }
                    if (swipe.shouldConsumeCurrentSequence) return@setOnTouchListener true
                } finally {
                    swipeEvent.recycle()
                }
            }
            gestureDetector.onTouchEvent(event)
            true
        }
    }

    fun bind(
        identity: String,
        stream: Stream,
        snapshot: MultiviewPlaybackSnapshot?,
        audioVolume: Float,
        focused: Boolean,
        fillVideo: Boolean,
    ) {
        this.identity = identity
        this.stream = stream
        val name = displayName(stream)
        val audioActive = audioVolume > 0f

        binding.channelName.text = name
        binding.qualityBadge.text = snapshot?.qualityLabel.orEmpty()
        qualityLabelAvailable = !snapshot?.qualityLabel.isNullOrBlank()
        updateStreamMetadata(stream)
        updateResponsiveControls()

        binding.playerView.resizeMode = if (fillVideo) {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        } else {
            AspectRatioFrameLayout.RESIZE_MODE_FIT
        }

        binding.audioIcon.setImageResource(
            if (audioActive) {
                R.drawable.baseline_volume_up_black_24
            } else {
                R.drawable.baseline_volume_off_black_24
            },
        )
        binding.audioIcon.contentDescription = context.getString(
            if (audioActive) {
                R.string.multiview_audio_active_short
            } else {
                R.string.multiview_audio_muted_short
            },
        )

        isSelected = audioActive

        contentDescription = when {
            focused -> context.getString(R.string.multiview_tile_focused_description, name)
            audioActive -> context.getString(R.string.multiview_tile_audio_active_description, name)
            else -> context.getString(R.string.multiview_tile_description, name)
        }

        ViewCompat.setStateDescription(
            this,
            context.getString(
                if (audioActive) {
                    R.string.multiview_audio_active_short
                } else {
                    R.string.multiview_audio_muted_short
                },
            ),
        )

        // No visual audio-active border. Audio behavior itself is unchanged.
        foreground = null

        updateStatus(snapshot)

        if (focused) {
            binding.channelName.setTypeface(
                binding.channelName.typeface,
                android.graphics.Typeface.BOLD,
            )
        } else {
            binding.channelName.setTypeface(
                binding.channelName.typeface,
                android.graphics.Typeface.NORMAL,
            )
        }
    }

    fun setControlsVisible(visible: Boolean) {
        binding.topOverlay.isVisible = visible
        binding.infoBar.isVisible = visible
        binding.metadataBar.isVisible = visible && showMetadata && metadataAvailable
        binding.audioIcon.isVisible = visible && width >= dp(100)
        binding.dragHandle.isVisible = visible
        binding.overflowButton.isVisible = visible
        binding.removeButton.isVisible = visible
        binding.qualityBadge.isVisible = visible && qualityLabelAvailable && width >= dp(140)
        if (visible && showMetadata && metadataAvailable) {
            updateMetadataTextSizing()
        }
    }

    private val deferredResponsiveUpdate = Runnable { updateResponsiveControls() }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        // Changing text size or visibility synchronously inside onSizeChanged/onLayout can
        // leave topOverlay/metadataBar stuck with stale measured heights (clipping the heading).
        removeCallbacks(deferredResponsiveUpdate)
        post(deferredResponsiveUpdate)
    }

    private fun updateResponsiveControls() {
        if (!isLaidOut && width == 0) return
        binding.qualityBadge.isVisible = binding.infoBar.isVisible && qualityLabelAvailable && width >= dp(140)
        binding.audioIcon.isVisible = binding.infoBar.isVisible && width >= dp(100)
        binding.metadataBar.isVisible = binding.infoBar.isVisible && showMetadata && metadataAvailable
        if (binding.metadataBar.isVisible) {
            updateMetadataTextSizing()
        }
    }

    private fun updateStreamMetadata(stream: Stream) {
        val headline = stream.title?.trim().orEmpty()
        val category = stream.gameName?.trim().orEmpty()
        val viewersText = stream.viewerCount?.takeIf { it >= 0 }?.let {
            "${TwitchApiHelper.formatCount(it, compact = false)} viewers"
        }.orEmpty()
        val subline = listOf(category, viewersText)
            .filter { it.isNotEmpty() }
            .joinToString("  •  ")
        binding.streamMetaHeadline.text = headline
        binding.streamMetaHeadline.isVisible = headline.isNotEmpty()
        binding.streamMetaSubline.text = subline
        binding.streamMetaSubline.isVisible = subline.isNotEmpty()
        metadataAvailable = headline.isNotEmpty() || subline.isNotEmpty()
        binding.metadataBar.isVisible = binding.infoBar.isVisible && showMetadata && metadataAvailable
        if (showMetadata && metadataAvailable) {
            updateMetadataTextSizing()
        }
    }

    /**
     * Picks the largest readable micro font size that still fits 100% of the full
     * stream headline, full category name, and viewer count cleanly with zero truncation.
     */
    private fun updateMetadataTextSizing() {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val widthDp = ((if (width > 0) width else resources.displayMetrics.widthPixels) / density) - 16f
        val heightDp = (if (height > 0) height else dp(180)) / density
        val maxMetaHeightDp = (heightDp * 0.36f).coerceIn(22f, 92f)
        val headline = binding.streamMetaHeadline.text?.toString().orEmpty()
        val subline = binding.streamMetaSubline.text?.toString().orEmpty()

        var sizeDp = when {
            widthDp >= 420f -> 14.5f
            widthDp >= 300f -> 12.8f
            widthDp >= 210f -> 10.2f
            else -> 8.0f
        }
        val minSizeDp = 4.5f
        while (sizeDp > minSizeDp) {
            val avgCharWidthDp = sizeDp * 0.54f
            val charsPerLine = (widthDp / avgCharWidthDp).coerceAtLeast(12f)
            val headlineLines = if (headline.isEmpty()) 0 else ceil(headline.length / charsPerLine).toInt().coerceAtLeast(1)
            val sublineLines = if (subline.isEmpty()) 0 else ceil(subline.length / (charsPerLine * 1.08f)).toInt().coerceAtLeast(1)
            val subCandidate = (sizeDp - 1.2f).coerceAtLeast(4.2f)
            val estimatedHeightDp = (headlineLines * sizeDp * 1.24f) + (sublineLines * subCandidate * 1.22f) + 6f
            if (estimatedHeightDp <= maxMetaHeightDp) break
            sizeDp = (sizeDp - 0.4f).coerceAtLeast(minSizeDp)
        }
        val subSizeDp = (sizeDp - 1.2f).coerceAtLeast(4.2f)
        val headlinePx = sizeDp * density
        val subPx = subSizeDp * density
        val changed = kotlin.math.abs(binding.streamMetaHeadline.textSize - headlinePx) > 0.5f ||
            kotlin.math.abs(binding.streamMetaSubline.textSize - subPx) > 0.5f
        if (changed) {
            binding.streamMetaHeadline.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp)
            binding.streamMetaSubline.setTextSize(TypedValue.COMPLEX_UNIT_DIP, subSizeDp)
            binding.metadataBar.requestLayout()
            binding.topOverlay.requestLayout()
        }
    }

    private fun updateStatus(snapshot: MultiviewPlaybackSnapshot?) {
        val status = snapshot?.status ?: MultiviewSlotStatus.LOADING
        val message = when (status) {
            MultiviewSlotStatus.LOADING -> context.getString(R.string.multiview_loading)
            MultiviewSlotStatus.BUFFERING -> context.getString(R.string.multiview_buffering)
            MultiviewSlotStatus.RECONNECTING -> context.getString(R.string.multiview_reconnecting)
            MultiviewSlotStatus.OFFLINE -> context.getString(
                if (snapshot?.retryAvailable == true) R.string.multiview_offline_tap_retry
                else R.string.multiview_offline,
            )
            MultiviewSlotStatus.PLAYBACK_UNAVAILABLE ->
                context.getString(R.string.multiview_playback_unavailable)
            MultiviewSlotStatus.LIVE -> null
        }

        binding.statusMessage.text = message
        binding.statusMessage.isVisible = message != null
        binding.statusMessage.isClickable = snapshot?.retryAvailable == true
        binding.statusMessage.isFocusable = snapshot?.retryAvailable == true
        binding.statusMessage.contentDescription = message?.let { text ->
            if (snapshot?.retryAvailable == true) {
                context.getString(R.string.multiview_retry_description, text)
            } else {
                text
            }
        }
    }

    private fun displayName(stream: Stream): String {
        return stream.channelName?.takeIf { it.isNotBlank() }
            ?: stream.channelLogin?.takeIf { it.isNotBlank() }
            ?: stream.id.orEmpty()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
