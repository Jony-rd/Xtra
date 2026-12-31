package com.github.andreyasadchy.xtra.util.badges

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.model.ui.TwitchGlobalBadge
import com.github.andreyasadchy.xtra.ui.drops.DropsFragment
import com.github.andreyasadchy.xtra.ui.main.LiveIslandHelper
import com.github.andreyasadchy.xtra.ui.main.MainActivity

/** "New badge" alert. One notification holds every new badge of a check, styled for Super Island. */
internal object BadgeAlertNotifier {
    private const val CHANNEL_ID = "badge-alerts"
    private const val NOTIFICATION_ID = 7301
    private const val REQUEST_CODE = 7301

    private val BADGE_ACCENT_PRIMARY = Color.parseColor("#FF7C3AED")
    private val BADGE_ACCENT_SECONDARY = Color.parseColor("#FF06B6D4")
    private val BADGE_ACCENT_HIGHLIGHT = Color.parseColor("#FFFDE047")

    fun notify(
        context: Context,
        badges: List<TwitchGlobalBadge>,
        badgeBitmap: Bitmap? = null,
    ) {
        if (badges.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        ensureChannel(context, manager)

        val title = context.getString(R.string.badge_alert_title)
        val firstBadgeTitle = badges.first().title.trim()
        val text = if (badges.size == 1) {
            context.getString(R.string.badge_alert_single, firstBadgeTitle)
        } else {
            context.getString(R.string.badge_alert_many, badges.size)
        }
        val chipLabel = if (badges.size == 1) {
            firstBadgeTitle.take(12).ifBlank { "New badge" }
        } else {
            "${badges.size} badges"
        }
        val islandIcon = LiveIslandHelper.renderColorfulIslandIcon(
            artwork = badgeBitmap,
            accentPrimary = BADGE_ACCENT_PRIMARY,
            accentSecondary = BADGE_ACCENT_SECONDARY,
            accentHighlight = BADGE_ACCENT_HIGHLIGHT,
            fallbackLetter = firstBadgeTitle.ifBlank { "B" },
            progressPercent = null,
            showLiveDot = false,
            sizePx = 144,
        )
        val extras = Bundle()
        LiveIslandHelper.applyHyperOsBadgeIslandExtras(
            extras = extras,
            title = title,
            subtitle = text,
            chipLabel = chipLabel,
            accentPrimary = BADGE_ACCENT_PRIMARY,
            accentSecondary = BADGE_ACCENT_SECONDARY,
            accentHighlight = BADGE_ACCENT_HIGHLIGHT,
            badgeBitmap = islandIcon,
        )
        val contentIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            Intent(context, MainActivity::class.java).apply {
                action = MainActivity.INTENT_OPEN_DROPS
                putExtra(MainActivity.EXTRA_DROPS_TAB, DropsFragment.TAB_BADGES)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setColor(BADGE_ACCENT_PRIMARY)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setLargeIcon(islandIcon)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .addExtras(extras)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun ensureChannel(context: Context, manager: NotificationManagerCompat) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.badge_alerts_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
    }
}
