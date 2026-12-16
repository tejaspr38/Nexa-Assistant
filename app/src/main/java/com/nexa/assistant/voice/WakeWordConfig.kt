package com.nexa.assistant.voice

import android.content.Context
import android.content.SharedPreferences

data class WakeMatchResult(
    val matched: Boolean,
    val matchedPhrase: String = "",
    val command: String = ""
)

/**
 * Persists and evaluates configurable wake-word phrases for Nexa.
 */
object WakeWordConfig {
    private const val PREFS_NAME = "nexa_wake_config"
    private const val KEY_ENABLED = "wake_enabled"
    private const val KEY_PRIMARY_PHRASE = "primary_phrase"
    private const val KEY_ALIASES = "alias_phrases"
    private const val KEY_SPEAK_RESPONSES = "speak_responses"
    private const val KEY_AUTO_FOLLOWUP = "auto_followup"

    const val DEFAULT_PRIMARY = "hey nexa"
    const val DEFAULT_ALIASES = "nexa, ok nexa"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isWakeWordEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, true)

    fun setWakeWordEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getPrimaryPhrase(context: Context): String =
        prefs(context).getString(KEY_PRIMARY_PHRASE, DEFAULT_PRIMARY)
            ?.trim()
            ?.ifEmpty { DEFAULT_PRIMARY }
            ?: DEFAULT_PRIMARY

    fun setPrimaryPhrase(context: Context, phrase: String) {
        val cleaned = phrase.trim().lowercase().ifEmpty { DEFAULT_PRIMARY }
        prefs(context).edit().putString(KEY_PRIMARY_PHRASE, cleaned).apply()
    }

    fun getAliasesRaw(context: Context): String =
        prefs(context).getString(KEY_ALIASES, DEFAULT_ALIASES) ?: DEFAULT_ALIASES

    fun setAliasesRaw(context: Context, raw: String) {
        prefs(context).edit().putString(KEY_ALIASES, raw.trim()).apply()
    }

    fun isSpeakResponsesEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SPEAK_RESPONSES, true)

    fun setSpeakResponsesEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SPEAK_RESPONSES, enabled).apply()
    }

    fun isAutoFollowUpEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_FOLLOWUP, true)

    fun setAutoFollowUpEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_FOLLOWUP, enabled).apply()
    }

    fun getAllPhrases(context: Context): List<String> {
        val primary = getPrimaryPhrase(context).lowercase()
        val aliases = getAliasesRaw(context)
            .split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        return (listOf(primary) + aliases).distinct().sortedByDescending { it.length }
    }

    /**
     * Checks if [transcript] contains any configured wake phrase and extracts the trailing command.
     */
    fun matchWakeWord(context: Context, transcript: String): WakeMatchResult {
        val normalized = transcript.trim().lowercase().replace(Regex("\\s+"), " ")
        if (normalized.isEmpty()) return WakeMatchResult(matched = false)

        for (phrase in getAllPhrases(context)) {
            val idx = normalized.indexOf(phrase)
            if (idx >= 0) {
                val after = normalized.substring(idx + phrase.length)
                    .trimStart(',', '.', '!', '?', ':', ' ')
                    .trim()
                return WakeMatchResult(
                    matched = true,
                    matchedPhrase = phrase,
                    command = after
                )
            }
        }
        return WakeMatchResult(matched = false)
    }
}
