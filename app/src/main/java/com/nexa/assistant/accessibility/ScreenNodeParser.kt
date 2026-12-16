package com.nexa.assistant.accessibility

import android.view.accessibility.AccessibilityNodeInfo

data class ScreenNodeSnapshot(
    val packageName: String,
    val summaryText: String,
    val elementCount: Int
)

/**
 * Traverses an [AccessibilityNodeInfo] tree to extract visible text, content descriptions,
 * and interactive UI elements while guarding against deep or cyclic hierarchies.
 */
object ScreenNodeParser {

    private const val MAX_DEPTH = 18
    private const val MAX_ITEMS = 120
    private const val MAX_CHARS = 3500

    fun parse(root: AccessibilityNodeInfo?): ScreenNodeSnapshot? {
        if (root == null) return null

        val pkg = root.packageName?.toString()?.takeIf { it.isNotBlank() } ?: "unknown"
        val items = mutableListOf<String>()
        val seen = HashSet<String>()

        traverse(root, depth = 0, items = items, seen = seen)

        val sb = StringBuilder()
        sb.append("Active app package: ").append(pkg).append('\n')
        if (items.isEmpty()) {
            sb.append("No readable text or labeled controls found in the active window.")
        } else {
            sb.append("Visible UI elements:\n")
            for (item in items) {
                if (sb.length + item.length + 2 > MAX_CHARS) break
                sb.append("- ").append(item).append('\n')
            }
        }

        return ScreenNodeSnapshot(
            packageName = pkg,
            summaryText = sb.toString().trim(),
            elementCount = items.size
        )
    }

    private fun traverse(
        node: AccessibilityNodeInfo,
        depth: Int,
        items: MutableList<String>,
        seen: MutableSet<String>
    ) {
        if (depth > MAX_DEPTH || items.size >= MAX_ITEMS) return
        if (!node.isVisibleToUser) return

        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val hint = node.hintText?.toString()?.trim().orEmpty()

        val label = when {
            text.isNotEmpty() && desc.isNotEmpty() && !desc.equals(text, ignoreCase = true) ->
                "$text ($desc)"
            text.isNotEmpty() -> text
            desc.isNotEmpty() -> desc
            hint.isNotEmpty() -> "Input[$hint]"
            else -> ""
        }

        if (label.isNotEmpty()) {
            val tags = buildList {
                if (node.isEditable) add("editable")
                else if (node.isClickable) add("clickable")
                if (node.isCheckable && node.isChecked) add("checked")
            }
            val formatted = if (tags.isNotEmpty()) {
                "$label [${tags.joinToString(", ")}]"
            } else {
                label
            }
            if (seen.add(formatted)) {
                items.add(formatted)
            }
        }

        for (i in 0 until node.childCount) {
            if (items.size >= MAX_ITEMS) break
            val child = node.getChild(i) ?: continue
            try {
                traverse(child, depth + 1, items, seen)
            } finally {
                @Suppress("DEPRECATION")
                child.recycle()
            }
        }
    }
}
