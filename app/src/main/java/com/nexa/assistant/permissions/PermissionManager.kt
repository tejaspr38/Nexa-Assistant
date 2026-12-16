package com.nexa.assistant.permissions

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.nexa.assistant.accessibility.NexaAccessibilityService
import com.nexa.assistant.vision.ScreenVisionManager

data class PermissionStatus(
    val recordAudio: Boolean,
    val contactsAndPhone: Boolean,
    val notifications: Boolean,
    val accessibility: Boolean,
    val overlay: Boolean,
    val screenCapture: Boolean
) {
    val allCoreGranted: Boolean
        get() = recordAudio && contactsAndPhone && notifications && accessibility
}

object PermissionManager {

    fun requiredRuntimePermissions(): Array<String> = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.CALL_PHONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    fun getStatus(context: Context): PermissionStatus {
        val audio = isGranted(context, Manifest.permission.RECORD_AUDIO)
        val contacts = isGranted(context, Manifest.permission.READ_CONTACTS) &&
            isGranted(context, Manifest.permission.CALL_PHONE)
        val notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isGranted(context, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        return PermissionStatus(
            recordAudio = audio,
            contactsAndPhone = contacts,
            notifications = notifications,
            accessibility = isAccessibilityEnabled(context),
            overlay = Settings.canDrawOverlays(context),
            screenCapture = ScreenVisionManager.hasConsent()
        )
    }

    fun isAccessibilityEnabled(context: Context): Boolean {
        val expected = ComponentName(context, NexaAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    fun accessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun overlaySettingsIntent(context: Context): Intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
