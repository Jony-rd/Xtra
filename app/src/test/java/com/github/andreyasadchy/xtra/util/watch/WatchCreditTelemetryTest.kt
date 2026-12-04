package com.github.andreyasadchy.xtra.util.watch

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Base64

class WatchCreditTelemetryTest {
    @Test
    fun minuteWatchedPayloadUsesAnEventArray() {
        val payload = WatchCreditTelemetry.buildMinuteWatchedPayload(
            WatchCreditSession(
                broadcastId = "broadcast-1",
                channelId = "channel-1",
                channelLogin = "channel",
                userId = "user-1",
            ),
            minutesLogged = 3,
            secondsOffset = 37,
            clientTimeMillis = 1_704_116_262_123L,
            game = "Game",
            gameId = "1234",
        )
        val root = Json.parseToJsonElement(payload)
        assertTrue(root is JsonArray)
        val event = (root as JsonArray).single().jsonObject
        assertEquals("minute-watched", event["event"]?.jsonPrimitive?.content)
        val properties = event["properties"]!!.jsonObject
        assertEquals("broadcast-1", properties["broadcast_id"]?.jsonPrimitive?.content)
        assertEquals("channel-1", properties["channel_id"]?.jsonPrimitive?.content)
        assertEquals("channel", properties["channel"]?.jsonPrimitive?.content)
        assertEquals("user-1", properties["user_id"]?.jsonPrimitive?.content)
        assertTrue(properties["user_id"]!!.jsonPrimitive.isString)
        assertEquals("2024-01-01T13:37:42.123Z", properties["client_time"]?.jsonPrimitive?.content)
        assertEquals("Game", properties["game"]?.jsonPrimitive?.content)
        assertEquals("1234", properties["game_id"]?.jsonPrimitive?.content)
        assertEquals("channel", properties["location"]?.jsonPrimitive?.content)
        assertEquals("site", properties["player"]?.jsonPrimitive?.content)
        assertEquals("3", properties["minutes_logged"]?.jsonPrimitive?.content)
        assertEquals("37", properties["seconds_offset"]?.jsonPrimitive?.content)
        assertEquals("true", properties["live"]?.jsonPrimitive?.content)
        assertEquals("true", properties["is_live"]?.jsonPrimitive?.content)
        assertEquals("true", properties["logged_in"]?.jsonPrimitive?.content)
        assertEquals("false", properties["hidden"]?.jsonPrimitive?.content)
        assertEquals("false", properties["muted"]?.jsonPrimitive?.content)
    }

    @Test
    fun minuteWatchedPayloadUsesNumericUserIdWhenNumeric() {
        val payload = WatchCreditTelemetry.buildMinuteWatchedPayload(
            WatchCreditSession(
                broadcastId = "broadcast-1",
                channelId = "channel-1",
                channelLogin = "channel",
                userId = "123456789",
            ),
            minutesLogged = 1,
            secondsOffset = 15,
            clientTimeMillis = 1_704_116_262_123L,
        )
        val properties = (Json.parseToJsonElement(payload) as JsonArray).single().jsonObject["properties"]!!.jsonObject
        val userIdPrimitive = properties["user_id"]!!.jsonPrimitive
        assertFalse(userIdPrimitive.isString)
        assertEquals(123456789L, userIdPrimitive.long)
    }

    @Test
    fun minuteWatchedPayloadRespectsHiddenAndMutedFlags() {
        val payload = WatchCreditTelemetry.buildMinuteWatchedPayload(
            WatchCreditSession(
                broadcastId = "broadcast-2",
                channelId = "channel-2",
                channelLogin = "channel2",
                userId = "user-1",
            ),
            minutesLogged = 1,
            secondsOffset = 12,
            clientTimeMillis = 1_704_116_262_123L,
            hidden = true,
            muted = true,
        )
        val properties = (Json.parseToJsonElement(payload) as JsonArray).single().jsonObject["properties"]!!.jsonObject
        assertEquals("true", properties["hidden"]?.jsonPrimitive?.content)
        assertEquals("true", properties["muted"]?.jsonPrimitive?.content)
    }

    @Test
    fun encodeSpadeDataFormPercentEncodesBase64AndRoundTripsJson() {
        // Choose bytes whose Base64 includes '+', '/', and '=' padding.
        val sampleJson = "[{\"a\":\"?>?>?\"}]"
        val form = WatchCreditTelemetry.encodeSpadeDataForm(sampleJson)
        assertTrue(form.startsWith("data="))
        val encodedValue = form.removePrefix("data=")
        assertFalse(encodedValue.contains("+"))
        assertFalse(encodedValue.contains("/"))
        assertFalse(encodedValue.contains("="))
        val base64 = URLDecoder.decode(encodedValue, StandardCharsets.UTF_8.name())
        val decodedJson = String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8)
        assertEquals(sampleJson, decodedJson)
    }

    @Test
    fun directSpadeUrlParserSupportsAllKnownPropertyNames() {
        assertEquals(
            "https://spade.twitch.tv/track",
            WatchCreditTelemetry.extractSpadeUrl("{\"spadeUrl\":\"https:\\/\\/spade.twitch.tv/track\"}"),
        )
        assertEquals(
            "https://spade.twitch.tv/track",
            WatchCreditTelemetry.extractSpadeUrl("{\"spade_url\":\"https://spade.twitch.tv/track\"}"),
        )
        assertEquals(
            "https://spade.twitch.tv/track",
            WatchCreditTelemetry.extractSpadeUrl("{\"beacon_url\":\"https://spade.twitch.tv/track\"}"),
        )
    }

    @Test
    fun settingsUrlParserSupportsStaticTwitchCdnPath() {
        assertEquals(
            "https://static.twitchcdn.net/config/settings.a-b_c.123.js",
            WatchCreditTelemetry.extractSettingsUrl(
                "<script src=\"https://static.twitchcdn.net/config/settings.a-b_c.123.js\"></script>",
            ),
        )
    }

    @Test
    fun settingsUrlParserSupportsAssetsTwitchPath() {
        assertEquals(
            "https://assets.twitch.tv/config/settings.abc-def.js",
            WatchCreditTelemetry.extractSettingsUrl(
                "<script src=\"https://assets.twitch.tv/config/settings.abc-def.js\"></script>",
            ),
        )
    }

    @Test
    fun settingsUrlParserNormalizesEscapedSlashes() {
        assertEquals(
            "https://static.twitchcdn.net/config/settings.escaped-name.js",
            WatchCreditTelemetry.extractSettingsUrl(
                """<script src="https:\/\/static.twitchcdn.net\/config\/settings.escaped-name.js"></script>""",
            ),
        )
    }

    @Test
    fun minuteWatchedPayloadIncludesTrimmedDeviceIdWhenProvided() {
        val payload = WatchCreditTelemetry.buildMinuteWatchedPayload(
            WatchCreditSession(
                broadcastId = "broadcast-3",
                channelId = "channel-3",
                channelLogin = "channel3",
                userId = "user-1",
            ),
            minutesLogged = 1,
            secondsOffset = 15,
            clientTimeMillis = 1_704_116_262_123L,
            deviceId = "  dev123abc  ",
        )
        val properties = (Json.parseToJsonElement(payload) as JsonArray).single().jsonObject["properties"]!!.jsonObject
        assertEquals("dev123abc", properties["device_id"]?.jsonPrimitive?.content)
    }

    @Test
    fun minuteWatchedPayloadOmitsUserIdWhenGuestLoggedOut() {
        val payload = WatchCreditTelemetry.buildMinuteWatchedPayload(
            WatchCreditSession(
                broadcastId = "broadcast-4",
                channelId = "channel-4",
                channelLogin = "channel4",
                userId = "123456789",
            ),
            minutesLogged = 1,
            secondsOffset = 45,
            clientTimeMillis = 1_704_116_262_123L,
            deviceId = "guestdev999",
            loggedIn = false,
        )
        val properties = (Json.parseToJsonElement(payload) as JsonArray).single().jsonObject["properties"]!!.jsonObject
        assertEquals("false", properties["logged_in"]?.jsonPrimitive?.content)
        assertNull(properties["user_id"])
        assertEquals("guestdev999", properties["device_id"]?.jsonPrimitive?.content)
    }

    @Test
    fun extractCookieValueReadsUniqueIdFromCookieHeader() {
        val header = "twilight-user={}; unique_id=abc123def456; server_session_id=xyz"
        assertEquals("abc123def456", WatchCreditTelemetry.extractCookieValue(header, "unique_id"))
        assertNull(WatchCreditTelemetry.extractCookieValue(header, "missing"))
    }

    @Test
    fun statusPolicyAcceptsSuccessfulResponsesIncludingNoContent() {
        assertTrue(WatchCreditTelemetry.isSuccessfulStatus(200))
        assertTrue(WatchCreditTelemetry.isSuccessfulStatus(204))
        assertFalse(WatchCreditTelemetry.isSuccessfulStatus(199))
        assertFalse(WatchCreditTelemetry.isSuccessfulStatus(300))
    }
}
