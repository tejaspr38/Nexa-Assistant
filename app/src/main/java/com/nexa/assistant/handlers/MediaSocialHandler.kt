package com.nexa.assistant.handlers

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.nexa.assistant.accessibility.NexaAccessibilityService
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Handles YouTube video search/playback and automated scrolling for YouTube, Shorts,
 * Instagram feeds, and Instagram Reels.
 */
object MediaSocialHandler {

    private const val YOUTUBE_PACKAGE = "com.google.android.youtube"
    private const val INSTAGRAM_PACKAGE = "com.instagram.android"

    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    fun playYouTube(context: Context, query: String): String {
        val clean = query.trim()
        if (clean.isEmpty()) return "Tell me what video you want to play on YouTube."

        var videoId: String? = null
        try {
            val searchUrl = "https://www.youtube.com/results?search_query=${URLEncoder.encode(clean, "UTF-8")}"
            val req = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
                .build()
            http.newCall(req).execute().use { resp ->
                val html = resp.body?.string().orEmpty()
                val match = Regex("\"videoId\":\"([A-Za-z0-9_-]{11})\"").find(html)
                videoId = match?.groupValues?.get(1)
            }
        } catch (_: Exception) {
        }

        val uri = if (videoId != null) {
            Uri.parse("vnd.youtube:$videoId")
        } else {
            Uri.parse("https://www.youtube.com/results?search_query=${URLEncoder.encode(clean, "UTF-8")}")
        }

        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            if (videoId != null) "Playing $clean on YouTube." else "Searching YouTube for $clean."
        } catch (_: Exception) {
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=${URLEncoder.encode(clean, "UTF-8")}")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(webIntent)
            "Opening YouTube for $clean."
        }
    }

    fun searchYouTube(context: Context, query: String): String {
        val clean = query.trim()
        if (clean.isEmpty()) return "What should I search for on YouTube?"
        val intent = Intent(Intent.ACTION_SEARCH).apply {
            setPackage(YOUTUBE_PACKAGE)
            putExtra("query", clean)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            "Searching YouTube for $clean."
        } catch (_: Exception) {
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://www.youtube.com/results?search_query=${URLEncoder.encode(clean, "UTF-8")}")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(webIntent)
            "Opening YouTube search for $clean."
        }
    }

    fun openShortsOrReels(context: Context, platform: String): String {
        val low = platform.lowercase()
        return when {
            "instagram" in low || "reel" in low -> {
                val launch = context.packageManager.getLaunchIntentForPackage(INSTAGRAM_PACKAGE)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launch)
                    NexaAccessibilityService.instance?.clickButtonByLabels(
                        labels = listOf("reels"),
                        targetPackage = INSTAGRAM_PACKAGE,
                        timeoutMs = 3500L
                    )
                    "Opening Instagram Reels."
                } else {
                    "Instagram is not installed."
                }
            }
            else -> {
                val shortsIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/shorts")).apply {
                    setPackage(YOUTUBE_PACKAGE)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(shortsIntent)
                    "Opening YouTube Shorts."
                } catch (_: Exception) {
                    "YouTube is not installed."
                }
            }
        }
    }

    fun scrollFeed(
        context: Context,
        appName: String? = null,
        direction: String = "down",
        count: Int = 1
    ): String {
        val acc = NexaAccessibilityService.instance
            ?: return "Enable Nexa Accessibility Service in Settings so I can scroll videos."

        var switchedApp = false
        if (!appName.isNullOrBlank()) {
            val low = appName.lowercase()
            val pkg = when {
                "instagram" in low -> INSTAGRAM_PACKAGE
                "youtube" in low -> YOUTUBE_PACKAGE
                else -> null
            }
            if (pkg != null) {
                context.packageManager.getLaunchIntentForPackage(pkg)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(it)
                    switchedApp = true
                }
            }
        }

        val dir = if (direction.lowercase() == "up") "up" else "down"
        val initialDelay = if (switchedApp) 1100L else 0L
        acc.scrollVertical(dir, count, initialDelay)
        return "Scrolling $dir${if (!appName.isNullOrBlank()) " in $appName" else ""}."
    }
}
