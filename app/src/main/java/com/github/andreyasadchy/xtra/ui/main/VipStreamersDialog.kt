package com.github.andreyasadchy.xtra.ui.main

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.target
import coil3.request.transformations
import coil3.transform.CircleCropTransformation
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.model.NotificationUser
import com.github.andreyasadchy.xtra.ui.multiview.ui.StreamerPalette
import com.github.andreyasadchy.xtra.ui.multiview.ui.StreamerPaletteCache
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.TwitchApiHelper
import com.github.andreyasadchy.xtra.util.getAlertDialogBuilder
import com.github.andreyasadchy.xtra.util.prefs
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object VipStreamersDialog {

    private data class FollowCandidate(
        val channelId: String,
        val channelLogin: String?,
        val channelName: String?,
        val channelImageUrl: String?,
    )

    fun show(
        context: Context,
        scope: CoroutineScope,
        onUpdated: () -> Unit = {},
    ) {
        val dp = context.resources.displayMetrics.density
        fun px(value: Int): Int = (value * dp).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(12), px(20), px(8))
        }

        val subtitleView = TextView(context).apply {
            text = context.getString(R.string.vip_streamers_dialog_subtitle)
            textSize = 13f
            setTextColor(
                MaterialColors.getColor(
                    this,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                    Color.LTGRAY,
                ),
            )
            setPadding(0, 0, 0, px(12))
        }
        root.addView(subtitleView)

        val cardsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(cardsContainer)

        val footerButtons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(8), 0, 0)
        }
        val addButton = MaterialButton(context).apply {
            text = context.getString(R.string.vip_streamers_add)
            cornerRadius = px(14)
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = px(8)
            }
        }
        val soundButton = MaterialButton(context).apply {
            text = context.getString(R.string.vip_channel_sound_title)
            cornerRadius = px(14)
            isAllCaps = false
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            strokeWidth = px(1)
            strokeColor = ColorStateList.valueOf(
                MaterialColors.getColor(
                    this,
                    com.google.android.material.R.attr.colorOutline,
                    Color.GRAY,
                ),
            )
            setTextColor(
                MaterialColors.getColor(
                    this,
                    com.google.android.material.R.attr.colorPrimary,
                    Color.WHITE,
                ),
            )
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        footerButtons.addView(addButton)
        footerButtons.addView(soundButton)
        root.addView(footerButtons)

        val scrollView = ScrollView(context).apply {
            addView(
                root,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }

        val dialog = context.getAlertDialogBuilder()
            .setTitle(context.getString(R.string.vip_streamers_manage_title, VipStreamerStore.getAll(context).size, VipStreamerStore.MAX_VIP_STREAMERS))
            .setView(scrollView)
            .setPositiveButton(android.R.string.ok, null)
            .show()

        lateinit var renderCards: () -> Unit

        fun commitVipAdded(entry: VipStreamerEntry) {
            scope.launch(Dispatchers.IO) {
                (context.applicationContext as? XtraApp)?.xtraModule?.notificationsRepository?.saveUser(
                    NotificationUser(entry.channelId),
                )
            }
            if (context.prefs().getBoolean(C.LIVE_NOTIFICATIONS_ENABLED, false)) {
                LiveNotificationScheduler.requestImmediateReconciliation(
                    context.applicationContext,
                    reason = "vip_streamers_updated",
                )
            }
        }

        fun applyEntry(resolved: VipStreamerEntry) {
            when (val result = VipStreamerStore.addOrUpdate(context, resolved)) {
                is VipUpsertResult.Success -> {
                    commitVipAdded(resolved)
                    Toast.makeText(
                        context,
                        context.getString(R.string.vip_streamers_added, resolved.displayTitle()),
                        Toast.LENGTH_SHORT,
                    ).show()
                    renderCards()
                    onUpdated()
                }
                is VipUpsertResult.LimitReached -> {
                    showReplaceDialog(context, result.existing, resolved) {
                        commitVipAdded(resolved)
                        Toast.makeText(
                            context,
                            context.getString(R.string.vip_streamers_added, resolved.displayTitle()),
                            Toast.LENGTH_SHORT,
                        ).show()
                        renderCards()
                        onUpdated()
                    }
                }
            }
        }

        renderCards = render@{
            val entries = VipStreamerStore.getAll(context)
            dialog.setTitle(
                context.getString(
                    R.string.vip_streamers_manage_title,
                    entries.size,
                    VipStreamerStore.MAX_VIP_STREAMERS,
                ),
            )
            cardsContainer.removeAllViews()
            if (entries.isEmpty()) {
                val emptyCard = MaterialCardView(context).apply {
                    radius = 18f * dp
                    cardElevation = 0f
                    strokeWidth = px(1)
                    strokeColor = ColorUtils.setAlphaComponent(
                        MaterialColors.getColor(
                            this,
                            com.google.android.material.R.attr.colorOutline,
                            Color.GRAY,
                        ),
                        90,
                    )
                    setCardBackgroundColor(
                        MaterialColors.getColor(
                            this,
                            com.google.android.material.R.attr.colorSurfaceContainerLow,
                            Color.DKGRAY,
                        ),
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        bottomMargin = px(8)
                    }
                }
                val emptyText = TextView(context).apply {
                    text = context.getString(R.string.vip_streamers_empty_card)
                    textSize = 14f
                    setPadding(px(16), px(18), px(16), px(18))
                    setTextColor(
                        MaterialColors.getColor(
                            this,
                            com.google.android.material.R.attr.colorOnSurfaceVariant,
                            Color.LTGRAY,
                        ),
                    )
                }
                emptyCard.addView(emptyText)
                cardsContainer.addView(emptyCard)
            } else {
                entries.forEach { entry ->
                    val card = createVipStreamerCard(
                        context = context,
                        scope = scope,
                        entry = entry,
                        onTestClick = {
                            scope.launch {
                                val posted = LiveNotificationNotifier(context).postTestVipNotification(entry)
                                val msg = if (posted) {
                                    context.getString(R.string.vip_streamers_test_sent, entry.displayTitle())
                                } else {
                                    context.getString(R.string.vip_streamers_test_blocked)
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                        onRemoveClick = {
                            VipStreamerStore.remove(context, entry.channelId, entry.channelLogin)
                            LiveNotificationNotifier(context).cancelLiveNotification(entry.channelId)
                            Toast.makeText(
                                context,
                                context.getString(R.string.vip_streamers_removed, entry.displayTitle()),
                                Toast.LENGTH_SHORT,
                            ).show()
                            renderCards()
                            onUpdated()
                        },
                        onMetadataHydrated = {
                            renderCards()
                            onUpdated()
                        },
                    )
                    cardsContainer.addView(card)
                }
            }
        }

        addButton.setOnClickListener {
            showAddVipPicker(context, scope, ::applyEntry)
        }
        soundButton.setOnClickListener {
            LiveNotificationNotifier(context).ensureVipNotificationChannel()
            openVipChannelSoundSettings(context)
        }

        renderCards()
    }

    fun showReplaceDialog(
        context: Context,
        existing: List<VipStreamerEntry>,
        incoming: VipStreamerEntry,
        onReplaced: (List<VipStreamerEntry>) -> Unit,
    ) {
        val labels = existing.map { entry ->
            val login = entry.channelLogin?.takeIf { !it.equals(entry.channelName, true) }
            if (login != null) "${entry.displayTitle()} (@$login)" else entry.displayTitle()
        }.toTypedArray()

        context.getAlertDialogBuilder()
            .setTitle(R.string.vip_streamers_replace_title)
            .setSingleChoiceItems(labels, 0, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { d, _ ->
                val listView = (d as? androidx.appcompat.app.AlertDialog)?.listView
                val selectedIndex = listView?.checkedItemPosition?.takeIf { it in existing.indices } ?: 0
                val toReplace = existing[selectedIndex]
                val updated = VipStreamerStore.replace(context, toReplace.channelId, incoming)
                LiveNotificationNotifier(context).cancelLiveNotification(toReplace.channelId)
                onReplaced(updated)
            }
            .show()
    }

    private fun createVipStreamerCard(
        context: Context,
        scope: CoroutineScope,
        entry: VipStreamerEntry,
        onTestClick: () -> Unit,
        onRemoveClick: () -> Unit,
        onMetadataHydrated: () -> Unit,
    ): View {
        val dp = context.resources.displayMetrics.density
        fun px(value: Int): Int = (value * dp).toInt()

        val displayTitle = entry.displayTitle()
        val initialPalette = StreamerPaletteCache.getCached(entry.channelImageUrl, entry.bannerImageUrl)
            ?: StreamerPaletteCache.fallback(displayTitle)

        val card = MaterialCardView(context).apply {
            radius = 20f * dp
            cardElevation = 2f * dp
            strokeWidth = px(2)
            strokeColor = ColorUtils.setAlphaComponent(initialPalette.highlight, 220)
            setCardBackgroundColor(Color.parseColor("#0D101B"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = px(12)
            }
        }

        val frame = FrameLayout(context)

        val bannerView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        frame.addView(bannerView)

        val gradientScrimView = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        frame.addView(gradientScrimView)

        fun applyPaletteToCard(palette: StreamerPalette) {
            card.strokeColor = ColorUtils.setAlphaComponent(palette.highlight, 230)
            gradientScrimView.background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    ColorUtils.blendARGB(Color.parseColor("#C8090B12"), palette.primary, 0.30f),
                    ColorUtils.blendARGB(Color.parseColor("#DC090B12"), palette.secondary, 0.22f),
                    Color.parseColor("#EE080A10"),
                ),
            )
        }
        applyPaletteToCard(initialPalette)

        if (!entry.bannerImageUrl.isNullOrBlank()) {
            context.imageLoader.enqueue(
                ImageRequest.Builder(context)
                    .data(entry.bannerImageUrl)
                    .crossfade(true)
                    .target(bannerView)
                    .build(),
            )
        }

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(12), px(14), px(12))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        val badgeView = TextView(context).apply {
            text = context.getString(R.string.vip_streamers_slot_badge)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(px(10), px(3), px(10), px(3))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    ColorUtils.setAlphaComponent(initialPalette.primary, 240),
                    ColorUtils.setAlphaComponent(initialPalette.secondary, 240),
                ),
            ).apply {
                cornerRadius = 999f
                setStroke(px(1), ColorUtils.setAlphaComponent(initialPalette.highlight, 220))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = px(10)
            }
        }
        content.addView(badgeView)

        val identityRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                bottomMargin = px(10)
            }
        }

        val avatarFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(px(54), px(54)).apply {
                marginEnd = px(12)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(px(2), initialPalette.highlight)
                setColor(ColorUtils.setAlphaComponent(initialPalette.primary, 80))
            }
            setPadding(px(2), px(2), px(2), px(2))
        }
        val avatarView = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.ic_person_placeholder)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        if (!entry.channelImageUrl.isNullOrBlank()) {
            context.imageLoader.enqueue(
                ImageRequest.Builder(context)
                    .data(TwitchApiHelper.getProfileImage(entry.channelImageUrl))
                    .transformations(CircleCropTransformation())
                    .crossfade(true)
                    .target(avatarView)
                    .build(),
            )
        }
        avatarFrame.addView(avatarView)
        identityRow.addView(avatarFrame)

        val nameColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val nameText = TextView(context).apply {
            text = displayTitle
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        nameColumn.addView(nameText)

        entry.channelLogin?.takeIf { it.isNotBlank() }?.let { login ->
            val loginText = TextView(context).apply {
                text = "@$login"
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(initialPalette.highlight)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            nameColumn.addView(loginText)
        }
        identityRow.addView(nameColumn)
        content.addView(identityRow)

        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        val testButton = MaterialButton(context).apply {
            text = context.getString(R.string.vip_streamers_test_alert)
            textSize = 12f
            isAllCaps = false
            cornerRadius = px(12)
            backgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(initialPalette.primary, 230))
            setTextColor(Color.WHITE)
            insetTop = 0
            insetBottom = 0
            minHeight = px(36)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = px(8)
            }
            setOnClickListener { onTestClick() }
        }
        val removeButton = MaterialButton(context).apply {
            text = context.getString(R.string.vip_streamers_remove)
            textSize = 12f
            isAllCaps = false
            cornerRadius = px(12)
            backgroundTintList = ColorStateList.valueOf(Color.argb(120, 255, 255, 255))
            setTextColor(Color.WHITE)
            insetTop = 0
            insetBottom = 0
            minHeight = px(36)
            setOnClickListener { onRemoveClick() }
        }
        actionsRow.addView(testButton)
        actionsRow.addView(removeButton)
        content.addView(actionsRow)

        frame.addView(content)
        card.addView(frame)

        // Extract palette asynchronously and fetch banner/avatar if not stored yet
        scope.launch {
            val extracted = StreamerPaletteCache.loadOrExtract(
                context = context,
                avatarUrl = TwitchApiHelper.getProfileImage(entry.channelImageUrl),
                bannerUrl = entry.bannerImageUrl,
                seedKey = displayTitle,
            )
            applyPaletteToCard(extracted)
            testButton.backgroundTintList = ColorStateList.valueOf(
                ColorUtils.setAlphaComponent(extracted.primary, 230),
            )
            (badgeView.background as? GradientDrawable)?.let {
                it.colors = intArrayOf(
                    ColorUtils.setAlphaComponent(extracted.primary, 240),
                    ColorUtils.setAlphaComponent(extracted.secondary, 240),
                )
                it.setStroke(px(1), ColorUtils.setAlphaComponent(extracted.highlight, 220))
            }
            (avatarFrame.background as? GradientDrawable)?.setStroke(px(2), extracted.highlight)

            if (entry.bannerImageUrl.isNullOrBlank() || entry.channelImageUrl.isNullOrBlank()) {
                val hydrated = hydrateEntryMetadata(context, entry)
                if (hydrated != null &&
                    (hydrated.bannerImageUrl != entry.bannerImageUrl || hydrated.channelImageUrl != entry.channelImageUrl)
                ) {
                    VipStreamerStore.updateProfileMetadata(
                        context = context,
                        channelId = hydrated.channelId,
                        channelLogin = hydrated.channelLogin,
                        channelName = hydrated.channelName,
                        channelImageUrl = hydrated.channelImageUrl,
                        bannerImageUrl = hydrated.bannerImageUrl,
                    )
                    onMetadataHydrated()
                }
            }
        }

        return card
    }

    private fun showAddVipPicker(
        context: Context,
        scope: CoroutineScope,
        onSelected: (VipStreamerEntry) -> Unit,
    ) {
        val dp = context.resources.displayMetrics.density
        fun px(value: Int): Int = (value * dp).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(12), px(20), px(8))
        }

        val inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val inputLayout = TextInputLayout(context).apply {
            hint = context.getString(R.string.vip_streamers_add_hint)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = px(8)
            }
        }
        val editText = TextInputEditText(inputLayout.context).apply {
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        inputLayout.addView(editText)
        val submitButton = MaterialButton(context).apply {
            text = context.getString(R.string.vip_streamers_add_button)
            cornerRadius = px(12)
            isAllCaps = false
        }
        inputRow.addView(inputLayout)
        inputRow.addView(submitButton)
        root.addView(inputRow)

        val progressBar = ProgressBar(context).apply {
            isVisible = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = px(8)
            }
        }
        root.addView(progressBar)

        val followsHeader = TextView(context).apply {
            text = context.getString(R.string.vip_streamers_add_from_follows)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, px(14), 0, px(6))
            setTextColor(
                MaterialColors.getColor(
                    this,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                    Color.LTGRAY,
                ),
            )
            isVisible = false
        }
        root.addView(followsHeader)

        val followsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val followsScroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                px(240),
            )
            isVisible = false
            addView(followsContainer)
        }
        root.addView(followsScroll)

        val pickerDialog = context.getAlertDialogBuilder()
            .setTitle(R.string.vip_streamers_add)
            .setView(root)
            .setNegativeButton(android.R.string.cancel, null)
            .show()

        fun resolveAndSelect(channelId: String?, login: String?, fallbackName: String?, fallbackAvatar: String?) {
            val cleanLogin = login?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() }
            if (channelId.isNullOrBlank() && cleanLogin.isNullOrBlank()) return
            submitButton.isEnabled = false
            progressBar.isVisible = true
            scope.launch {
                val resolved = lookupVipStreamer(
                    context = context,
                    channelId = channelId,
                    channelLogin = cleanLogin,
                    fallbackName = fallbackName,
                    fallbackAvatar = fallbackAvatar,
                )
                progressBar.isVisible = false
                submitButton.isEnabled = true
                if (resolved != null) {
                    pickerDialog.dismiss()
                    onSelected(resolved)
                } else {
                    Toast.makeText(
                        context,
                        context.getString(R.string.vip_streamers_lookup_failed, cleanLogin ?: channelId.orEmpty()),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }

        submitButton.setOnClickListener {
            resolveAndSelect(
                channelId = null,
                login = editText.text?.toString(),
                fallbackName = null,
                fallbackAvatar = null,
            )
        }
        editText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitButton.performClick()
                true
            } else {
                false
            }
        }

        progressBar.isVisible = true
        scope.launch {
            val followed = loadFollowedCandidates(context)
            progressBar.isVisible = false
            if (followed.isNotEmpty()) {
                val currentVips = VipStreamerStore.getAll(context)
                followsHeader.isVisible = true
                followsScroll.isVisible = true
                followsContainer.removeAllViews()
                followed.forEach { candidate ->
                    val alreadyVip = VipStreamerStore.isVipChannel(
                        currentVips,
                        candidate.channelId,
                        candidate.channelLogin,
                    )
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(px(8), px(8), px(8), px(8))
                        isClickable = !alreadyVip
                        isFocusable = !alreadyVip
                        alpha = if (alreadyVip) 0.5f else 1f
                        setOnClickListener {
                            if (!alreadyVip) {
                                resolveAndSelect(
                                    channelId = candidate.channelId,
                                    login = candidate.channelLogin,
                                    fallbackName = candidate.channelName,
                                    fallbackAvatar = candidate.channelImageUrl,
                                )
                            }
                        }
                    }
                    val avatar = ImageView(context).apply {
                        layoutParams = LinearLayout.LayoutParams(px(36), px(36)).apply {
                            marginEnd = px(10)
                        }
                        setImageResource(R.drawable.ic_person_placeholder)
                    }
                    if (!candidate.channelImageUrl.isNullOrBlank()) {
                        context.imageLoader.enqueue(
                            ImageRequest.Builder(context)
                                .data(TwitchApiHelper.getProfileImage(candidate.channelImageUrl))
                                .transformations(CircleCropTransformation())
                                .target(avatar)
                                .build(),
                        )
                    }
                    row.addView(avatar)
                    val title = TextView(context).apply {
                        val name = candidate.channelName?.takeIf { it.isNotBlank() } ?: candidate.channelLogin ?: candidate.channelId
                        val loginSuffix = candidate.channelLogin?.takeIf { !it.equals(name, true) }?.let { " (@$it)" }.orEmpty()
                        text = if (alreadyVip) "$name$loginSuffix ★" else "$name$loginSuffix"
                        textSize = 14f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }
                    row.addView(title)
                    followsContainer.addView(row)
                }
            }
        }
    }

    private suspend fun loadFollowedCandidates(context: Context): List<FollowCandidate> = withContext(Dispatchers.IO) {
        val module = (context.applicationContext as? XtraApp)?.xtraModule ?: return@withContext emptyList()
        val networkLibrary = context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP)
        val gqlHeaders = TwitchApiHelper.getGQLHeaders(context, true)
        val map = linkedMapOf<String, FollowCandidate>()

        if (!gqlHeaders[C.HEADER_TOKEN].isNullOrBlank()) {
            runCatching {
                var offset: String? = null
                var pages = 0
                do {
                    val response = module.graphQLRepository.loadQueryUserFollowedUsers(networkLibrary, gqlHeaders, 100, offset)
                    val follows = response.data?.user?.follows ?: break
                    val edges = follows.edges ?: break
                    edges.forEach { edge ->
                        val node = edge?.node ?: return@forEach
                        val id = node.id?.takeIf { it.isNotBlank() } ?: return@forEach
                        map[id] = FollowCandidate(
                            channelId = id,
                            channelLogin = node.login,
                            channelName = node.displayName,
                            channelImageUrl = node.profileImageURL,
                        )
                    }
                    offset = edges.lastOrNull()?.cursor
                    pages++
                } while (!offset.isNullOrBlank() && follows.pageInfo?.hasNextPage == true && pages < 5)
            }
        }

        runCatching {
            module.localChannelFollowsRepository.getAll().forEach { local ->
                val id = local.userId?.takeIf { it.isNotBlank() } ?: return@forEach
                if (!map.containsKey(id)) {
                    map[id] = FollowCandidate(
                        channelId = id,
                        channelLogin = local.userLogin,
                        channelName = local.userName,
                        channelImageUrl = null,
                    )
                }
            }
        }

        map.values.sortedBy { (it.channelName ?: it.channelLogin ?: it.channelId).lowercase() }
    }

    private suspend fun hydrateEntryMetadata(
        context: Context,
        entry: VipStreamerEntry,
    ): VipStreamerEntry? = lookupVipStreamer(
        context = context,
        channelId = entry.channelId,
        channelLogin = entry.channelLogin,
        fallbackName = entry.channelName,
        fallbackAvatar = entry.channelImageUrl,
        fallbackBanner = entry.bannerImageUrl,
    )

    private suspend fun lookupVipStreamer(
        context: Context,
        channelId: String?,
        channelLogin: String?,
        fallbackName: String? = null,
        fallbackAvatar: String? = null,
        fallbackBanner: String? = null,
    ): VipStreamerEntry? = withContext(Dispatchers.IO) {
        val module = (context.applicationContext as? XtraApp)?.xtraModule ?: return@withContext null
        val networkLibrary = context.prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP)
        val gqlHeaders = TwitchApiHelper.getGQLHeaders(context)

        val cached = runCatching {
            module.metadataCache.readChannel(channelId, channelLogin)?.user
        }.getOrNull()

        val gqlUser = try {
            module.graphQLRepository.loadQueryUserChannelPage(
                networkLibrary = networkLibrary,
                headers = gqlHeaders,
                id = channelId?.takeIf { it.isNotBlank() },
                login = if (channelId.isNullOrBlank()) channelLogin else null,
            ).data?.user
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        if (gqlUser != null && !gqlUser.id.isNullOrBlank()) {
            return@withContext VipStreamerEntry(
                channelId = gqlUser.id,
                channelLogin = gqlUser.login ?: channelLogin ?: cached?.login,
                channelName = gqlUser.displayName ?: fallbackName ?: cached?.name,
                channelImageUrl = gqlUser.profileImageURL ?: fallbackAvatar ?: cached?.profileImage,
                bannerImageUrl = gqlUser.bannerImageURL ?: fallbackBanner ?: cached?.bannerImageURL,
            )
        }

        val helixHeaders = TwitchApiHelper.getHelixHeaders(context)
        if (!helixHeaders[C.HEADER_TOKEN].isNullOrBlank()) {
            val helixUser = try {
                module.helixRepository.getUsers(
                    networkLibrary = networkLibrary,
                    headers = helixHeaders,
                    ids = channelId?.takeIf { it.isNotBlank() }?.let(::listOf),
                    logins = if (channelId.isNullOrBlank()) channelLogin?.let(::listOf) else null,
                ).data.firstOrNull()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (helixUser != null && !helixUser.id.isNullOrBlank()) {
                return@withContext VipStreamerEntry(
                    channelId = helixUser.id,
                    channelLogin = helixUser.login ?: channelLogin,
                    channelName = helixUser.displayName ?: fallbackName,
                    channelImageUrl = helixUser.profileImageURL ?: fallbackAvatar,
                    bannerImageUrl = helixUser.offlineImageUrl ?: fallbackBanner ?: cached?.bannerImageURL,
                )
            }
        }

        if (cached != null && !cached.id.isNullOrBlank()) {
            return@withContext VipStreamerEntry(
                channelId = cached.id,
                channelLogin = cached.login ?: channelLogin,
                channelName = cached.name ?: fallbackName,
                channelImageUrl = cached.profileImage ?: fallbackAvatar,
                bannerImageUrl = cached.bannerImageURL ?: fallbackBanner,
            )
        }

        if (!channelId.isNullOrBlank()) {
            return@withContext VipStreamerEntry(
                channelId = channelId,
                channelLogin = channelLogin,
                channelName = fallbackName,
                channelImageUrl = fallbackAvatar,
                bannerImageUrl = fallbackBanner,
            )
        }

        null
    }

    private fun openVipChannelSoundSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, context.getString(R.string.notification_vip_live_channel_id))
            }
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        }
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    },
                )
            }
        }
    }
}
