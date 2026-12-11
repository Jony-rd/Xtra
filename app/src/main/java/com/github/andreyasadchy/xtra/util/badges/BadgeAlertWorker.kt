package com.github.andreyasadchy.xtra.util.badges

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.github.andreyasadchy.xtra.XtraApp

class BadgeAlertWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val application = applicationContext.applicationContext as? XtraApp
            ?: return Result.success()
        val repository = application.xtraModule.badgeLibraryRepository
        val state = repository.refresh()
        if (state.error != null && state.badges.isEmpty()) return Result.retry()
        val newBadges = repository.newBadges(state.badges)
        if (newBadges.isNotEmpty()) {
            BadgeAlertNotifier.notify(applicationContext, newBadges)
        }
        return Result.success()
    }
}
