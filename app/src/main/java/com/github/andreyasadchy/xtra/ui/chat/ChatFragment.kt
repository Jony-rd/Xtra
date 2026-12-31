package com.github.andreyasadchy.xtra.ui.chat

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.style.StyleSpan
import android.text.format.DateUtils
import android.text.method.LinkMovementMethod
import android.text.util.Linkify
import android.util.Log
import android.util.TypedValue
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.MultiAutoCompleteTextView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.content.res.use
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.addTextChangedListener
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.adapter.FragmentStateAdapter
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.error
import coil3.request.fallback
import coil3.request.placeholder
import coil3.request.target
import coil3.request.transformations
import coil3.transform.CircleCropTransformation
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.databinding.FragmentChatBinding
import com.github.andreyasadchy.xtra.databinding.ViewPinnedChatMessageBinding
import com.github.andreyasadchy.xtra.model.chat.Badge
import com.github.andreyasadchy.xtra.model.chat.ChatMessage
import com.github.andreyasadchy.xtra.model.chat.ChatIdentityState
import com.github.andreyasadchy.xtra.model.chat.Emote
import com.github.andreyasadchy.xtra.model.chat.Poll
import com.github.andreyasadchy.xtra.model.chat.PollVoteState
import com.github.andreyasadchy.xtra.model.chat.PinnedChatMessage
import com.github.andreyasadchy.xtra.model.chat.Prediction
import com.github.andreyasadchy.xtra.model.chat.PredictionBetState
import com.github.andreyasadchy.xtra.model.ui.ChannelPoints
import com.github.andreyasadchy.xtra.model.ui.ChannelPointReward
import com.github.andreyasadchy.xtra.model.ui.ChannelPointRedemptionResult
import com.github.andreyasadchy.xtra.model.ui.Stream
import com.github.andreyasadchy.xtra.model.ui.TwitchDrop
import com.github.andreyasadchy.xtra.model.ui.TwitchDropImageSource
import com.github.andreyasadchy.xtra.model.ui.WatchStreak
import com.github.andreyasadchy.xtra.model.ui.WatchStreakShareResult
import com.github.andreyasadchy.xtra.ui.channel.ChannelPagerFragmentDirections
import com.github.andreyasadchy.xtra.ui.channel.ChannelPagerFragment
import com.github.andreyasadchy.xtra.ui.multiview.MultiviewFragment
import com.github.andreyasadchy.xtra.ui.chat.ChatViewModel.Companion.ChatViewModelFactory
import com.github.andreyasadchy.xtra.ui.drops.DropImageDialog
import com.github.andreyasadchy.xtra.ui.drops.StreamDropsBottomSheet
import com.github.andreyasadchy.xtra.ui.drops.dropsImageUrl
import com.github.andreyasadchy.xtra.ui.common.BaseNetworkFragment
import com.github.andreyasadchy.xtra.ui.common.restoreDecodedMemoryImage
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatMessageId
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatMessage as V2ChatMessage
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatMessageKind
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatUser
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatUserClearReason
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatEmoteInteraction
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatGifInteraction
import com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatReward
import com.github.andreyasadchy.xtra.ui.chat.v2.presentation.ChatPiece
import com.github.andreyasadchy.xtra.ui.chat.v2.presentation.ChatRowUiModel
import com.github.andreyasadchy.xtra.ui.chat.v2.presentation.ChatRowCompiler
import com.github.andreyasadchy.xtra.ui.chat.v2.catalog.ChatAssetProvider
import com.github.andreyasadchy.xtra.ui.chat.v2.catalog.ChatCatalogSnapshot
import com.github.andreyasadchy.xtra.ui.chat.v2.catalog.ChatEmoteScope
import com.github.andreyasadchy.xtra.ui.chat.v2.session.LiveChatSessionSpec
import com.github.andreyasadchy.xtra.ui.chat.v2.session.ChatSessionHandle
import com.github.andreyasadchy.xtra.ui.chat.v2.ui.ChatV2RendererController
import com.github.andreyasadchy.xtra.ui.chat.v2.ui.ChatViewportState
import com.github.andreyasadchy.xtra.ui.chat.v2.transport.TwitchChatEventParser
import com.github.andreyasadchy.xtra.ui.chat.v2.presentation.ChatPresentationLabels
import com.github.andreyasadchy.xtra.ui.chat.v2.recommendations.ChatInputToken
import com.github.andreyasadchy.xtra.ui.chat.v2.recommendations.ChatInputEmoteRenderer
import com.github.andreyasadchy.xtra.ui.chat.v2.recommendations.EmoteRecommendation
import com.github.andreyasadchy.xtra.ui.chat.v2.recommendations.EmoteRecommendationCatalog
import com.github.andreyasadchy.xtra.ui.chat.v2.recommendations.EmoteRecommendationEngine
import com.github.andreyasadchy.xtra.ui.chat.v2.recommendations.UsernameRecommendation
import com.github.andreyasadchy.xtra.ui.chat.v2.recommendations.UsernameRecommendationEngine
import com.github.andreyasadchy.xtra.ui.main.MainActivity
import com.github.andreyasadchy.xtra.ui.player.Media3PlayerFragment
import com.github.andreyasadchy.xtra.ui.view.AutoCompleteAdapter
import com.github.andreyasadchy.xtra.util.C
import com.github.andreyasadchy.xtra.util.TwitchApiHelper
import com.github.andreyasadchy.xtra.util.chat.PinnedMessageDismissalCache
import com.github.andreyasadchy.xtra.util.chat.PredictionState
import com.github.andreyasadchy.xtra.util.chat.legacyThreadParentId
import com.github.andreyasadchy.xtra.util.getAlertDialogBuilder
import com.github.andreyasadchy.xtra.util.isChatEnabled
import com.github.andreyasadchy.xtra.util.prefs
import com.github.andreyasadchy.xtra.util.watch.MultiviewWatchCreditMode
import com.github.andreyasadchy.xtra.util.watch.WatchCreditStatusMode
import com.github.andreyasadchy.xtra.util.watch.WatchCreditTracker
import com.github.andreyasadchy.xtra.util.isTelevision
import com.github.andreyasadchy.xtra.util.reduceDragSensitivity
import com.github.andreyasadchy.xtra.util.tokenPrefs
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.color.MaterialColors
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Instant

private const val TWITCH_LISTENING_ONLY_BADGE_URL =
    "https://static-cdn.jtvnw.net/badges/v1/199a0dba-58f3-494e-a7fc-1fa0a1001fb8/3"

internal fun shouldShowChatComposer(
    chatAvailable: Boolean,
    isSlidingPlayerLayout: Boolean,
    chatBarVisible: Boolean,
): Boolean = chatAvailable && (!isSlidingPlayerLayout || chatBarVisible)

internal fun matchesV2MessageUser(
    message: V2ChatMessage,
    selected: V2ChatMessage,
): Boolean {
    val selectedUser = selected.user ?: return false
    fun matches(userId: String?, login: String?): Boolean {
        val selectedId = selectedUser.id
        return if (!selectedId.isNullOrBlank()) {
            userId == selectedId
        } else {
            val selectedLogin = selectedUser.login
            !selectedLogin.isNullOrBlank() && login.equals(selectedLogin, ignoreCase = true)
        }
    }
    // This dialog shows messages authored by the selected user. A reply to them is still
    // authored by the replying user and must not be pulled into their history.
    return matches(message.user?.id, message.user?.login)
}

class ChatFragment : BaseNetworkFragment(), MessageClickedDialog.OnButtonClickListener, ReplyClickedDialog.OnButtonClickListener, ChannelPointsDialog.Listener {

    private sealed interface ComposerOverlayState {
        data class Reward(val reward: ChannelPointReward) : ComposerOverlayState
        data class StreakShare(val streak: WatchStreak) : ComposerOverlayState
    }

    private var _binding: FragmentChatBinding? = null
    private var pinnedMessageBinding: ViewPinnedChatMessageBinding? = null
    private val binding get() = _binding!!
    private val viewModel: ChatViewModel by viewModels { ChatViewModelFactory }
    private var pendingStreamIdUpdate: String? = null
    private var hasPendingStreamIdUpdate = false
    private var interactionAdapterFactory: ChatInteractionAdapterFactory? = null
    private var chatV2Renderer: ChatV2RendererController? = null
    private var chatBackgroundRequest: Disposable? = null
    private var chatBackgroundRequestGeneration = 0
    private var overlayBackgroundOpacityPercent: Int? = null
    private var chatBackgroundSurfaceColor = Color.TRANSPARENT
    private var chatBackgroundHasCustomImage = false
    private var chatBackgroundImageOpacity = 1f
    private val chatV2SessionSlot = ChatV2SessionSlot()
    private var chatV2ViewportState = ChatViewportState()
    private var useChatV2 = false
    private var chatV2RendererVisible = true
    private var selectedV2Message: V2ChatMessage? = null
    private var selectedPinnedMessage: ChatMessage? = null
    private val v2Translations = mutableMapOf<String, String>()

    private val sharedSessionOnly: Boolean
        get() = arguments?.getBoolean(KEY_SHARED_SESSION_ONLY, false) == true

    internal val isUsingChatV2: Boolean
        get() = useChatV2

    private var showChatStatus = false
    private var messagingEnabled = false
    private var messageViewWasVisibleBeforeReplay: Boolean? = null
    private var channelPointsIconUrl: String? = null
    private var channelPointsIconRequest: Disposable? = null
    private var channelPointsIconRequestGeneration = 0
    private var channelPointsIconLoaded = false
    private var channelPointsIconForeground: Int? = null
    private var channelPointsBalanceAnimator: ChannelPointsBalanceAnimator? = null
    private var lastChannelPointsBalance: Int? = null
    private var dropImageUrl: String? = null
    private var dropImageSource = TwitchDropImageSource.ORIGINAL
    private var dropImageTarget: ImageView? = null
    private var dropImageRequest: Disposable? = null
    private var dropImageRequestGeneration = 0
    private var pinnedBadgeRequests = mutableListOf<Disposable>()
    private var pinnedMessageTimerJob: Job? = null
    private var channelPointsAccessibilityLabel: String? = null
    private var chatIdentityPopup: ChatIdentityPopup? = null
    private var pendingChatIdentityDraft: ChatComposerDraft? = null
    private var activeChatIdentityDraft: ChatComposerDraft? = null
    private var chatIdentityBadgeRequest: Disposable? = null
    private var chatIdentityBadgeUrl: String? = null
    private var anonymousModePreferenceListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var anonymousModeActive = false
    private var composerOverlayState: ComposerOverlayState? = null
    private var pendingComposerText: String? = null
    private var composerSubmissionInProgress = false
    private var moderatorActionInFlight = false
    private var compactPickerPreferenceListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var chatEdgePaddingListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var pendingChatSendResult: ChatSendResult? = null
    private var sentConfirmationJob: Job? = null

    private data class ComposerRestoreState(
        val text: String,
        val selection: Int?,
        val reply: ReplyComposerState?,
    )

    private data class ChatComposerDraft(
        val text: String,
        val selectionStart: Int,
        val selectionEnd: Int,
    )

    private data class PendingOverlaySubmission(
        val state: ComposerOverlayState,
        val text: String,
        val restoreState: ComposerRestoreState,
    )

    private data class PendingChatSubmission(
        val text: String,
        val replyId: String?,
    )

    private data class ReplyComposerState(
        val replyId: String,
        val userLogin: String?,
        val userName: String?,
        val message: String?,
    )

    private var pendingChatSubmission: PendingChatSubmission? = null
    private var pendingOverlaySubmission: PendingOverlaySubmission? = null
    private val overlayStateStore = ComposerOverlayStateStore<ComposerOverlayState, ComposerRestoreState>()
    private var replyComposerState: ReplyComposerState? = null
    private var seenPinnedMessageId: String? = null
    private var displayedPinnedMessageId: String? = null
    private var pinnedMessageMinimized = false
    private var pinnedExpansionChangedByUser = false
    private var compactOverlayMode = false
    private var backPressedCallbackAdded = false
    private var lastSlowModeUiState = SlowModeState()
    private var dismissedDropPresentationKey: String? = null
    private var dropCalloutView: View? = null
    private var dropCollapsedPillView: View? = null
    private var dropPillDotView: View? = null
    private var dropPillLabelView: TextView? = null
    private var dropExpandedCardView: View? = null
    private var dropImageView: ImageView? = null
    private var dropTitleView: TextView? = null
    private var dropSubtitleView: TextView? = null
    private var dropProgressView: ProgressBar? = null
    private var dropCreditTargetView: TextView? = null
    private var dropActionChipView: TextView? = null
    private var dropProofDotView: View? = null
    private var dropProofTextView: TextView? = null
    private var dropMetaTextView: TextView? = null
    private var dropMultiviewPeersTextView: TextView? = null
    private var dropMinimizeView: ImageButton? = null
    private var dropCalloutMinimized = true
    private var dropTickerJob: Job? = null
    private var userGestureActive = false

    private var autoCompleteAdapter: AutoCompleteAdapter<Any>? = null
    private var recommendationAdapter: EmoteRecommendationAdapter? = null
    private var spamEmoteAdapter: SpamEmoteAdapter? = null
    private val spamEmoteTracker = SpamEmoteTracker()
    private var spamStripTouchActive = false
    private var spamStripHoldUntilElapsedMs = 0L
    private var spamStripMaxVisibleSlots = 8
    private var spamStripTileSizePx = 0
    private var spamStripGapPx = 0
    private var spamEmoteSeeded = false
    private var lastSpamEmoteTapName: String? = null
    private var lastSpamEmoteTapElapsedMs = 0L
    private var userRecommendationAdapter: ChatUserRecommendationAdapter? = null
    private var commandRecommendationAdapter: ChatCommandSuggestionAdapter? = null
    private var emoteAutocompleteEnabled = true
    private var emoteRecommendationsEnabled = true
    private var quickEmojisEnabled = true
    private var usernameRecommendationsEnabled = true
    private var chatInputEmoteRenderer: ChatInputEmoteRenderer? = null
    private val recommendationEngine = EmoteRecommendationEngine()
    private val usernameRecommendationEngine = UsernameRecommendationEngine()
    private val recommendationInput = MutableStateFlow(RecommendationInput())
    private var currentRecommendations = emptyList<EmoteRecommendation>()
    private var currentRecommendationQuery: String? = null
    private var currentUserRecommendations = emptyList<UsernameRecommendation>()
    private var currentUsernameQuery: String? = null
    private var usernameAutocompleteActive = false
    private var currentCommandRecommendations = emptyList<ChatCommandDescriptor>()

    private data class RecommendationInput(
        val text: String = "",
        val cursor: Int = 0,
    )

    private data class RecommendationResult(
        val query: String,
        val recommendations: List<EmoteRecommendation>,
        val catalog: EmoteRecommendationCatalog? = null,
    )

    private data class UsernameRecommendationResult(
        val query: String,
        val autocompleteActive: Boolean,
        val recommendations: List<UsernameRecommendation>,
    )

    private val backPressedCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (dismissChatIdentityPopup()) return
            toggleEmoteMenu(false)
        }
    }

    private val messageDialog: MessageClickedDialog?
        get() = childFragmentManager.findFragmentByTag("messageDialog") as? MessageClickedDialog

    private val replyDialog: ReplyClickedDialog?
        get() = childFragmentManager.findFragmentByTag("replyDialog") as? ReplyClickedDialog

    private var languageIdentifier: LanguageIdentifier? = null
    private val translators = mutableMapOf<String, Translator>()

    override fun channelPointsFlow(): StateFlow<ChannelPoints?> = viewModel.channelPoints

    override fun watchStreakFlow(): StateFlow<WatchStreak?> = viewModel.watchStreak

    override fun pollFlow(): StateFlow<Poll?> = viewModel.poll

    override fun activePollFlow(): StateFlow<Poll?> = viewModel.activePoll

    override fun pollSecondsLeftFlow(): StateFlow<Int?> = viewModel.pollSecondsLeft

    override fun predictionFlow(): StateFlow<Prediction?> = viewModel.prediction

    override fun ongoingPredictionFlow(): StateFlow<Prediction?> = viewModel.ongoingPrediction

    override fun predictionSecondsLeftFlow(): StateFlow<Int?> = viewModel.predictionSecondsLeft

    override fun pollVoteStateFlow(): StateFlow<PollVoteState> = viewModel.pollVoteState

    override fun predictionBetStateFlow(): StateFlow<PredictionBetState> = viewModel.predictionBetState

    override fun canVotePoll(): Boolean = viewModel.canVotePoll()

    override fun votePoll(choiceId: String) = viewModel.votePoll(choiceId)

    override fun dismissPoll() = viewModel.dismissPoll()

    override fun canBetPrediction(): Boolean = viewModel.canBetPrediction()

    override fun betPrediction(outcomeId: String, points: Int) = viewModel.betPrediction(outcomeId, points)

    private fun showChannelPointsDialog(prediction: Prediction? = null) {
        if (childFragmentManager.findFragmentByTag(ChannelPointsDialog.TAG) == null) {
            ChannelPointsDialog.newInstance(prediction).show(
                childFragmentManager,
                ChannelPointsDialog.TAG,
            )
        }
    }

    override fun channelName(): String? {
        return arguments?.getString(KEY_CHANNEL_NAME)?.takeIf { it.isNotBlank() }
            ?: arguments?.getString(KEY_CHANNEL_LOGIN)
    }

    override fun channelEmotePickerItems(): List<Emote> = viewModel.channelEmotePickerItems()

    override fun channelEmotePickerUpdates(): Flow<Unit> = viewModel.channelEmotePickerUpdates()

    override fun channelPointEmotePickerItems(): List<Emote> = viewModel.channelPointEmotePickerItems()

    override fun channelPointEmotePickerUpdates(): Flow<Unit> = viewModel.channelPointEmotePickerUpdates()

    override fun channelPointModifiedEmotePickerItems(): List<Emote> = viewModel.channelPointModifiedEmotePickerItems()

    override fun channelPointModifiedEmotePickerUpdates(): Flow<Unit> = viewModel.channelPointModifiedEmotePickerUpdates()

    override fun redeemChannelPointReward(reward: ChannelPointReward, textInput: String?, emoteId: String?) {
        viewModel.redeemChannelPointReward(reward, textInput, emoteId)
    }

    override fun startChannelPointReward(reward: ChannelPointReward) {
        showComposerOverlay(ComposerOverlayState.Reward(reward))
    }

    override fun startWatchStreakShare(streak: WatchStreak) {
        showComposerOverlay(ComposerOverlayState.StreakShare(streak))
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentChatBinding.inflate(inflater, container, false)
        channelPointsBalanceAnimator = ChannelPointsBalanceAnimator(
            binding.channelPointsIcon,
            binding.channelPointsText,
            binding.channelPointsDelta,
        )
        lastChannelPointsBalance = null
        pinnedMessageBinding = ViewPinnedChatMessageBinding.bind(
            _binding!!.root.findViewById(R.id.pinnedMessageOverlay),
        )
        return binding.root
    }

    private fun applyChatBackgroundAppearance() {
        val currentBinding = _binding ?: return
        val surface = MaterialColors.getColor(
            currentBinding.root,
            com.google.android.material.R.attr.colorSurface,
        )
        val appearance = resolveChatAppearance(
            context = requireContext(),
            surfaceColor = surface,
            messageDefaultColor = MaterialColors.getColor(
                currentBinding.root,
                com.google.android.material.R.attr.colorOnSurface,
            ),
            metadataDefaultColor = MaterialColors.getColor(
                currentBinding.root,
                com.google.android.material.R.attr.colorOnSurfaceVariant,
            ),
        )
        val hasCustomBackground = shouldRenderChatBackground(appearance)
        chatBackgroundSurfaceColor = surface
        chatBackgroundHasCustomImage = hasCustomBackground
        chatBackgroundImageOpacity = appearance.backgroundVisibility / 100f
        applyChatBackgroundOpacity(currentBinding)
        val requestGeneration = ++chatBackgroundRequestGeneration
        chatBackgroundRequest?.dispose()
        chatBackgroundRequest = null
        currentBinding.chatBackgroundImage.setImageDrawable(null)
        if (!hasCustomBackground) {
            currentBinding.chatBackgroundImage.isGone = true
            currentBinding.chatBackgroundScrim.isGone = true
            return
        }
        currentBinding.chatBackgroundImage.isVisible = true
        applyChatBackgroundOpacity(currentBinding)
        chatBackgroundRequest = requireContext().imageLoader.enqueue(
            ImageRequest.Builder(requireContext())
                .data(appearance.backgroundUri)
                .crossfade(true)
                .target(currentBinding.chatBackgroundImage)
                .listener(object : ImageRequest.Listener {
                    override fun onError(request: ImageRequest, result: coil3.request.ErrorResult) {
                        if (_binding !== currentBinding || chatBackgroundRequestGeneration != requestGeneration) return
                        currentBinding.chatBackgroundImage.setImageDrawable(null)
                        currentBinding.chatBackgroundImage.isGone = true
                        currentBinding.chatBackgroundScrim.isGone = true
                        chatBackgroundHasCustomImage = false
                        applyChatBackgroundOpacity(currentBinding)
                        chatBackgroundRequest = null
                    }
                })
                .build(),
        )
    }

    fun setOverlayBackgroundOpacityPercent(percent: Int?) {
        val safePercent = percent?.coerceIn(40, 100)
        if (overlayBackgroundOpacityPercent == safePercent) return
        overlayBackgroundOpacityPercent = safePercent
        chatV2Renderer?.setOverlayBackgroundOpacityEnabled(safePercent != null)
        _binding?.let(::applyChatBackgroundOpacity)
    }

    private fun applyChatBackgroundOpacity(binding: FragmentChatBinding) {
        val overlayOpacity = overlayBackgroundOpacityPercent?.div(100f) ?: 1f
        val isOverlay = overlayBackgroundOpacityPercent != null
        binding.chatContentColumn.setBackgroundColor(
            if (isOverlay || chatBackgroundHasCustomImage) {
                Color.TRANSPARENT
            } else {
                chatBackgroundSurfaceColor
            },
        )
        if (chatBackgroundHasCustomImage) {
            binding.chatBackgroundImage.alpha = chatBackgroundImageOpacity * overlayOpacity
            val scrimAlpha = (0xB8 * (1f - chatBackgroundImageOpacity) * overlayOpacity).roundToInt().coerceIn(0, 255)
            if (scrimAlpha == 0) {
                binding.chatBackgroundScrim.isGone = true
            } else {
                binding.chatBackgroundScrim.isVisible = true
                binding.chatBackgroundScrim.setBackgroundColor(
                    ColorUtils.setAlphaComponent(chatBackgroundSurfaceColor, scrimAlpha),
                )
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        applyChatBackgroundAppearance()
        // A rebuilt view while the window is still in PiP must come back chrome-free.
        applyPipChrome()
        // Settings opens over a player that is never paused, so onResume would not
        // pick up a changed edge padding until the player is reopened.
        chatEdgePaddingListener?.let { requireContext().prefs().unregisterOnSharedPreferenceChangeListener(it) }
        chatEdgePaddingListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if ((key == C.CHAT_EDGE_PADDING || key == C.CHAT_TRANSLATION_ITALIC ||
                    key == C.CHAT_TRANSLATION_TEXT_COLOR) && isAdded
            ) {
                chatV2Renderer?.refreshStyle(resolveCurrentChatRenderStyle())
            }
        }.also { requireContext().prefs().registerOnSharedPreferenceChangeListener(it) }
        anonymousModePreferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == C.CHAT_ANONYMOUS_MODE && isAdded) applyAnonymousModeChange()
        }.also { requireContext().prefs().registerOnSharedPreferenceChangeListener(it) }
        chatV2ViewportState = restoreChatV2ViewportState(savedInstanceState)
        useChatV2 = false
        seenPinnedMessageId = savedInstanceState?.getString(KEY_SEEN_PINNED_MESSAGE_ID)
        displayedPinnedMessageId = savedInstanceState?.getString(KEY_DISPLAYED_PINNED_MESSAGE_ID)
        pinnedMessageMinimized = savedInstanceState?.getBoolean(KEY_PINNED_MESSAGE_MINIMIZED) ?: false
        pinnedExpansionChangedByUser = savedInstanceState?.getBoolean(KEY_PINNED_EXPANSION_CHANGED_BY_USER) ?: false
        dropCalloutMinimized = savedInstanceState?.getBoolean(KEY_DROP_CALLOUT_MINIMIZED, true) ?: true
        setupEmotePickerSizing()
        setupDropCallout()
        setupSpamEmoteStrip()
        val chatSessionManager = (requireContext().applicationContext as XtraApp).xtraModule.chatSessionManager
        if (!sharedSessionOnly) {
            viewLifecycleOwner.lifecycleScope.launch {
                combine(viewModel.prediction, viewModel.predictionBetState) { prediction, betState ->
                    prediction to betState
                }.collectLatest { (prediction, betState) ->
                    chatSessionManager.publishPrediction(
                        requireArguments().getString(KEY_CHANNEL_ID),
                        prediction,
                        betState,
                    )
                }
            }
        }
        binding.recyclerView.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, _, oldRight, _ ->
            updateCompactOverlayMode(bottom - top)
            if (pipMode && right - left != oldRight - oldLeft) {
                chatV2Renderer?.refreshStyle(resolveCurrentChatRenderStyle())
            }
        }
        binding.chatTopOverlays.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updatePinnedMessageOverlayWidth()
            updateCompactOverlayMode(binding.recyclerView.height)
        }
        updatePinnedMessageOverlayWidth()
        updateCompactOverlayMode(binding.recyclerView.height)
        val pinnedBinding = pinnedMessageBinding ?: return
        pinnedBinding.pinnedMessageSeen.setOnClickListener {
            seenPinnedMessageId = displayedPinnedMessageId
            val preferences = requireContext().prefs()
            val channelId = requireArguments().getString(KEY_CHANNEL_ID)
            if (preferences.getBoolean(
                    C.CHAT_REMEMBER_DISMISSED_PINNED_MESSAGES,
                    C.CHAT_REMEMBER_DISMISSED_PINNED_MESSAGES_DEFAULT,
                ) && !channelId.isNullOrBlank()
            ) {
                displayedPinnedMessageId?.let { messageId ->
                    PinnedMessageDismissalCache.dismiss(preferences, channelId, messageId)
                }
            }
            pinnedMessageTimerJob?.cancel()
            pinnedBinding.pinnedMessageOverlay.isGone = true
        }
        pinnedBinding.pinnedMessageMinimize.setOnClickListener {
            val currentlyMinimized = effectivePinnedMessageMinimized()
            pinnedExpansionChangedByUser = true
            pinnedMessageMinimized = !currentlyMinimized
            updatePinnedMessage(viewModel.pinnedChatMessage.value)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.pinnedChatMessage.collectLatest(::updatePinnedMessage)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.connectionState.collectLatest { state ->
                    val showConnectionStatus = !useChatV2 && state == ChatViewModel.ConnectionState.RECONNECTING
                    binding.connectionStatus.isVisible = showConnectionStatus
                    if (showConnectionStatus) {
                        binding.connectionStatusText.setText(R.string.chat_reconnecting)
                        binding.connectionStatus.contentDescription =
                            "${binding.connectionStatusText.text}. ${getString(R.string.retry)}"
                    }
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.viewerRoleInChannel.collectLatest {
                    updateCommandRecommendations()
                }
            }
        }
        binding.connectionStatus.setOnClickListener { viewModel.retryLiveChat() }
        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.channelPointRedemption.collectLatest(::handleChannelPointRedemption)
                }
                launch {
                    viewModel.watchStreakShare.collectLatest(::handleWatchStreakShare)
                }
                launch {
                    viewModel.predictionBetResults.collectLatest { result ->
                        if (result.success && requireContext().prefs().getBoolean(C.PREDICTION_AUTO_TRACK_AFTER_VOTE, false)) {
                            val args = requireArguments()
                            val prediction = viewModel.prediction.value
                            val login = args.getString(KEY_CHANNEL_LOGIN)
                            if (prediction != null && login != null) {
                                (requireContext().applicationContext as XtraApp).xtraModule.predictionLiveUpdateManager.track(
                                    prediction,
                                    args.getString(KEY_CHANNEL_ID).orEmpty(),
                                    login,
                                    args.getString(KEY_CHANNEL_NAME) ?: login,
                                    viewModel.predictionBetState.value,
                                    args.getString(KEY_STREAM_ID),
                                )
                            }
                        }
                        val suffix = result.message?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
                        val message = if (result.success) {
                            getString(R.string.prediction_bet_success)
                        } else {
                            getString(R.string.prediction_bet_failed, suffix)
                        }
                        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
                    }
                }
                launch {
                    viewModel.pollVoteResults.collectLatest { result ->
                        val message = if (result.success) {
                            getString(R.string.poll_vote_success)
                        } else {
                            getString(
                                R.string.poll_vote_failed,
                                result.message?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty(),
                            )
                        }
                        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
                    }
                }
                launch {
                    viewModel.dropsUiState.collectLatest(::updateDropCallout)
                }
                launch {
                    viewModel.dropClaimResults.collectLatest(::handleDropClaimResult)
                }
            }
        }
        with(binding) {
            viewLifecycleOwner.lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    viewModel.slowModeState.collectLatest { state ->
                        updateSlowModeIndicator(state)
                        updateComposerButtons()
                    }
                }
            }
            viewLifecycleOwner.lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    combine(
                        viewModel.activePoll,
                        viewModel.pollSecondsLeft,
                        viewModel.ongoingPrediction,
                        viewModel.predictionSecondsLeft,
                    ) { poll, pollSeconds, prediction, predictionSeconds ->
                        ChannelPointsActivityState(poll, pollSeconds, prediction, predictionSeconds)
                    }.collectLatest(::updateChannelPointsActivity)
                }
            }
            viewLifecycleOwner.lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    launch {
                        combine(
                            viewModel.predictionSecondsLeft,
                            viewModel.pollSecondsLeft,
                        ) { predictionSeconds, pollSeconds ->
                            predictionSeconds to pollSeconds
                        }.collect { (predictionSeconds, pollSeconds) ->
                            binding.happeningNow.updateTimers(predictionSeconds, pollSeconds)
                        }
                    }
                    val activeActivities = combine(
                        viewModel.ongoingPrediction,
                        viewModel.predictionSecondsLeft,
                        viewModel.activePoll,
                        viewModel.pollSecondsLeft,
                    ) { prediction, _, poll, _ ->
                        HappeningNowActivityState(
                            prediction = prediction,
                            poll = poll,
                            canBetPrediction = viewModel.canBetPrediction(),
                            canVotePoll = viewModel.canVotePoll(),
                        )
                    }.distinctUntilChanged()

                    combine(
                        activeActivities,
                        viewModel.happeningNowGift,
                        viewModel.happeningNowPredictionResult,
                        viewModel.happeningNowNewIds,
                        viewModel.dismissedHappeningNowIds,
                    ) { activity, gift, result, newIds, dismissedIds ->
                        HappeningNowView.RenderState(
                            gift = gift,
                            activePrediction = activity.prediction,
                            recentPredictionResult = result,
                            activePoll = activity.poll,
                            canBetPrediction = activity.canBetPrediction,
                            canVotePoll = activity.canVotePoll,
                            newIds = newIds,
                            dismissedIds = dismissedIds,
                        )
                    }.collectLatest { state ->
                        binding.happeningNow.render(
                            state = state,
                            onOpenChannelPoints = { showChannelPointsDialog() },
                            onOpenHistoricalPrediction = { prediction ->
                                showChannelPointsDialog(prediction)
                            },
                            onOpenGiftProfile = ::showHappeningNowGiftProfile,
                            onDismiss = viewModel::dismissHappeningNowCard,
                            isPredictionTracked = { id ->
                                (requireContext().applicationContext as XtraApp).xtraModule.predictionLiveUpdateManager.isTracking(id)
                            },
                            onTogglePredictionTracking = { prediction ->
                                val args = requireArguments()
                                val login = args.getString(KEY_CHANNEL_LOGIN)
                                if (login != null) {
                                    val manager = (requireContext().applicationContext as XtraApp).xtraModule.predictionLiveUpdateManager
                                    val wasTracked = manager.isTracking(prediction.id.orEmpty())
                                    manager.toggle(
                                        prediction = prediction,
                                        channelId = args.getString(KEY_CHANNEL_ID).orEmpty(),
                                        channelLogin = login,
                                        channelName = args.getString(KEY_CHANNEL_NAME) ?: login,
                                        betState = viewModel.predictionBetState.value,
                                        streamId = args.getString(KEY_STREAM_ID),
                                    )
                                    Snackbar.make(
                                        binding.root,
                                        if (wasTracked) R.string.prediction_tracking_stopped else R.string.prediction_tracking_started,
                                        Snackbar.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                        )
                    }
                }
            }
            if (requireContext().prefs().isChatEnabled()) {
                val args = requireArguments()
                val channelId = args.getString(KEY_CHANNEL_ID)
                val channelLogin = args.getString(KEY_CHANNEL_LOGIN)
                val isLive = args.getBoolean(KEY_IS_LIVE)
                useChatV2 = shouldUseChatV2ForLive(isLive, channelId, channelLogin)
                // V2 is the only timeline renderer. Live sessions with complete identifiers
                // use the process-owned v2 session; replay and incomplete live inputs use the
                // same renderer with an external timeline.
                val accountLogin = requireContext().tokenPrefs().getString(C.USERNAME, null)
                val isLoggedIn = !accountLogin.isNullOrBlank() &&
                        (!TwitchApiHelper.getGQLHeaders(requireContext(), true)[C.HEADER_TOKEN].isNullOrBlank() ||
                                !TwitchApiHelper.getHelixHeaders(requireContext())[C.HEADER_TOKEN].isNullOrBlank())
                val chatUrl = args.getString(KEY_CHAT_URL)
                if (isLive || (args.getString(KEY_VIDEO_ID) != null && args.getInt(KEY_START_TIME) != -1) || chatUrl != null) {
                    // The ViewModel is switched to Live by initialize(), which runs from
                    // BaseNetworkFragment.onResume(). Set up the live composer before that
                    // point as well; otherwise a v2 view can keep the XML-gone composer for
                    // its entire lifetime.
                    // Authentication controls capability, not structural setup. The
                    // account can become available after this view is created.
                    val enableMessaging = isLive && isLoggedIn &&
                            viewModel.activeChatMode is ChatViewModel.ActiveChatMode.Live
                    messagingEnabled = enableMessaging
                    emoteAutocompleteEnabled = requireContext().prefs().getBoolean(
                        C.CHAT_EMOTE_AUTOCOMPLETE,
                        true,
                    )
                    emoteRecommendationsEnabled = requireContext().prefs().getBoolean(
                        C.CHAT_EMOTE_RECOMMENDATIONS,
                        true,
                    )
                    quickEmojisEnabled = requireContext().prefs().getBoolean(
                        C.CHAT_QUICK_EMOTE_EMOJIS,
                        true,
                    )
                    usernameRecommendationsEnabled = requireContext().prefs().getBoolean(
                        C.CHAT_USERNAME_RECOMMENDATIONS,
                        true,
                    )
                    viewModel.setChatUsernameRecommendationsEnabled(usernameRecommendationsEnabled)
                    val chatStyle = resolveCurrentChatRenderStyle()
                    val chatSurface = MaterialColors.getColor(
                        requireView(),
                        com.google.android.material.R.attr.colorSurface,
                    )
                    val chatAppearance = resolveChatAppearance(
                        context = requireContext(),
                        surfaceColor = chatSurface,
                        messageDefaultColor = MaterialColors.getColor(
                            requireView(),
                            com.google.android.material.R.attr.colorOnSurface,
                        ),
                        metadataDefaultColor = MaterialColors.getColor(
                            requireView(),
                            com.google.android.material.R.attr.colorOnSurfaceVariant,
                        ),
                    )
                    val interactionConfiguration = ChatInteractionAdapterConfiguration(
                        messageTextSize = chatStyle.textSizeSp,
                        animateGifs = chatStyle.animateGifs,
                    )
                    interactionAdapterFactory = ChatInteractionAdapterFactory(
                        configuration = interactionConfiguration,
                        onOpenReplyThread = ::openReplyInteraction,
                    )
                    run {
                        val app = requireContext().applicationContext as XtraApp
                        val activeSessionSource = if (useChatV2) chatV2ActiveSessions() else emptyFlow()
                        if (useChatV2) viewModel.bindV2SessionSource(activeSessionSource)
                        chatV2Renderer = ChatV2RendererController(
                            recyclerView = recyclerView,
                            activeSessions = activeSessionSource,
                            assets = app.xtraModule.chatAssetRepository,
                            expectedChannelId = channelId.orEmpty(),
                            expectedChannelLogin = channelLogin.orEmpty(),
                            initialState = chatV2ViewportState,
                            emoteHeightPx = chatStyle.emoteHeightPx,
                            badgeHeightPx = chatStyle.badgeHeightPx,
                            messageTextSizeSp = chatStyle.textSizeSp,
                            animateGifs = chatStyle.animateGifs,
                            gifDisplayMode = chatStyle.gifDisplayMode,
                            showBadges = chatStyle.showBadges,
                            enableOverlayEmotes = chatStyle.enableOverlayEmotes,
                            firstMessageVisibility = chatStyle.firstMessageVisibility,
                            boldNames = chatStyle.boldNames,
                            nameDisplay = requireContext().prefs().getString(C.UI_NAME_DISPLAY, "0") ?: "0",
                            randomUsernameColors = requireContext().prefs().getBoolean(C.CHAT_RANDOM_COLOR, true),
                            showSystemMessageEmotes = requireContext().prefs().getBoolean(C.CHAT_SYSTEM_MESSAGE_EMOTES, true),
                            showNamePaints = requireContext().prefs().getBoolean(C.CHAT_SHOW_PAINTS, true),
                            showThirdPartyBadges = requireContext().prefs().getBoolean(C.CHAT_SHOW_STV_BADGES, true),
                            showPersonalEmotes = requireContext().prefs().getBoolean(C.CHAT_SHOW_PERSONAL_EMOTES, true),
                            translation = { message -> v2Translations[message.id.value] },
                            onTranslateMessage = ::requestV2Translation,
                            translateAllMessages = viewModel.translateAllMessages.value == true,
                            timestampFormat = chatStyle.timestampFormat,
                            showTimestamps = chatStyle.showTimestamps,
                            readableUsernameColors = requireContext().prefs().getBoolean(C.CHAT_THEME_ADAPTED_USERNAME_COLOR, true),
                            backgroundColor = chatSurface,
                            rowBackgroundColor = chatAppearance.rowBackgroundColor,
                            messageTextColor = chatAppearance.messageTextColor,
                            secondaryTextColor = chatAppearance.metadataTextColor,
                            presentationLabels = ChatPresentationLabels(
                                firstChatter = getString(R.string.chat_first),
                                redeemed = { reward -> getString(R.string.redeemed, reward) },
                                userRedeemed = { reward -> getString(R.string.user_redeemed, "", reward).trimStart() },
                                highlightTitle = getString(R.string.chat_highlight_title),
                                highlightRedeemed = { title -> getString(R.string.chat_highlight_redeemed, title) },
                                watchStreakReached = getString(R.string.chat_watch_streak_reached),
                                watchStreakStatus = { user, count -> getString(R.string.chat_watch_streak_status, user, count) },
                                raid = getString(R.string.chat_event_raid),
                                notice = getString(R.string.chat_event_notice),
                                anonymous = getString(R.string.chat_event_anonymous),
                                viewer = getString(R.string.chat_event_viewer),
                                reward = getString(R.string.chat_event_channel_points_reward),
                                subscriptionPrime = getString(R.string.chat_subscription_prime),
                                subscriptionPaid = { tier -> getString(R.string.chat_subscription_paid, tier) },
                                subscriptionUpgrade = { tier -> getString(R.string.chat_subscription_upgrade, tier) },
                                subscriptionGift = { tier, recipient -> getString(R.string.chat_subscription_gift, tier, recipient) },
                                subscriptionCommunityGift = { count, tier ->
                                    count?.let { resources.getQuantityString(R.plurals.chat_subscription_community_gift, it, it, tier) }
                                        ?: getString(R.string.chat_subscription_community_gift_unknown, tier)
                                },
                                subscriptionMonths = { months -> resources.getQuantityString(R.plurals.chat_subscription_months, months, months) },
                                subscriptionStreak = { months -> resources.getQuantityString(R.plurals.chat_subscription_streak, months, months) },
                                subscriptionAccessibilityMonths = { months -> resources.getQuantityString(R.plurals.chat_subscription_accessibility_months, months, months) },
                                reply = { user, message -> getString(R.string.replying_to_message, user, message) },
                                moderationSuffix = { moderation ->
                                    when (moderation.reason) {
                                        ChatUserClearReason.TIMEOUT -> getString(
                                            R.string.chat_moderation_timeout,
                                            TwitchApiHelper.getDurationFromSeconds(
                                                requireContext(),
                                                moderation.timeoutSeconds?.toString(),
                                            ).orEmpty(),
                                        )
                                        ChatUserClearReason.BAN -> getString(R.string.chat_moderation_ban)
                                        ChatUserClearReason.MESSAGES_CLEARED -> getString(R.string.chat_moderation_messages_cleared)
                                        ChatUserClearReason.MESSAGE_DELETED -> "(${getString(R.string.chat_message_deleted)})"
                                    }
                                },
                            ),
                            onStateChanged = { state ->
                                btnDown.isVisible = state.followMode == com.github.andreyasadchy.xtra.ui.chat.v2.ui.FollowMode.USER_SCROLLED_UP
                            },
                            rewardCatalog = viewModel.channelPoints.map { points ->
                                val rewards = points?.rewards.orEmpty()
                                com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatRewardCatalog(
                                    byId = rewards.associate { reward ->
                                        reward.id to ChatReward(
                                            title = reward.title,
                                            cost = reward.cost,
                                            imageUrl = reward.imageUrl,
                                        )
                                    },
                                    automaticByType = rewards
                                        .filter { it.redemptionType == com.github.andreyasadchy.xtra.model.ui.ChannelPointRewardRedemption.HIGHLIGHTED_MESSAGE }
                                        .associate { reward ->
                                            com.github.andreyasadchy.xtra.ui.chat.v2.domain.HIGHLIGHTED_MESSAGE_REWARD_TYPE to ChatReward(
                                                title = reward.title,
                                                cost = reward.cost,
                                                imageUrl = reward.imageUrl,
                                            )
                                        },
                                )
                            },
                            rewardCatalogSettled = viewModel.channelPointCatalogSettled,
                            decorationCatalog = merge(
                                viewModel.thirdPartyEmotesUpdated,
                                viewModel.updateUserMessages.map { Unit },
                            ).onStart { emit(Unit) }.map { viewModel.v2DecorationSnapshot() },
                            onMessageLongClick = ::onV2MessageLongClick,
                            onReplyClick = ::onV2ReplyClick,
                            onEmoteClick = ::onV2EmoteClick,
                            onGifClick = ::onV2GifClick,
                            onPublicationChanged = ::onV2PublicationChanged,
                        ).also {
                            it.setOverlayBackgroundOpacityEnabled(overlayBackgroundOpacityPercent != null)
                            it.setVisible(chatV2RendererVisible)
                            it.attach(viewLifecycleOwner)
                        }
                    }
                    recyclerView.let {
                        it.itemAnimator = null
                        it.layoutManager = LinearLayoutManager(context).apply { stackFromEnd = true }
                        it.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                                super.onScrollStateChanged(recyclerView, newState)
                                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                                    userGestureActive = true
                                    chatV2Renderer?.onUserScrollStarted()
                                } else if (newState == RecyclerView.SCROLL_STATE_IDLE && userGestureActive) {
                                    chatV2Renderer?.onUserScrollEnded()
                                    userGestureActive = false
                                }
                            }
                        })
                    }
                    btnDown.setOnClickListener {
                        view.post {
                            chatV2Renderer?.jumpToNewest()
                            it.visibility = View.GONE
                        }
                    }
                    if (isLive) {
                        val identityGqlHeaders = TwitchApiHelper.getGQLHeaders(requireContext(), true)
                        val chatIdentityEnabled = !channelId.isNullOrBlank() &&
                                !channelLogin.isNullOrBlank() &&
                                !identityGqlHeaders[C.HEADER_TOKEN].isNullOrBlank()
                        chatIdentity.isVisible = chatIdentityEnabled
                        chatIdentity.isEnabled = chatIdentityEnabled
                        if (chatIdentityEnabled) {
                            viewModel.ensureChatIdentityLoaded(channelId, channelLogin)
                            viewLifecycleOwner.lifecycleScope.launch {
                                repeatOnLifecycle(Lifecycle.State.STARTED) {
                                    launch {
                                        viewModel.chatIdentityState.collectLatest(::updateChatIdentityTrigger)
                                    }
                                    launch {
                                        viewModel.chatIdentityError.collectLatest { message ->
                                            Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
                                        }
                                    }
                                }
                            }
                            chatIdentity.setOnTouchListener { _, event ->
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_DOWN -> pendingChatIdentityDraft = captureChatComposerDraft()
                                    MotionEvent.ACTION_CANCEL -> pendingChatIdentityDraft = null
                                }
                                false
                            }
                            chatIdentity.setOnClickListener { toggleChatIdentityPopup() }
                        }
                        refreshAnonymousModePresentation()
                        viewLifecycleOwner.lifecycleScope.launch {
                            repeatOnLifecycle(Lifecycle.State.STARTED) {
                                viewModel.channelPoints.collectLatest { points ->
                                    if (points != null) {
                                        val balance = TwitchApiHelper.formatCount(points.balance, compact = true)
                                        val accessibleBalance = TwitchApiHelper.formatCount(points.balance, compact = false)
                                        channelPointsText.text = balance
                                        channelPointsAccessibilityLabel = getString(
                                            R.string.channel_points_balance,
                                            accessibleBalance,
                                        )
                                        updateChannelPointsIcon(points.iconUrl)
                                        updateChannelPointsActivity(
                                            ChannelPointsActivityState(
                                                viewModel.activePoll.value,
                                                viewModel.pollSecondsLeft.value,
                                                viewModel.ongoingPrediction.value,
                                                viewModel.predictionSecondsLeft.value,
                                            ),
                                        )
                                        channelPointsBalanceAnimator?.animate(
                                            previousBalance = lastChannelPointsBalance,
                                            currentBalance = points.balance,
                                        )
                                        lastChannelPointsBalance = points.balance
                                        channelPoints.visibility = View.VISIBLE
                                        updateComposerDensity()
                                    } else {
                                        channelPointsBalanceAnimator?.cancel()
                                        lastChannelPointsBalance = null
                                        channelPointsAccessibilityLabel = null
                                        updateChannelPointsIcon(null)
                                        channelPoints.visibility = View.GONE
                                        updateComposerDensity()
                                    }
                                }
                            }
                        }
                        if (emoteAutocompleteEnabled) {
                            autoCompleteAdapter = AutoCompleteAdapter(
                                requireContext(),
                                R.layout.auto_complete_emotes_list_item,
                                R.id.name,
                                viewModel.autoCompleteList,
                                chatAssets = (requireContext().applicationContext as XtraApp).xtraModule.chatAssetRepository,
                            ).apply {
                                setNotifyOnChange(false)
                                editText.onPrepareDropDown = {
                                    val token = ChatInputToken.aroundCursor(
                                        editText.text,
                                        editText.selectionStart.coerceAtLeast(0),
                                    )
                                    if (emoteAutocompleteEnabled && token?.text?.startsWith(":") == true) {
                                        val visibleFrame = Rect()
                                        editText.getWindowVisibleDisplayFrame(visibleFrame)
                                        val margin = resources.getDimensionPixelSize(
                                            R.dimen.chat_emote_suggestion_popup_margin,
                                        )
                                        val popupWidth = (visibleFrame.width() - margin * 2).coerceAtLeast(1)
                                        val anchorLocation = IntArray(2)
                                        editText.getLocationOnScreen(anchorLocation)
                                        val minLeft = visibleFrame.left + margin
                                        val maxLeft = (visibleFrame.right - margin - popupWidth).coerceAtLeast(minLeft)
                                        val preferredLeft = anchorLocation[0] + (editText.width - popupWidth) / 2
                                        editText.dropDownWidth = popupWidth
                                        editText.dropDownHorizontalOffset =
                                            preferredLeft.coerceIn(minLeft, maxLeft) - anchorLocation[0]
                                    } else {
                                        editText.dropDownWidth = ViewGroup.LayoutParams.WRAP_CONTENT
                                        editText.dropDownHorizontalOffset = 0
                                    }
                                }
                                editText.setAdapter(this)
                                editText.setOnDismissListener {
                                    autoCompleteAdapter?.dispose()
                                }

                                var previousSize = 0
                                editText.setOnFocusChangeListener { _, hasFocus ->
                                    if (hasFocus && count != previousSize) {
                                        previousSize = count
                                        notifyDataSetChanged()
                                    }
                                    setNotifyOnChange(hasFocus)
                                }
                            }
                        } else {
                            autoCompleteAdapter?.dispose()
                            autoCompleteAdapter = null
                            editText.setAdapter(null)
                            editText.dismissDropDown()
                        }
                        if (emoteRecommendationsEnabled) {
                            val app = requireContext().applicationContext as XtraApp
                            recommendationAdapter = EmoteRecommendationAdapter(
                                assets = app.xtraModule.chatAssetRepository,
                                clickListener = ::insertRecommendedEmote,
                                favoriteToggleListener = ::toggleRecommendationFavorite,
                                favoriteStatus = { recommendation ->
                                    recommendation.emoji?.let { emoji -> viewModel.isFavorite(emoji) }
                                        ?: viewModel.isFavorite(recommendation.emote)
                                },
                            )
                            recommendationStrip.layoutManager = LinearLayoutManager(
                                requireContext(),
                                LinearLayoutManager.HORIZONTAL,
                                false,
                            )
                            recommendationStrip.adapter = recommendationAdapter
                        } else {
                            recommendationAdapter = null
                            recommendationStrip.adapter = null
                            recommendationStrip.isVisible = false
                        }
                        commandRecommendationAdapter = ChatCommandSuggestionAdapter(
                            clickListener = ::insertRecommendedCommand,
                        )
                        commandRecommendationStrip.layoutManager = LinearLayoutManager(
                            requireContext(),
                            LinearLayoutManager.HORIZONTAL,
                            false,
                        )
                        commandRecommendationStrip.adapter = commandRecommendationAdapter
                        if (usernameRecommendationsEnabled) {
                            ensureUserRecommendationAdapter()
                        } else {
                            userRecommendationAdapter = null
                            userRecommendationStrip.adapter = null
                            userRecommendationStrip.isVisible = false
                        }
                        val app = requireContext().applicationContext as XtraApp
                        chatInputEmoteRenderer = if (
                            useChatV2 && requireContext().prefs().getBoolean(C.CHAT_INPUT_EMOTES, true)
                        ) {
                            ChatInputEmoteRenderer(
                                textView = editText,
                                assets = app.xtraModule.chatAssetRepository,
                                animateGifs = requireContext().prefs().getBoolean(C.ANIMATED_EMOTES, true),
                            )
                        } else {
                            null
                        }
                        if (useChatV2) {
                            viewLifecycleOwner.lifecycleScope.launch {
                                repeatOnLifecycle(Lifecycle.State.STARTED) {
                                    viewModel.pickerCatalogFor(channelId, channelLogin, useV2 = true)
                                        .collectLatest { catalog ->
                                            if (catalog != null) {
                                                viewModel.refreshV2AutoCompleteList(catalog, quickEmojisEnabled)
                                                autoCompleteAdapter?.notifyDataSetChanged()
                                            }
                                    }
                                }
                            }
                            if (emoteRecommendationsEnabled) {
                                viewLifecycleOwner.lifecycleScope.launch {
                                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                                        combine(
                                            recommendationInput,
                                            viewModel.emoteRecommendationCatalogFor(channelId, channelLogin, useV2 = true),
                                        ) { input, catalog ->
                                            withContext(Dispatchers.Default) {
                                                val emojiPrefix = EmojiPickerCatalog.findAliasPrefixAtCursor(input.text, input.cursor)
                                                val token = ChatInputToken.aroundCursor(input.text, input.cursor)
                                                val mentionToken = token?.takeIf { it.text.startsWith("@") }
                                                val invalidAliasContext = emojiPrefix == null && token?.text?.contains(':') == true
                                                if (mentionToken != null || (emojiPrefix == null && (token == null || invalidAliasContext))) {
                                                    RecommendationResult("", emptyList(), catalog?.catalog)
                                                } else if (catalog == null) {
                                                    RecommendationResult(emojiPrefix?.text ?: token!!.text, emptyList())
                                                } else {
                                                    val recommendationQuery = emojiPrefix?.text ?: token!!.text
                                                    RecommendationResult(
                                                        query = recommendationQuery,
                                                        recommendations = recommendationEngine.recommend(
                                                            query = recommendationQuery,
                                                            channelId = channelId.orEmpty(),
                                                            catalog = catalog.catalog,
                                                            usage = catalog.usage,
                                                            viewerId = catalog.viewerId,
                                                            emojiQuery = emojiPrefix?.text ?: "",
                                                            includeEmojis = quickEmojisEnabled,
                                                        ),
                                                        catalog = catalog.catalog,
                                                    )
                                                }
                                            }
                                        }.collectLatest { result ->
                                            val queryChanged = currentRecommendationQuery != result.query
                                            currentRecommendationQuery = result.query
                                            currentRecommendations = result.recommendations
                                            chatInputEmoteRenderer?.setCatalog(result.catalog)
                                            if (queryChanged) {
                                                recommendationStrip.stopScroll()
                                                recommendationStrip.scrollToPosition(0)
                                            }
                                            recommendationAdapter?.submitList(result.recommendations)
                                            updateRecommendationVisibility()
                                        }
                                    }
                                }
                                viewLifecycleOwner.lifecycleScope.launch {
                                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                                        viewModel.favoriteKeys.collectLatest {
                                            recommendationAdapter?.refreshFavoriteActions()
                                        }
                                    }
                                }
                            } else if (chatInputEmoteRenderer != null) {
                                viewLifecycleOwner.lifecycleScope.launch {
                                    repeatOnLifecycle(Lifecycle.State.STARTED) {
                                        viewModel.emoteRecommendationCatalogFor(channelId, channelLogin, useV2 = true)
                                            .collectLatest { catalog ->
                                                chatInputEmoteRenderer?.setCatalog(catalog?.catalog)
                                            }
                                    }
                                }
                            }
                        }
                        viewLifecycleOwner.lifecycleScope.launch {
                            repeatOnLifecycle(Lifecycle.State.STARTED) {
                                combine(
                                    recommendationInput,
                                    viewModel.chatUserSuggestions,
                                ) { input, users ->
                                    withContext(Dispatchers.Default) {
                                        val token = ChatInputToken.aroundCursor(input.text, input.cursor)
                                        val mentionToken = token?.takeIf { it.text.startsWith("@") }
                                        UsernameRecommendationResult(
                                            query = mentionToken?.text.orEmpty(),
                                            autocompleteActive = mentionToken != null,
                                            recommendations = mentionToken?.let {
                                                usernameRecommendationEngine.recommend(
                                                    query = it.text,
                                                    users = users,
                                                )
                                            }.orEmpty(),
                                        )
                                    }
                                }.collectLatest { result ->
                                    val becameActive = result.autocompleteActive && !usernameAutocompleteActive
                                    usernameAutocompleteActive = result.autocompleteActive
                                    viewModel.setChatUsernameAutocompleteActive(
                                        result.autocompleteActive,
                                        result.recommendations.map { it.user },
                                    )
                                    if (becameActive && useChatV2) {
                                        chatV2Renderer?.currentMessages()?.let { viewModel.reconcileV2ChatUsers(it) }
                                    }
                                    val queryChanged = currentUsernameQuery != result.query
                                    currentUsernameQuery = result.query
                                    currentUserRecommendations = result.recommendations
                                    if (queryChanged) {
                                        userRecommendationStrip.stopScroll()
                                        userRecommendationStrip.scrollToPosition(0)
                                    }
                                    userRecommendationAdapter?.submitList(result.recommendations)
                                    updateRecommendationVisibility()
                                }
                            }
                        }
                        editText.addTextChangedListener(onTextChanged = { text, _, _, _ ->
                            updateCommandRecommendations()
                            if (emoteRecommendationsEnabled || usernameRecommendationsEnabled) updateRecommendationInput()
                            chatInputEmoteRenderer?.render()
                            updateComposerButtons()
                        })
                        editText.onSelectionChangedListener = { _, _ ->
                            updateCommandRecommendations()
                            if (emoteRecommendationsEnabled || usernameRecommendationsEnabled) updateRecommendationInput()
                        }
                        updateCommandRecommendations()
                        if (emoteRecommendationsEnabled || usernameRecommendationsEnabled) updateRecommendationInput()
                        editText.setTokenizer(SpaceTokenizer())
                        editText.setOnKeyListener { _, keyCode, event ->
                            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_ENTER) {
                                val sent = sendMessage()
                                sent || viewModel.isSlowModeBlocked()
                            } else {
                                false
                            }
                        }
                        editText.setOnEditorActionListener { _, actionId, event ->
                            if (actionId == EditorInfo.IME_ACTION_SEND ||
                                event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                            ) {
                                val sent = sendMessage()
                                sent || viewModel.isSlowModeBlocked()
                            } else {
                                false
                            }
                        }
                        clear.setOnClickListener {
                            val text = editText.text.toString().trimEnd()
                            editText.setText(text.substring(0, max(text.lastIndexOf(' '), 0)))
                            editText.setSelection(editText.length())
                        }
                        clear.setOnLongClickListener {
                            editText.text.clear()
                            true
                        }
                        replyView.visibility = View.GONE
                        send.setOnClickListener { sendMessage() }
                        messageView.isVisible = shouldShowChatComposer(
                            chatAvailable = isLive,
                            isSlidingPlayerLayout = isInSlidingPlayerLayout(binding.root),
                            chatBarVisible = requireContext().prefs().getBoolean(C.KEY_CHAT_BAR_VISIBLE, true),
                        )
                        updateRecommendationVisibility()
                        editText.isEnabled = enableMessaging && !composerSubmissionInProgress
                        updateSlowModeIndicator(viewModel.slowModeState.value)
                        messageView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                            updateComposerDensity()
                        }
                        updateComposerDensity()
                        val pickerPreferences = requireContext().prefs()
                        val allPickerSectionNames = EmotePickerSection.entries.map { it.name }.toSet()
                        val configuredPickerSections = pickerPreferences.getStringSet(
                            C.CHAT_EMOTE_PICKER_TABS,
                            allPickerSectionNames,
                        ).orEmpty()
                        val migratedPickerSections = migrateDefaultEmotePickerSections(configuredPickerSections)
                        if (migratedPickerSections != configuredPickerSections) {
                            pickerPreferences.edit()
                                .putStringSet(C.CHAT_EMOTE_PICKER_TABS, migratedPickerSections)
                                .apply()
                        }
                        var pickerSections = EmotePickerSection.entries.filter {
                            it.name in migratedPickerSections
                        }
                        if (pickerSections.isEmpty()) pickerSections = listOf(EmotePickerSection.TWITCH)
                        val pickerAdapter = object : FragmentStateAdapter(this@ChatFragment) {
                            override fun getItemCount(): Int = pickerSections.size

                            override fun getItemId(position: Int): Long = pickerSections[position].ordinal.toLong()

                            override fun containsItem(itemId: Long): Boolean = pickerSections.any { it.ordinal.toLong() == itemId }

                            override fun createFragment(position: Int): Fragment {
                                return EmotesFragment.newInstance(pickerSections[position])
                            }
                        }
                        viewPager.adapter = pickerAdapter
                        viewPager.offscreenPageLimit = 2
                        viewPager.reduceDragSensitivity()
                        fun tabLabel(section: EmotePickerSection): String = when (section) {
                            EmotePickerSection.FAVORITES -> getString(R.string.favorite_emotes)
                            EmotePickerSection.RECENTS -> getString(R.string.recent_emotes)
                            EmotePickerSection.EMOJI -> getString(R.string.emoji)
                            EmotePickerSection.TWITCH -> "Twitch"
                            EmotePickerSection.THIRD_PARTY -> "7TV/BTTV/FFZ"
                            EmotePickerSection.CHANNEL -> getString(R.string.channel_emotes)
                        }
                        fun compactTabIcon(section: EmotePickerSection): Int = when (section) {
                            EmotePickerSection.FAVORITES -> R.drawable.ic_picker_star_24
                            EmotePickerSection.RECENTS -> R.drawable.ic_picker_history_24
                            EmotePickerSection.EMOJI -> R.drawable.ic_picker_emoji_24
                            EmotePickerSection.TWITCH -> R.drawable.ic_picker_grid_24
                            EmotePickerSection.THIRD_PARTY -> R.drawable.ic_picker_extension_24
                            EmotePickerSection.CHANNEL -> R.drawable.ic_pref_person
                        }
                        fun configurePickerTab(tab: TabLayout.Tab, position: Int, compact: Boolean) {
                            val section = pickerSections[position]
                            if (compact) {
                                tab.text = null
                                tab.setIcon(compactTabIcon(section))
                                tab.contentDescription = tabLabel(section)
                            } else {
                                tab.icon = null
                                tab.text = tabLabel(section)
                                tab.contentDescription = null
                            }
                        }
                        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
                            configurePickerTab(tab, position, compact = false)
                        }.attach()
                        TabLayoutMediator(compactTabLayout, viewPager) { tab, position ->
                            configurePickerTab(tab, position, compact = true)
                        }.attach()
                        fun updateCompactPickerChrome(enabled: Boolean) {
                            tabLayout.isVisible = !enabled
                            compactTabLayout.isVisible = enabled
                            if (emoteMenu.isVisible) {
                                emoteMenu.post { updateEmotePickerHeight() }
                            }
                        }
                        updateCompactPickerChrome(
                            pickerPreferences.getBoolean(C.CHAT_COMPACT_TWITCH_EMOTE_GROUPS, false),
                        )
                        val compactPickerListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                            if (key == C.CHAT_COMPACT_TWITCH_EMOTE_GROUPS) {
                                updateCompactPickerChrome(
                                    pickerPreferences.getBoolean(C.CHAT_COMPACT_TWITCH_EMOTE_GROUPS, false),
                                )
                            } else if (key == C.CHAT_QUICK_EMOTE_EMOJIS) {
                                quickEmojisEnabled = pickerPreferences.getBoolean(C.CHAT_QUICK_EMOTE_EMOJIS, true)
                                viewModel.setQuickEmojiAutocompleteEnabled(quickEmojisEnabled)
                                autoCompleteAdapter?.notifyDataSetChanged()
                                updateRecommendationInput()
                            } else if (key == C.CHAT_EMOTE_PICKER_TABS) {
                                val selectedSection = pickerSections.getOrNull(viewPager.currentItem)
                                val visibleSections = pickerPreferences.getStringSet(
                                    C.CHAT_EMOTE_PICKER_TABS,
                                    allPickerSectionNames,
                                ).orEmpty()
                                pickerSections = EmotePickerSection.entries.filter {
                                    it.name in visibleSections
                                }
                                if (pickerSections.isEmpty()) {
                                    // The settings screen prevents clearing the last selection.
                                    pickerSections = listOf(EmotePickerSection.TWITCH)
                                }
                                pickerAdapter.notifyDataSetChanged()
                                val newPosition = selectedSection?.let(pickerSections::indexOf)
                                    ?.takeIf { it >= 0 }
                                    ?: pickerSections.indexOf(EmotePickerSection.TWITCH).coerceAtLeast(0)
                                viewPager.setCurrentItem(newPosition, false)
                                updateRecommendationInput()
                            } else if (key == C.CHAT_USERNAME_RECOMMENDATIONS) {
                                usernameRecommendationsEnabled = pickerPreferences.getBoolean(
                                    C.CHAT_USERNAME_RECOMMENDATIONS,
                                    true,
                                )
                                viewModel.setChatUsernameRecommendationsEnabled(usernameRecommendationsEnabled)
                                if (usernameRecommendationsEnabled) {
                                    ensureUserRecommendationAdapter()
                                } else {
                                    userRecommendationAdapter = null
                                    userRecommendationStrip.adapter = null
                                }
                                currentUserRecommendations = emptyList()
                                currentUsernameQuery = null
                                usernameAutocompleteActive = false
                                userRecommendationAdapter?.submitList(emptyList())
                                updateRecommendationInput()
                                updateRecommendationVisibility()
                            }
                        }
                        compactPickerPreferenceListener = compactPickerListener
                        pickerPreferences.registerOnSharedPreferenceChangeListener(compactPickerListener)
                        emotes.setOnClickListener {
                            //TODO add animation
                            if (emoteMenu.isGone) {
                                val defaultSection = when {
                                    viewModel.hasAvailableFavoriteEmotes.value ||
                                            (EmotePickerSection.EMOJI in pickerSections && viewModel.hasAvailableFavoriteItems.value) -> EmotePickerSection.FAVORITES
                                    viewModel.hasRecentEmotes.value -> EmotePickerSection.RECENTS
                                    else -> EmotePickerSection.TWITCH
                                }
                                viewPager.setCurrentItem(
                                    pickerSections.indexOf(defaultSection).takeIf { it >= 0 } ?: 0,
                                    false,
                                )
                                toggleEmoteMenu(true)
                            } else {
                                toggleEmoteMenu(false)
                            }
                        }
                        channelPoints.setOnClickListener {
                            showChannelPointsDialog()
                        }
                        updateSlowModeIndicator(viewModel.slowModeState.value)
                    }
                    viewLifecycleOwner.lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            viewModel.roomState.collectLatest { roomState ->
                                if (roomState != null) {
                                    when (roomState.emote) {
                                        "0" -> textEmote.visibility = View.GONE
                                        "1" -> textEmote.visibility = View.VISIBLE
                                    }
                                    if (roomState.followers != null) {
                                        when (roomState.followers) {
                                            "-1" -> textFollowers.visibility = View.GONE
                                            "0" -> {
                                                textFollowers.text = getString(R.string.room_followers)
                                                textFollowers.visibility = View.VISIBLE
                                            }
                                            else -> {
                                                textFollowers.text = getString(
                                                    R.string.room_followers_min,
                                                    TwitchApiHelper.getDurationFromSeconds(requireContext(), (roomState.followers.toInt() * 60).toString())
                                                )
                                                textFollowers.visibility = View.VISIBLE
                                            }
                                        }
                                    }
                                    when (roomState.unique) {
                                        "0" -> textUnique.visibility = View.GONE
                                        "1" -> textUnique.visibility = View.VISIBLE
                                    }
                                    if (roomState.slow != null) {
                                        when (roomState.slow) {
                                            "0" -> textSlow.visibility = View.GONE
                                            else -> {
                                                textSlow.text = getString(
                                                    R.string.room_slow,
                                                    TwitchApiHelper.getDurationFromSeconds(requireContext(), roomState.slow)
                                                )
                                                textSlow.visibility = View.VISIBLE
                                            }
                                        }
                                    }
                                    when (roomState.subs) {
                                        "0" -> textSubs.visibility = View.GONE
                                        "1" -> textSubs.visibility = View.VISIBLE
                                    }
                                    if (textEmote.isGone && textFollowers.isGone && textUnique.isGone && textSlow.isGone && textSubs.isGone) {
                                        showChatStatus = false
                                        chatStatus.visibility = View.GONE
                                    } else {
                                        showChatStatus = true
                                        chatStatus.visibility = View.VISIBLE
                                        chatStatus.postDelayed({ chatStatus.visibility = View.GONE }, 5000)
                                    }
                                    viewModel.roomState.value = null
                                }
                            }
                        }
                    }
                    viewLifecycleOwner.lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            viewModel.reloadMessages.collectLatest {
                                if (it) {
                                    messageDialog?.adapter?.let { adapter ->
                                        val size = synchronized(adapter.messages) {
                                            adapter.messages.size
                                        }
                                        adapter.notifyItemRangeChanged(0, size)
                                    }
                                    replyDialog?.adapter?.let { adapter ->
                                        val size = synchronized(adapter.messages) {
                                            adapter.messages.size
                                        }
                                        adapter.notifyItemRangeChanged(0, size)
                                    }
                                    viewModel.reloadMessages.value = false
                                    updatePinnedMessage(viewModel.pinnedChatMessage.value)
                                }
                            }
                        }
                    }
                    viewLifecycleOwner.lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            viewModel.hideRaid.collectLatest {
                                if (it) {
                                    raidLayout.visibility = View.GONE
                                    viewModel.raidClosed = true
                                    viewModel.hideRaid.value = false
                                }
                            }
                        }
                    }
                    viewLifecycleOwner.lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            viewModel.raid.collectLatest { raid ->
                                if (raid != null) {
                                    if (!viewModel.raidClosed) {
                                        if (raid.openStream) {
                                            if (requireContext().prefs().getBoolean(C.CHAT_RAIDS_AUTO_SWITCH, false) &&
                                                (parentFragment is Media3PlayerFragment)
                                            ) {
                                                (requireActivity() as? MainActivity)?.startStream(
                                                    Stream(
                                                        channelId = raid.targetId,
                                                        channelLogin = raid.targetLogin,
                                                        channelName = raid.targetName,
                                                        channelImageURL = raid.targetImageURL,
                                                    )
                                                )
                                            }
                                            raidLayout.visibility = View.GONE
                                            viewModel.raidClosed = true
                                        } else {
                                            raidLayout.visibility = View.VISIBLE
                                            raidLayout.setOnClickListener { viewModel.raidClicked.value = raid }
                                            requireContext().imageLoader.enqueue(
                ImageRequest.Builder(requireContext()).apply {
                    data(raid.targetImage)
                    diskCachePolicy(CachePolicy.ENABLED)
                                                    if (requireContext().prefs().getBoolean(C.UI_ROUND_USER_IMAGE, true)) {
                                                        transformations(CircleCropTransformation())
                                                    }
                                                    crossfade(true)
                                                    target(raidImage)
                                                }.build()
                                            )
                                            raidClose.setOnClickListener {
                                                raidLayout.visibility = View.GONE
                                                viewModel.raidClosed = true
                                            }
                                            raidText.text = getString(
                                                R.string.raid_text,
                                                if (raid.targetLogin != null && !raid.targetLogin.equals(raid.targetName, true)) {
                                                    when (requireContext().prefs().getString(C.UI_NAME_DISPLAY, "0")) {
                                                        "0" -> "${raid.targetName}(${raid.targetLogin})"
                                                        "1" -> raid.targetName
                                                        else -> raid.targetLogin
                                                    }
                                                } else {
                                                    raid.targetName
                                                },
                                                raid.viewerCount
                                            )
                                        }
                                    }
                                    viewModel.raid.value = null
                                }
                            }
                        }
                    }
                    viewLifecycleOwner.lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            viewModel.raidClicked.collectLatest {
                                if (it != null) {
                                    (requireActivity() as? MainActivity)?.startStream(
                                        Stream(
                                            channelId = it.targetId,
                                            channelLogin = it.targetLogin,
                                            channelName = it.targetName,
                                            channelImageURL = it.targetImageURL,
                                        )
                                    )
                                    viewModel.raidClicked.value = null
                                }
                            }
                        }
                    }
                    viewLifecycleOwner.lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            launch {
                                viewModel.playbackLiveEvents.collect { event ->
                                    (parentFragment as? Media3PlayerFragment)?.updateLiveStatus(
                                        live = event.live,
                                        serverTime = event.serverTime,
                                        channelLogin = channelLogin,
                                        eventSequence = event.sequence,
                                    )
                                }
                            }
                            launch {
                                viewModel.playbackViewers.collectLatest { viewers ->
                                    viewers?.let {
                                        (parentFragment as? Media3PlayerFragment)?.updateViewerCount(it)
                                    }
                                }
                            }
                        }
                    }
                    viewLifecycleOwner.lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            viewModel.streamInfo.collectLatest {
                                if (it != null) {
                                    when (val parent = parentFragment) {
                                        is Media3PlayerFragment -> parent.updateStreamInfo(it.title, it.gameId, null, it.gameName)
                                        is MultiviewFragment -> parent.updateViewingMetadata(
                                            channelId = channelId,
                                            channelLogin = channelLogin,
                                            title = it.title,
                                            categoryId = it.gameId,
                                            categoryName = it.gameName,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (!useChatV2) {
                        viewLifecycleOwner.lifecycleScope.launch {
                            repeatOnLifecycle(Lifecycle.State.STARTED) {
                                synchronizeV2ReplaySnapshot()
                                viewModel.chatMutations.collect {
                                    synchronizeV2ReplaySnapshot()
                                }
                            }
                        }
                    }
                    viewLifecycleOwner.lifecycleScope.launch {
                        repeatOnLifecycle(Lifecycle.State.STARTED) {
                            viewModel.updateUserMessages.collectLatest { userId ->
                                messageDialog?.updateUserMessages(userId)
                                replyDialog?.updateUserMessages(userId)
                            }
                        }
                    }
                    if (requireContext().prefs().getBoolean(C.CHAT_TRANSLATE, false) && channelId != null && Build.SUPPORTED_64_BIT_ABIS.firstOrNull() == "arm64-v8a") {
                        viewLifecycleOwner.lifecycleScope.launch {
                            repeatOnLifecycle(Lifecycle.State.STARTED) {
                                viewModel.translateAllMessages.collectLatest {
                                    if (it != null) {
                                        chatV2Renderer?.setTranslateAllMessages(it)
                                    }
                                }
                            }
                        }
                        viewModel.checkTranslateAllMessages(channelId)
                    }
                    if (chatUrl != null) {
                        viewModel.startReplay(
                            channelId = channelId,
                            channelLogin = channelLogin,
                            chatUrl = chatUrl,
                            createdAt = args.getString(KEY_CREATED_AT),
                            getCurrentPosition = (parentFragment as Media3PlayerFragment)::getCurrentPosition,
                            getCurrentSpeed = (parentFragment as Media3PlayerFragment)::getCurrentSpeed
                        )
                    }
                } else {
                    chatReplayUnavailable.visibility = View.VISIBLE
                }
            }
            if (!isInsideInsetAwareContainer(view)) {
                val isChannelChat = parentFragment is ChannelPagerFragment
                val initialChatContentPaddingTop = binding.chatContentColumn.paddingTop
                ViewCompat.setOnApplyWindowInsetsListener(view) { _, windowInsets ->
                    if (isChannelChat) {
                        val statusTop = windowInsets.getInsetsIgnoringVisibility(
                            WindowInsetsCompat.Type.statusBars(),
                        ).top
                        val cutoutTop = windowInsets.getInsets(
                            WindowInsetsCompat.Type.displayCutout(),
                        ).top
                        binding.chatContentColumn.updatePadding(
                            top = initialChatContentPaddingTop + maxOf(statusTop, cutoutTop),
                        )
                    }
                    if (activity?.findViewById<LinearLayout>(R.id.navBarContainer)?.isVisible == false) {
                        val insets = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
                        view.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                            bottomMargin = insets.bottom
                        }
                    }
                    WindowInsetsCompat.CONSUMED
                }
            }
        }
        val pendingSubmission = pendingChatSubmission
        val draft = if (overlayStateStore.active == null && pendingOverlaySubmission == null) {
            pendingSubmission?.text ?: savedInstanceState?.getString(KEY_COMPOSER_DRAFT)
        } else {
            null
        }
        draft?.takeIf { it.isNotEmpty() }?.let {
            binding.editText.setText(it)
            binding.editText.setSelection(binding.editText.length())
            updateComposerButtons()
        }
        if (pendingSubmission != null) {
            binding.editText.isEnabled = false
            pendingChatSendResult?.let { result ->
                pendingChatSendResult = null
                handleChatSendResult(result, pendingSubmission.text, pendingSubmission.replyId)
            }
        }
        val retainedOverlay = overlayStateStore.active ?: pendingOverlaySubmission?.let { pending ->
            ComposerOverlaySnapshot(
                overlay = pending.state,
                input = pending.text,
                restoreState = pending.restoreState,
                submissionPending = true,
            )
        }
        retainedOverlay?.let { overlay ->
            composerOverlayState = overlay.overlay
            if (overlayStateStore.active == null) {
                overlayStateStore.set(overlay)
            }
            if (overlay.submissionPending) {
                composerSubmissionInProgress = true
                pendingOverlaySubmission = PendingOverlaySubmission(
                    state = overlay.overlay,
                    text = overlay.input,
                    restoreState = overlay.restoreState,
                )
            }
            renderComposerOverlay(overlay.overlay)
            binding.editText.setText(overlay.input)
            binding.editText.setSelection(binding.editText.length())
            binding.editText.isEnabled = !overlay.submissionPending
            updateComposerButtons()
        }
        replyComposerState?.let(::configureReplyComposer)
    }

    private fun isInsideInsetAwareContainer(view: View): Boolean {
        var parent = view.parent
        while (parent != null) {
            if (parent is View && (parent.id == R.id.slidingLayout || parent.id == R.id.multiviewRoot)) {
                return true
            }
            parent = parent.parent
        }
        return false
    }

    private fun updateCompactOverlayMode(viewportHeight: Int) {
        if (viewportHeight <= 0) return
        val compact = viewportHeight < COMPACT_OVERLAY_VIEWPORT_HEIGHT_DP * resources.displayMetrics.density
        if (compactOverlayMode == compact) return
        compactOverlayMode = compact
        binding.happeningNow.setCompactMode(compact)
        updatePinnedMessage(viewModel.pinnedChatMessage.value)
    }

    private fun effectivePinnedMessageMinimized(): Boolean =
        if (pinnedExpansionChangedByUser) {
            pinnedMessageMinimized
        } else {
            compactOverlayMode || requireContext().isTelevision()
        }

    private fun updatePinnedMessage(message: PinnedChatMessage?) {
        val currentBinding = _binding ?: return
        val pinnedBinding = pinnedMessageBinding ?: return
        val overlay = pinnedBinding.pinnedMessageOverlay
        val preferences = requireContext().prefs()
        val channelId = requireArguments().getString(KEY_CHANNEL_ID)
        val isPersistentlyDismissed = message != null &&
            preferences.getBoolean(
                C.CHAT_REMEMBER_DISMISSED_PINNED_MESSAGES,
                C.CHAT_REMEMBER_DISMISSED_PINNED_MESSAGES_DEFAULT,
            ) &&
            !channelId.isNullOrBlank() &&
            PinnedMessageDismissalCache.isDismissed(preferences, channelId, message.id)
        if (message == null || message.id == seenPinnedMessageId || isPersistentlyDismissed) {
            pinnedMessageTimerJob?.cancel()
            disposePinnedBadgeRequests()
            pinnedBinding.pinnedMessageProgress.isGone = true
            overlay.isGone = true
            return
        }
        if (message.id != displayedPinnedMessageId) {
            displayedPinnedMessageId = message.id
            pinnedExpansionChangedByUser = false
            pinnedMessageMinimized = false
        }
        val minimized = effectivePinnedMessageMinimized()
        pinnedBinding.pinnedMessageBy.text = message.pinnedBy
        pinnedBinding.pinnedMessageBy.setOnClickListener {
            showPinnedMessageUserPopout(message, pinner = true)
        }
        pinnedBinding.pinnedMessageBy.isClickable =
            !message.pinnedById.isNullOrBlank() || !message.pinnedByLogin.isNullOrBlank()

        val senderName = message.sender ?: message.pinnedBy
        pinnedBinding.pinnedMessageSender.text = senderName
        val senderColor = message.senderColor?.let { color ->
            runCatching { Color.parseColor(color) }.getOrNull()
        }
        pinnedBinding.pinnedMessageSender.setTextColor(
            senderColor ?: MaterialColors.getColor(
                pinnedBinding.pinnedMessageSender,
                androidx.appcompat.R.attr.colorPrimary,
            ),
        )
        pinnedBinding.pinnedMessageSender.setOnClickListener {
            showPinnedMessageUserPopout(message, pinner = false)
        }
        pinnedBinding.pinnedMessageSender.isClickable =
            !message.senderId.isNullOrBlank() || !message.senderLogin.isNullOrBlank()
        val sentAt = message.sentAt?.let { TwitchApiHelper.getTimestamp(it, "2") }
        pinnedBinding.pinnedMessageSentAt.text = sentAt?.let { getString(R.string.pinned_message_sent_at, it) }.orEmpty()
        pinnedBinding.pinnedMessageSentAt.isVisible = sentAt != null
        val linkedMessage = SpannableStringBuilder(message.text)
        Linkify.addLinks(linkedMessage, Linkify.WEB_URLS)
        installLegacyClipLinkClicks(linkedMessage)
        pinnedBinding.pinnedMessageText.text = linkedMessage
        pinnedBinding.pinnedMessageText.movementMethod = LinkMovementMethod.getInstance()
        pinnedBinding.pinnedMessageText.isVisible = !minimized
        pinnedBinding.pinnedMessageCollapsedPreview.text = message.text
        pinnedBinding.pinnedMessageCollapsedPreview.isVisible = minimized
        pinnedBinding.pinnedMessageFooter.isVisible = !minimized
        disposePinnedBadgeRequests()
        renderPinnedMessageBadges(
            pinnedBinding.pinnedMessagePinnedByBadges,
            listOfNotNull(highestPinnedChatRoleBadge(message.pinnedByBadges)),
        )
        renderPinnedMessageBadges(pinnedBinding.pinnedMessageSenderBadges, message.senderBadges)
        renderPinnedMessageListeningBadge()
        pinnedBinding.pinnedMessageMinimize.setImageResource(
            if (minimized) R.drawable.baseline_expand_more_black_24 else R.drawable.ic_expand_less,
        )
        pinnedBinding.pinnedMessageMinimize.contentDescription = getString(
            if (minimized) R.string.pinned_message_expand else R.string.pinned_message_minimize,
        )
        overlay.isVisible = true
        schedulePinnedMessageTimer(message)
    }

    private fun disposePinnedBadgeRequests() {
        pinnedBadgeRequests.forEach(Disposable::dispose)
        pinnedBadgeRequests.clear()
    }

    private fun renderPinnedMessageBadges(container: LinearLayout, badges: List<Badge>) {
        container.removeAllViews()
        badges.forEach { badge ->
            val catalogBadge = synchronized(viewModel.globalBadges) {
                viewModel.globalBadges.firstOrNull { it.setId == badge.setId && it.version == badge.version }
            } ?: synchronized(viewModel.channelBadges) {
                viewModel.channelBadges.firstOrNull { it.setId == badge.setId && it.version == badge.version }
            }
            val url = badge.imageUrl?.takeIf { it.isNotBlank() }
                ?: catalogBadge?.url2x
                ?: catalogBadge?.url1x
            if (url.isNullOrBlank()) return@forEach
            val density = resources.displayMetrics.density
            val image = ImageView(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(
                    (18 * density).toInt(),
                    (18 * density).toInt(),
                ).apply {
                    marginEnd = (3 * density).toInt()
                }
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = badge.title ?: catalogBadge?.title ?: badge.setId
            }
            pinnedBadgeRequests += requireContext().imageLoader.enqueue(
                ImageRequest.Builder(requireContext())
                    .data(url)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(false)
                    .target(image)
                    .build(),
            )
            container.addView(image)
        }
        container.isVisible = container.childCount > 0
    }

    private fun renderPinnedMessageListeningBadge() {
        val seenButton = pinnedMessageBinding?.pinnedMessageSeen ?: return
        val badge = synchronized(viewModel.globalBadges) {
            viewModel.globalBadges.firstOrNull {
                it.setId.equals("no_video", ignoreCase = true) ||
                    it.title.equals("Listening only", ignoreCase = true)
            }
        }
        val url = badge?.url4x
            ?: badge?.url3x
            ?: badge?.url2x
            ?: badge?.url1x
            ?: TWITCH_LISTENING_ONLY_BADGE_URL

        seenButton.isVisible = true
        pinnedBadgeRequests += requireContext().imageLoader.enqueue(
            ImageRequest.Builder(requireContext())
                .data(url)
                .diskCachePolicy(CachePolicy.ENABLED)
                .crossfade(false)
                .target(seenButton)
                .build(),
        )
    }

    private fun showPinnedMessageUserPopout(
        message: PinnedChatMessage,
        pinner: Boolean,
    ) {
        val userId = if (pinner) message.pinnedById else message.senderId
        val userLogin = if (pinner) message.pinnedByLogin else message.senderLogin
        val userName = if (pinner) message.pinnedBy else message.sender ?: message.pinnedBy
        if (userId.isNullOrBlank() && userLogin.isNullOrBlank()) return

        selectedV2Message = null
        selectedPinnedMessage = ChatMessage(
            type = ChatMessage.USER_MESSAGE,
            userId = userId,
            userLogin = userLogin,
            userName = userName,
            message = message.text,
            badges = if (pinner) message.pinnedByBadges else message.senderBadges,
            timestamp = message.sentAt,
        )
        hideChatInputForDialog()
        MessageClickedDialog.newInstance(
            messagingEnabled = messagingEnabled,
            channelId = requireArguments().getString(KEY_CHANNEL_ID),
            channelLogin = requireArguments().getString(KEY_CHANNEL_LOGIN),
        ).show(childFragmentManager, "messageDialog")
    }

    private fun showHappeningNowGiftProfile(gift: HappeningNowGift) {
        if (gift.isAnonymous) return

        val userId = gift.gifterUserId
        val userLogin = gift.gifterLogin
        if (userId.isNullOrBlank() && userLogin.isNullOrBlank()) return

        if (useChatV2) {
            selectedPinnedMessage = null
            selectedV2Message = V2ChatMessage(
                id = ChatMessageId("happening-now-gift:${gift.stableId}"),
                channelId = requireArguments().getString(KEY_CHANNEL_ID).orEmpty(),
                timestampMs = gift.occurredAt,
                user = ChatUser(
                    id = userId,
                    login = userLogin,
                    displayName = gift.gifterDisplayName ?: userLogin,
                    color = null,
                ),
                badges = emptyList(),
                segments = emptyList(),
                kind = ChatMessageKind.SYSTEM,
            )
        } else {
            selectedV2Message = null
            selectedPinnedMessage = ChatMessage(
                type = ChatMessage.USER_MESSAGE,
                userId = userId,
                userLogin = userLogin,
                userName = gift.gifterDisplayName ?: userLogin,
                message = null,
                timestamp = gift.occurredAt,
            )
        }
        hideChatInputForDialog()
        MessageClickedDialog.newInstance(
            messagingEnabled = messagingEnabled,
            channelId = requireArguments().getString(KEY_CHANNEL_ID),
            channelLogin = requireArguments().getString(KEY_CHANNEL_LOGIN),
        ).show(childFragmentManager, "messageDialog")
    }

    private fun schedulePinnedMessageTimer(message: PinnedChatMessage) {
        pinnedMessageTimerJob?.cancel()
        val startsAt = message.startsAt
        val endsAt = message.endsAt
        val progress = pinnedMessageBinding?.pinnedMessageProgress ?: return
        if (startsAt == null || endsAt == null || endsAt <= startsAt) {
            progress.progress = 0
            progress.isGone = true
            return
        }
        val duration = endsAt - startsAt
        pinnedMessageTimerJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive && displayedPinnedMessageId == message.id) {
                val remaining = endsAt - System.currentTimeMillis()
                if (remaining <= 0L) {
                    pinnedMessageBinding?.pinnedMessageOverlay?.isGone = true
                    pinnedMessageBinding?.pinnedMessageProgress?.isGone = true
                    break
                }
                val currentBinding = pinnedMessageBinding ?: break
                currentBinding.pinnedMessageProgress.progress =
                    ((remaining.toDouble() / duration) * 1000.0)
                        .coerceIn(0.0, 1000.0)
                        .toInt()
                currentBinding.pinnedMessageProgress.isVisible = true
                delay(1_000L)
            }
        }
    }

    private fun updatePinnedMessageOverlayWidth() {
        val currentBinding = _binding ?: return
        val pinnedBinding = pinnedMessageBinding ?: return
        val container = currentBinding.chatTopOverlays
        val availableWidth = container.width - container.paddingLeft - container.paddingRight
        if (availableWidth <= 0) return
        val width = availableWidth
        val layoutParams = pinnedBinding.pinnedMessageOverlay.layoutParams ?: return
        if (layoutParams.width != width) {
            pinnedBinding.pinnedMessageOverlay.updateLayoutParams<ViewGroup.LayoutParams> {
                this.width = width
            }
        }
    }

    private fun currentLiveStreamId(): String? =
        resolveCurrentLiveStreamId(viewModel.streamId, requireArguments().getString(KEY_STREAM_ID))

    private fun liveV2Spec(channelId: String, channelLogin: String) = LiveChatSessionSpec(
        channelId = channelId,
        channelLogin = channelLogin,
        streamId = currentLiveStreamId(),
        anonymousMode = requireContext().prefs().getBoolean(C.CHAT_ANONYMOUS_MODE, false),
        legacySupplementalSockets = true,
    )

    private fun applyAnonymousModeChange() {
        val enabled = requireContext().prefs().getBoolean(C.CHAT_ANONYMOUS_MODE, false)
        val changed = anonymousModeActive != enabled
        refreshAnonymousModePresentation()
        if (!changed) return

        viewModel.setAnonymousModeEnabled(enabled)
        val args = arguments ?: return
        val channelId = args.getString(KEY_CHANNEL_ID)
        val channelLogin = args.getString(KEY_CHANNEL_LOGIN)
        if (args.getBoolean(KEY_IS_LIVE) && useChatV2 &&
            !channelId.isNullOrBlank() && !channelLogin.isNullOrBlank()
        ) {
            // The changed session spec selects anonymous IRC while the legacy reward
            // sidecars stay connected to the signed-in account.
            startChatV2Session(channelId, channelLogin)
        }
    }

    private fun refreshAnonymousModePresentation() {
        val currentBinding = _binding ?: return
        val args = arguments
        anonymousModeActive = args?.getBoolean(KEY_IS_LIVE) == true &&
                requireContext().prefs().getBoolean(C.CHAT_ANONYMOUS_MODE, false)
        currentBinding.editText.hint = getString(
            if (anonymousModeActive) R.string.chat_anonymous_mode_hint else R.string.chat_message_hint,
        )
        currentBinding.editText.contentDescription = if (anonymousModeActive) {
            getString(R.string.chat_anonymous_mode_accessibility)
        } else {
            null
        }
    }

    private fun chatV2ActiveSessions(): Flow<com.github.andreyasadchy.xtra.ui.chat.v2.session.ActiveChatSession?> {
        val app = requireContext().applicationContext as XtraApp
        if (parentFragment !is MultiviewFragment) return app.xtraModule.chatSessionManager.active
        return chatV2SessionSlot.activeSession
    }

    private fun ensureMultiviewChatV2Handle(spec: LiveChatSessionSpec): ChatSessionHandle {
        val app = requireContext().applicationContext as XtraApp
        return chatV2SessionSlot.getOrCreate(spec, app.xtraModule.chatSessionManager::createLive)
    }

    /** Requests a process/playback-owned session. Multiview owns an independent handle per tile. */
    private fun startChatV2Session(channelId: String, channelLogin: String) {
        val app = requireContext().applicationContext as XtraApp
        val spec = liveV2Spec(channelId, channelLogin)
        val isMultiview = parentFragment is MultiviewFragment
        val multiviewHandle = if (isMultiview) ensureMultiviewChatV2Handle(spec) else null
        val sessionGeneration = chatV2SessionSlot.generation()
        if (multiviewHandle != null) {
            if (chatV2SessionSlot.isCurrent(multiviewHandle, sessionGeneration)) {
                chatV2SessionSlot.requestStart { error ->
                    Log.e("ChatV2", "Unable to start live v2 chat", error)
                }
            }
        } else {
            app.applicationScope.launch {
                runCatching { app.xtraModule.chatSessionManager.start(spec) }
                    .onFailure { error ->
                        Log.e("ChatV2", "Unable to start live v2 chat", error)
                    }
            }
        }
    }

    override fun initialize() {
        if (requireContext().prefs().isChatEnabled()) {
            val args = requireArguments()
            val channelId = args.getString(KEY_CHANNEL_ID)
            val channelLogin = args.getString(KEY_CHANNEL_LOGIN)
            when (val mode = viewModel.activeChatMode) {
                ChatViewModel.ActiveChatMode.Live -> if (args.getBoolean(KEY_IS_LIVE)) {
                    if (useChatV2 && channelId != null && channelLogin != null) {
                        startChatV2Session(channelId, channelLogin)
                        if (!sharedSessionOnly) {
                            viewModel.startLive(
                                channelId = channelId,
                                channelLogin = channelLogin,
                                streamId = currentLiveStreamId(),
                            )
                        }
                    }
                }
                is ChatViewModel.ActiveChatMode.VideoReplay -> {
                    viewModel.resumeTemporaryReplay(
                        videoId = mode.videoId,
                        createdAt = mode.createdAt,
                        getCurrentPosition = currentPositionProvider(),
                        getCurrentSpeed = currentSpeedProvider(),
                        channelId = args.getString(KEY_CHANNEL_ID),
                        channelLogin = args.getString(KEY_CHANNEL_LOGIN),
                    )
                }
            }
            if (viewModel.activeChatMode is ChatViewModel.ActiveChatMode.Live && !args.getBoolean(KEY_IS_LIVE)) {
                val videoId = args.getString(KEY_VIDEO_ID)
                val startTime = args.getInt(KEY_START_TIME)
                if (videoId != null && startTime != -1) {
                    viewModel.startReplay(
                        channelId = channelId,
                        channelLogin = channelLogin,
                        videoId = videoId,
                        createdAt = args.getString(KEY_CREATED_AT),
                        startTime = startTime,
                        getCurrentPosition = (parentFragment as Media3PlayerFragment)::getCurrentPosition,
                        getCurrentSpeed = (parentFragment as Media3PlayerFragment)::getCurrentSpeed
                    )
                }
            }
            // BaseNetworkFragment may invoke initialize() after this Fragment's onResume()
            // when network state arrives asynchronously. Refresh here as well so the live
            // composer is enabled once the ViewModel has actually entered Live mode.
            if (_binding != null) refreshMessagingEnabled()
        }
    }

    override fun onStart() {
        super.onStart()
        if (hasPendingStreamIdUpdate) {
            val pendingId = pendingStreamIdUpdate
            pendingStreamIdUpdate = null
            hasPendingStreamIdUpdate = false
            applyStreamIdUpdate(pendingId)
        }
    }

    override fun onResume() {
        super.onResume()
        applyChatBackgroundAppearance()
        chatV2Renderer?.refreshStyle(resolveCurrentChatRenderStyle())
        if (chatV2RendererVisible) chatV2Renderer?.setVisible(true)
        val args = requireArguments()
        val channelId = args.getString(KEY_CHANNEL_ID)
        val channelLogin = args.getString(KEY_CHANNEL_LOGIN)
        // A fresh player view waits for validated network before initialize() runs. Start the
        // process-owned v2 session offline as well so its catalog can hydrate the local cache.
        if (!isInitialized && requireContext().prefs().isChatEnabled() &&
            args.getBoolean(KEY_IS_LIVE) && useChatV2 &&
            !channelId.isNullOrBlank() && !channelLogin.isNullOrBlank()
        ) {
            startChatV2Session(channelId, channelLogin)
        }
        when (val mode = viewModel.activeChatMode) {
            ChatViewModel.ActiveChatMode.Live -> if (args.getBoolean(KEY_IS_LIVE)) {
                if (!sharedSessionOnly) viewModel.resumeLive(channelId, channelLogin)
            }
            is ChatViewModel.ActiveChatMode.VideoReplay -> {
                viewModel.resumeTemporaryReplay(
                    videoId = mode.videoId,
                    createdAt = mode.createdAt,
                    getCurrentPosition = currentPositionProvider(),
                    getCurrentSpeed = currentSpeedProvider(),
                    channelId = channelId,
                    channelLogin = channelLogin,
                )
            }
        }
        if (viewModel.activeChatMode is ChatViewModel.ActiveChatMode.Live && !args.getBoolean(KEY_IS_LIVE)) {
            viewModel.resumeReplay(
                channelId = channelId,
                channelLogin = channelLogin,
                chatUrl = args.getString(KEY_CHAT_URL),
                videoId = args.getString(KEY_VIDEO_ID),
                createdAt = args.getString(KEY_CREATED_AT),
                startTime = args.getInt(KEY_START_TIME),
                getCurrentPosition = (parentFragment as Media3PlayerFragment)::getCurrentPosition,
                getCurrentSpeed = (parentFragment as Media3PlayerFragment)::getCurrentSpeed
            )
        }
        refreshMessagingEnabled()
    }

    private fun currentPositionProvider(): () -> Long? = {
        when (val parent = parentFragment) {
            is Media3PlayerFragment -> parent.getCurrentPosition()
            else -> null
        }
    }

    private fun currentSpeedProvider(): () -> Float? = {
        when (val parent = parentFragment) {
            is Media3PlayerFragment -> parent.getCurrentSpeed()
            else -> null
        }
    }

    private var pipMode = false

    private fun resolveCurrentChatRenderStyle() = resolveChatRenderStyle(
        requireContext(), pipMode, _binding?.recyclerView?.width ?: 0,
    )

    fun isActive(): Boolean? {
        if (useChatV2) {
            val app = requireContext().applicationContext as XtraApp
            if (parentFragment is MultiviewFragment) {
                return chatV2SessionSlot.current()?.active?.let { active ->
                    active.spec.channelId == requireArguments().getString(KEY_CHANNEL_ID) && active.session.isActive
                }
            }
            return app.xtraModule.chatSessionManager.active.value?.let { active ->
                active.spec.channelId == requireArguments().getString(KEY_CHANNEL_ID) && active.session.isActive
            }
        }
        return viewModel.isActive()
    }

    fun disconnect() {
        if (useChatV2) {
            val app = context?.applicationContext as? XtraApp ?: return
            if (parentFragment is MultiviewFragment) {
                val handle = chatV2SessionSlot.current()
                if (handle != null) {
                    chatV2SessionSlot.requestStop()
                }
                viewModel.stopLiveChat()
                return
            }
            val channelIdArg = arguments?.getString(KEY_CHANNEL_ID)
            val active = app.xtraModule.chatSessionManager.active.value
                ?.takeIf { it.spec.channelId == channelIdArg }
            active?.let { matching ->
                app.applicationScope.launch {
                    app.xtraModule.chatSessionManager.stop(matching.key)
                    // v2 owns message ingress, but this ViewModel still owns ancillary live
                    // features during the migration. Stop those only when playback explicitly
                    // closes; Fragment/view disappearance must not reach this branch.
                    viewModel.stopLiveChat()
                }
            }
        } else {
            viewModel.disconnect()
        }
    }

    override fun onPause() {
        // PiP stays visible while the activity is paused; stopping the renderer also stops timeline
        // collection and drops asset handles still needed by the visible chat.
        val chatRemainsVisibleInPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            requireActivity().isInPictureInPictureMode && chatV2RendererVisible
        if (!chatRemainsVisibleInPip) chatV2Renderer?.setVisible(false)
        super.onPause()
    }

    /**
     * Read-only compact presentation for the picture-in-picture window: message list only, with a
     * smaller style. Clearing it restores the normal chat untouched.
     */
    fun setPipMode(enabled: Boolean) {
        if (pipMode == enabled) return
        pipMode = enabled
        applyPipChrome()
        if (context == null) return
        chatV2Renderer?.refreshStyle(resolveCurrentChatRenderStyle())
        if (enabled) chatV2Renderer?.jumpToNewest()
    }

    /** Only the v2 renderer has a compact style and tail follow, so PiP chat needs it. */
    fun supportsPipMode() = chatV2Renderer != null

    private fun applyPipChrome() {
        _binding?.let {
            it.chatContentColumn.firstChildOnly = pipMode
            it.chatViewportFrame.firstChildOnly = pipMode
        }
    }

    fun setV2RendererVisible(visible: Boolean) {
        chatV2RendererVisible = visible
        chatV2Renderer?.setVisible(visible)
    }

    fun reconnect() {
        val channelLogin = requireArguments().getString(KEY_CHANNEL_LOGIN)
        val activeMode = viewModel.activeChatMode
        if (activeMode is ChatViewModel.ActiveChatMode.VideoReplay) {
            viewModel.resumeTemporaryReplay(
                videoId = activeMode.videoId,
                createdAt = activeMode.createdAt,
                getCurrentPosition = currentPositionProvider(),
                getCurrentSpeed = currentSpeedProvider(),
                channelId = requireArguments().getString(KEY_CHANNEL_ID),
                channelLogin = channelLogin,
            )
            viewModel.autoReconnect = true
            return
        }
        if (channelLogin != null) {
            if (useChatV2) {
                requireArguments().getString(KEY_CHANNEL_ID)?.let { channelId ->
                    startChatV2Session(channelId, channelLogin)
                    if (!sharedSessionOnly) {
                        viewModel.startLive(
                            channelId = channelId,
                            channelLogin = channelLogin,
                            streamId = currentLiveStreamId(),
                        )
                    }
                }
            }
        }
        viewModel.autoReconnect = true
    }

    fun reloadEmotes() {
        if (useChatV2) {
            val app = requireContext().applicationContext as XtraApp
            if (parentFragment is MultiviewFragment) {
                chatV2SessionSlot.current()?.active?.catalog?.refresh(force = true)
            } else {
                app.xtraModule.chatSessionManager.active.value?.catalog?.refresh(force = true)
            }
        } else if (!requireArguments().getBoolean(KEY_IS_LIVE)) {
            viewModel.reloadEmotes(
                requireArguments().getString(KEY_CHANNEL_ID),
                requireArguments().getString(KEY_CHANNEL_LOGIN)
            )
        }
    }

    fun startReplayChatLoad() {
        viewModel.startReplayChatLoad()
    }

    fun updatePosition(position: Long) {
        viewModel.updatePosition(position)
    }

    fun updateSpeed(speed: Float) {
        viewModel.updateSpeed(speed)
    }

    fun updateStreamId(id: String?) {
        if (!isAdded) {
            pendingStreamIdUpdate = id
            hasPendingStreamIdUpdate = true
            return
        }
        applyStreamIdUpdate(id)
    }

    private fun applyStreamIdUpdate(id: String?) {
        val previous = (viewModel.streamId ?: arguments?.getString(KEY_STREAM_ID))?.takeIf(String::isNotBlank)
        viewModel.streamId = id
        val next = id?.takeIf(String::isNotBlank)
        if (useChatV2 && next != null && next != previous) {
            val app = context?.applicationContext as? XtraApp ?: return
            val catalog = if (parentFragment is MultiviewFragment) {
                chatV2SessionSlot.current()?.active?.catalog
            } else {
                app.xtraModule.chatSessionManager.active.value?.catalog
            }
            catalog?.refreshChannel(force = true)
        }
    }

    fun enterVideoReplay(videoId: String, createdAt: String?, positionMs: Long) {
        val args = requireArguments()
        val alreadyInReplay = !shouldCaptureReplayComposerState(viewModel.activeChatMode)
        _binding?.let {
            if (!alreadyInReplay) {
                messageViewWasVisibleBeforeReplay = it.messageView.isVisible
            }
            it.messageView.isVisible = false
            it.editText.clearFocus()
            toggleEmoteMenu(false)
            messagingEnabled = false
            updateComposerButtons()
        }
        viewModel.enterVideoReplay(
            videoId = videoId,
            createdAt = createdAt,
            getCurrentPosition = currentPositionProvider(),
            getCurrentSpeed = currentSpeedProvider(),
            channelId = args.getString(KEY_CHANNEL_ID),
            channelLogin = args.getString(KEY_CHANNEL_LOGIN),
        )
        viewModel.updatePosition(positionMs)
    }

    fun returnToLiveChat() {
        val args = requireArguments()
        viewModel.returnToLiveChat(
            channelId = args.getString(KEY_CHANNEL_ID),
            channelLogin = args.getString(KEY_CHANNEL_LOGIN),
            streamId = currentLiveStreamId(),
        )
        if (useChatV2) {
            val channelId = args.getString(KEY_CHANNEL_ID)
            val channelLogin = args.getString(KEY_CHANNEL_LOGIN)
            if (!channelId.isNullOrBlank() && !channelLogin.isNullOrBlank()) {
                startChatV2Session(channelId, channelLogin)
            }
        }
        _binding?.let {
            messageViewWasVisibleBeforeReplay?.let { wasVisible -> it.messageView.isVisible = wasVisible }
            messageViewWasVisibleBeforeReplay = null
            refreshMessagingEnabled()
        }
    }

    fun getTranslateAllMessages(): Boolean {
        return viewModel.translateAllMessages.value == true
    }

    fun saveTranslatedChannel(channelId: String) {
        viewModel.translateAllMessages.value = true
        viewModel.saveTranslatedChannel(channelId)
    }

    fun deleteTranslatedChannel(channelId: String) {
        viewModel.translateAllMessages.value = false
        viewModel.deleteTranslatedChannel(channelId)
    }

    fun emoteMenuIsVisible() = _binding?.emoteMenu?.isVisible == true

    private fun captureChatComposerDraft(): ChatComposerDraft? {
        val editText = _binding?.editText ?: return null
        val text = editText.text.toString()
        return ChatComposerDraft(
            text = text,
            selectionStart = editText.selectionStart.takeIf { it >= 0 } ?: text.length,
            selectionEnd = editText.selectionEnd.takeIf { it >= 0 } ?: text.length,
        )
    }

    private fun restoreChatComposerDraft(draft: ChatComposerDraft?) {
        val editText = _binding?.editText ?: return
        draft ?: return
        if (editText.text.toString() != draft.text) {
            editText.setText(draft.text)
        }
        val start = draft.selectionStart.coerceIn(0, editText.length())
        val end = draft.selectionEnd.coerceIn(0, editText.length())
        if (editText.selectionStart != start || editText.selectionEnd != end) {
            editText.setSelection(start, end)
        }
    }

    private fun toggleChatIdentityPopup() {
        if (chatIdentityPopup?.isShowing == true) {
            pendingChatIdentityDraft = null
            chatIdentityPopup?.dismiss()
            return
        }
        val args = requireArguments()
        val channelId = args.getString(KEY_CHANNEL_ID) ?: return
        val channelLogin = args.getString(KEY_CHANNEL_LOGIN) ?: return
        val channelName = args.getString(KEY_CHANNEL_NAME)?.takeIf { it.isNotBlank() } ?: channelLogin
        val draft = pendingChatIdentityDraft ?: captureChatComposerDraft()
        pendingChatIdentityDraft = null
        activeChatIdentityDraft = draft
        toggleEmoteMenu(false)
        binding.editText.dismissDropDown()
        restoreChatComposerDraft(draft)
        chatIdentityPopup = ChatIdentityPopup(
            context = requireContext(),
            rootView = binding.root,
            anchor = binding.chatIdentity,
            lifecycleOwner = viewLifecycleOwner,
            viewModel = viewModel,
            channelDisplayName = channelName,
            channelId = channelId,
            channelLogin = channelLogin,
            onDismissed = {
                chatIdentityPopup = null
                restoreChatComposerDraft(activeChatIdentityDraft)
                activeChatIdentityDraft = null
                updateRecommendationInput()
                updateRecommendationVisibility()
                refreshBackPressedCallback()
            },
        ).also { it.show() }
        restoreChatComposerDraft(draft)
        updateRecommendationVisibility()
        refreshBackPressedCallback()
    }

    private fun dismissChatIdentityPopup(): Boolean {
        val popup = chatIdentityPopup ?: return false
        if (!popup.isShowing) return false
        popup.dismiss()
        return true
    }

    private fun updateChatIdentityTrigger(state: ChatIdentityState) {
        val icon = _binding?.chatIdentity ?: return
        val badge = resolveChatIdentityTriggerBadge(
            state = state,
            cachedBadge = viewModel.cachedChatIdentityBadge(state.loadedChannelId, state.loadedViewerId),
        )
        if (badge?.imageUrl.isNullOrBlank()) {
            chatIdentityBadgeRequest?.dispose()
            chatIdentityBadgeRequest = null
            chatIdentityBadgeUrl = null
            icon.setImageResource(R.drawable.ic_chat_identity)
            icon.imageTintList = ColorStateList.valueOf(
                com.google.android.material.color.MaterialColors.getColor(
                    icon,
                    androidx.appcompat.R.attr.colorControlNormal,
                ),
            )
            return
        }
        val url = badge.imageUrl
        if (chatIdentityBadgeUrl == url) return
        chatIdentityBadgeRequest?.dispose()
        chatIdentityBadgeRequest = null
        chatIdentityBadgeUrl = url
        icon.imageTintList = null
        val memoryCacheKey = "xtra:chat-identity-badge:$url"
        if (restoreDecodedMemoryImage(memoryCacheKey, icon) ||
            restoreChatIdentityBadgeDrawable(memoryCacheKey, icon)
        ) return
        chatIdentityBadgeRequest = requireContext().imageLoader.enqueue(
            ImageRequest.Builder(requireContext())
                .data(url)
                .memoryCacheKey(memoryCacheKey)
                .diskCachePolicy(CachePolicy.ENABLED)
                .crossfade(false)
                .target(
                    ChatIdentityBadgeImageTarget(
                        imageView = icon,
                        cacheKey = memoryCacheKey,
                        isCurrent = { chatIdentityBadgeUrl == url },
                    ),
                )
                .build(),
        )
    }

    private fun refreshBackPressedCallback() {
        val enabled = _binding?.emoteMenu?.isVisible == true || chatIdentityPopup?.isShowing == true
        if (enabled && !backPressedCallbackAdded) {
            requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backPressedCallback)
            backPressedCallbackAdded = true
        } else if (!enabled && backPressedCallbackAdded) {
            backPressedCallback.remove()
            backPressedCallbackAdded = false
        }
    }

    private fun notifyHostEmoteMenuVisibility(visible: Boolean) {
        (parentFragment as? Media3PlayerFragment)?.onChatEmoteMenuVisibilityChanged(visible)
        (parentFragment as? MultiviewFragment)?.onChatEmoteMenuVisibilityChanged(visible)
    }

    fun toggleEmoteMenu(enable: Boolean) {
        if (enable) {
            binding.emoteMenu.visibility = View.VISIBLE
            notifyHostEmoteMenuVisibility(true)
            binding.emoteMenu.post { updateEmotePickerHeight() }
        } else {
            binding.emoteMenu.visibility = View.GONE
            notifyHostEmoteMenuVisibility(false)
        }
        updateSpamEmoteVisibility()
        refreshBackPressedCallback()
    }

    fun toggleBackPressedCallback(enable: Boolean) {
        if (!enable && chatIdentityPopup?.isShowing != true) {
            backPressedCallback.remove()
            backPressedCallbackAdded = false
        } else {
            refreshBackPressedCallback()
        }
    }

    fun appendEmote(emote: Emote) {
        binding.editText.text.append(emote.name).append(' ')
    }

    fun appendEmoji(emoji: EmojiPickerItem) {
        val current = binding.editText
        val start = min(current.selectionStart, current.selectionEnd).coerceIn(0, current.length())
        val end = max(current.selectionStart, current.selectionEnd).coerceIn(start, current.length())
        val prefix = current.text.substring(0, start)
        val suffix = current.text.substring(end)
        val insertion = buildString {
            if (prefix.lastOrNull()?.isWhitespace() == false) append(' ')
            append(emoji.alias)
            if (suffix.firstOrNull()?.isWhitespace() != true) append(' ')
        }
        current.text.replace(start, end, insertion)
        current.setSelection((start + insertion.length).coerceIn(0, current.length()))
    }

    private fun toggleRecommendationFavorite(recommendation: EmoteRecommendation) {
        val emoji = recommendation.emoji
        if (emoji != null) {
            val added = viewModel.toggleFavorite(emoji)
            Snackbar.make(
                binding.root,
                getString(
                    if (added) R.string.added_emoji_to_favorites else R.string.removed_emoji_from_favorites,
                    emoji.alias,
                ),
                Snackbar.LENGTH_SHORT,
            ).show()
            return
        }

        val emote = recommendation.emote
        if (viewModel.isFavorite(emote)) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.remove_emote_from_favorites)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.remove_emote_from_favorites) { _, _ ->
                    if (viewModel.removeFavorite(emote) != null) {
                        Snackbar.make(
                            binding.root,
                            getString(R.string.removed_emote_from_favorites, emote.name),
                            Snackbar.LENGTH_SHORT,
                        ).show()
                    }
                }
                .show()
            return
        }

        val added = viewModel.toggleFavorite(emote) ?: return
        Snackbar.make(
            binding.root,
            getString(
                if (added) R.string.added_emote_to_favorites else R.string.removed_emote_from_favorites,
                emote.name,
            ),
            Snackbar.LENGTH_SHORT,
        ).show()
    }

    private fun insertRecommendedEmote(recommendation: EmoteRecommendation) {
        val current = binding.editText
        val replacementText = recommendation.emoji?.alias ?: recommendation.emote.name
        val prefix = EmojiPickerCatalog.findAliasPrefixAtCursor(current.text, current.selectionStart)
        val token = ChatInputToken.aroundCursor(current.text, current.selectionStart)
        if (prefix == null && (recommendation.emoji != null || token?.text?.contains(':') == true)) return
        val replacement = prefix?.let {
            ChatInputToken.replaceRange(
                text = current.text,
                start = it.start,
                end = it.end,
                replacement = replacementText,
                cursor = current.selectionStart,
            )
        } ?: ChatInputToken.replace(
            text = current.text,
            cursor = current.selectionStart,
            replacement = replacementText,
        ) ?: return
        current.setText(replacement.text)
        current.setSelection(replacement.cursor.coerceIn(0, current.length()))
        updateRecommendationInput()
    }

    private fun insertRecommendedUsername(recommendation: UsernameRecommendation) {
        val current = binding.editText
        val token = ChatInputToken.aroundCursor(current.text, current.selectionStart)
            ?.takeIf { it.text.startsWith("@") }
            ?: return
        val replacement = ChatInputToken.replaceRange(
            text = current.text,
            start = token.start,
            end = token.end,
            replacement = "@${recommendation.user.login}",
            cursor = current.selectionStart,
        ) ?: return
        current.setText(replacement.text)
        current.setSelection(replacement.cursor.coerceIn(0, current.length()))
        updateRecommendationInput()
    }

    private fun updateCommandRecommendations() {
        val currentBinding = _binding ?: return
        val input = currentBinding.editText.text
        val token = ChatInputToken.aroundCursor(input, currentBinding.editText.selectionStart)
        val commandToken = token?.takeIf { it.start == 0 && it.text.startsWith('/') }
        currentBinding.editText.suppressAutocomplete = commandToken != null
        if (commandToken != null) currentBinding.editText.dismissDropDown()
        val recommendations = commandToken?.let {
            val args = requireArguments()
            ChatCommandCatalog.suggestions(
                it.text,
                viewModel.hasCurrentModeratorRole(
                    channelId = args.getString(KEY_CHANNEL_ID),
                    channelLogin = args.getString(KEY_CHANNEL_LOGIN),
                    moderationAllowed = canModerateCurrentChat(),
                ),
            )
        }.orEmpty()
        currentCommandRecommendations = recommendations
        commandRecommendationAdapter?.submitList(recommendations)
        updateRecommendationVisibility()
    }

    private fun insertRecommendedCommand(command: ChatCommandDescriptor) {
        val current = binding.editText
        val token = ChatInputToken.aroundCursor(current.text, current.selectionStart)
            ?.takeIf { it.start == 0 && it.text.startsWith('/') }
            ?: return
        val replacement = ChatInputToken.replaceRange(
            text = current.text,
            start = token.start,
            end = token.end,
            replacement = command.name,
            cursor = current.selectionStart,
        ) ?: return
        current.setText(replacement.text)
        current.setSelection(replacement.cursor.coerceIn(0, current.length()))
        updateCommandRecommendations()
    }

    private fun canModerateCurrentChat(): Boolean =
        requireArguments().getBoolean(KEY_IS_LIVE) &&
            viewModel.activeChatMode is ChatViewModel.ActiveChatMode.Live &&
            messagingEnabled

    private fun showChatCommandHelp() {
        val body = SpannableStringBuilder()
        fun appendSection(title: String) {
            if (body.isNotEmpty()) body.append('\n')
            val start = body.length
            body.append(title).append('\n')
            body.setSpan(StyleSpan(Typeface.BOLD), start, body.length - 1, 0)
        }
        fun appendCommand(command: ChatCommandDescriptor) {
            body.append(command.usage).append('\n')
            body.append("  ").append(getString(command.descriptionResource)).append('\n')
        }

        appendSection(getString(R.string.chat_command_help_available_heading))
        ChatCommandCatalog.executable.forEach(::appendCommand)
        appendSection(getString(R.string.chat_command_help_moderation_heading))
        ChatCommandCatalog.moderator.forEach(::appendCommand)
        body.append('\n').append(getString(R.string.chat_command_help_unavailable_note))

        requireContext().getAlertDialogBuilder()
            .setTitle(R.string.chat_command_help_title)
            .setMessage(body)
            .setPositiveButton(R.string.chat_command_help_close, null)
            .show()
    }

    private fun ensureUserRecommendationAdapter() {
        if (userRecommendationAdapter != null) return
        val currentBinding = _binding ?: return
        userRecommendationAdapter = ChatUserRecommendationAdapter(
            clickListener = ::insertRecommendedUsername,
        )
        currentBinding.userRecommendationStrip.layoutManager = LinearLayoutManager(
            requireContext(),
            LinearLayoutManager.HORIZONTAL,
            false,
        )
        currentBinding.userRecommendationStrip.adapter = userRecommendationAdapter
    }

    private fun updateRecommendationInput() {
        if (!emoteRecommendationsEnabled && !usernameRecommendationsEnabled) return
        val current = _binding?.editText ?: return
        recommendationInput.value = RecommendationInput(
            text = current.text.toString(),
            cursor = current.selectionStart.coerceAtLeast(0),
        )
    }

    private fun updateRecommendationVisibility() {
        val currentBinding = _binding ?: return
        val visible = messagingEnabled && currentBinding.messageView.isVisible &&
                chatIdentityPopup?.isShowing != true
        val emoteAutocompleteActive = emoteAutocompleteEnabled &&
                ChatInputToken.aroundCursor(
                    currentBinding.editText.text,
                    currentBinding.editText.selectionStart.coerceAtLeast(0),
                )?.text?.startsWith(":") == true
        val showCommandRecommendations = !emoteAutocompleteActive &&
                currentCommandRecommendations.isNotEmpty() && visible
        val showUserRecommendations = !emoteAutocompleteActive && !showCommandRecommendations &&
                usernameRecommendationsEnabled &&
                currentUserRecommendations.isNotEmpty() &&
                visible
        currentBinding.commandRecommendationStrip.isVisible = showCommandRecommendations
        currentBinding.userRecommendationStrip.isVisible = showUserRecommendations
        currentBinding.recommendationStrip.isVisible = !showCommandRecommendations &&
                !showUserRecommendations &&
                !emoteAutocompleteActive &&
                emoteRecommendationsEnabled &&
                currentRecommendations.isNotEmpty() &&
                visible
        updateSpamEmoteVisibility()
    }

    private fun resetMessageComposerAction() {
        replyComposerState = null
        with(binding) {
            replyView.visibility = View.GONE
            send.setOnClickListener { sendMessage() }
            editText.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_ENTER) {
                    val sent = sendMessage()
                    sent || viewModel.isSlowModeBlocked()
                } else {
                    false
                }
            }
            editText.setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_SEND ||
                    event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                ) {
                    val sent = sendMessage()
                    sent || viewModel.isSlowModeBlocked()
                } else {
                    false
                }
            }
        }
    }

    private fun updateComposerButtons() {
        if (_binding == null) return
        val hasText = binding.editText.text.isNotBlank()
        val canShareWithoutMessage = composerOverlayState is ComposerOverlayState.StreakShare
        val blockedBySlowMode = composerOverlayState == null && viewModel.isSlowModeBlocked()
        binding.send.isVisible = !anonymousModeActive && !composerSubmissionInProgress && (hasText || canShareWithoutMessage)
        binding.send.isEnabled = !anonymousModeActive && !blockedBySlowMode
        binding.clear.isVisible = !anonymousModeActive && !composerSubmissionInProgress && hasText
        updateRecommendationVisibility()
    }

    private fun refreshMessagingEnabled() {
        val args = arguments ?: return
        refreshAnonymousModePresentation()
        val accountLogin = requireContext().tokenPrefs().getString(C.USERNAME, null)
        val isLoggedIn = !accountLogin.isNullOrBlank() &&
                (!TwitchApiHelper.getGQLHeaders(requireContext(), true)[C.HEADER_TOKEN].isNullOrBlank() ||
                        !TwitchApiHelper.getHelixHeaders(requireContext())[C.HEADER_TOKEN].isNullOrBlank())
        messagingEnabled = args.getBoolean(KEY_IS_LIVE) &&
                viewModel.activeChatMode is ChatViewModel.ActiveChatMode.Live &&
                isLoggedIn
        binding.messageView.isVisible = shouldShowChatComposer(
            chatAvailable = args.getBoolean(KEY_IS_LIVE) &&
                    viewModel.activeChatMode is ChatViewModel.ActiveChatMode.Live,
            isSlidingPlayerLayout = isInSlidingPlayerLayout(binding.root),
            chatBarVisible = requireContext().prefs().getBoolean(C.KEY_CHAT_BAR_VISIBLE, true),
        )
        binding.editText.isEnabled = messagingEnabled && !anonymousModeActive && !composerSubmissionInProgress
        binding.emotes.isEnabled = !anonymousModeActive
        updateComposerButtons()
        updateRecommendationVisibility()
        updateSpamEmoteVisibility()
        updateSlowModeIndicator(viewModel.slowModeState.value)
    }

    private fun isInSlidingPlayerLayout(root: View): Boolean =
        (root.parent?.parent?.parent?.parent as? View)?.id == R.id.slidingLayout

    private fun updateSlowModeIndicator(state: SlowModeState) {
        if (_binding == null) return
        val indicator = binding.slowModeIndicator
        val becameReady = lastSlowModeUiState.coolingDown && state.enabled && !state.coolingDown
        val shouldShow = messagingEnabled && binding.messageView.isVisible && state.enabled && state.blocked
        if (!shouldShow) {
            indicator.animate().cancel()
            indicator.alpha = 1f
            if (becameReady && indicator.isVisible) {
                @Suppress("DEPRECATION")
                indicator.announceForAccessibility(getString(R.string.chat_slow_mode_ready))
            }
            indicator.isVisible = false
            lastSlowModeUiState = state
            return
        }

        val nextText = getString(R.string.chat_slow_mode_remaining, state.remainingSeconds)
        if (indicator.isVisible && indicator.text != nextText) {
            indicator.animate().cancel()
            indicator.animate()
                .alpha(0.72f)
                .setDuration(80L)
                .withEndAction {
                    indicator.text = nextText
                    indicator.animate().alpha(1f).setDuration(120L).start()
                }
                .start()
        } else {
            indicator.animate().cancel()
            indicator.alpha = 1f
            indicator.text = nextText
        }

        val contentDescription = getString(
            R.string.chat_slow_mode_accessibility,
            state.intervalSeconds ?: 0,
        )
        if (indicator.contentDescription != contentDescription) {
            indicator.contentDescription = contentDescription
        }
        indicator.isVisible = true
        lastSlowModeUiState = state
    }

    private fun updateChannelPointsActivity(state: ChannelPointsActivityState) {
        if (_binding == null) return
        val foregroundDefault = MaterialColors.getColor(
            binding.channelPoints,
            androidx.appcompat.R.attr.colorControlNormal,
        )
        val (background, foreground, description, alpha) = when {
            state.poll != null -> {
                val remaining = state.pollSeconds?.takeIf { it > 0 }?.let {
                    DateUtils.formatElapsedTime(it.toLong())
                } ?: getString(R.string.channel_points_activity_unknown_time)
                ActivityVisualState(
                    background = MaterialColors.getColor(
                        binding.channelPoints,
                        com.google.android.material.R.attr.colorPrimaryContainer,
                    ),
                    foreground = MaterialColors.getColor(
                        binding.channelPoints,
                        com.google.android.material.R.attr.colorOnPrimaryContainer,
                    ),
                    description = getString(R.string.channel_points_activity_poll, remaining),
                    alpha = 1f,
                )
            }
            state.prediction != null && PredictionState.isBettingOpen(state.prediction) -> {
                val remaining = state.predictionSeconds?.takeIf { it > 0 }?.let {
                    DateUtils.formatElapsedTime(it.toLong())
                } ?: getString(R.string.channel_points_activity_unknown_time)
                ActivityVisualState(
                    background = MaterialColors.getColor(
                        binding.channelPoints,
                        com.google.android.material.R.attr.colorSecondaryContainer,
                    ),
                    foreground = MaterialColors.getColor(
                        binding.channelPoints,
                        com.google.android.material.R.attr.colorOnSecondaryContainer,
                    ),
                    description = getString(R.string.channel_points_activity_prediction_open, remaining),
                    alpha = 1f,
                )
            }
            state.prediction != null && PredictionState.isOngoing(state.prediction) -> ActivityVisualState(
                background = MaterialColors.getColor(
                    binding.channelPoints,
                    com.google.android.material.R.attr.colorSurfaceVariant,
                ),
                foreground = MaterialColors.getColor(
                    binding.channelPoints,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                ),
                description = getString(R.string.channel_points_activity_prediction_locked),
                alpha = 0.8f,
            )
            else -> ActivityVisualState(
                background = null,
                foreground = foregroundDefault,
                description = getString(R.string.channel_points),
                alpha = 1f,
            )
        }
        binding.channelPoints.backgroundTintList = background?.let(ColorStateList::valueOf)
        channelPointsIconForeground = foreground
        updateChannelPointsIconTint()
        binding.channelPointsIcon.alpha = alpha
        binding.channelPointsText.setTextColor(foreground)
        val accessibilityDescription = if (background == null) {
            channelPointsAccessibilityLabel ?: description
        } else {
            listOfNotNull(channelPointsAccessibilityLabel, description).joinToString(". ")
        }
        binding.channelPoints.contentDescription = accessibilityDescription
        ViewCompat.setStateDescription(binding.channelPoints, accessibilityDescription)
    }

    private data class ChannelPointsActivityState(
        val poll: Poll?,
        val pollSeconds: Int?,
        val prediction: Prediction?,
        val predictionSeconds: Int?,
    )

    private data class HappeningNowActivityState(
        val prediction: Prediction?,
        val poll: Poll?,
        val canBetPrediction: Boolean,
        val canVotePoll: Boolean,
    )

    private data class ActivityVisualState(
        val background: Int?,
        val foreground: Int,
        val description: String,
        val alpha: Float,
    )

    private fun updateComposerDensity() {
        if (_binding == null || binding.messageView.width <= 0) return
        val compactWidth = (320 * resources.displayMetrics.density).toInt()
        val compact = binding.messageView.width < compactWidth
        val controlSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            if (compact) 40f else 48f,
            resources.displayMetrics,
        ).toInt()
        // This method is called from a layout-change listener. Reassigning identical params
        // here schedules another layout pass and can create a permanent invalidation loop.
        listOf(binding.chatIdentity, binding.clear, binding.emotes, binding.send).forEach { control ->
            val params = control.layoutParams as? LinearLayout.LayoutParams
            if (params != null) {
                var paramsChanged = false
                if (params.width != controlSize) {
                    params.width = controlSize
                    paramsChanged = true
                }
                if (params.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                    params.height = ViewGroup.LayoutParams.MATCH_PARENT
                    paramsChanged = true
                }
                if (paramsChanged) control.layoutParams = params
            }
            if (control.minimumWidth != controlSize) control.minimumWidth = controlSize
        }
        val channelPointsTextVisible = binding.channelPoints.isVisible && !compact
        if (binding.channelPointsText.isVisible != channelPointsTextVisible) {
            binding.channelPointsText.isVisible = channelPointsTextVisible
        }
        val channelPointsWidth = if (compact) controlSize else ViewGroup.LayoutParams.WRAP_CONTENT
        val channelPointsParams = binding.channelPoints.layoutParams as? LinearLayout.LayoutParams
        if (channelPointsParams != null) {
            var paramsChanged = false
            if (channelPointsParams.width != channelPointsWidth) {
                channelPointsParams.width = channelPointsWidth
                paramsChanged = true
            }
            if (channelPointsParams.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                channelPointsParams.height = ViewGroup.LayoutParams.MATCH_PARENT
                paramsChanged = true
            }
            if (paramsChanged) binding.channelPoints.layoutParams = channelPointsParams
        }
        if (binding.channelPoints.minimumWidth != controlSize) {
            binding.channelPoints.minimumWidth = controlSize
        }
    }

    private fun setupEmotePickerSizing() {
        listOf(
            binding.root,
            binding.chatContentColumn,
            binding.emoteMenu,
            binding.tabLayout,
            binding.viewPager,
            binding.compactTabLayout,
            binding.messageView,
            binding.replyView,
            binding.channelPointRewardOverlay,
        ).forEach { view ->
            view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                updateEmotePickerHeight()
            }
        }
    }

    private fun updateEmotePickerHeight() {
        val currentBinding = _binding ?: return
        if (!currentBinding.emoteMenu.isVisible) return

        val contentColumn = currentBinding.chatContentColumn
        val pickerTabLayout = if (currentBinding.compactTabLayout.isVisible) {
            currentBinding.compactTabLayout
        } else {
            currentBinding.tabLayout
        }
        val tabHeight = pickerTabLayout.measuredHeight
        if (contentColumn.measuredHeight <= 0 || tabHeight <= 0) return

        val historyContainer = currentBinding.recyclerView.parent as? View
        var fixedContentHeight = contentColumn.paddingTop + contentColumn.paddingBottom
        for (index in 0 until contentColumn.childCount) {
            val child = contentColumn.getChildAt(index)
            val childMargins = verticalMargins(child)
            if (child === currentBinding.emoteMenu) continue
            if (child === historyContainer) {
                // The history area has a weight and can shrink, but its margins cannot.
                fixedContentHeight += childMargins
                continue
            }
            if (child.visibility != View.GONE) {
                fixedContentHeight += child.measuredHeight + childMargins
            }
        }

        val pickerMargins = verticalMargins(currentBinding.emoteMenu) +
            verticalMargins(pickerTabLayout) +
            verticalMargins(currentBinding.viewPager)
        val minChatHeight = effectiveEmotePickerMinChatHeight(
            hostHeight = contentColumn.measuredHeight,
            fixedContentHeight = fixedContentHeight,
            tabHeight = tabHeight,
            pickerMargins = pickerMargins,
            desiredMinChatHeight = resources.getDimensionPixelSize(R.dimen.emote_picker_min_chat_height),
        )
        val targetHeight = calculateEmotePickerPagerHeight(
            hostHeight = contentColumn.measuredHeight,
            fixedContentHeight = fixedContentHeight,
            tabHeight = tabHeight,
            pickerMargins = pickerMargins,
            maxHeight = resources.getDimensionPixelSize(R.dimen.emote_picker_max_height),
            minChatHeight = minChatHeight,
        )
        if (currentBinding.viewPager.layoutParams.height != targetHeight) {
            currentBinding.viewPager.updateLayoutParams<ViewGroup.LayoutParams> {
                height = targetHeight
            }
        }
    }

    private fun verticalMargins(view: View): Int {
        return (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let { params ->
            params.topMargin + params.bottomMargin
        } ?: 0
    }

    private fun showComposerOverlay(state: ComposerOverlayState) {
        if (composerSubmissionInProgress) return
        if (composerOverlayState == null) {
            val restoreState = ComposerRestoreState(
                text = binding.editText.text.toString(),
                selection = binding.editText.selectionStart.takeIf { it >= 0 },
                reply = replyComposerState,
            )
            overlayStateStore.open(state, restoreState)
        } else if (overlayStateStore.active == null) {
            overlayStateStore.open(
                overlay = state,
                restoreState = ComposerRestoreState("", null, null),
            )
        }
        composerOverlayState = state
        pendingComposerText = null
        renderComposerOverlay(state)
    }

    private fun renderComposerOverlay(state: ComposerOverlayState) {
        with(binding) {
            resetMessageComposerAction()
            toggleEmoteMenu(false)
            messageView.isVisible = true
            editText.text.clear()
            channelPointRewardOverlay.isVisible = true
            when (state) {
                is ComposerOverlayState.Reward -> {
                    channelPointRewardTitle.text = state.reward.title
                    channelPointRewardSubtitle.text = state.reward.prompt
                        ?.takeIf { it.isNotBlank() }
                        ?: getString(R.string.channel_points_reward_message_overlay)
                    updateComposerOverlayIcon(state.reward.imageUrl, R.drawable.ic_channel_points_default)
                }
                is ComposerOverlayState.StreakShare -> {
                    channelPointRewardTitle.text = getString(
                        R.string.channel_points_streak_milestone,
                        state.streak.nextMilestone ?: state.streak.streakCount,
                    )
                    channelPointRewardSubtitle.text = getString(R.string.channel_points_streak_share_prompt)
                    updateComposerOverlayIcon(null, R.drawable.ic_watch_streak)
                }
            }
            channelPointRewardCancel.setOnClickListener { cancelComposerOverlay() }
            updateComposerButtons()
            editText.requestFocus()
            WindowCompat.getInsetsController(this@ChatFragment.requireActivity().window, editText)
                .show(WindowInsetsCompat.Type.ime())
        }
    }

    private fun updateComposerOverlayIcon(url: String?, fallback: Int) {
        val icon = binding.channelPointRewardIcon
        icon.setImageResource(fallback)
        if (url.isNullOrBlank()) {
            icon.imageTintList = if (fallback == R.drawable.ic_watch_streak) {
                null
            } else {
                ColorStateList.valueOf(MaterialColors.getColor(icon, androidx.appcompat.R.attr.colorControlNormal))
            }
        } else {
            icon.imageTintList = null
            requireContext().imageLoader.enqueue(
                ImageRequest.Builder(requireContext())
                    .data(url)
                    .diskCachePolicy(CachePolicy.ENABLED)
                    .crossfade(true)
                    .target(icon)
                    .build(),
            )
        }
    }

    private fun cancelComposerOverlay(force: Boolean = false) {
        if (composerSubmissionInProgress && !force) return
        val restoreState = pendingOverlaySubmission?.restoreState ?: overlayStateStore.active?.restoreState
        composerOverlayState = null
        pendingComposerText = null
        pendingOverlaySubmission = null
        composerSubmissionInProgress = false
        overlayStateStore.clear()
        binding.channelPointRewardOverlay.isGone = true
        refreshMessagingEnabled()
        restoreState?.let(::restoreComposerState)
        updateComposerButtons()
    }

    private fun restorePendingComposerText() {
        val pending = pendingOverlaySubmission
        pending?.let {
            composerOverlayState = pending.state
            overlayStateStore.markFailed(pending.text)
            renderComposerOverlay(pending.state)
        }
        (pending?.text ?: pendingComposerText)?.let { text ->
            binding.editText.setText(text)
            binding.editText.setSelection(binding.editText.length())
        }
        pendingComposerText = null
        pendingOverlaySubmission = null
        composerSubmissionInProgress = false
        binding.editText.isEnabled = messagingEnabled && !composerSubmissionInProgress
        updateComposerButtons()
    }

    private fun restoreComposerState(state: ComposerRestoreState) {
        replyComposerState = state.reply
        state.reply?.let(::configureReplyComposer)
        binding.editText.setText(state.text)
        binding.editText.setSelection(
            (state.selection ?: binding.editText.length()).coerceIn(0, binding.editText.length()),
        )
    }

    private fun captureActiveOverlayState() {
        val existing = overlayStateStore.active
        val overlay = composerOverlayState ?: existing?.overlay ?: return
        val pending = pendingOverlaySubmission
        captureComposerOverlaySnapshot(
            overlay = overlay,
            existing = existing,
            pendingRestoreState = pending?.restoreState,
            pendingInput = pending?.text,
            currentInput = _binding?.editText?.text?.toString(),
            submissionPending = composerSubmissionInProgress || pending != null,
        )?.let(overlayStateStore::set)
    }

    private fun handleChannelPointRedemption(result: ChannelPointRedemptionResult) {
        val pending = pendingOverlaySubmission
        val overlay = pending?.state
        val matchesSubmission = overlay is ComposerOverlayState.Reward &&
            (overlay.reward.id == result.rewardId ||
                (result.rewardId == null && overlay.reward.title == result.rewardTitle))
        if (matchesSubmission) {
            if (result.success) {
                cancelComposerOverlay(force = true)
            } else {
                restorePendingComposerText()
            }
        }
        val message = if (result.success) {
            getString(R.string.channel_points_reward_redeemed, result.rewardTitle)
        } else {
            getString(R.string.channel_points_reward_failed, result.rewardTitle, result.message.orEmpty())
        }
        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
    }

    private fun handleWatchStreakShare(result: WatchStreakShareResult) {
        val pending = pendingOverlaySubmission
        val overlay = pending?.state
        val matchesSubmission = overlay is ComposerOverlayState.StreakShare &&
            (overlay.streak.milestoneId == result.milestoneId ||
                (result.milestoneId == null && overlay.streak.milestoneId == null))
        if (matchesSubmission) {
            if (result.success) {
                cancelComposerOverlay(force = true)
            } else {
                restorePendingComposerText()
            }
        }
        val message = if (result.success) {
            getString(R.string.channel_points_streak_shared)
        } else {
            getString(R.string.channel_points_streak_share_failed, result.message.orEmpty())
        }
        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
    }

    private fun setupDropCallout() {
        val root = binding.root
        dropCalloutView = root.findViewById(R.id.dropCallout)
        dropCollapsedPillView = root.findViewById(R.id.dropCollapsedPill)
        dropPillDotView = root.findViewById(R.id.dropPillDot)
        dropPillLabelView = root.findViewById(R.id.dropPillLabel)
        dropExpandedCardView = root.findViewById(R.id.dropExpandedCard)
        dropImageView = root.findViewById(R.id.dropImage)
        dropTitleView = root.findViewById(R.id.dropTitle)
        dropSubtitleView = root.findViewById(R.id.dropSubtitle)
        dropProgressView = root.findViewById(R.id.dropProgress)
        dropCreditTargetView = root.findViewById(R.id.dropCreditTarget)
        dropActionChipView = root.findViewById(R.id.dropActionChip)
        dropProofDotView = root.findViewById(R.id.dropProofDot)
        dropProofTextView = root.findViewById(R.id.dropProofText)
        dropMetaTextView = root.findViewById(R.id.dropMetaText)
        dropMultiviewPeersTextView = root.findViewById(R.id.dropMultiviewPeersText)
        dropMinimizeView = root.findViewById(R.id.dropMinimize)

        dropCollapsedPillView?.setOnClickListener {
            setDropCalloutMinimized(false, animate = true)
        }
        dropMinimizeView?.setOnClickListener {
            setDropCalloutMinimized(true, animate = true)
        }
        root.findViewById<View>(R.id.dropClose)?.setOnClickListener {
            dismissedDropPresentationKey = dropPresentationKey(viewModel.dropsUiState.value)
            stopDropTicker()
            dropCalloutView?.isGone = true
        }
        dropImageView?.setOnClickListener {
            val drop = viewModel.dropsUiState.value.mostRelevantDrop ?: return@setOnClickListener
            drop.imageUrl?.takeIf { it.isNotBlank() }?.let { url ->
                DropImageDialog.newInstance(
                    url,
                    drop.displayRewardName,
                    drop.imageSource,
                )
                    .show(childFragmentManager, DropImageDialog.TAG)
            }
        }
        dropActionChipView?.setOnClickListener {
            handleDropActionChipClick()
        }
        dropExpandedCardView?.setOnClickListener {
            val state = viewModel.dropsUiState.value
            val drop = state.mostRelevantDrop
            if (state.claimingDropId == null && drop != null && drop.isClaimable) {
                viewModel.claimDrop(drop)
            } else {
                openCurrentChannelDropsSheet()
            }
        }
        root.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                dropCalloutView?.post {
                    updateDropCallout(viewModel.dropsUiState.value)
                }
            }
        }
    }

    private fun handleDropActionChipClick() {
        val state = viewModel.dropsUiState.value
        val drop = state.mostRelevantDrop
        val mvSummary = state.multiviewSummary
        when {
            state.claimingDropId != null -> return
            drop != null && drop.isClaimable -> viewModel.claimDrop(drop)
            mvSummary != null && !mvSummary.isCurrentChannelFocus -> {
                viewModel.focusDropsOnCurrentChannel()
                val login = state.channelLogin ?: arguments?.getString(KEY_CHANNEL_LOGIN).orEmpty()
                if (login.isNotBlank()) {
                    Snackbar.make(
                        binding.root,
                        getString(R.string.drops_focus_switched, login),
                        Snackbar.LENGTH_SHORT,
                    ).show()
                }
            }
            else -> openCurrentChannelDropsSheet()
        }
    }

    private fun openCurrentChannelDropsSheet() {
        val args = arguments ?: return
        val channelId = args.getString(KEY_CHANNEL_ID) ?: viewModel.dropsUiState.value.channelId
        val channelLogin = args.getString(KEY_CHANNEL_LOGIN) ?: viewModel.dropsUiState.value.channelLogin
        if (channelId.isNullOrBlank() && channelLogin.isNullOrBlank()) return
        val stream = Stream(
            id = viewModel.streamId ?: args.getString(KEY_STREAM_ID),
            channelId = channelId,
            channelLogin = channelLogin,
            channelName = args.getString(KEY_CHANNEL_NAME) ?: channelLogin,
            gameId = viewModel.currentLivePlaybackGameId(channelId, channelLogin),
            dropsAvailable = true,
        )
        StreamDropsBottomSheet.show(this, stream, viewModel.dropsUiState.value.drops)
    }

    private fun startDropTicker() {
        if (dropTickerJob?.isActive == true) return
        dropTickerJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive) {
                delay(1_000L)
                if (!isAdded || _binding == null) break
                val state = viewModel.dropsUiState.value
                if (dropCalloutView?.isVisible == true && state.isVisibleInChat) {
                    updateDropLiveProof(state)
                }
            }
        }
    }

    private fun stopDropTicker() {
        dropTickerJob?.cancel()
        dropTickerJob = null
    }

    private fun updateDropCallout(state: DropsUiState, animateLayoutChange: Boolean = false) {
        val callout = dropCalloutView ?: return
        if (!requireContext().prefs().getBoolean(C.CHAT_DROPS_SHOW, true)) {
            stopDropTicker()
            callout.isGone = true
            return
        }

        val presentationKey = dropPresentationKey(state)
        if (!state.isVisibleInChat || presentationKey == null || dismissedDropPresentationKey == presentationKey) {
            stopDropTicker()
            callout.isGone = true
            return
        }

        val density = resources.displayMetrics.density
        val maxExpandedWidth = (340f * density).toInt()
        val parentWidth = (callout.parent as? View)?.width ?: 0
        dropExpandedCardView?.updateLayoutParams<ViewGroup.LayoutParams> {
            width = if (parentWidth > maxExpandedWidth) maxExpandedWidth else ViewGroup.LayoutParams.MATCH_PARENT
        }

        if (animateLayoutChange) {
            callout.animate().cancel()
            callout.alpha = 0f
        }

        val drop = state.mostRelevantDrop
        val isClaiming = drop != null && state.claimingDropId == drop.id
        val isClaimable = drop?.isClaimable == true
        val allClaimed = drop == null && state.allChannelDropsClaimed
        val wrongGame = drop == null && !allClaimed && !state.categoryMismatchGameName.isNullOrBlank()
        val rewardName = drop?.displayRewardName

        dropCollapsedPillView?.isGone = !dropCalloutMinimized
        dropExpandedCardView?.isGone = dropCalloutMinimized

        dropTitleView?.text = when {
            isClaimable -> "${getString(R.string.drops_action_claim)} · ${rewardName ?: getString(R.string.drops)}"
            drop != null -> rewardName ?: getString(R.string.drops_progress_title)
            allClaimed -> getString(R.string.drops_all_claimed_title)
            wrongGame -> getString(R.string.drops_wrong_game_title, state.categoryMismatchGameName.orEmpty())
            else -> getString(R.string.drops_progress_title)
        }

        dropSubtitleView?.text = when {
            isClaiming -> getString(R.string.drops_claiming)
            isClaimable -> listOfNotNull(
                rewardName,
                getString(R.string.drops_tap_to_claim),
            ).joinToString(" · ")
            drop != null -> {
                val multiDayCount = drop.requiredDays?.takeIf { it > 1 }
                val dayProgress = if (multiDayCount != null && drop.dayIndex != null) {
                    getString(R.string.drops_day_progress, drop.dayIndex, multiDayCount)
                } else {
                    drop.dayLabel
                }
                val base = if (drop.isRewardCampaign &&
                    drop.displayedCurrentMinutesWatched == 0 &&
                    !drop.isClaimed &&
                    !drop.isClaimable
                ) {
                    if (multiDayCount != null) {
                        getString(R.string.drops_badge_daily_rule, drop.requiredMinutesWatched, multiDayCount)
                    } else {
                        getString(R.string.drops_badge_reward_subtitle, drop.requiredMinutesWatched)
                    }
                } else {
                    val mins = "${drop.displayedCurrentMinutesWatched}/${drop.requiredMinutesWatched}m (${drop.progressPercent}%)"
                    if (multiDayCount != null) {
                        getString(
                            R.string.drops_badge_daily_progress,
                            drop.displayedCurrentMinutesWatched,
                            drop.requiredMinutesWatched,
                            multiDayCount,
                        )
                    } else {
                        mins
                    }
                }
                val typeTag = drop.dropTypeLabel
                val tiered = if (state.tierTotal > 1) {
                    "$base · ${getString(R.string.drops_meta_tier, state.tierIndex, state.tierTotal)}"
                } else {
                    base
                }
                val linkTag = if (!drop.isAccountConnected) {
                    getString(R.string.drops_account_link_required)
                } else {
                    null
                }
                listOfNotNull(
                    linkTag,
                    dayProgress,
                    typeTag,
                    tiered,
                ).distinct().joinToString(" · ")
            }
            allClaimed -> getString(R.string.drops_all_claimed_subtitle, state.claimedWatchDrops, state.totalWatchDrops)
            wrongGame -> getString(R.string.drops_wrong_game_subtitle, state.categoryMismatchGameName.orEmpty())
            else -> ""
        }

        dropProgressView?.apply {
            isGone = wrongGame
            progress = when {
                allClaimed -> 1000
                drop != null -> (drop.progressPercent * 10).coerceIn(0, 1000)
                else -> 0
            }
        }

        val currentLogin = state.channelLogin
            ?: arguments?.getString(KEY_CHANNEL_LOGIN)
            ?: getString(R.string.live)
        val mvSummary = state.multiviewSummary
        // This state is already the credit of THIS channel only (or null). No cross-tile guess.
        val twitchSession = state.twitchSession
        val sessionOnThisChannel = twitchSession != null && WatchCreditTracker.matchesChannel(
            twitchSession.channelId,
            twitchSession.channelLogin,
            state.channelId ?: arguments?.getString(KEY_CHANNEL_ID),
            currentLogin,
        )
        val dropsPriorityOff = mvSummary != null && mvSummary.dropsFocusChannelLogin == null
        val otherChannelLogin = when {
            mvSummary != null && !mvSummary.isCurrentChannelFocus -> mvSummary.dropsFocusChannelLogin
            twitchSession != null && !sessionOnThisChannel -> twitchSession.channelLogin
            else -> null
        }

        dropCreditTargetView?.apply {
            text = when {
                dropsPriorityOff -> getString(R.string.drops_credit_target_off)
                !otherChannelLogin.isNullOrBlank() ->
                    getString(R.string.drops_credit_target_other, otherChannelLogin)
                sessionOnThisChannel -> getString(R.string.drops_credit_target_you, currentLogin)
                else -> getString(R.string.drops_credit_target_checking)
            }
            setTextColor(
                when {
                    dropsPriorityOff -> 0xFF94A3B8.toInt()
                    !otherChannelLogin.isNullOrBlank() -> 0xFFFBBF24.toInt()
                    sessionOnThisChannel -> 0xFF86EFAC.toInt()
                    else -> 0xFFCBD5E1.toInt()
                },
            )
        }

        dropActionChipView?.apply {
            isGone = isClaiming
            text = when {
                isClaimable -> getString(R.string.drops_action_claim)
                mvSummary != null && !mvSummary.isCurrentChannelFocus -> getString(R.string.drops_action_focus)
                else -> getString(R.string.drops_action_details)
            }
        }

        updateDropLiveProof(state)

        if (!dropCalloutMinimized && drop != null && !drop.imageUrl.isNullOrBlank()) {
            dropImageView?.imageTintList = null
            dropImageView?.contentDescription = getString(
                R.string.drops_view_image,
                rewardName ?: getString(R.string.drops),
            )
            updateDropImage(drop.imageUrl, drop.imageSource)
        } else {
            disposeDropImageRequest()
            dropImageUrl = null
            dropImageTarget = null
            dropImageView?.apply {
                isVisible = !dropCalloutMinimized
                if (!dropCalloutMinimized) {
                    setImageResource(R.drawable.ic_drops)
                    imageTintList = ColorStateList.valueOf(0xFFC4B5FD.toInt())
                }
            }
        }

        val targetAlpha = if (isClaiming) 0.65f else 1f
        callout.isVisible = true
        if (animateLayoutChange) {
            callout.animate().alpha(targetAlpha).setDuration(150L).start()
        } else {
            callout.alpha = targetAlpha
        }
        startDropTicker()
    }

    private fun updateDropLiveProof(state: DropsUiState) {
        val now = SystemClock.elapsedRealtime()
        val drop = state.mostRelevantDrop
        val status = state.watchStatus
        val mvSummary = state.multiviewSummary
        val twitchSession = state.twitchSession
        val currentLogin = state.channelLogin
            ?: arguments?.getString(KEY_CHANNEL_LOGIN)
            ?: getString(R.string.live)
        val currentId = state.channelId ?: arguments?.getString(KEY_CHANNEL_ID)
        val sessionOnThisChannel = twitchSession != null && WatchCreditTracker.matchesChannel(
            twitchSession.channelId,
            twitchSession.channelLogin,
            currentId,
            currentLogin,
        )

        val nextSec = status?.nextPingAtElapsedMs?.let { nextAt ->
            ((nextAt - now + 999L) / 1000L).coerceAtLeast(0L).toInt()
        }
        val nextText = if (nextSec != null) {
            getString(R.string.drops_countdown_seconds, nextSec)
        } else {
            "…"
        }

        val isMultiviewNonFocus = mvSummary != null && !mvSummary.isCurrentChannelFocus
        val stalledByTime = state.lastDropAdvanceAtElapsedMs != null &&
            (now - state.lastDropAdvanceAtElapsedMs) >= 180_000L
        val persistentStall = state.pingsSinceDropAdvance >= 3 || stalledByTime
        val recentSuccessElapsed = status?.lastSuccessAtElapsedMs?.let { now - it } ?: 0L
        val suppressRewardAdvanceStall = drop != null &&
            drop.isRewardCampaign &&
            drop.displayedCurrentMinutesWatched == 0 &&
            state.lastHermesProgressAtElapsedMs == null
        val syncDelayed = status != null &&
            !isMultiviewNonFocus &&
            status.mode == WatchCreditStatusMode.COUNTING &&
            drop != null &&
            !drop.isClaimable &&
            !drop.isClaimed &&
            !suppressRewardAdvanceStall &&
            status.lastSuccessAtElapsedMs != null &&
            (
                persistentStall ||
                    (
                        recentSuccessElapsed >= 12_000L &&
                            (
                                state.pingsSinceDropAdvance >= 2 ||
                                    (
                                        drop.displayedCurrentMinutesWatched == 0 &&
                                            status.consecutiveOkPings >= 2 &&
                                            state.lastHermesProgressAtElapsedMs == null &&
                                            !sessionOnThisChannel
                                        )
                                )
                        )
                )

        val dotColor: Int
        val pillRateSymbol: String
        val proofMessage: String
        val isUnstartedBadgeReward = drop != null &&
            drop.isRewardCampaign &&
            drop.displayedCurrentMinutesWatched == 0 &&
            !drop.isClaimed &&
            !drop.isClaimable
        when {
            drop?.isClaimable == true -> {
                dotColor = 0xFFC084FC.toInt()
                pillRateSymbol = "✓"
                proofMessage = getString(R.string.drops_tap_to_claim)
            }
            drop != null && !drop.isAccountConnected -> {
                dotColor = 0xFFF87171.toInt()
                pillRateSymbol = "!"
                proofMessage = getString(R.string.drops_status_account_unlinked, nextText)
            }
            drop != null && !drop.hasPreconditionsMet -> {
                dotColor = 0xFF94A3B8.toInt()
                pillRateSymbol = "⏸"
                proofMessage = getString(R.string.drops_status_precondition_locked)
            }
            drop == null && state.allChannelDropsClaimed -> {
                dotColor = 0xFF4ADE80.toInt()
                pillRateSymbol = "✓"
                proofMessage = getString(R.string.drops_all_claimed_subtitle, state.claimedWatchDrops, state.totalWatchDrops)
            }
            drop == null && !state.categoryMismatchGameName.isNullOrBlank() -> {
                dotColor = 0xFF94A3B8.toInt()
                pillRateSymbol = "OFF"
                proofMessage = getString(R.string.drops_wrong_game_subtitle, state.categoryMismatchGameName.orEmpty())
            }
            status?.mode == WatchCreditStatusMode.PING_FAILED -> {
                dotColor = 0xFFF87171.toInt()
                pillRateSymbol = "!"
                proofMessage = getString(R.string.drops_status_ping_failed, nextText)
            }
            status?.mode == WatchCreditStatusMode.OFFLINE -> {
                dotColor = 0xFFF87171.toInt()
                pillRateSymbol = "OFF"
                proofMessage = getString(R.string.drops_status_offline)
            }
            status?.mode == WatchCreditStatusMode.NO_AUTH -> {
                dotColor = 0xFFF87171.toInt()
                pillRateSymbol = "!"
                proofMessage = getString(R.string.drops_status_no_auth)
            }
            status?.mode == WatchCreditStatusMode.PAUSED_REWIND -> {
                dotColor = 0xFF94A3B8.toInt()
                pillRateSymbol = "⏸"
                proofMessage = getString(R.string.drops_status_paused_rewind)
            }
            status?.mode == WatchCreditStatusMode.PAUSED_USER -> {
                dotColor = 0xFF94A3B8.toInt()
                pillRateSymbol = "⏸"
                proofMessage = getString(R.string.drops_status_paused_user)
            }
            status?.mode == WatchCreditStatusMode.PAUSED_CAP -> {
                dotColor = 0xFF94A3B8.toInt()
                pillRateSymbol = "⏸"
                val pingingName = mvSummary?.dropsFocusChannelLogin
                    ?: mvSummary?.activePingingChannelLogins
                    ?: getString(R.string.drops_status_paused_cap_other)
                proofMessage = getString(R.string.drops_status_paused_cap, pingingName)
            }
            isMultiviewNonFocus -> {
                dotColor = 0xFF94A3B8.toInt()
                pillRateSymbol = "1x"
                proofMessage = getString(R.string.drops_status_views_only, nextText)
            }
            isUnstartedBadgeReward && (drop?.requiredDays ?: 0) > 1 -> {
                dotColor = 0xFF60A5FA.toInt()
                pillRateSymbol = "${drop?.requiredDays}d"
                proofMessage = getString(
                    R.string.drops_status_daily_badge,
                    drop?.requiredDays ?: 1,
                    drop?.requiredMinutesWatched ?: 0,
                )
            }
            status == null || status.mode == WatchCreditStatusMode.STARTING -> {
                dotColor = 0xFFFBBF24.toInt()
                pillRateSymbol = "~"
                proofMessage = getString(R.string.drops_status_starting, nextText)
            }
            status.mode == WatchCreditStatusMode.MISSING_STREAM_ID -> {
                dotColor = 0xFFFBBF24.toInt()
                pillRateSymbol = "~"
                proofMessage = getString(R.string.drops_status_missing_stream)
            }
            status.isBuffering -> {
                dotColor = 0xFFFBBF24.toInt()
                pillRateSymbol = "1x"
                proofMessage = getString(R.string.drops_status_buffering, nextText)
            }
            syncDelayed -> {
                dotColor = 0xFFFBBF24.toInt()
                pillRateSymbol = "1x!"
                proofMessage = getString(R.string.drops_status_sync_delayed)
            }
            else -> {
                dotColor = 0xFF4ADE80.toInt()
                pillRateSymbol = "1x"
                proofMessage = getString(R.string.drops_status_counting, nextText)
            }
        }

        val pillText = when {
            drop?.isClaimable == true -> getString(R.string.drops_pill_claim)
            drop != null -> getString(
                R.string.drops_pill_progress,
                drop.displayedCurrentMinutesWatched,
                drop.requiredMinutesWatched,
                pillRateSymbol,
            )
            state.allChannelDropsClaimed -> getString(
                R.string.drops_pill_all_claimed,
                state.claimedWatchDrops,
                state.totalWatchDrops,
            )
            !state.categoryMismatchGameName.isNullOrBlank() -> getString(R.string.drops_pill_wrong_game)
            else -> ""
        }

        dropPillLabelView?.text = pillText
        dropPillDotView?.backgroundTintList = ColorStateList.valueOf(dotColor)
        dropProofDotView?.backgroundTintList = ColorStateList.valueOf(dotColor)
        dropProofTextView?.text = proofMessage

        val progressBarTint = when {
            drop?.isClaimable == true || state.allChannelDropsClaimed -> 0xFF4ADE80.toInt()
            dotColor == 0xFFF87171.toInt() -> 0xFFF87171.toInt()
            dotColor == 0xFFFBBF24.toInt() -> 0xFFFBBF24.toInt()
            dotColor == 0xFF60A5FA.toInt() -> 0xFF60A5FA.toInt()
            dotColor == 0xFF94A3B8.toInt() -> 0xFF64748B.toInt()
            else -> 0xFF9146FF.toInt()
        }
        dropProgressView?.progressTintList = ColorStateList.valueOf(progressBarTint)

        val wsConnected = state.hermesLiveSyncConnected
        val metaParts = buildList {
            add(getString(if (wsConnected) R.string.drops_meta_ws_ok else R.string.drops_meta_ws_wait))
            if (drop != null && !drop.isClaimable && !drop.isClaimed &&
                drop.requiredMinutesWatched > drop.displayedCurrentMinutesWatched
            ) {
                add(getString(R.string.drops_meta_eta_mins, drop.requiredMinutesWatched - drop.displayedCurrentMinutesWatched))
            }
            if (drop != null && !drop.isClaimed) {
                formatDropCampaignEndShort(drop.dropEndTime)?.let { endText ->
                    add(getString(R.string.drops_ends_in, endText))
                }
            }
            if (state.activeCampaignEndTime != drop?.dropEndTime) {
                formatDropCampaignEndShort(state.activeCampaignEndTime)?.let { endText ->
                    add(getString(R.string.drops_meta_ends, endText))
                }
            }
            if (status?.isAudioOnly == true) add(getString(R.string.drops_flag_audio))
            if (status?.isBackground == true) add(getString(R.string.drops_flag_bg))
            if (status?.isMuted == true) add(getString(R.string.drops_flag_muted))
        }
        dropMetaTextView?.apply {
            text = metaParts.joinToString(" · ")
            isGone = metaParts.isEmpty()
        }

        dropMultiviewPeersTextView?.apply {
            if (mvSummary == null) {
                isGone = true
            } else {
                isVisible = true
                val focusName = mvSummary.dropsFocusChannelLogin
                val activePeers = mvSummary.activePingingChannelLogins
                    ?: getString(R.string.drops_status_paused_cap_other)
                text = when {
                    mvSummary.mode == MultiviewWatchCreditMode.STRICT_DROPS && focusName != null ->
                        getString(R.string.drops_multiview_peers_strict, mvSummary.totalStreams, focusName)
                    mvSummary.mode == MultiviewWatchCreditMode.STRICT_DROPS ->
                        getString(R.string.drops_multiview_peers_strict_no_focus, mvSummary.totalStreams)
                    focusName == null ->
                        getString(
                            R.string.drops_multiview_peers_no_focus,
                            mvSummary.countingStreams,
                            mvSummary.totalStreams,
                            activePeers,
                        )
                    mvSummary.allCounting ->
                        getString(R.string.drops_multiview_peers_all, mvSummary.totalStreams, focusName)
                    else ->
                        getString(
                            R.string.drops_multiview_peers_partial,
                            mvSummary.countingStreams,
                            mvSummary.totalStreams,
                            activePeers,
                            focusName,
                        )
                }
            }
        }
    }

    private fun formatDropCampaignEndShort(isoTimestamp: String?): String? {
        val raw = isoTimestamp?.takeIf(String::isNotBlank) ?: return null
        val epochMs = runCatching { Instant.parseOrNull(raw)?.toEpochMilliseconds() }.getOrNull()
            ?: return null
        val diffMs = epochMs - System.currentTimeMillis()
        if (diffMs <= 0L) return null
        val totalHours = diffMs / 3_600_000L
        return when {
            totalHours >= 48L -> "${totalHours / 24L}d"
            totalHours >= 1L -> "${totalHours}h"
            else -> "${((diffMs / 60_000L).coerceAtLeast(1L))}m"
        }
    }

    private fun setDropCalloutMinimized(minimized: Boolean, animate: Boolean) {
        if (dropCalloutMinimized == minimized) return
        dropCalloutMinimized = minimized
        updateDropCallout(viewModel.dropsUiState.value, animateLayoutChange = animate)
    }
    private fun updateDropImage(
        url: String?,
        source: TwitchDropImageSource,
    ) {
        val image = dropImageView ?: return
        if (dropImageUrl == url && dropImageSource == source && dropImageTarget === image) return
        disposeDropImageRequest()
        dropImageUrl = url
        dropImageSource = source
        dropImageTarget = image
        val requestGeneration = ++dropImageRequestGeneration
        image.setImageDrawable(null)
        image.isVisible = !dropCalloutMinimized
        image.isClickable = !url.isNullOrBlank()
        image.isFocusable = image.isClickable
        if (url.isNullOrBlank()) return

        val context = requireContext()
        dropImageRequest = context.imageLoader.enqueue(
            ImageRequest.Builder(context)
                .data(dropsImageUrl(url, source))
                .diskCachePolicy(CachePolicy.ENABLED)
                .placeholder(R.drawable.ic_drops)
                .error(R.drawable.ic_thumbnail_error)
                .fallback(R.drawable.ic_thumbnail_error)
                .crossfade(true)
                .target(image)
                .listener(object : ImageRequest.Listener {
                    override fun onError(request: ImageRequest, result: coil3.request.ErrorResult) {
                        if (!isCurrentDropImageRequest(url, requestGeneration)) return
                        image.setImageResource(R.drawable.ic_thumbnail_error)
                    }
                })
                .build(),
        )
    }

    private fun disposeDropImageRequest() {
        dropImageRequest?.dispose()
        dropImageRequest = null
    }

    private fun isCurrentDropImageRequest(url: String, requestGeneration: Int): Boolean {
        return dropImageView != null &&
            dropImageUrl == url &&
            dropImageRequestGeneration == requestGeneration
    }

    private fun handleDropClaimResult(result: ChatViewModel.DropClaimResult) {
        val message = if (result.success) {
            getString(R.string.drops_claimed)
        } else {
            val safeError = result.message
                ?.takeIf { it.length <= 80 }
                ?.takeUnless {
                    it.contains('{') ||
                        it.contains('}') ||
                        it.contains("OAuth", ignoreCase = true) ||
                        it.contains("Bearer", ignoreCase = true) ||
                        it.contains("dropInstance", ignoreCase = true)
                }
            if (safeError.isNullOrBlank()) {
                getString(R.string.drops_claim_failed)
            } else {
                "${getString(R.string.drops_claim_failed)}: $safeError"
            }
        }
        Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).show()
    }

    private fun dropPresentationKey(state: DropsUiState): String? {
        val drop = state.mostRelevantDrop
        return when {
            drop != null -> "${drop.id}:${drop.isClaimable}"
            state.allChannelDropsClaimed -> "${state.channelId.orEmpty()}:all_claimed:${state.claimedWatchDrops}:${state.totalWatchDrops}"
            !state.categoryMismatchGameName.isNullOrBlank() -> "${state.channelId.orEmpty()}:wrong_game:${state.categoryMismatchGameName}"
            else -> null
        }
    }

    private fun sendMessage(replyId: String? = null, quickEmote: String? = null): Boolean {
        if (!messagingEnabled || anonymousModeActive || composerSubmissionInProgress || moderatorActionInFlight) return false
        with(binding) {
            val overlay = composerOverlayState
            if (overlay != null) {
                val text = quickEmote?.trim() ?: EmojiPickerCatalog.replaceAliases(editText.text).trim()
                if (overlay is ComposerOverlayState.Reward && text.isBlank()) {
                    return false
                }
                pendingComposerText = text
                val restoreState = overlayStateStore.active?.restoreState ?: ComposerRestoreState(
                    text = "",
                    selection = null,
                    reply = null,
                )
                overlayStateStore.open(overlay, restoreState)
                overlayStateStore.submit(text)
                pendingOverlaySubmission = PendingOverlaySubmission(
                    state = overlay,
                    text = text,
                    restoreState = restoreState,
                )
                composerSubmissionInProgress = true
                editText.isEnabled = false
                editText.text.clear()
                (requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(editText.windowToken, 0)
                editText.clearFocus()
                toggleEmoteMenu(false)
                updateComposerButtons()
                when (overlay) {
                    is ComposerOverlayState.Reward -> viewModel.redeemChannelPointReward(overlay.reward, text, null)
                    is ComposerOverlayState.StreakShare -> viewModel.shareWatchStreak(overlay.streak, text)
                }
                return true
            }
            val text = quickEmote?.trim() ?: EmojiPickerCatalog.replaceAliases(editText.text).trim()
            if (text.equals("/help", ignoreCase = true)) {
                (requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(editText.windowToken, 0)
                editText.clearFocus()
                toggleEmoteMenu(false)
                editText.text.clear()
                showChatCommandHelp()
                updateComposerButtons()
                return true
            }
            if (ChatCommandCatalog.isModeratorCommand(text)) {
                if (!requireContext().prefs().getBoolean(C.DEBUG_API_COMMANDS, true)) {
                    Snackbar.make(binding.root, R.string.chat_api_commands_disabled, Snackbar.LENGTH_LONG).show()
                    return true
                }
                showModeratorCommandConfirmation(text)
                return true
            }
            if (viewModel.isSlowModeBlocked()) {
                return false
            }
            (requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(editText.windowToken, 0)
            editText.clearFocus()
            toggleEmoteMenu(false)
            return if (text.isNotEmpty()) {
                pendingChatSubmission = PendingChatSubmission(text = text, replyId = replyId)
                composerSubmissionInProgress = true
                editText.isEnabled = false
                // Clear immediately so the message does not linger in the box
                // while the send completes. Failures restore it from the
                // pending submission in handleChatSendResult.
                editText.text.clear()
                viewModel.send(
                    message = text,
                    replyId = replyId,
                    networkLibrary = requireContext().prefs().getString(C.NETWORK_LIBRARY, C.OKHTTP),
                    gqlHeaders = TwitchApiHelper.getGQLHeaders(requireContext(), true),
                    helixHeaders = TwitchApiHelper.getHelixHeaders(requireContext()),
                    accountId = requireContext().tokenPrefs().getString(C.USER_ID, null),
                    channelId = requireArguments().getString(KEY_CHANNEL_ID),
                    channelLogin = requireArguments().getString(KEY_CHANNEL_LOGIN),
                    useApiCommands = requireContext().prefs().getBoolean(C.DEBUG_API_COMMANDS, true),
                    useApiChatMessages = requireContext().prefs().getBoolean(C.DEBUG_API_CHAT_MESSAGES, true),
                    onResult = { result -> handleChatSendResult(result, text, replyId) },
                )
                updateComposerButtons()
                true
            } else {
                false
            }
        }
    }

    private fun hideChatInputForDialog() {
        (requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(binding.editText.windowToken, 0)
        binding.editText.clearFocus()
    }

    private fun openReplyInteraction(message: ChatMessage) {
        val messageId = message.id ?: return
        val v2Message = chatV2Renderer?.currentMessages()
            ?.firstOrNull { it.id.value == messageId }
            ?: return
        openReplyInteraction(v2Message)
    }

    private fun onV2ReplyClick(message: V2ChatMessage) {
        openReplyInteraction(message)
    }

    private fun openReplyInteraction(message: V2ChatMessage) {
        if (message.reply == null) return
        selectedPinnedMessage = null
        selectedV2Message = message
        interactionAdapterFactory?.selectReplyThread(v2MessageToLegacy(message))
        hideChatInputForDialog()
        if (childFragmentManager.findFragmentByTag("replyDialog") == null) {
            ReplyClickedDialog.newInstance(messagingEnabled).show(childFragmentManager, "replyDialog")
        }
    }

    private fun onV2MessageLongClick(message: V2ChatMessage) {
        selectedV2Message = message
        hideChatInputForDialog()
        MessageClickedDialog.newInstance(
            messagingEnabled = messagingEnabled,
            channelId = message.channelId,
            channelLogin = requireArguments().getString(KEY_CHANNEL_LOGIN),
        ).show(childFragmentManager, "messageDialog")
    }

    private fun onV2PublicationChanged(
        messages: List<V2ChatMessage>,
        rows: List<ChatRowUiModel>,
        evictedHeadCount: Int?,
        appendedCount: Int?,
    ) {
        viewModel.reconcileV2ChatUsers(messages, evictedHeadCount, appendedCount)
        val appended = appendedCount ?: 0
        if (isLiveChat()) {
            if (appended > 0) {
                spamEmoteSeeded = true
                val newRows = rows.takeLast(appended.coerceAtMost(rows.size))
                val pieces = ArrayList<ChatPiece>()
                newRows.forEach { row -> pieces.addAll(row.pieces) }
                if (pieces.isNotEmpty()) {
                    val ranking = spamEmoteTracker.record(pieces, allowedNames = viewModel.usableQuickEmoteNames())
                    _binding?.root?.post {
                        refreshSpamEmoteStrip(ranking)
                    }
                }
            } else if (!spamEmoteSeeded && rows.isNotEmpty() && messages.size == rows.size) {
                spamEmoteSeeded = true
                val nowMs = System.currentTimeMillis()
                val startIdx = (rows.size - 30).coerceAtLeast(0)
                for (index in startIdx until rows.size) {
                    val msgTime = messages[index].timestampMs
                    if (nowMs - msgTime <= SpamEmoteTracker.DEFAULT_WINDOW_MS) {
                        spamEmoteTracker.addPieces(rows[index].pieces, msgTime)
                    }
                }
                val ranking = spamEmoteTracker.ranking(nowMs, allowedNames = viewModel.usableQuickEmoteNames())
                if (ranking.isNotEmpty()) {
                    _binding?.root?.post {
                        refreshSpamEmoteStrip(ranking)
                    }
                }
            }
        }
        if (selectedV2Message != null) {
            val legacyMessages = messages.map(::v2MessageToLegacy)
            messageDialog?.updateV2Messages(legacyMessages, rows)
            replyDialog?.updateV2Messages(legacyMessages, rows)
        }
    }

    private fun handleChatSendResult(result: ChatSendResult, submittedText: String, submittedReplyId: String?) {
        val pending = pendingChatSubmission
        if (pending == null || pending.text != submittedText || pending.replyId != submittedReplyId) return
        val currentBinding = _binding
        if (currentBinding == null) {
            pendingChatSendResult = result
            return
        }
        pendingChatSubmission = null
        composerSubmissionInProgress = false
        when (result) {
            is ChatSendResult.Success -> {
                currentBinding.editText.text.clear()
                currentBinding.editText.isEnabled = messagingEnabled
                resetMessageComposerAction()
                (requireContext().getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(currentBinding.editText.windowToken, 0)
                currentBinding.editText.clearFocus()
                toggleEmoteMenu(false)
                chatV2Renderer?.jumpToNewest()
                showSentConfirmationStrip(submittedText, isError = false, replyId = submittedReplyId)
            }
            is ChatSendResult.Failure -> {
                if (currentBinding.editText.text.isBlank()) {
                    currentBinding.editText.setText(submittedText)
                    currentBinding.editText.setSelection(currentBinding.editText.length())
                }
                currentBinding.editText.isEnabled = messagingEnabled
                if (messagingEnabled) currentBinding.editText.requestFocus()
                val safeMessage = result.message
                    .takeIf { it.length <= 120 }
                    ?.takeUnless {
                        it.contains('{') || it.contains('}') ||
                                it.contains("OAuth", ignoreCase = true) ||
                                it.contains("Bearer", ignoreCase = true)
                    }
                    ?: getString(R.string.connection_error)
                showSentConfirmationStrip(
                    text = safeMessage,
                    isError = true,
                    replyId = submittedReplyId,
                    retryText = submittedText,
                )
            }
        }
        updateComposerButtons()
    }

    private fun showSentConfirmationStrip(
        text: String,
        isError: Boolean,
        replyId: String? = null,
        retryText: String? = null,
    ) {
        val currentBinding = _binding ?: return
        sentConfirmationJob?.cancel()
        val pill = currentBinding.sentConfirmationPill
        val density = resources.displayMetrics.density
        val bgColor = if (isError) Color.parseColor("#E03A0D18") else Color.parseColor("#D904252E")
        val strokeColor = if (isError) Color.parseColor("#FF4D6D") else Color.parseColor("#00E5FF")
        val textColor = if (isError) Color.parseColor("#FFE4E6") else Color.parseColor("#CCF6FF")
        pill.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = 6f * density
            setColor(bgColor)
            setStroke((1f * density).toInt().coerceAtLeast(1), strokeColor)
        }
        pill.setTextColor(textColor)
        pill.text = if (isError) {
            "! Not sent: $text · Tap to retry"
        } else {
            "✓ Sent: $text"
        }
        pill.animate().cancel()
        pill.alpha = 1f
        pill.isVisible = true
        if (isError && !retryText.isNullOrEmpty()) {
            pill.isClickable = true
            pill.setOnClickListener {
                pill.isVisible = false
                pill.setOnClickListener(null)
                if (_binding?.editText?.text?.isBlank() == true) {
                    _binding?.editText?.setText(retryText)
                    _binding?.editText?.setSelection(retryText.length)
                }
                sendMessage(replyId = replyId)
            }
            sentConfirmationJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(6_000L)
                pill.animate().alpha(0f).setDuration(220L).withEndAction {
                    pill.isVisible = false
                    pill.alpha = 1f
                    pill.setOnClickListener(null)
                }.start()
            }
        } else {
            pill.isClickable = false
            pill.setOnClickListener(null)
            sentConfirmationJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(3_500L)
                pill.animate().alpha(0f).setDuration(250L).withEndAction {
                    pill.isVisible = false
                    pill.alpha = 1f
                }.start()
            }
        }
    }

    private fun setupSpamEmoteStrip() {
        val app = requireContext().applicationContext as XtraApp
        spamEmoteAdapter = SpamEmoteAdapter(app.xtraModule.chatAssetRepository, ::onSpamEmoteClick)
        val strip = binding.spamEmoteStrip
        strip.itemAnimator = null
        strip.layoutManager = LinearLayoutManager(
            requireContext(),
            LinearLayoutManager.HORIZONTAL,
            false,
        )
        strip.adapter = spamEmoteAdapter
        strip.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(
                outRect: android.graphics.Rect,
                view: View,
                parent: RecyclerView,
                state: RecyclerView.State,
            ) {
                val pos = parent.getChildAdapterPosition(view)
                val count = parent.adapter?.itemCount ?: 0
                val gap = if (pos != RecyclerView.NO_POSITION && pos < count - 1) spamStripGapPx else 0
                if (parent.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                    outRect.left = gap
                    outRect.right = 0
                } else {
                    outRect.left = 0
                    outRect.right = gap
                }
            }
        })
        strip.addOnItemTouchListener(object : RecyclerView.OnItemTouchListener {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> spamStripTouchActive = true
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        spamStripTouchActive = false
                        spamStripHoldUntilElapsedMs =
                            SystemClock.elapsedRealtime() + SPAM_STRIP_INTERACTION_HOLD_MS
                    }
                }
                return false
            }

            override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) = Unit
            override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) = Unit
        })
        val resizeListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateSpamEmoteStripSizing()
        }
        strip.addOnLayoutChangeListener(resizeListener)
        binding.chatContentColumn.addOnLayoutChangeListener(resizeListener)
        updateSpamEmoteStripSizing()
        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(1_000)
                    val adapter = spamEmoteAdapter ?: continue
                    val ranking = spamEmoteTracker.ranking(allowedNames = viewModel.usableQuickEmoteNames())
                    if (ranking.isEmpty() && adapter.itemCount == 0) continue
                    refreshSpamEmoteStrip(ranking)
                }
            }
        }
    }

    private fun updateSpamEmoteStripSizing() {
        val currentBinding = _binding ?: return
        val strip = currentBinding.spamEmoteStrip
        val totalWidthPx = strip.width.takeIf { it > 0 } ?: currentBinding.chatContentColumn.width
        if (totalWidthPx <= 0) return
        val density = resources.displayMetrics.density
        val sidePadPx = (4f * density).roundToInt()
        val verticalPadPx = (2f * density).roundToInt()
        val innerWidthPx = (totalWidthPx - sidePadPx * 2).coerceAtLeast(1)
        val innerWidthDp = innerWidthPx / density

        val gapPx = (4f * density).roundToInt()
        val minTilePx = (40f * density).roundToInt()
        val maxSlots: Int
        val tilePx: Int
        if (innerWidthDp < 280f) {
            // Landscape / narrow chat panel: 4 emotes filling the chat width nicely.
            maxSlots = 4
            tilePx = ((innerWidthPx - (maxSlots - 1) * gapPx) / maxSlots)
                .coerceIn(minTilePx, (54f * density).roundToInt())
        } else {
            // Portrait / wide chat panel: up to 8 emotes sized comfortably to fill the width.
            maxSlots = ((innerWidthPx + gapPx) / (minTilePx + gapPx)).coerceIn(4, 8)
            tilePx = ((innerWidthPx - (maxSlots - 1) * gapPx) / maxSlots)
                .coerceIn(minTilePx, (50f * density).roundToInt())
        }

        val slotsChanged = spamStripMaxVisibleSlots != maxSlots
        val gapChanged = spamStripGapPx != gapPx
        val tileChanged = spamStripTileSizePx != tilePx
        if (!slotsChanged && !gapChanged && !tileChanged) return

        spamStripMaxVisibleSlots = maxSlots
        spamStripGapPx = gapPx
        spamStripTileSizePx = tilePx
        spamEmoteTracker.setMaxEmotes(maxSlots)

        val targetHeightPx = tilePx + verticalPadPx * 2
        strip.layoutParams?.let { lp ->
            if (lp.height != targetHeightPx) {
                lp.height = targetHeightPx
                strip.layoutParams = lp
            }
        }
        spamEmoteAdapter?.setTileSizePx(tilePx)
        if (gapChanged) strip.invalidateItemDecorations()
        if (slotsChanged) {
            val ranking = spamEmoteTracker.ranking(allowedNames = viewModel.usableQuickEmoteNames())
            if (ranking.isNotEmpty() || (spamEmoteAdapter?.itemCount ?: 0) > 0) {
                refreshSpamEmoteStrip(ranking, force = true)
            }
        }
    }

    private fun isSpamStripFrozen(): Boolean =
        spamStripTouchActive || SystemClock.elapsedRealtime() < spamStripHoldUntilElapsedMs

    private fun refreshSpamEmoteStrip(
        fullRanking: List<SpamEmoteTracker.SpamEmote>,
        force: Boolean = false,
    ) {
        val adapter = spamEmoteAdapter ?: return
        if (!force && isSpamStripFrozen()) return
        val visible = fullRanking.take(spamStripMaxVisibleSlots)
        adapter.submitList(visible) {
            updateSpamEmoteVisibility()
        }
    }

    private fun isLiveChat(): Boolean = arguments?.getBoolean(KEY_IS_LIVE) == true

    private fun updateSpamEmoteVisibility() {
        val currentBinding = _binding ?: return
        val hasEmotes = (spamEmoteAdapter?.itemCount ?: 0) > 0
        val suggestionStripOpen = currentBinding.recommendationStrip.isVisible ||
            currentBinding.userRecommendationStrip.isVisible ||
            currentBinding.commandRecommendationStrip.isVisible
        currentBinding.spamEmoteStrip.isVisible = hasEmotes &&
            messagingEnabled &&
            currentBinding.messageView.isVisible &&
            !currentBinding.emoteMenu.isVisible &&
            !suggestionStripOpen &&
            chatIdentityPopup?.isShowing != true
    }

    /** Requires a double-tap on the same emote to send at once (prevents accidental sends). */
    private fun onSpamEmoteClick(emote: SpamEmoteTracker.SpamEmote) {
        val currentBinding = _binding ?: return
        val now = SystemClock.elapsedRealtime()
        spamStripTouchActive = false
        spamStripHoldUntilElapsedMs = now + SPAM_STRIP_INTERACTION_HOLD_MS.coerceAtLeast(SPAM_EMOTE_DOUBLE_TAP_WINDOW_MS)
        val isDoubleTap = lastSpamEmoteTapName == emote.name &&
            (now - lastSpamEmoteTapElapsedMs) in 0L..SPAM_EMOTE_DOUBLE_TAP_WINDOW_MS
        if (!isDoubleTap) {
            lastSpamEmoteTapName = emote.name
            lastSpamEmoteTapElapsedMs = now
            currentBinding.spamEmoteStrip.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            return
        }
        lastSpamEmoteTapName = null
        lastSpamEmoteTapElapsedMs = 0L
        val blocked = !messagingEnabled || anonymousModeActive || composerSubmissionInProgress ||
                moderatorActionInFlight || composerOverlayState != null ||
                currentBinding.editText.text.isNotBlank()
        if (!blocked) {
            sendMessage(quickEmote = emote.name)
            return
        }
        val text = currentBinding.editText.text
        val separator = if (text.isEmpty() || text.last().isWhitespace()) "" else " "
        text.append(separator + emote.name)
        currentBinding.editText.setSelection(currentBinding.editText.length())
        currentBinding.editText.requestFocus()
        updateComposerButtons()
    }

    private fun onV2EmoteClick(interaction: ChatEmoteInteraction) {
        hideChatInputForDialog()
        val source = when (interaction.provider) {
            ChatAssetProvider.TWITCH, ChatAssetProvider.UNICODE_EMOJI -> null
            ChatAssetProvider.SEVEN_TV -> when (interaction.scope) {
                ChatEmoteScope.PERSONAL -> Emote.PERSONAL_STV
                ChatEmoteScope.CHANNEL -> Emote.CHANNEL_STV
                ChatEmoteScope.GLOBAL -> Emote.GLOBAL_STV
                ChatEmoteScope.LEGACY_COMBINED, null -> null
            }
            ChatAssetProvider.BTTV -> when (interaction.scope) {
                ChatEmoteScope.CHANNEL -> Emote.CHANNEL_BTTV
                ChatEmoteScope.GLOBAL -> Emote.GLOBAL_BTTV
                ChatEmoteScope.PERSONAL, ChatEmoteScope.LEGACY_COMBINED, null -> null
            }
            ChatAssetProvider.FFZ -> when (interaction.scope) {
                ChatEmoteScope.CHANNEL -> Emote.CHANNEL_FFZ
                ChatEmoteScope.GLOBAL -> Emote.GLOBAL_FFZ
                ChatEmoteScope.PERSONAL, ChatEmoteScope.LEGACY_COMBINED, null -> null
            }
        }
        val url = interaction.url
        ImageClickedDialog.newInstance(
            url = url,
            name = interaction.name,
            format = url?.substringAfterLast('.', "webp"),
            isAnimated = interaction.animated,
            source = source,
            thirdParty = interaction.provider != ChatAssetProvider.TWITCH,
            emoteId = interaction.id.takeIf { interaction.provider == ChatAssetProvider.TWITCH },
        ).show(childFragmentManager, "imageDialog")
    }

    private fun onV2GifClick(interaction: ChatGifInteraction) {
        hideChatInputForDialog()
        ImageClickedDialog.newGifInstance(
            url = interaction.url,
            description = interaction.description,
        ).show(childFragmentManager, "imageDialog")
    }

    private fun replayMessageToV2(message: ChatMessage): V2ChatMessage =
        TwitchChatEventParser.fromLegacyMessage(
            message = message,
            channelId = requireArguments().getString(KEY_CHANNEL_ID).orEmpty(),
        )

    private fun replayCatalogSnapshot(): ChatCatalogSnapshot {
        val badges = buildMap {
            synchronized(viewModel.globalBadges) {
                viewModel.globalBadges.mapNotNull { it.toV2CatalogEntry() }.forEach { (key, value) -> put(key, value) }
            }
            synchronized(viewModel.channelBadges) {
                viewModel.channelBadges.mapNotNull { it.toV2CatalogEntry() }.forEach { (key, value) -> put(key, value) }
            }
        }
        return ChatCatalogSnapshot(
            revision = badges.hashCode().toLong(),
            badges = badges,
        )
    }

    private suspend fun synchronizeV2ReplaySnapshot() {
        val messages = viewModel.chatSnapshot().messages.map(::replayMessageToV2)
        chatV2Renderer?.replaceExternalMessages(messages, replayCatalogSnapshot())
    }

    private fun v2MessageToLegacy(message: V2ChatMessage): ChatMessage {
        val text = message.rawText ?: message.segments.joinToString(separator = "") { segment ->
            when (segment) {
                is com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatSegment.Text -> segment.text
                is com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatSegment.Mention -> segment.text
                is com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatSegment.Emote -> segment.fallbackText
                is com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatSegment.Gif -> segment.fallbackText
                is com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatSegment.Cheermote -> segment.text
            }
        }
        val reply = message.reply?.let {
            com.github.andreyasadchy.xtra.model.chat.Reply(
                threadParentId = it.legacyThreadParentId(),
                userLogin = it.parentUserLogin,
                userName = it.parentUserName,
                message = it.parentMessageBody,
            )
        }
        val replyParent = message.reply?.let {
            ChatMessage(
                type = ChatMessage.USER_MESSAGE,
                id = it.parentMessageId.value,
                userId = it.parentUserId,
                userLogin = it.parentUserLogin,
                userName = it.parentUserName,
                message = it.parentMessageBody,
            )
        }
        return ChatMessage(
            type = if (message.user != null) ChatMessage.USER_MESSAGE else ChatMessage.SYSTEM_MESSAGE,
            id = message.id.value,
            userId = message.user?.id,
            userLogin = message.user?.login,
            userName = message.user?.displayName,
            message = text.takeIf { it.isNotEmpty() },
            isAction = message.kind == com.github.andreyasadchy.xtra.ui.chat.v2.domain.ChatMessageKind.ACTION,
            bits = message.bits,
            badges = message.badges.map { badge ->
                com.github.andreyasadchy.xtra.model.chat.Badge(badge.setId, badge.versionId)
            },
            systemMsg = message.systemText,
            msgId = message.noticeType,
            sourceMsgId = message.source?.messageId?.value,
            reply = reply,
            replyParent = replyParent,
            timestamp = message.timestampMs,
        ).apply {
            v2Translations[message.id.value]?.let {
                translatedMessage = it
                translationFailed = it.contains(getString(R.string.translate_failed_id), ignoreCase = true)
            }
        }
    }

    override fun onInitialMessageClickedChatMessage(): ChatMessage? =
        selectedPinnedMessage ?: selectedV2Message?.let(::v2MessageToLegacy)

    override fun onCreateMessageClickedChatAdapter(): MessageClickedChatAdapter? {
        selectedPinnedMessage?.let { pinnedMessage ->
            selectedPinnedMessage = null
            val pinnedV2 = replayMessageToV2(pinnedMessage)
            val row = chatV2Renderer?.compileForInteraction(pinnedV2) ?: ChatRowCompiler().compile(pinnedV2)
            val app = requireContext().applicationContext as XtraApp
            return interactionAdapterFactory?.createMessageClickedChatAdapter(
                sourceMessages = listOf(pinnedMessage),
                selectedMessageOverride = pinnedMessage,
                v2Rows = listOf(row),
                v2Assets = app.xtraModule.chatAssetRepository,
                v2EmoteClick = ::onV2EmoteClick,
                v2GifClick = ::onV2GifClick,
            )
        }
        val clicked = selectedV2Message
        if (clicked == null) return null
        val canonicalMessages = chatV2Renderer?.currentMessages().orEmpty()
        val history = if (clicked.user != null) {
            canonicalMessages.filter { matchesV2MessageUser(it, clicked) }
        } else {
            canonicalMessages
        }
        val messages = history.map(::v2MessageToLegacy)
        val selected = messages.firstOrNull { it.id == clicked.id.value } ?: v2MessageToLegacy(clicked)
        val historyIds = history.mapTo(HashSet()) { it.id }
        val rows = chatV2Renderer?.currentRows().orEmpty().filter { it.id in historyIds }
        val app = requireContext().applicationContext as XtraApp
        return interactionAdapterFactory?.createMessageClickedChatAdapter(
            sourceMessages = messages,
            selectedMessageOverride = selected,
            v2Rows = rows,
            v2Assets = app.xtraModule.chatAssetRepository,
            v2EmoteClick = ::onV2EmoteClick,
            v2GifClick = ::onV2GifClick,
        )
    }

    private fun showModeratorCommandConfirmation(text: String) {
        val parts = text.trim().split(Regex("\\s+"), limit = 4)
        if (parts.size < 2) {
            Snackbar.make(binding.root, R.string.chat_command_requires_username, Snackbar.LENGTH_LONG).show()
            return
        }
        val command = parts[0].lowercase(Locale.ROOT)
        val targetLogin = parts[1].removePrefix("@").lowercase(Locale.ROOT)
        val durationToken = parts.getOrNull(2)
        val request = when (command) {
            "/ban" -> ChatModeratorActionRequest(
                action = ChatModeratorAction.BAN,
                targetLogin = targetLogin,
                reason = parts.drop(2).joinToString(" ").takeIf(String::isNotBlank),
            )
            "/unban", "/untimeout" -> ChatModeratorActionRequest(
                action = ChatModeratorAction.REMOVE,
                targetLogin = targetLogin,
            )
            "/timeout" -> {
                val isDuration = durationToken != null &&
                    durationToken in resources.getStringArray(R.array.moderator_timeout_durations)
                if (durationToken != null && !isDuration && durationToken.matches(Regex("\\d+[smhd]"))) {
                    Snackbar.make(
                        binding.root,
                        R.string.chat_command_timeout_duration_invalid,
                        Snackbar.LENGTH_LONG,
                    ).show()
                    return
                }
                ChatModeratorActionRequest(
                    action = ChatModeratorAction.TIMEOUT,
                    targetLogin = targetLogin,
                    duration = if (isDuration) durationToken else "10m",
                    reason = if (isDuration) parts.getOrNull(3) else parts.drop(2).joinToString(" ").takeIf(String::isNotBlank),
                )
            }
            else -> return
        }
        val displayName = targetLogin
        val (title, message) = when (request.action) {
            ChatModeratorAction.BAN -> R.string.moderator_action_confirm_ban_title to
                getString(R.string.moderator_action_confirm_ban_message, displayName)
            ChatModeratorAction.TIMEOUT -> R.string.moderator_action_confirm_timeout_title to
                getString(R.string.moderator_action_confirm_timeout_message, displayName, request.duration.orEmpty())
            ChatModeratorAction.REMOVE -> R.string.moderator_action_confirm_remove_title to
                getString(R.string.moderator_action_confirm_remove_message, displayName)
        }
        requireContext().getAlertDialogBuilder()
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                moderatorActionInFlight = true
                binding.send.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        val args = requireArguments()
                        when (val result = viewModel.performModeratorAction(
                            request = request,
                            channelId = args.getString(KEY_CHANNEL_ID),
                            channelLogin = args.getString(KEY_CHANNEL_LOGIN),
                            moderationAllowed = canModerateCurrentChat(),
                        )) {
                            ChatModeratorActionResult.Success -> {
                                if (binding.editText.text.toString().trim() == text.trim()) binding.editText.text.clear()
                                Snackbar.make(binding.root, R.string.moderator_action_success, Snackbar.LENGTH_LONG).show()
                            }
                            is ChatModeratorActionResult.Failure ->
                                Snackbar.make(
                                    binding.root,
                                    getString(R.string.moderator_action_failed, result.message),
                                    Snackbar.LENGTH_LONG,
                                ).show()
                        }
                    } finally {
                        moderatorActionInFlight = false
                        if (_binding != null) binding.send.isEnabled = true
                    }
                }
            }
            .show()
    }

    override fun onCurrentChatViewerRole() = viewModel.viewerRoleInChannel

    override fun onRequestCurrentChatViewerRoleVerification(force: Boolean) {
        val args = requireArguments()
        viewModel.requestCurrentChatViewerRoleVerification(
            channelId = args.getString(KEY_CHANNEL_ID),
            channelLogin = args.getString(KEY_CHANNEL_LOGIN),
            moderationAllowed = canModerateCurrentChat(),
            force = force,
        )
    }

    override suspend fun onModeratorAction(request: ChatModeratorActionRequest) =
        viewModel.performModeratorAction(
            request = request,
            channelId = requireArguments().getString(KEY_CHANNEL_ID),
            channelLogin = requireArguments().getString(KEY_CHANNEL_LOGIN),
            moderationAllowed = canModerateCurrentChat(),
        )

    override fun onCreateReplyClickedChatAdapter(): ReplyClickedChatAdapter? {
        val app = requireContext().applicationContext as XtraApp
        return interactionAdapterFactory?.createReplyClickedChatAdapter(
            sourceMessages = chatV2Renderer?.currentMessages().orEmpty().map(::v2MessageToLegacy),
            selectedMessageOverride = selectedV2Message?.let(::v2MessageToLegacy),
            v2Rows = chatV2Renderer?.currentRows().orEmpty(),
            v2Assets = app.xtraModule.chatAssetRepository,
            v2EmoteClick = ::onV2EmoteClick,
            v2GifClick = ::onV2GifClick,
        )
    }

    override fun onReplyClicked(replyId: String?, userLogin: String?, userName: String?, message: String?) {
        if (replyId.isNullOrBlank()) return
        cancelComposerOverlay()
        messageDialog?.dismiss()
        replyComposerState = ReplyComposerState(replyId, userLogin, userName, message)
        configureReplyComposer(replyComposerState!!)
    }

    private fun configureReplyComposer(state: ReplyComposerState) {
        with(binding) {
            replyView.visibility = View.VISIBLE
            replyText.text = state.message?.let { message ->
                val name = if (state.userName != null && state.userLogin != null &&
                    !state.userLogin.equals(state.userName, true)
                ) {
                    when (requireContext().prefs().getString(C.UI_NAME_DISPLAY, "0")) {
                        "0" -> "${state.userName}(${state.userLogin})"
                        "1" -> state.userName
                        else -> state.userLogin
                    }
                } else {
                    state.userName ?: state.userLogin
                }
                getString(R.string.replying_to_message, name, message)
            }
            replyClose.setOnClickListener { resetMessageComposerAction() }
            send.setOnClickListener { sendMessage(state.replyId) }
            editText.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_ENTER) {
                    val sent = sendMessage(state.replyId)
                    sent || viewModel.isSlowModeBlocked()
                } else {
                    false
                }
            }
            editText.setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_SEND ||
                    event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
                ) {
                    val sent = sendMessage(state.replyId)
                    sent || viewModel.isSlowModeBlocked()
                } else {
                    false
                }
            }
            editText.requestFocus()
            WindowCompat.getInsetsController(this@ChatFragment.requireActivity().window, editText)
                .show(WindowInsetsCompat.Type.ime())
        }
    }

    override fun onCopyMessageClicked(message: String) {
        binding.editText.setText(message)
    }

    override fun onWhisperClicked(userLogin: String) {
        messageDialog?.dismiss()
        resetMessageComposerAction()
        binding.editText.setText("/w $userLogin ")
        binding.editText.setSelection(binding.editText.length())
        binding.editText.requestFocus()
        WindowCompat.getInsetsController(this@ChatFragment.requireActivity().window, binding.editText)
            .show(WindowInsetsCompat.Type.ime())
    }

    override fun onViewProfileClicked(id: String?, login: String?, name: String?, channelImage: String?) {
        findNavController().navigate(
            ChannelPagerFragmentDirections.actionGlobalChannelPagerFragment(
                channelId = id,
                channelLogin = login,
                channelName = name,
                channelImage = channelImage
            )
        )
        (parentFragment as? Media3PlayerFragment)?.minimize()
    }

    override fun onTranslateMessageClicked(chatMessage: ChatMessage, languageTag: String?) {
        val message = chatMessage.message ?: chatMessage.systemMsg
        if (message != null) {
            if (languageTag != null) {
                translateMessage(message, chatMessage, languageTag)
            } else {
                val languageIdentifier = languageIdentifier ?: LanguageIdentification.getClient().also { languageIdentifier = it }
                languageIdentifier.identifyLanguage(message)
                    .addOnSuccessListener { tag ->
                        translateMessage(message, chatMessage, tag)
                    }
                    .addOnFailureListener {
                        chatMessage.translatedMessage = getString(R.string.translate_failed_id)
                        chatMessage.translationFailed = true
                        chatMessage.messageLanguage = null
                        syncV2Translation(chatMessage)
                    }
            }
        }
    }

    private fun translateMessage(message: String, chatMessage: ChatMessage, tag: String) {
        val targetLanguage = requireContext().prefs().getString(C.CHAT_TRANSLATE_TARGET, "en") ?: "en"
        if (tag != "und" && tag != targetLanguage) {
            TranslateLanguage.fromLanguageTag(tag)?.let { sourceLanguage ->
                val translator = translators[sourceLanguage] ?: Translation.getClient(
                    TranslatorOptions.Builder()
                        .setSourceLanguage(sourceLanguage)
                        .setTargetLanguage(targetLanguage)
                        .build()
                ).also {
                    if (translators.size >= 3) {
                        val entry = translators.entries.first()
                        translators.remove(entry.key)
                        entry.value.close()
                    }
                    translators[sourceLanguage] = it
                    }
                translator.translate(message)
                    .addOnSuccessListener { text ->
                        val languageName = Locale.forLanguageTag(sourceLanguage).displayLanguage
                        chatMessage.translatedMessage = getString(R.string.translated_message, languageName, text)
                        chatMessage.translationFailed = false
                        chatMessage.messageLanguage = null
                        syncV2Translation(chatMessage)
                    }
                    .addOnFailureListener {
                        val languageName = Locale.forLanguageTag(sourceLanguage).displayLanguage
                        chatMessage.translatedMessage = getString(R.string.translate_failed, languageName)
                        chatMessage.translationFailed = true
                        chatMessage.messageLanguage = sourceLanguage
                        syncV2Translation(chatMessage)
                    }
            }
        } else {
            chatMessage.translatedMessage = getString(R.string.translate_failed_id)
            chatMessage.translationFailed = true
            chatMessage.messageLanguage = null
            syncV2Translation(chatMessage)
        }
    }

    private fun syncV2Translation(chatMessage: ChatMessage) {
        if (chatMessage.id.isNullOrBlank()) return
        chatMessage.translatedMessage?.let { v2Translations[chatMessage.id!!] = it }
            ?: v2Translations.remove(chatMessage.id!!)
        chatV2Renderer?.invalidatePresentation()
    }

    private fun requestV2Translation(message: V2ChatMessage) {
        onTranslateMessageClicked(v2MessageToLegacy(message), null)
    }

    private fun showLanguageDownloadDialog(chatMessage: ChatMessage, sourceLanguage: String) {
        val languageName = Locale.forLanguageTag(sourceLanguage).displayLanguage
        requireContext().getAlertDialogBuilder()
            .setMessage(getString(R.string.download_language_model_message, languageName))
            .setNegativeButton(getString(R.string.no), null)
            .setPositiveButton(getString(R.string.yes)) { _, _ ->
                val targetLanguage = requireContext().prefs().getString(C.CHAT_TRANSLATE_TARGET, "en") ?: "en"
                val translator = translators[sourceLanguage] ?: Translation.getClient(
                    TranslatorOptions.Builder()
                        .setSourceLanguage(sourceLanguage)
                        .setTargetLanguage(targetLanguage)
                        .build()
                ).also {
                    if (translators.size >= 3) {
                        val entry = translators.entries.first()
                        translators.remove(entry.key)
                        entry.value.close()
                    }
                    translators[sourceLanguage] = it
                }
                translator.downloadModelIfNeeded()
                    .addOnSuccessListener {
                        val message = chatMessage.message ?: chatMessage.systemMsg
                        if (message != null) {
                            translator.translate(message)
                                .addOnSuccessListener { text ->
                                    val languageName = Locale.forLanguageTag(sourceLanguage).displayLanguage
                                    chatMessage.translatedMessage = getString(R.string.translated_message, languageName, text)
                                    chatMessage.translationFailed = false
                                    chatMessage.messageLanguage = null
                                    syncV2Translation(chatMessage)
                                }
                        }
                    }
            }
            .show()
    }

    override fun onNetworkRestored() {
        if (isResumed) {
            val args = requireArguments()
            val channelId = args.getString(KEY_CHANNEL_ID)
            val channelLogin = args.getString(KEY_CHANNEL_LOGIN)
            when (val mode = viewModel.activeChatMode) {
                ChatViewModel.ActiveChatMode.Live -> if (args.getBoolean(KEY_IS_LIVE)) {
                    if (!sharedSessionOnly) viewModel.resumeLive(channelId, channelLogin)
                }
                is ChatViewModel.ActiveChatMode.VideoReplay -> {
                    viewModel.resumeTemporaryReplay(
                        videoId = mode.videoId,
                        createdAt = mode.createdAt,
                        getCurrentPosition = currentPositionProvider(),
                        getCurrentSpeed = currentSpeedProvider(),
                        channelId = channelId,
                        channelLogin = channelLogin,
                    )
                }
            }
        }
    }

    override fun onStop() {
        chatIdentityPopup?.dismiss()
        usernameAutocompleteActive = false
        viewModel.setChatUsernameAutocompleteActive(false)
        super.onStop()
        if (!useChatV2 && (!requireArguments().getBoolean(KEY_IS_LIVE) || !requireContext().prefs().getBoolean(C.PLAYER_KEEP_CHAT_OPEN, false))) {
            viewModel.stopLiveChat()
            viewModel.stopReplayChat()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        captureActiveOverlayState()
        chatV2ViewportState = chatV2Renderer?.state ?: chatV2ViewportState
        outState.putString(KEY_V2_FOLLOW_MODE, chatV2ViewportState.followMode.name)
        outState.putInt(KEY_V2_NEW_MESSAGE_COUNT, chatV2ViewportState.newMessageCount)
        outState.putString(KEY_V2_ANCHOR_ID, chatV2ViewportState.anchor?.messageId?.value)
        outState.putInt(KEY_V2_ANCHOR_OFFSET, chatV2ViewportState.anchor?.topOffsetPx ?: 0)
        if (overlayStateStore.active == null) {
            outState.putString(KEY_COMPOSER_DRAFT, _binding?.editText?.text?.toString())
        }
        outState.putString(KEY_SEEN_PINNED_MESSAGE_ID, seenPinnedMessageId)
        outState.putString(KEY_DISPLAYED_PINNED_MESSAGE_ID, displayedPinnedMessageId)
        outState.putBoolean(KEY_PINNED_MESSAGE_MINIMIZED, pinnedMessageMinimized)
        outState.putBoolean(KEY_PINNED_EXPANSION_CHANGED_BY_USER, pinnedExpansionChangedByUser)
        outState.putBoolean(KEY_DROP_CALLOUT_MINIMIZED, dropCalloutMinimized)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroyView() {
        notifyHostEmoteMenuVisibility(false)
        usernameAutocompleteActive = false
        viewModel.setChatUsernameAutocompleteActive(false)
        pinnedMessageTimerJob?.cancel()
        pinnedMessageTimerJob = null
        sentConfirmationJob?.cancel()
        sentConfirmationJob = null
        pinnedMessageBinding = null
        captureActiveOverlayState()
        chatV2ViewportState = chatV2Renderer?.state ?: chatV2ViewportState
        chatV2Renderer?.detach()
        chatV2Renderer = null
        chatBackgroundRequestGeneration++
        chatBackgroundRequest?.dispose()
        chatBackgroundRequest = null
        viewModel.clearV2SessionSource()
        interactionAdapterFactory = null
        chatIdentityPopup?.dismiss()
        chatIdentityPopup = null
        pendingChatIdentityDraft = null
        activeChatIdentityDraft = null
        chatIdentityBadgeRequest?.dispose()
        chatIdentityBadgeRequest = null
        chatIdentityBadgeUrl = null
        backPressedCallback.remove()
        backPressedCallbackAdded = false
        _binding?.recommendationStrip?.adapter = null
        _binding?.spamEmoteStrip?.adapter = null
        spamEmoteAdapter = null
        spamEmoteTracker.clear()
        spamStripTouchActive = false
        spamStripHoldUntilElapsedMs = 0L
        spamStripMaxVisibleSlots = 8
        spamStripTileSizePx = 0
        spamStripGapPx = 0
        spamEmoteSeeded = false
        lastSpamEmoteTapName = null
        lastSpamEmoteTapElapsedMs = 0L
        _binding?.editText?.onPrepareDropDown = null
        _binding?.commandRecommendationStrip?.adapter = null
        commandRecommendationAdapter?.submitList(emptyList())
        commandRecommendationAdapter = null
        recommendationAdapter?.submitList(emptyList())
        recommendationAdapter = null
        _binding?.userRecommendationStrip?.adapter = null
        userRecommendationAdapter?.submitList(emptyList())
        userRecommendationAdapter = null
        compactPickerPreferenceListener?.let { listener ->
            requireContext().prefs().unregisterOnSharedPreferenceChangeListener(listener)
        }
        compactPickerPreferenceListener = null
        chatEdgePaddingListener?.let { listener ->
            requireContext().prefs().unregisterOnSharedPreferenceChangeListener(listener)
        }
        chatEdgePaddingListener = null
        anonymousModePreferenceListener?.let { listener ->
            requireContext().prefs().unregisterOnSharedPreferenceChangeListener(listener)
        }
        anonymousModePreferenceListener = null
        autoCompleteAdapter?.dispose()
        autoCompleteAdapter = null
        chatInputEmoteRenderer?.dispose()
        chatInputEmoteRenderer = null
        currentRecommendations = emptyList()
        currentRecommendationQuery = null
        currentCommandRecommendations = emptyList()
        currentUserRecommendations = emptyList()
        currentUsernameQuery = null
        usernameAutocompleteActive = false
        disposeChannelPointsIconRequest()
        channelPointsBalanceAnimator?.cancel()
        channelPointsBalanceAnimator = null
        lastChannelPointsBalance = null
        channelPointsIconRequestGeneration++
        channelPointsIconUrl = null
        channelPointsIconLoaded = false
        channelPointsIconForeground = null
        disposeDropImageRequest()
        dropImageRequestGeneration++
        dropImageUrl = null
        dropImageSource = TwitchDropImageSource.ORIGINAL
        dropImageTarget = null
        disposePinnedBadgeRequests()
        composerOverlayState = null
        pendingComposerText = null
        lastSlowModeUiState = SlowModeState()
        stopDropTicker()
        dropCalloutView = null
        dropCollapsedPillView = null
        dropPillDotView = null
        dropPillLabelView = null
        dropExpandedCardView = null
        dropImageView = null
        dropTitleView = null
        dropSubtitleView = null
        dropProgressView = null
        dropCreditTargetView = null
        dropActionChipView = null
        dropProofDotView = null
        dropProofTextView = null
        dropMetaTextView = null
        dropMultiviewPeersTextView = null
        dropMinimizeView = null
        super.onDestroyView()
        _binding = null
    }

    private fun updateChannelPointsIcon(url: String?) {
        val icon = binding.channelPointsIcon
        if (channelPointsIconUrl == url) return
        disposeChannelPointsIconRequest()
        channelPointsIconUrl = url
        channelPointsIconLoaded = false
        val requestGeneration = ++channelPointsIconRequestGeneration
        icon.setImageResource(R.drawable.ic_channel_points_default)
        updateChannelPointsIconTint()
        if (url.isNullOrBlank()) return

        val context = requireContext()
        channelPointsIconRequest = context.imageLoader.enqueue(
            ImageRequest.Builder(context)
                .data(url)
                .diskCachePolicy(CachePolicy.ENABLED)
                .crossfade(true)
                .error(R.drawable.ic_channel_points_default)
                .target(icon)
                .listener(object : ImageRequest.Listener {
                    override fun onError(request: ImageRequest, result: coil3.request.ErrorResult) {
                        if (!isCurrentChannelPointsIconRequest(url, requestGeneration)) return
                        channelPointsIconLoaded = false
                        updateChannelPointsIconTint()
                    }

                    override fun onSuccess(request: ImageRequest, result: coil3.request.SuccessResult) {
                        if (!isCurrentChannelPointsIconRequest(url, requestGeneration)) return
                        channelPointsIconLoaded = true
                        updateChannelPointsIconTint()
                    }
                })
                .build(),
        )
    }

    private fun disposeChannelPointsIconRequest() {
        channelPointsIconRequest?.dispose()
        channelPointsIconRequest = null
    }

    private fun isCurrentChannelPointsIconRequest(url: String, requestGeneration: Int): Boolean {
        return _binding != null &&
            channelPointsIconUrl == url &&
            channelPointsIconRequestGeneration == requestGeneration
    }

    private fun updateChannelPointsIconTint() {
        val icon = _binding?.channelPointsIcon ?: return
        icon.imageTintList = null
    }

    override fun onDestroy() {
        chatV2SessionSlot.invalidate()
        super.onDestroy()
        languageIdentifier?.close()
        translators.forEach {
            it.value.close()
        }
    }

    class SpaceTokenizer : MultiAutoCompleteTextView.Tokenizer {

        override fun findTokenStart(text: CharSequence, cursor: Int): Int {
            var i = cursor

            while (i > 0 && text[i - 1] != ' ') {
                i--
            }
            while (i < cursor && text[i] == ' ') {
                i++
            }

            return i
        }

        override fun findTokenEnd(text: CharSequence, cursor: Int): Int {
            var i = cursor
            val len = text.length

            while (i < len) {
                if (text[i] == ' ') {
                    return i
                } else {
                    i++
                }
            }

            return len
        }

        override fun terminateToken(text: CharSequence): CharSequence {
            val value = text.toString()
            return "${if (value.startsWith(':') && !value.endsWith(':')) value.substring(1) else value} "
        }
    }

    private fun restoreChatV2ViewportState(savedState: Bundle?): ChatViewportState {
        if (savedState == null) return ChatViewportState()
        val followMode = runCatching {
            com.github.andreyasadchy.xtra.ui.chat.v2.ui.FollowMode.valueOf(
                savedState.getString(KEY_V2_FOLLOW_MODE).orEmpty(),
            )
        }.getOrDefault(com.github.andreyasadchy.xtra.ui.chat.v2.ui.FollowMode.FOLLOWING_BOTTOM)
        val anchorId = savedState.getString(KEY_V2_ANCHOR_ID)?.takeIf { it.isNotBlank() }
        return ChatViewportState(
            followMode = followMode,
            newMessageCount = savedState.getInt(KEY_V2_NEW_MESSAGE_COUNT, 0),
            anchor = anchorId?.let {
                com.github.andreyasadchy.xtra.ui.chat.v2.ui.ChatViewportAnchor(
                    messageId = ChatMessageId(it),
                    topOffsetPx = savedState.getInt(KEY_V2_ANCHOR_OFFSET, 0),
                )
            },
        )
    }

    companion object {
        private const val KEY_IS_LIVE = "isLive"
        private const val KEY_SHARED_SESSION_ONLY = "sharedSessionOnly"
        internal const val KEY_CHANNEL_ID = "channel_id"
        internal const val KEY_CHANNEL_LOGIN = "channel_login"
        private const val KEY_CHANNEL_NAME = "channel_name"
        private const val KEY_STREAM_ID = "streamId"
        private const val KEY_VIDEO_ID = "videoId"
        private const val KEY_CREATED_AT = "createdAt"
        private const val KEY_CHAT_URL = "chatUrl"
        private const val KEY_START_TIME = "startTime"
        private const val KEY_COMPOSER_DRAFT = "composerDraft"
        private const val KEY_SEEN_PINNED_MESSAGE_ID = "seenPinnedMessageId"
        private const val KEY_DISPLAYED_PINNED_MESSAGE_ID = "displayedPinnedMessageId"
        private const val KEY_PINNED_MESSAGE_MINIMIZED = "pinnedMessageMinimized"
        private const val KEY_PINNED_EXPANSION_CHANGED_BY_USER = "pinnedExpansionChangedByUser"
        private const val KEY_DROP_CALLOUT_MINIMIZED = "dropCalloutMinimized"
        private const val COMPACT_OVERLAY_VIEWPORT_HEIGHT_DP = 640f
        private const val SPAM_STRIP_INTERACTION_HOLD_MS = 1_000L
        private const val SPAM_EMOTE_DOUBLE_TAP_WINDOW_MS = 1_200L
        private const val KEY_V2_FOLLOW_MODE = "chatV2FollowMode"
        private const val KEY_V2_NEW_MESSAGE_COUNT = "chatV2NewMessageCount"
        private const val KEY_V2_ANCHOR_ID = "chatV2AnchorId"
        private const val KEY_V2_ANCHOR_OFFSET = "chatV2AnchorOffset"

        fun newInstance(
            channelId: String?,
            channelLogin: String?,
            channelName: String?,
            streamId: String?,
            sharedSessionOnly: Boolean = false,
        ): ChatFragment {
            return ChatFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(KEY_IS_LIVE, true)
                    putString(KEY_CHANNEL_ID, channelId)
                    putString(KEY_CHANNEL_LOGIN, channelLogin)
                    putString(KEY_CHANNEL_NAME, channelName)
                    putString(KEY_STREAM_ID, streamId)
                    putBoolean(KEY_SHARED_SESSION_ONLY, sharedSessionOnly)
                }
            }
        }

        fun newInstance(channelId: String?, channelLogin: String?, videoId: String?, createdAt: String?, startTime: Int?): ChatFragment {
            return ChatFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(KEY_IS_LIVE, false)
                    putString(KEY_CHANNEL_ID, channelId)
                    putString(KEY_CHANNEL_LOGIN, channelLogin)
                    putString(KEY_VIDEO_ID, videoId)
                    putString(KEY_CREATED_AT, createdAt)
                    putInt(KEY_START_TIME, (startTime ?: -1))
                }
            }
        }

        fun newLocalInstance(channelId: String?, channelLogin: String?, createdAt: String?, chatUrl: String?): ChatFragment {
            return ChatFragment().apply {
                arguments = Bundle().apply {
                    putString(KEY_CHANNEL_ID, channelId)
                    putString(KEY_CHANNEL_LOGIN, channelLogin)
                    putString(KEY_CREATED_AT, createdAt)
                    putString(KEY_CHAT_URL, chatUrl)
                }
            }
        }
    }
}

internal fun shouldCaptureReplayComposerState(mode: ChatViewModel.ActiveChatMode): Boolean =
    mode !is ChatViewModel.ActiveChatMode.VideoReplay


