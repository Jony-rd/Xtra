package com.github.andreyasadchy.xtra.ui.chat

import android.graphics.drawable.Animatable
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.github.andreyasadchy.xtra.databinding.ItemSpamEmoteBinding
import com.github.andreyasadchy.xtra.ui.chat.v2.assets.ChatAssetRepository
import com.github.andreyasadchy.xtra.ui.chat.v2.assets.ChatAssetState
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatAssetKey

/** Compact emote row that sits directly on top of the message box. */
class SpamEmoteAdapter(
    private val assets: ChatAssetRepository,
    private val clickListener: (SpamEmoteTracker.SpamEmote) -> Unit,
) : ListAdapter<SpamEmoteTracker.SpamEmote, SpamEmoteAdapter.ViewHolder>(DIFF_CALLBACK) {

    private var tileSizePx: Int = 0
    private val slotCooldownUntilElapsedMs = HashMap<Int, Long>()

    fun setTileSizePx(sizePx: Int) {
        if (sizePx <= 0 || tileSizePx == sizePx) return
        tileSizePx = sizePx
        if (itemCount > 0) notifyItemRangeChanged(0, itemCount, PAYLOAD_SIZE)
    }

    override fun submitList(list: List<SpamEmoteTracker.SpamEmote>?) {
        submitList(list, null)
    }

    override fun submitList(list: List<SpamEmoteTracker.SpamEmote>?, commitCallback: Runnable?) {
        val previous = currentList
        val next = list.orEmpty()
        if (previous.isNotEmpty()) {
            val now = SystemClock.elapsedRealtime()
            for (index in next.indices) {
                val prevItem = previous.getOrNull(index)
                val nextItem = next[index]
                if (prevItem != null && (prevItem.name != nextItem.name || prevItem.key != nextItem.key)) {
                    slotCooldownUntilElapsedMs[index] = now + SWAP_COOLDOWN_MS
                }
            }
        } else {
            slotCooldownUntilElapsedMs.clear()
        }
        val iter = slotCooldownUntilElapsedMs.keys.iterator()
        while (iter.hasNext()) {
            if (iter.next() >= next.size) iter.remove()
        }
        super.submitList(list, commitCallback)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder = ViewHolder(
        ItemSpamEmoteBinding.inflate(LayoutInflater.from(parent.context), parent, false),
    )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isNotEmpty() && payloads.all { it === PAYLOAD_SIZE }) {
            holder.applyTileSize()
            holder.updateItem(getItem(position))
            return
        }
        holder.bind(getItem(position))
    }

    override fun onViewRecycled(holder: ViewHolder) {
        holder.unbind()
        super.onViewRecycled(holder)
    }

    inner class ViewHolder(
        private val binding: ItemSpamEmoteBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        private var observedKey: ChatAssetKey? = null
        private var observer: (() -> Unit)? = null
        private var boundItem: SpamEmoteTracker.SpamEmote? = null
        private val restoreAlphaRunnable = Runnable {
            binding.image.alpha = 1f
        }

        fun applyTileSize() {
            val targetSize = tileSizePx
            if (targetSize <= 0) return
            val lp = binding.image.layoutParams ?: return
            if (lp.width != targetSize || lp.height != targetSize) {
                lp.width = targetSize
                lp.height = targetSize
                binding.image.layoutParams = lp
            }
        }

        fun updateItem(item: SpamEmoteTracker.SpamEmote) {
            boundItem = item
            binding.image.contentDescription = item.name
            applyCooldownVisual()
            binding.root.setOnClickListener {
                val clicked = boundItem ?: return@setOnClickListener
                val pos = bindingAdapterPosition
                val cooldownUntil = if (pos != RecyclerView.NO_POSITION) slotCooldownUntilElapsedMs[pos] else null
                if (cooldownUntil != null && SystemClock.elapsedRealtime() < cooldownUntil) {
                    return@setOnClickListener
                }
                clickListener(clicked)
            }
        }

        private fun applyCooldownVisual() {
            binding.image.removeCallbacks(restoreAlphaRunnable)
            val pos = bindingAdapterPosition
            val cooldownUntil = if (pos != RecyclerView.NO_POSITION) slotCooldownUntilElapsedMs[pos] else null
            val remainingMs = if (cooldownUntil != null) cooldownUntil - SystemClock.elapsedRealtime() else 0L
            if (remainingMs > 0L) {
                binding.image.alpha = COOLDOWN_DIM_ALPHA
                binding.image.postDelayed(restoreAlphaRunnable, remainingMs)
            } else {
                binding.image.alpha = 1f
            }
        }

        fun bind(item: SpamEmoteTracker.SpamEmote) {
            applyTileSize()
            updateItem(item)
            val key = ChatAssetKey(item.key)
            if (observedKey == key && observer != null) {
                return
            }
            unbindAsset()
            observedKey = key
            binding.image.tag = key
            val updateImage: () -> Unit = {
                binding.image.post {
                    if (binding.image.tag != key) return@post
                    when (val state = assets.peek(key)) {
                        is ChatAssetState.Ready -> {
                            val drawable = state.image.newDrawable()
                            if (drawable == null) {
                                assets.retryIfDrawableUnavailable(key)
                                (binding.image.drawable as? Animatable)?.stop()
                                binding.image.setImageDrawable(null)
                            } else {
                                (binding.image.drawable as? Animatable)?.stop()
                                binding.image.setImageDrawable(drawable)
                                (drawable as? Animatable)?.start()
                            }
                        }
                        else -> {
                            (binding.image.drawable as? Animatable)?.stop()
                            binding.image.setImageDrawable(null)
                        }
                    }
                }
            }
            observer = updateImage
            assets.observe(key, updateImage)
            updateImage()
        }

        private fun unbindAsset() {
            observer?.let { callback -> observedKey?.let { assets.removeObserver(it, callback) } }
            observer = null
            observedKey = null
            binding.image.tag = null
            (binding.image.drawable as? Animatable)?.stop()
            binding.image.setImageDrawable(null)
        }

        fun unbind() {
            binding.image.removeCallbacks(restoreAlphaRunnable)
            binding.image.alpha = 1f
            unbindAsset()
            boundItem = null
            binding.root.setOnClickListener(null)
        }
    }

    private companion object {
        const val SWAP_COOLDOWN_MS = 1_000L
        const val COOLDOWN_DIM_ALPHA = 0.42f
        val PAYLOAD_SIZE = Any()

        val DIFF_CALLBACK = object : DiffUtil.ItemCallback<SpamEmoteTracker.SpamEmote>() {
            override fun areItemsTheSame(
                oldItem: SpamEmoteTracker.SpamEmote,
                newItem: SpamEmoteTracker.SpamEmote,
            ): Boolean = oldItem.name == newItem.name && oldItem.key == newItem.key

            override fun areContentsTheSame(
                oldItem: SpamEmoteTracker.SpamEmote,
                newItem: SpamEmoteTracker.SpamEmote,
            ): Boolean = oldItem.name == newItem.name && oldItem.key == newItem.key
        }
    }
}
