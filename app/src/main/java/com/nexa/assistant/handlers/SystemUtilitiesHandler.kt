package com.nexa.assistant.handlers

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.AlarmClock

/**
 * Handles system utilities: alarms, countdown timers, and launching installed apps by name.
 */
object SystemUtilitiesHandler {

    fun setAlarm(context: Context, hour: Int, minute: Int, label: String = "Nexa Alarm"): String {
        val clampedHour = hour.coerceIn(0, 23)
        val clampedMin = minute.coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, clampedHour)
            putExtra(AlarmClock.EXTRA_MINUTES, clampedMin)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            String.format("Alarm set for %02d:%02d.", clampedHour, clampedMin)
        } catch (_: Exception) {
            "Could not set alarm on this device."
        }
    }

    fun setTimer(context: Context, seconds: Int, label: String = "Nexa Timer"): String {
        val clampedSecs = seconds.coerceAtLeast(1)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, clampedSecs)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            val mins = clampedSecs / 60
            val rem = clampedSecs % 60
            if (mins > 0 && rem == 0) "Timer set for $mins minutes." else "Timer set for $clampedSecs seconds."
        } catch (_: Exception) {
            "Could not set timer on this device."
        }
    }

    fun openApp(context: Context, appName: String): String {
        val q = appName.trim().lowercase()
        if (q.isEmpty()) return "Tell me which app to open."

        val pm = context.packageManager
        val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)

        var bestPkg: String? = null
        var bestLabel = appName
        var bestScore = Int.MAX_VALUE

        for (info in apps) {
            if (pm.getLaunchIntentForPackage(info.packageName) == null) continue
            val label = pm.getApplicationLabel(info).toString()
            val low = label.lowercase()
            val score = when {
                low == q -> 0
                low.startsWith(q) -> 1
                low.contains(q) -> 2
                else -> Int.MAX_VALUE
            }
            if (score < bestScore) {
                bestScore = score
                bestPkg = info.packageName
                bestLabel = label
                if (score == 0) break
            }
        }

        if (bestPkg != null) {
            val launchIntent = pm.getLaunchIntentForPackage(bestPkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchIntent != null) {
                context.startActivity(launchIntent)
                return "Opening $bestLabel."
            }
        }
        return "Could not find an installed app named '$appName'."
    }
}
