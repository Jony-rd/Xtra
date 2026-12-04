package com.github.andreyasadchy.xtra.util.watch

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class WatchCreditSession(
    val broadcastId: String,
    val channelId: String,
    val channelLogin: String,
    val userId: String,
    val playbackSessionId: Long? = null,
)

internal data class WatchCreditMinute(
    val minutesLogged: Int,
    val secondsOffset: Int,
)

object WatchCreditTelemetry {
    const val LOG_TAG = "XtraWatchCredit"
    const val WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val WEB_ORIGIN = "https://www.twitch.tv"
    const val WEB_REFERER = "https://www.twitch.tv/"

    private val spadeUrlRegex = Regex(
        """(?i)[\"']?(?:spadeUrl|spade_url|beacon_url)[\"']?\s*:\s*[\"'](https?://[^\"'\s<>]+)[\"']""",
    )
    private val settingsUrlRegex = Regex(
        """https://(?:static\.twitchcdn\.net|assets\.twitch\.tv)/config/settings[^\"'\\\s<>]*\.js(?:\?[^\"'\\\s<>]*)?""",
        RegexOption.IGNORE_CASE,
    )

    fun buildMinuteWatchedPayload(
        session: WatchCreditSession,
        minutesLogged: Int,
        secondsOffset: Int,
        clientTimeMillis: Long = System.currentTimeMillis(),
        game: String? = null,
        gameId: String? = null,
        hidden: Boolean = false,
        muted: Boolean = false,
        deviceId: String? = null,
        loggedIn: Boolean = true,
    ): String {
        require(minutesLogged > 0) { "minutesLogged must be positive" }
        require(secondsOffset in 0..59) { "secondsOffset must be in 0..59" }
        return buildJsonArray {
            add(buildJsonObject {
                put("event", "minute-watched")
                putJsonObject("properties") {
                    put("broadcast_id", session.broadcastId)
                    put("channel_id", session.channelId)
                    put("channel", session.channelLogin)
                    put("client_time", formatClientTime(clientTimeMillis))
                    deviceId?.trim()?.takeIf { it.isNotEmpty() }?.let {
                        put("device_id", it)
                    }
                    // Twitch's current minute-watched payload includes both category
                    // fields, even when the player has not received category metadata yet.
                    put("game", game.orEmpty())
                    put("game_id", gameId.orEmpty())
                    put("hidden", hidden)
                    put("is_live", true)
                    put("live", true)
                    put("logged_in", loggedIn)
                    put("location", "channel")
                    put("minutes_logged", minutesLogged)
                    put("muted", muted)
                    put("player", "site")
                    put("seconds_offset", secondsOffset)
                    if (loggedIn && session.userId.isNotBlank()) {
                        val numericUserId = session.userId.toLongOrNull()
                        if (numericUserId != null) {
                            put("user_id", numericUserId)
                        } else {
                            put("user_id", session.userId)
                        }
                    }
                }
            })
        }
            .toString()
    }

    fun extractSpadeUrl(content: String): String? = spadeUrlRegex
        .find(content.replace("\\/", "/"))
        ?.groupValues
        ?.getOrNull(1)

    fun extractSettingsUrl(content: String): String? = settingsUrlRegex
        .find(content.replace("\\/", "/"))
        ?.value

    fun encodeSpadeDataForm(payloadJson: String): String {
        val base64 = Base64.getEncoder().encodeToString(payloadJson.toByteArray(StandardCharsets.UTF_8))
        return "data=" + URLEncoder.encode(base64, StandardCharsets.UTF_8.name())
    }

    fun extractCookieValue(cookieHeader: String?, name: String): String? {
        if (cookieHeader.isNullOrBlank() || name.isBlank()) return null
        return cookieHeader
            .split(';')
            .asSequence()
            .map { it.trim() }
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val key = part.substring(0, idx).trim()
                val value = part.substring(idx + 1).trim().trim('"')
                if (key == name && value.isNotEmpty()) value else null
            }
            .firstOrNull()
    }

    fun isSuccessfulStatus(statusCode: Int): Boolean = statusCode in 200..299

    private fun formatClientTime(timeMillis: Long): String = SimpleDateFormat(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        Locale.US,
    ).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date(timeMillis))
}
