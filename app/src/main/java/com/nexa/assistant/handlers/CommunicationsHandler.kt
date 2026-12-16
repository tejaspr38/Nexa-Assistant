package com.nexa.assistant.handlers

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.nexa.assistant.accessibility.NexaAccessibilityService
import java.net.URLEncoder

/**
 * Handles WhatsApp and Telegram messaging and voice/video calling
 * using Android Intents + [NexaAccessibilityService] UI automation.
 */
object CommunicationsHandler {

    private const val WHATSAPP_PACKAGE = "com.whatsapp"
    private val TELEGRAM_PACKAGES = listOf(
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram"
    )

    data class ContactMatch(
        val name: String,
        val phone: String,
        val whatsappVoiceId: Long? = null,
        val whatsappVideoId: Long? = null
    )

    fun findContact(context: Context, query: String): ContactMatch? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        val q = query.trim().lowercase()
        if (q.isEmpty()) return null

        val cr = context.contentResolver
        var bestName: String? = null
        var bestPhone: String? = null

        cr.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null,
            null,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)?.trim().orEmpty()
                val phone = cursor.getString(1)?.replace(Regex("[^+0-9]"), "").orEmpty()
                if (name.isEmpty() || phone.isEmpty()) continue
                val low = name.lowercase()
                if (low == q) {
                    bestName = name
                    bestPhone = phone
                    break
                }
                if (low.contains(q) && bestName == null) {
                    bestName = name
                    bestPhone = phone
                }
            }
        }

        val resolvedName = bestName ?: return null
        val resolvedPhone = bestPhone ?: return null

        var waVoiceId: Long? = null
        var waVideoId: Long? = null
        cr.query(
            ContactsContract.Data.CONTENT_URI,
            arrayOf(ContactsContract.Data._ID, ContactsContract.Data.MIMETYPE),
            "${ContactsContract.Data.DISPLAY_NAME} = ? AND (${ContactsContract.Data.MIMETYPE} = ? OR ${ContactsContract.Data.MIMETYPE} = ?)",
            arrayOf(
                resolvedName,
                "vnd.android.cursor.item/vnd.com.whatsapp.voip.call",
                "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
            ),
            null
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val mime = c.getString(1)
                if (mime == "vnd.android.cursor.item/vnd.com.whatsapp.voip.call") waVoiceId = id
                if (mime == "vnd.android.cursor.item/vnd.com.whatsapp.video.call") waVideoId = id
            }
        }

        return ContactMatch(resolvedName, resolvedPhone, waVoiceId, waVideoId)
    }

    fun sendWhatsAppMessage(context: Context, contactName: String, message: String): String {
        val contact = findContact(context, contactName)
            ?: return "Could not find '$contactName' in your contacts."
        val cleanPhone = contact.phone.removePrefix("+")
        val url = "https://api.whatsapp.com/send?phone=$cleanPhone&text=${URLEncoder.encode(message, "UTF-8")}"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage(WHATSAPP_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            NexaAccessibilityService.instance?.clickButtonByLabels(
                labels = listOf("send"),
                targetPackage = WHATSAPP_PACKAGE,
                timeoutMs = 4000L
            )
            "Sending WhatsApp message to ${contact.name}."
        } catch (_: Exception) {
            "WhatsApp is not installed on this device."
        }
    }

    fun callWhatsApp(context: Context, contactName: String, video: Boolean = false): String {
        val contact = findContact(context, contactName)
            ?: return "Could not find '$contactName' in your contacts."
        val targetDataId = if (video) contact.whatsappVideoId else contact.whatsappVoiceId
        if (targetDataId != null) {
            val mime = if (video) {
                "vnd.android.cursor.item/vnd.com.whatsapp.video.call"
            } else {
                "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(
                    Uri.withAppendedPath(ContactsContract.Data.CONTENT_URI, targetDataId.toString()),
                    mime
                )
                setPackage(WHATSAPP_PACKAGE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return try {
                context.startActivity(intent)
                "Starting WhatsApp ${if (video) "video " else ""}call with ${contact.name}."
            } catch (_: Exception) {
                fallbackWhatsAppChatCall(context, contact, video)
            }
        }
        return fallbackWhatsAppChatCall(context, contact, video)
    }

    private fun fallbackWhatsAppChatCall(
        context: Context,
        contact: ContactMatch,
        video: Boolean
    ): String {
        val cleanPhone = contact.phone.removePrefix("+")
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://api.whatsapp.com/send?phone=$cleanPhone")
        ).apply {
            setPackage(WHATSAPP_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            val labels = if (video) listOf("video call", "video") else listOf("voice call", "call")
            NexaAccessibilityService.instance?.clickButtonByLabels(
                labels = labels,
                targetPackage = WHATSAPP_PACKAGE,
                timeoutMs = 4500L
            )
            "Opening WhatsApp to ${if (video) "video " else ""}call ${contact.name}."
        } catch (_: Exception) {
            "WhatsApp is not installed."
        }
    }

    fun sendTelegramMessage(context: Context, contactName: String, message: String): String {
        val contact = findContact(context, contactName)
        val targetPhone = contact?.phone?.removePrefix("+")
        val tgPkg = resolveTelegramPackage(context) ?: return "Telegram is not installed."

        val uri = if (!targetPhone.isNullOrEmpty()) {
            Uri.parse("https://t.me/+$targetPhone?text=${URLEncoder.encode(message, "UTF-8")}")
        } else {
            Uri.parse("tg://msg?text=${URLEncoder.encode(message, "UTF-8")}")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage(tgPkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            NexaAccessibilityService.instance?.clickButtonByLabels(
                labels = listOf("send"),
                targetPackage = tgPkg,
                timeoutMs = 4000L
            )
            "Opening Telegram to message ${contact?.name ?: contactName}."
        } catch (_: Exception) {
            "Could not open Telegram for $contactName."
        }
    }

    fun callTelegram(context: Context, contactName: String, video: Boolean = false): String {
        val contact = findContact(context, contactName)
            ?: return "Could not find '$contactName' in your contacts."
        val tgPkg = resolveTelegramPackage(context) ?: return "Telegram is not installed."
        val cleanPhone = contact.phone.removePrefix("+")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/+$cleanPhone")).apply {
            setPackage(tgPkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            val labels = if (video) listOf("video call", "video") else listOf("call", "voice call")
            NexaAccessibilityService.instance?.clickButtonByLabels(
                labels = labels,
                targetPackage = tgPkg,
                timeoutMs = 4500L
            )
            "Opening Telegram to ${if (video) "video " else ""}call ${contact.name}."
        } catch (_: Exception) {
            "Could not start Telegram call."
        }
    }

    private fun resolveTelegramPackage(context: Context): String? {
        val pm = context.packageManager
        return TELEGRAM_PACKAGES.firstOrNull { pm.getLaunchIntentForPackage(it) != null }
    }
}
