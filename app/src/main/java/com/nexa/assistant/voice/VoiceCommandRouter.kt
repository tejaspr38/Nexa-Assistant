package com.nexa.assistant.voice

import android.content.Context
import com.nexa.assistant.ai.NexaBrain
import com.nexa.assistant.ai.NexaReply
import com.nexa.assistant.handlers.CommunicationsHandler
import com.nexa.assistant.handlers.MediaSocialHandler
import com.nexa.assistant.handlers.ScreenContextHandler
import com.nexa.assistant.handlers.SystemUtilitiesHandler

/**
 * Central voice-command router:
 * 1. Runs fast-path deterministic intent/command matching across all feature handlers.
 * 2. Routes screen-context queries to [NexaBrain.handleScreenContext].
 * 3. Falls back to [NexaBrain.ask] for natural-language tool calling and general Q&A.
 */
class VoiceCommandRouter(private val context: Context) {

    private val brain = NexaBrain(context.applicationContext)

    fun resetConversation() {
        brain.reset()
    }

    suspend fun route(rawCommand: String): NexaReply {
        val cleaned = rawCommand.trim()
        if (cleaned.isEmpty()) {
            return NexaReply("I didn't catch that. What would you like me to do?", expectFollowup = true)
        }

        tryFastPath(cleaned)?.let { return it }

        if (ScreenContextHandler.isScreenQuery(cleaned)) {
            return brain.handleScreenContext(cleaned)
        }

        return brain.ask(cleaned)
    }

    private fun tryFastPath(prompt: String): NexaReply? {
        val low = prompt.trim().lowercase().trimEnd('.', '!', '?')

        // 1. Media & Social Scrolling
        if (low in listOf("scroll down", "next video", "next reel", "next short", "next")) {
            return NexaReply(MediaSocialHandler.scrollFeed(context, direction = "down"))
        }
        if (low in listOf("scroll up", "previous video", "previous reel", "previous short", "back")) {
            return NexaReply(MediaSocialHandler.scrollFeed(context, direction = "up"))
        }
        if ("scroll" in low && ("instagram" in low || "reels" in low || "reel" in low)) {
            val dir = if ("up" in low) "up" else "down"
            return NexaReply(MediaSocialHandler.scrollFeed(context, "instagram", dir))
        }
        if ("scroll" in low && ("youtube" in low || "shorts" in low || "short" in low)) {
            val dir = if ("up" in low) "up" else "down"
            return NexaReply(MediaSocialHandler.scrollFeed(context, "youtube", dir))
        }
        if (low in listOf("open youtube shorts", "youtube shorts", "open shorts")) {
            return NexaReply(MediaSocialHandler.openShortsOrReels(context, "youtube"))
        }
        if (low in listOf("open instagram reels", "instagram reels", "open reels")) {
            return NexaReply(MediaSocialHandler.openShortsOrReels(context, "instagram"))
        }
        Regex("""^search\s+(.+?)\s+on\s+youtube$""").find(low)?.let { m ->
            return NexaReply(MediaSocialHandler.searchYouTube(context, m.groupValues[1]))
        }
        Regex("""^play\s+(.+?)\s+on\s+youtube$""").find(low)?.let { m ->
            return NexaReply(MediaSocialHandler.playYouTube(context, m.groupValues[1]))
        }

        // 2. Communications (WhatsApp & Telegram)
        Regex("""^(?:video\s+)?call\s+(.+?)\s+on\s+whatsapp$""").find(low)?.let { m ->
            val video = low.startsWith("video")
            return NexaReply(CommunicationsHandler.callWhatsApp(context, m.groupValues[1], video))
        }
        Regex("""^(?:video\s+)?call\s+(.+?)\s+on\s+telegram$""").find(low)?.let { m ->
            val video = low.startsWith("video")
            return NexaReply(CommunicationsHandler.callTelegram(context, m.groupValues[1], video))
        }
        Regex("""^(?:send\s+)?whatsapp\s+(?:message\s+)?to\s+(.+?)\s+(?:saying|that|:)\s+(.+)$""").find(low)?.let { m ->
            return NexaReply(CommunicationsHandler.sendWhatsAppMessage(context, m.groupValues[1], m.groupValues[2]))
        }
        Regex("""^(?:message|text)\s+(.+?)\s+on\s+whatsapp\s+(?:saying\s+)?(.+)$""").find(low)?.let { m ->
            return NexaReply(CommunicationsHandler.sendWhatsAppMessage(context, m.groupValues[1], m.groupValues[2]))
        }
        Regex("""^(?:send\s+)?telegram\s+(?:message\s+)?to\s+(.+?)\s+(?:saying|that|:)\s+(.+)$""").find(low)?.let { m ->
            return NexaReply(CommunicationsHandler.sendTelegramMessage(context, m.groupValues[1], m.groupValues[2]))
        }
        Regex("""^(?:message|text)\s+(.+?)\s+on\s+telegram\s+(?:saying\s+)?(.+)$""").find(low)?.let { m ->
            return NexaReply(CommunicationsHandler.sendTelegramMessage(context, m.groupValues[1], m.groupValues[2]))
        }

        // 3. System Utilities (Alarms, Timers & App Launcher)
        Regex("""^(?:set\s+)?(?:a\s+)?timer\s+for\s+(\d+)\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)$""")
            .find(low)?.let { m ->
                val n = m.groupValues[1].toIntOrNull() ?: 1
                val unit = m.groupValues[2]
                val secs = when {
                    unit.startsWith("h") -> n * 3600
                    unit.startsWith("m") -> n * 60
                    else -> n
                }
                return NexaReply(SystemUtilitiesHandler.setTimer(context, secs))
            }

        Regex("""^(?:set\s+)?(?:an\s+)?alarm\s+(?:for\s+)?(\d{1,2})(?::(\d{2}))?\s*(am|pm)?$""")
            .find(low)?.let { m ->
                var hr = m.groupValues[1].toIntOrNull() ?: 7
                val min = m.groupValues[2].toIntOrNull() ?: 0
                val ampm = m.groupValues[3]
                if (ampm == "pm" && hr < 12) hr += 12
                if (ampm == "am" && hr == 12) hr = 0
                return NexaReply(SystemUtilitiesHandler.setAlarm(context, hr, min))
            }

        Regex("""^(?:open|launch)\s+(.+)$""").find(low)?.let { m ->
            return NexaReply(SystemUtilitiesHandler.openApp(context, m.groupValues[1]))
        }

        return null
    }
}
