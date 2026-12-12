package com.github.andreyasadchy.xtra.util.badges

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.github.andreyasadchy.xtra.R
import com.github.andreyasadchy.xtra.model.ui.TwitchGlobalBadge
import com.github.andreyasadchy.xtra.ui.drops.DropsFragment
import com.github.andreyasadchy.xtra.ui.main.MainActivity

/** "New badge" alert. One notification holds every new badge of a check. */
internal object BadgeAlertNotifier {
    private const val CHANNEL_ID = "badge-alerts"
    private const val NOTIFICATION_ID = 7301
    private const val REQUEST_CODE = 7301

    fun notify(context: Context, badges: List<TwitchGlobalBadge>) {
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

        val text = if (badges.size == 1) {
            context.getString(R.string.badge_alert_single, badges.first().title)
        } else {
            context.getString(R.string.badge_alert_many, badges.size)
        }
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
            .setSmallIcon(R.drawable.notification_icon)
            .setContentTitle(context.getString(R.string.badge_alert_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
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
