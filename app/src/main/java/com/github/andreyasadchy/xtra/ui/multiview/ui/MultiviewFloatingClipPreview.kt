package com.github.andreyasadchy.xtra.ui.multiview.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.ui.chat.InlineClipPreviewHost
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.TwitchApiHelper
import com.github.andreyasadchy.xtra.util.prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Compact 16:9 floating corner clip player docked at the top-right edge of portrait chat.
 * Leaves live multiview streams untouched, swaps clips in a single ExoPlayer instance,
 * provides a slim seek bar, fullscreen handoff at the current timestamp, and an X close button.
 */
@OptIn(UnstableApi::class)
internal class MultiviewFloatingClipPreview(
    private val context: Context,
    private val host: FrameLayout,
    private val scope: CoroutineScope,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var card: FrameLayout? = null
    private var playerView: PlayerView? = null
    private var seekBar: SeekBar? = null
    private var spinner: ProgressBar? = null
    private var exoPlayer: ExoPlayer? = null
    private var loadJob: Job? = null
    private var activeUrl: String? = null
    private var activeSlug: String? = null
    private var isScrubbing = false
    private var isShown = false

    private val progressTicker = object : Runnable {
        override fun run() {
            val player = exoPlayer
            val bar = seekBar
            if (isShown && player != null && bar != null && !isScrubbing) {
                val duration = player.duration
                if (duration > 0L && duration != androidx.media3.common.C.TIME_UNSET) {
                    val progress = ((player.currentPosition.toFloat() / duration) * SEEK_MAX)
                        .roundToInt()
                        .coerceIn(0, SEEK_MAX)
                    bar.progress = progress
                }
            }
            if (isShown) {
                handler.postDelayed(this, PROGRESS_TICK_MS)
            }
        }
    }

    fun show(url: String) {
        val slug = InlineClipPreviewHost.extractSlug(url)
        if (slug.isNullOrBlank()) {
            openFullClip(url, 0L)
            return
        }
        val rootCard = ensureViews()
        updateSize()
        rootCard.isVisible = true
        rootCard.bringToFront()
        isShown = true
        activeUrl = url
        activeSlug = slug
        seekBar?.progress = 0
        spinner?.isVisible = true

        loadJob?.cancel()
        val player = ensurePlayer()
        player.stop()
        player.clearMediaItems()

        loadJob = scope.launch {
            val qualities = runCatching {
                val app = context.applicationContext as XtraApp
                app.xtraModule.playerRepository.loadClipQualities(
                    networkLibrary = context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP),
                    gqlHeaders = TwitchApiHelper.getGQLHeaders(context),
                    clipId = slug,
                )
            }.getOrNull()

            if (!isShown || activeSlug != slug) return@launch

            val bestUrl = qualities
                ?.filter { !it.url.isNullOrBlank() }
                ?.minByOrNull { q ->
                    val h = q.name?.substringBefore('p')?.toIntOrNull() ?: 720
                    kotlin.math.abs(h - 480)
                }?.url
                ?: qualities?.firstOrNull { !it.url.isNullOrBlank() }?.url

            if (bestUrl.isNullOrBlank()) {
                dismiss()
                openFullClip(url, 0L)
                return@launch
            }

            player.setMediaItem(MediaItem.fromUri(bestUrl))
            player.prepare()
            player.playWhenReady = true
            handler.removeCallbacks(progressTicker)
            handler.post(progressTicker)
        }
    }

    fun updateSize() {
        val rootCard = card ?: return
        val hostWidth = host.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
        val targetW = (hostWidth * 0.58f).roundToInt().coerceIn(dp(176), dp(252))
        val targetH = (targetW * 9f / 16f).roundToInt()
        val lp = (rootCard.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(
            targetW,
            targetH,
            Gravity.TOP or Gravity.END,
        )
        lp.width = targetW
        lp.height = targetH
        lp.gravity = Gravity.TOP or Gravity.END
        lp.topMargin = dp(6)
        lp.marginEnd = dp(6)
        rootCard.layoutParams = lp
        if (isShown) rootCard.bringToFront()
    }

    fun bringToFront() {
        if (isShown) card?.bringToFront()
    }

    fun dismiss() {
        isShown = false
        activeUrl = null
        activeSlug = null
        loadJob?.cancel()
        loadJob = null
        handler.removeCallbacks(progressTicker)
        exoPlayer?.stop()
        exoPlayer?.clearMediaItems()
        card?.isVisible = false
    }

    fun release() {
        dismiss()
        exoPlayer?.release()
        exoPlayer = null
        playerView?.player = null
        card?.let { (it.parent as? ViewGroup)?.removeView(it) }
        card = null
        playerView = null
        seekBar = null
        spinner = null
    }

    private fun ensurePlayer(): ExoPlayer {
        exoPlayer?.let { return it }
        return ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    spinner?.isVisible = playbackState == Player.STATE_BUFFERING
                }

                override fun onPlayerError(error: PlaybackException) {
                    val url = activeUrl
                    dismiss()
                    if (!url.isNullOrBlank()) openFullClip(url, 0L)
                }
            })
            exoPlayer = this
            playerView?.player = this
        }
    }

    private fun ensureViews(): FrameLayout {
        card?.let { return it }

        val density = context.resources.displayMetrics.density
        val container = FrameLayout(context).apply {
            elevation = dp(12).toFloat()
            clipToOutline = true
            isClickable = true
            background = GradientDrawable().apply {
                cornerRadius = 10f * density
                setColor(Color.parseColor("#EE080B14"))
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#8800E5FF"))
            }
            visibility = View.GONE
        }

        val videoView = PlayerView(context).apply {
            useController = false
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setOnClickListener {
                val player = exoPlayer ?: return@setOnClickListener
                if (player.playbackState == Player.STATE_ENDED) {
                    player.seekTo(0L)
                    player.playWhenReady = true
                } else {
                    player.playWhenReady = !player.playWhenReady
                }
            }
        }
        container.addView(videoView)

        val loading = ProgressBar(context).apply {
            isIndeterminate = true
            layoutParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)
            visibility = View.GONE
        }
        container.addView(loading)

        val buttonBg = {
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#B8000000"))
            }
        }

        val expandBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_pref_fullscreen)
            imageTintList = ContextCompat.getColorStateList(context, android.R.color.white)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = buttonBg()
            contentDescription = "Open full clip"
            setPadding(dp(5), dp(5), dp(5), dp(5))
            layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP or Gravity.START).apply {
                topMargin = dp(4)
                marginStart = dp(4)
            }
            setOnClickListener {
                val url = activeUrl ?: return@setOnClickListener
                val pos = exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
                dismiss()
                openFullClip(url, pos)
            }
        }
        container.addView(expandBtn)

        val closeBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ContextCompat.getColorStateList(context, android.R.color.white)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = buttonBg()
            contentDescription = "Close clip preview"
            setPadding(dp(5), dp(5), dp(5), dp(5))
            layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(4)
                marginEnd = dp(4)
            }
            setOnClickListener { dismiss() }
        }
        container.addView(closeBtn)

        val bar = SeekBar(context).apply {
            max = SEEK_MAX
            progress = 0
            splitTrack = false
            setPadding(dp(6), dp(2), dp(6), dp(2))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(18),
                Gravity.BOTTOM,
            ).apply {
                bottomMargin = dp(1)
            }
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#00E5FF"))
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    isScrubbing = true
                }

                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val player = exoPlayer ?: return
                    val duration = player.duration
                    if (duration > 0L && duration != androidx.media3.common.C.TIME_UNSET) {
                        val target = (duration * (progress.toFloat() / SEEK_MAX)).toLong()
                        player.seekTo(target.coerceIn(0L, duration))
                    }
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    isScrubbing = false
                }
            })
        }
        container.addView(bar)

        card = container
        playerView = videoView
        seekBar = bar
        spinner = loading
        host.addView(container)
        return container
    }

    private fun openFullClip(url: String, positionMs: Long) {
        val slug = InlineClipPreviewHost.extractSlug(url)
        if (!slug.isNullOrBlank()) {
            InlineClipPreviewHost.setPendingStartPosition(slug, positionMs)
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage(context.packageName)
        }
        if (runCatching { context.startActivity(intent) }.isSuccess) return
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).roundToInt()

    private companion object {
        const val SEEK_MAX = 1000
        const val PROGRESS_TICK_MS = 200L
    }
}
