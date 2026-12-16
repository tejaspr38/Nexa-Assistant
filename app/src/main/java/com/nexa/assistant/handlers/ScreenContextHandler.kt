package com.nexa.assistant.handlers

import android.content.Context
import com.nexa.assistant.accessibility.NexaAccessibilityService
import com.nexa.assistant.accessibility.ScreenNodeSnapshot
import com.nexa.assistant.vision.ScreenVisionManager

data class ScreenContextData(
    val nodeSnapshot: ScreenNodeSnapshot?,
    val screenshotPng: ByteArray?
)

/**
 * Captures active screen context by combining AccessibilityService node-tree parsing
 * with optional MediaProjection screenshot capture.
 */
object ScreenContextHandler {

    fun isScreenQuery(prompt: String): Boolean {
        val low = prompt.lowercase()
        val triggers = listOf(
            "what's on my screen", "whats on my screen", "what is on my screen",
            "read my screen", "look at my screen", "see my screen",
            "summarize this screen", "summarize my screen", "on my screen", "on this screen"
        )
        return triggers.any { it in low }
    }

    suspend fun captureContext(context: Context): ScreenContextData {
        val snapshot = NexaAccessibilityService.instance?.captureScreenNodeSnapshot()
        val png = if (ScreenVisionManager.hasConsent()) {
            ScreenVisionManager.captureScreenPng(context)
        } else {
            null
        }
        return ScreenContextData(nodeSnapshot = snapshot, screenshotPng = png)
    }
}
