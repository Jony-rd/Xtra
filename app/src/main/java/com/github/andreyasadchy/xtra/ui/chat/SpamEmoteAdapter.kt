package com.github.andreyasadchy.xtra.ui.chat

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

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder = ViewHolder(
        ItemSpamEmoteBinding.inflate(LayoutInflater.from(parent.context), parent, false),
    )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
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

        fun bind(item: SpamEmoteTracker.SpamEmote) {
            unbind()
            val key = ChatAssetKey(item.key)
            observedKey = key
            binding.image.tag = key
            binding.image.contentDescription = item.name
            binding.root.setOnClickListener { clickListener(item) }
            val updateImage: () -> Unit = {
                binding.image.post {
                    if (binding.image.tag != key) return@post
                    when (val state = assets.peek(key)) {
                        is ChatAssetState.Ready -> {
                            val drawable = state.image.newDrawable()
                            if (drawable == null) {
                                assets.retryIfDrawableUnavailable(key)
                                binding.image.setImageDrawable(null)
                            } else {
                                binding.image.setImageDrawable(drawable)
                            }
                        }
                        else -> binding.image.setImageDrawable(null)
                    }
                }
            }
            observer = updateImage
            assets.observe(key, updateImage)
            updateImage()
        }

        fun unbind() {
            observer?.let { callback -> observedKey?.let { assets.removeObserver(it, callback) } }
            observer = null
            observedKey = null
            binding.image.tag = null
            binding.image.setImageDrawable(null)
            binding.root.setOnClickListener(null)
        }
    }

    private companion object {
        val DIFF_CALLBACK = object : DiffUtil.ItemCallback<SpamEmoteTracker.SpamEmote>() {
            override fun areItemsTheSame(
                oldItem: SpamEmoteTracker.SpamEmote,
                newItem: SpamEmoteTracker.SpamEmote,
            ): Boolean = oldItem.name == newItem.name && oldItem.key == newItem.key

            override fun areContentsTheSame(
                oldItem: SpamEmoteTracker.SpamEmote,
                newItem: SpamEmoteTracker.SpamEmote,
            ): Boolean = oldItem == newItem
        }
    }
}
