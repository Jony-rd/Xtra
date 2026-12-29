package com.github.andreyasadchy.xtra.util.badges

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.github.andreyasadchy.xtra.XtraApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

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
            val badgeBitmap = fetchBadgeBitmap(newBadges.firstOrNull()?.imageUrl)
            BadgeAlertNotifier.notify(applicationContext, newBadges, badgeBitmap)
        }
        return Result.success()
    }

    private suspend fun fetchBadgeBitmap(url: String?): Bitmap? = withContext(Dispatchers.IO) {
        val cleanUrl = url?.trim()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?: return@withContext null
        runCatching {
            val connection = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
                instanceFollowRedirects = true
            }
            try {
                connection.inputStream.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }
}
