package com.github.andreyasadchy.xtra.ui.main

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.github.andreyasadchy.xtra.XtraApp

class LiveUpdateActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val module = (context.applicationContext as? XtraApp)?.xtraModule ?: return
        when (intent.action) {
            ACTION_UNPIN_PREDICTION -> module.predictionLiveUpdateManager.untrack()
            ACTION_UNPIN_DROPS -> module.dropsLiveUpdateManager.untrack(
                rememberDismissed = true,
                explicitDropId = intent.getStringExtra(EXTRA_DROP_ID),
                explicitCampaignId = intent.getStringExtra(EXTRA_CAMPAIGN_ID),
            )
            ACTION_CLOSE_CHAT_BUBBLE -> module.chatBubbleManager.close()
            ACTION_UNPIN_VIP_LIVE -> LiveNotificationNotifier(context).cancelLiveNotification(
                intent.getStringExtra(EXTRA_CHANNEL_ID),
            )
        }
    }

    companion object {
        const val ACTION_UNPIN_PREDICTION = "com.github.andreyasadchy.xtra.UNPIN_PREDICTION"
        const val ACTION_UNPIN_DROPS = "com.github.andreyasadchy.xtra.UNPIN_DROPS"
        const val ACTION_CLOSE_CHAT_BUBBLE = "com.github.andreyasadchy.xtra.CLOSE_CHAT_BUBBLE"
        const val ACTION_UNPIN_VIP_LIVE = "com.github.andreyasadchy.xtra.UNPIN_VIP_LIVE"
        const val EXTRA_CHANNEL_ID = "channel_id"
        const val EXTRA_DROP_ID = "drop_id"
        const val EXTRA_CAMPAIGN_ID = "campaign_id"
    }
}
