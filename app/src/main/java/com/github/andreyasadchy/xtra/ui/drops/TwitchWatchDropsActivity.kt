package com.github.andreyasadchy.xtra.ui.drops

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.XtraApp
import com.github.andreyasadchy.xtra.databinding.ActivityTwitchWatchDropsBinding
import com.github.andreyasadchy.xtra.repository.auth.TwitchWebSessionManager
import com.github.andreyasadchy.xtra.ui.login.TvRemotePointerController
import com.github.andreyasadchy.xtra.util.applyTheme
import com.github.andreyasadchy.xtra.util.isTelevision
import com.google.android.material.color.MaterialColors
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

/** Displays the logged-in Twitch Watch Drops & Swap experience using the shared Gecko profile. */
class TwitchWatchDropsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityTwitchWatchDropsBinding
    private lateinit var geckoView: GeckoView
    private lateinit var session: GeckoSession
    private lateinit var sessionManager: TwitchWebSessionManager
    private var tvPointerController: TvRemotePointerController? = null
    private var canGoBack = false
    private var channelUrl: String? = null
    private var activeTabIsInventory = false

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme()
        super.onCreate(savedInstanceState)
        binding = ActivityTwitchWatchDropsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.ime() or
                    WindowInsetsCompat.Type.displayCutout(),
            )
            view.updatePadding(
                left = insets.left,
                top = insets.top,
                right = insets.right,
                bottom = insets.bottom,
            )
            windowInsets
        }

        val channelLogin = intent.getStringExtra(EXTRA_CHANNEL_LOGIN)?.trim()?.takeIf { it.isNotEmpty() }
        val channelName = intent.getStringExtra(EXTRA_CHANNEL_NAME)?.trim()?.takeIf { it.isNotEmpty() }
        channelUrl = channelLogin?.let { "https://www.twitch.tv/${Uri.encode(it)}" }
        val initialUrl = channelUrl ?: TWITCH_DROPS_INVENTORY_URL
        activeTabIsInventory = channelUrl == null

        binding.title.text = channelName?.let {
            getString(R.string.sd2_watch_drops_title) + " · " + it
        } ?: getString(R.string.sd2_watch_drops_title)
        binding.channelTabButton.isVisible = channelUrl != null

        geckoView = binding.geckoView
        sessionManager = (application as XtraApp).xtraModule.twitchWebSessionManager

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (canGoBack && ::session.isInitialized) {
                    session.goBack()
                } else {
                    finish()
                }
            }
        })

        binding.backButton.setOnClickListener {
            if (canGoBack && ::session.isInitialized) {
                session.goBack()
            } else {
                finish()
            }
        }
        binding.closeButton.setOnClickListener { finish() }
        binding.reloadButton.setOnClickListener {
            if (::session.isInitialized) session.reload()
        }
        binding.channelTabButton.setOnClickListener {
            val target = channelUrl ?: return@setOnClickListener
            activeTabIsInventory = false
            updateTabAppearance()
            if (::session.isInitialized) session.loadUri(target)
        }
        binding.inventoryTabButton.setOnClickListener {
            activeTabIsInventory = true
            updateTabAppearance()
            if (::session.isInitialized) session.loadUri(TWITCH_DROPS_INVENTORY_URL)
        }

        if (isTelevision()) {
            binding.tvCursor.isVisible = true
            binding.tvRemoteHint.isVisible = true
            tvPointerController = TvRemotePointerController(
                binding.browserContainer,
                geckoView,
                binding.tvCursor,
                onBeforeClick = ::focusGeckoView,
            ).also { it.initialize() }
            binding.root.postDelayed({ binding.tvRemoteHint.isVisible = false }, 5_000L)
        }

        updateBackButton()
        updateTabAppearance()

        session = sessionManager.openWebPageSession(initialUrl)
        attachSessionDelegates(session)
        attachSession(session)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isTelevision()) {
            val imeVisible = ViewCompat.getRootWindowInsets(binding.root)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
            if (!imeVisible && tvPointerController?.handleKeyEvent(event) == true) return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun attachSessionDelegates(targetSession: GeckoSession) {
        targetSession.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                this@TwitchWatchDropsActivity.canGoBack = canGoBack
                updateBackButton()
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                session.loadUri(uri)
                return null
            }
        }
        targetSession.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                binding.progressBar.isVisible = true
                activeTabIsInventory = url.contains("/drops/inventory", ignoreCase = true)
                updateTabAppearance()
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                binding.progressBar.isVisible = false
            }

            override fun onProgressChange(session: GeckoSession, progress: Int) {
                binding.progressBar.progress = progress.coerceIn(0, 100)
                binding.progressBar.isVisible = progress in 1..99
            }
        }
    }

    private fun attachSession(value: GeckoSession) {
        geckoView.isFocusable = true
        geckoView.isFocusableInTouchMode = true
        val current = geckoView.session
        if (current !== value) {
            current?.setPriorityHint(GeckoSession.PRIORITY_DEFAULT)
            if (current != null) geckoView.releaseSession()
            geckoView.setSession(value)
        }
        value.setPriorityHint(GeckoSession.PRIORITY_HIGH)
        focusGeckoView()
    }

    private fun focusGeckoView() {
        geckoView.requestFocus()
        if (::session.isInitialized) session.setFocused(true)
    }

    private fun updateBackButton() {
        binding.backButton.alpha = if (canGoBack) 1f else 0.7f
    }

    private fun updateTabAppearance() {
        val activeColor = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorPrimary,
        )
        val inactiveColor = MaterialColors.getColor(
            binding.root,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
        )
        binding.channelTabButton.setTextColor(if (!activeTabIsInventory) activeColor else inactiveColor)
        binding.inventoryTabButton.setTextColor(if (activeTabIsInventory) activeColor else inactiveColor)
    }

    override fun onDestroy() {
        if (::session.isInitialized) session.setPriorityHint(GeckoSession.PRIORITY_DEFAULT)
        if (::geckoView.isInitialized) geckoView.releaseSession()
        if (!isChangingConfigurations && ::sessionManager.isInitialized && ::session.isInitialized) {
            sessionManager.closeWebPageSession(session)
        }
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_CHANNEL_LOGIN = "channel_login"
        private const val EXTRA_CHANNEL_NAME = "channel_name"
        private const val TWITCH_DROPS_INVENTORY_URL = "https://www.twitch.tv/drops/inventory"

        fun createIntent(
            context: Context,
            channelLogin: String?,
            channelName: String?,
        ): Intent = Intent(context, TwitchWatchDropsActivity::class.java).apply {
            putExtra(EXTRA_CHANNEL_LOGIN, channelLogin)
            putExtra(EXTRA_CHANNEL_NAME, channelName)
        }
    }
}
