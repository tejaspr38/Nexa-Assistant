package com.nexa.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * AccessibilityService powering Nexa's UI automation (WhatsApp/Telegram Send & Call),
 * vertical feed/Reels/Shorts scrolling, and active window node-tree inspection.
 */
class NexaAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: NexaAccessibilityService? = null
            private set
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    /**
     * Parses the currently active window's AccessibilityNodeInfo tree into a structured snapshot.
     */
    fun captureScreenNodeSnapshot(): ScreenNodeSnapshot? {
        return ScreenNodeParser.parse(rootInActiveWindow)
    }

    /**
     * Smoothly swipe/scroll vertically on YouTube, YouTube Shorts, Instagram Reels, or any feed.
     * [direction] = "down" (scrolls to next video/lower content) or "up" (scrolls back up).
     */
    fun scrollVertical(direction: String = "down", repeats: Int = 1, initialDelayMs: Long = 0L) {
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val startY = if (direction == "down") dm.heightPixels * 0.76f else dm.heightPixels * 0.28f
        val endY = if (direction == "down") dm.heightPixels * 0.24f else dm.heightPixels * 0.76f

        repeat(repeats.coerceIn(1, 5)) { idx ->
            handler.postDelayed({
                val path = Path().apply {
                    moveTo(x, startY)
                    lineTo(x, endY)
                }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, 280L))
                    .build()
                dispatchGesture(gesture, null, null)
            }, initialDelayMs + idx * 450L)
        }
    }

    /**
     * Poll up to [timeoutMs] for a clickable button whose text or contentDescription
     * matches any string in [labels] (used for WhatsApp/Telegram Send or Call buttons).
     */
    fun clickButtonByLabels(
        labels: List<String>,
        targetPackage: String? = null,
        timeoutMs: Long = 3500L
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        val lowerLabels = labels.map { it.lowercase() }

        fun tryClick() {
            val root = rootInActiveWindow
            if (root != null && (targetPackage == null || root.packageName?.toString() == targetPackage)) {
                val matched = findNodeByLabels(root, lowerLabels)
                if (matched != null) {
                    var clickable: AccessibilityNodeInfo? = matched
                    while (clickable != null && !clickable.isClickable) {
                        clickable = clickable.parent
                    }
                    (clickable ?: matched).performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    return
                }
            }
            if (System.currentTimeMillis() < deadline) {
                handler.postDelayed({ tryClick() }, 350L)
            }
        }
        handler.postDelayed({ tryClick() }, 650L)
    }

    private fun findNodeByLabels(
        node: AccessibilityNodeInfo,
        lowerLabels: List<String>
    ): AccessibilityNodeInfo? {
        val text = node.text?.toString()?.lowercase()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
        if (lowerLabels.any { lbl -> text == lbl || desc == lbl || desc.contains(lbl) }) {
            return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val res = findNodeByLabels(child, lowerLabels)
            if (res != null) return res
        }
        return null
    }
}
