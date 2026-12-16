package com.github.andreyasadchy.xtra.ui.chat

import android.graphics.drawable.Animatable
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.andreyasadchy.xtra.databinding.ItemSpamEmoteBinding
import com.github.andreyasadchy.xtra.ui.chat.v2.assets.ChatAssetRepository
import com.github.andreyasadchy.xtra.ui.chat.v2.assets.ChatAssetState
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatAssetKey

/**
 * Position-locked adapter for the top spam-emote strip.
 *
 * Unlike [androidx.recyclerview.widget.ListAdapter], slot updates are applied synchronously and
 * keyed strictly by visual slot position so removing or swapping one emote never shifts neighbors
 * without rebinding or triggering the slot's 1.2s dim tap lock.
 */
class SpamEmoteAdapter(
    private val assets: ChatAssetRepository,
    private val clickListener: (SpamEmoteTracker.SpamEmote) -> Unit,
) : RecyclerView.Adapter<SpamEmoteAdapter.ViewHolder>() {

    private val items = ArrayList<SpamEmoteTracker.SpamEmote>()
    private var tileSizePx: Int = 0
    private val slotCooldownUntilElapsedMs = HashMap<Int, Long>()

    fun setTileSizePx(sizePx: Int) {
        if (sizePx <= 0 || tileSizePx == sizePx) return
        tileSizePx = sizePx
        if (items.isNotEmpty()) notifyItemRangeChanged(0, items.size, PAYLOAD_SIZE)
    }

    fun submitList(list: List<SpamEmoteTracker.SpamEmote>?, commitCallback: Runnable? = null) {
        val next = list.orEmpty()
        if (items.isEmpty() && next.isEmpty()) {
            commitCallback?.run()
            return
        }

        val previous = items.toList()
        items.clear()
        items.addAll(next)

        when {
            previous.isEmpty() -> {
                slotCooldownUntilElapsedMs.clear()
                notifyItemRangeInserted(0, next.size)
            }
            next.isEmpty() -> {
                slotCooldownUntilElapsedMs.clear()
                notifyItemRangeRemoved(0, previous.size)
            }
            else -> {
                val now = SystemClock.elapsedRealtime()
                val commonCount = minOf(previous.size, next.size)
                for (index in 0 until commonCount) {
                    val prevItem = previous[index]
                    val nextItem = next[index]
                    if (prevItem.name != nextItem.name || prevItem.key != nextItem.key) {
                        slotCooldownUntilElapsedMs[index] = now + SWAP_COOLDOWN_MS
                        notifyItemChanged(index)
                    }
                }
                if (next.size > previous.size) {
                    notifyItemRangeInserted(previous.size, next.size - previous.size)
                } else if (next.size < previous.size) {
                    val iter = slotCooldownUntilElapsedMs.keys.iterator()
                    while (iter.hasNext()) {
                        if (iter.next() >= next.size) iter.remove()
                    }
                    notifyItemRangeRemoved(next.size, previous.size - next.size)
                }
            }
        }

        commitCallback?.run()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder = ViewHolder(
        ItemSpamEmoteBinding.inflate(LayoutInflater.from(parent.context), parent, false),
    )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position], position)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        val item = items[position]
        if (payloads.isNotEmpty() && payloads.all { it === PAYLOAD_SIZE }) {
            holder.applyTileSize()
            holder.updateItem(item, position)
            return
        }
        holder.bind(item, position)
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
        private var boundSlot: Int = RecyclerView.NO_POSITION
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

        fun updateItem(item: SpamEmoteTracker.SpamEmote, position: Int) {
            boundItem = item
            boundSlot = position
            binding.image.contentDescription = item.name
            applyCooldownVisual(position)
            binding.root.setOnClickListener {
                val clicked = boundItem ?: return@setOnClickListener
                val slot = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: boundSlot
                val cooldownUntil = if (slot != RecyclerView.NO_POSITION) slotCooldownUntilElapsedMs[slot] else null
                if (cooldownUntil != null && SystemClock.elapsedRealtime() < cooldownUntil) {
                    applyCooldownVisual(slot)
                    return@setOnClickListener
                }
                clickListener(clicked)
            }
        }

        private fun applyCooldownVisual(slot: Int) {
            binding.image.removeCallbacks(restoreAlphaRunnable)
            val cooldownUntil = if (slot != RecyclerView.NO_POSITION) slotCooldownUntilElapsedMs[slot] else null
            val remainingMs = if (cooldownUntil != null) cooldownUntil - SystemClock.elapsedRealtime() else 0L
            if (remainingMs > 0L) {
                binding.image.alpha = COOLDOWN_DIM_ALPHA
                binding.image.postDelayed(restoreAlphaRunnable, remainingMs)
            } else {
                binding.image.alpha = 1f
            }
        }

        fun bind(item: SpamEmoteTracker.SpamEmote, position: Int) {
            applyTileSize()
            updateItem(item, position)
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
            boundSlot = RecyclerView.NO_POSITION
            binding.root.setOnClickListener(null)
        }
    }

    private companion object {
        const val SWAP_COOLDOWN_MS = 1_200L
        const val COOLDOWN_DIM_ALPHA = 0.35f
        val PAYLOAD_SIZE = Any()
    }
}
