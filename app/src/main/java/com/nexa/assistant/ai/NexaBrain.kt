package com.nexa.assistant.ai

import android.content.Context
import android.util.Base64
import com.nexa.assistant.BuildConfig
import com.nexa.assistant.handlers.CommunicationsHandler
import com.nexa.assistant.handlers.MediaSocialHandler
import com.nexa.assistant.handlers.ScreenContextHandler
import com.nexa.assistant.handlers.SystemUtilitiesHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class NexaReply(
    val text: String,
    val expectFollowup: Boolean = false
)

class NexaBrain(private val context: Context) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val groqHistory = mutableListOf<JSONObject>()

    private val systemPrompt = """
        You are Nexa, a fast, helpful Android voice assistant.
        Keep answers concise and natural for spoken voice output.
        If a command is ambiguous, ask one short clarifying question under 12 words.
        Never output raw LaTeX; use plain Unicode math symbols.
    """.trimIndent()

    fun reset() {
        groqHistory.clear()
    }

    suspend fun ask(prompt: String): NexaReply = withContext(Dispatchers.IO) {
        if (ScreenContextHandler.isScreenQuery(prompt)) {
            return@withContext handleScreenContext(prompt)
        }

        if (BuildConfig.GROQ_API_KEY.isNotBlank()) {
            try {
                return@withContext callGroqWithTools(prompt)
            } catch (_: Exception) {
            }
        }

        return@withContext callGemini(prompt, pngBytes = null)
    }

    suspend fun handleScreenContext(prompt: String): NexaReply = withContext(Dispatchers.IO) {
        val screenData = ScreenContextHandler.captureContext(context)
        val nodeText = screenData.nodeSnapshot?.summaryText
        val png = screenData.screenshotPng

        if (nodeText == null && png == null) {
            return@withContext NexaReply(
                "Please enable Nexa Accessibility Service or Screen Capture permission so I can read your screen."
            )
        }

        val enrichedPrompt = buildString {
            append("User question about their Android screen: ").append(prompt).append('\n')
            if (!nodeText.isNullOrBlank()) {
                append("\nAccessibility UI Tree:\n").append(nodeText)
            }
        }

        if (png != null && BuildConfig.GEMINI_API_KEY.isNotBlank()) {
            return@withContext callGemini(enrichedPrompt, pngBytes = png)
        }

        if (BuildConfig.GROQ_API_KEY.isNotBlank()) {
            try {
                return@withContext callGroqTextOnly(enrichedPrompt)
            } catch (_: Exception) {
            }
        }

        if (BuildConfig.GEMINI_API_KEY.isNotBlank()) {
            return@withContext callGemini(enrichedPrompt, pngBytes = png)
        }

        // Offline fallback using parsed node tree directly
        val fallbackSummary = nodeText ?: "Screen captured, but no AI API key is configured."
        return@withContext NexaReply(fallbackSummary)
    }

    private fun buildToolDeclarations(): JSONArray {
        fun fn(name: String, desc: String, props: JSONObject, req: List<String>) = JSONObject().apply {
            put("type", "function")
            put("function", JSONObject().apply {
                put("name", name)
                put("description", desc)
                put("parameters", JSONObject().apply {
                    put("type", "object")
                    put("properties", props)
                    put("required", JSONArray(req))
                })
            })
        }
        fun strProp(d: String) = JSONObject().put("type", "string").put("description", d)
        fun intProp(d: String) = JSONObject().put("type", "integer").put("description", d)
        fun boolProp(d: String) = JSONObject().put("type", "boolean").put("description", d)

        return JSONArray().apply {
            put(fn("send_whatsapp", "Send a WhatsApp message to a contact.", JSONObject().apply {
                put("contact", strProp("Contact name"))
                put("message", strProp("Message text"))
            }, listOf("contact", "message")))
            put(fn("call_whatsapp", "Start a WhatsApp voice or video call.", JSONObject().apply {
                put("contact", strProp("Contact name"))
                put("video", boolProp("True for video call"))
            }, listOf("contact")))
            put(fn("send_telegram", "Send a Telegram message to a contact.", JSONObject().apply {
                put("contact", strProp("Contact name"))
                put("message", strProp("Message text"))
            }, listOf("contact", "message")))
            put(fn("call_telegram", "Call a contact on Telegram.", JSONObject().apply {
                put("contact", strProp("Contact name"))
                put("video", boolProp("True for video call"))
            }, listOf("contact")))
            put(fn("play_youtube", "Search and play a video on YouTube.", JSONObject().apply {
                put("query", strProp("Video title or topic"))
            }, listOf("query")))
            put(fn("search_youtube", "Open YouTube search results.", JSONObject().apply {
                put("query", strProp("Search query"))
            }, listOf("query")))
            put(fn("scroll_feed", "Scroll videos or feeds on YouTube or Instagram.", JSONObject().apply {
                put("app", strProp("Optional app name: youtube or instagram"))
                put("direction", strProp("down or up"))
            }, listOf("direction")))
            put(fn("set_alarm", "Set an alarm.", JSONObject().apply {
                put("hour", intProp("24-hour 0..23"))
                put("minute", intProp("Minute 0..59"))
                put("label", strProp("Alarm label"))
            }, listOf("hour", "minute")))
            put(fn("set_timer", "Set a countdown timer.", JSONObject().apply {
                put("seconds", intProp("Duration in seconds"))
                put("label", strProp("Timer label"))
            }, listOf("seconds")))
            put(fn("open_app", "Open any installed Android app by name.", JSONObject().apply {
                put("app_name", strProp("App name"))
            }, listOf("app_name")))
        }
    }

    private fun executeTool(name: String, args: JSONObject): String {
        return when (name) {
            "send_whatsapp" -> CommunicationsHandler.sendWhatsAppMessage(
                context, args.optString("contact"), args.optString("message")
            )
            "call_whatsapp" -> CommunicationsHandler.callWhatsApp(
                context, args.optString("contact"), args.optBoolean("video", false)
            )
            "send_telegram" -> CommunicationsHandler.sendTelegramMessage(
                context, args.optString("contact"), args.optString("message")
            )
            "call_telegram" -> CommunicationsHandler.callTelegram(
                context, args.optString("contact"), args.optBoolean("video", false)
            )
            "play_youtube" -> MediaSocialHandler.playYouTube(context, args.optString("query"))
            "search_youtube" -> MediaSocialHandler.searchYouTube(context, args.optString("query"))
            "scroll_feed" -> MediaSocialHandler.scrollFeed(
                context, args.optString("app").ifBlank { null }, args.optString("direction", "down")
            )
            "set_alarm" -> SystemUtilitiesHandler.setAlarm(
                context, args.optInt("hour", 7), args.optInt("minute", 0), args.optString("label", "Nexa Alarm")
            )
            "set_timer" -> SystemUtilitiesHandler.setTimer(
                context, args.optInt("seconds", 60), args.optString("label", "Nexa Timer")
            )
            "open_app" -> SystemUtilitiesHandler.openApp(context, args.optString("app_name"))
            else -> "Unknown tool: $name"
        }
    }

    private fun callGroqTextOnly(prompt: String): NexaReply {
        val msgs = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt))
            put(JSONObject().put("role", "user").put("content", prompt))
        }
        val body = JSONObject().apply {
            put("model", "llama-3.3-70b-versatile")
            put("messages", msgs)
            put("max_tokens", 320)
        }.toString()

        val req = Request.Builder()
            .url("https://api.groq.com/openai/v1/chat/completions")
            .addHeader("Authorization", "Bearer ${BuildConfig.GROQ_API_KEY}")
            .post(body.toRequestBody(jsonType))
            .build()

        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Groq HTTP ${resp.code}")
            val json = JSONObject(resp.body?.string().orEmpty())
            val txt = json.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .optString("content", "Done.")
                .trim()
            return NexaReply(txt, expectFollowup = txt.endsWith("?"))
        }
    }

    private fun callGroqWithTools(prompt: String): NexaReply {
        groqHistory.add(JSONObject().put("role", "user").put("content", prompt))
        if (groqHistory.size > 10) groqHistory.removeAt(0)
        val tools = buildToolDeclarations()

        repeat(4) {
            val msgs = JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                groqHistory.forEach { put(it) }
            }
            val body = JSONObject().apply {
                put("model", "llama-3.3-70b-versatile")
                put("messages", msgs)
                put("tools", tools)
                put("tool_choice", "auto")
                put("max_tokens", 320)
            }.toString()

            val req = Request.Builder()
                .url("https://api.groq.com/openai/v1/chat/completions")
                .addHeader("Authorization", "Bearer ${BuildConfig.GROQ_API_KEY}")
                .post(body.toRequestBody(jsonType))
                .build()

            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Groq HTTP ${resp.code}")
                val json = JSONObject(resp.body?.string().orEmpty())
                val msg = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message")
                groqHistory.add(msg)

                val toolCalls = msg.optJSONArray("tool_calls")
                if (toolCalls == null || toolCalls.length() == 0) {
                    val txt = msg.optString("content", "Done.").trim()
                    return NexaReply(txt, expectFollowup = txt.endsWith("?"))
                }

                for (i in 0 until toolCalls.length()) {
                    val tc = toolCalls.getJSONObject(i)
                    val fn = tc.getJSONObject("function")
                    val fnName = fn.getString("name")
                    val fnArgs = try { JSONObject(fn.optString("arguments", "{}")) } catch (_: Exception) { JSONObject() }
                    val result = executeTool(fnName, fnArgs)
                    groqHistory.add(JSONObject().apply {
                        put("role", "tool")
                        put("tool_call_id", tc.getString("id"))
                        put("content", result)
                    })
                }
            }
        }
        return NexaReply("Done.")
    }

    private fun buildGeminiFunctionDeclarations(): JSONArray {
        val groqTools = buildToolDeclarations()
        val decls = JSONArray()
        for (i in 0 until groqTools.length()) {
            decls.put(groqTools.getJSONObject(i).getJSONObject("function"))
        }
        return JSONArray().put(JSONObject().put("function_declarations", decls))
    }

    private fun callGemini(prompt: String, pngBytes: ByteArray?): NexaReply {
        val parts = JSONArray().apply {
            if (pngBytes != null) {
                put(JSONObject().put("inline_data", JSONObject().apply {
                    put("mime_type", "image/png")
                    put("data", Base64.encodeToString(pngBytes, Base64.NO_WRAP))
                }))
            }
            put(JSONObject().put("text", prompt))
        }
        val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
        val tools = if (pngBytes == null) buildGeminiFunctionDeclarations() else null
        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent?key=${BuildConfig.GEMINI_API_KEY}"

        repeat(3) {
            val bodyObj = JSONObject().apply {
                put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                put("contents", contents)
                if (tools != null) put("tools", tools)
            }
            val req = Request.Builder().url(url).post(bodyObj.toString().toRequestBody(jsonType)).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return NexaReply("Could not reach AI service (${resp.code}).")
                val json = JSONObject(resp.body?.string().orEmpty())
                val candContent = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")
                    ?: return NexaReply("Done.")
                contents.put(candContent)

                val respParts = candContent.optJSONArray("parts") ?: JSONArray()
                val fnCalls = mutableListOf<JSONObject>()
                val textSb = StringBuilder()
                for (i in 0 until respParts.length()) {
                    val p = respParts.getJSONObject(i)
                    p.optJSONObject("functionCall")?.let { fnCalls.add(it) }
                    if (p.has("text")) textSb.append(p.optString("text"))
                }

                if (fnCalls.isEmpty()) {
                    val text = textSb.toString().trim()
                    return NexaReply(text.ifBlank { "Done." }, expectFollowup = text.endsWith("?"))
                }

                val fnRespParts = JSONArray()
                for (fc in fnCalls) {
                    val fnName = fc.getString("name")
                    val fnArgs = fc.optJSONObject("args") ?: JSONObject()
                    val result = executeTool(fnName, fnArgs)
                    fnRespParts.put(JSONObject().put("functionResponse", JSONObject().apply {
                        put("name", fnName)
                        put("response", JSONObject().put("result", result))
                    }))
                }
                contents.put(JSONObject().put("role", "user").put("parts", fnRespParts))
            }
        }
        return NexaReply("Done.")
    }
}
