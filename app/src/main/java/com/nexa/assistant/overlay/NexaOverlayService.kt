package com.nexa.assistant.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.nexa.assistant.MainActivity
import com.nexa.assistant.voice.AssistantMode
import com.nexa.assistant.voice.NexaVoiceService
import com.nexa.assistant.voice.NexaVoiceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Floating assistant pill overlay + MediaProjection foreground service host.
 */
class NexaOverlayService : Service() {

    companion object {
        private const val CHANNEL_ID = "nexa_overlay_channel"
        private const val NOTIF_ID = 1002

        fun start(context: Context) {
            val intent = Intent(context, NexaOverlayService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, NexaOverlayService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var windowManager: WindowManager? = null
    private var bubbleView: TextView? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForegroundOverlay()
        NexaVoiceState.setOverlayRunning(true)

        if (Settings.canDrawOverlays(this)) {
            attachBubble()
        }

        scope.launch {
            NexaVoiceState.state.collectLatest { ui ->
                updateBubbleAppearance(ui.mode)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        bubbleView?.let {
            try {
                windowManager?.removeView(it)
            } catch (_: Exception) {
            }
        }
        bubbleView = null
        NexaVoiceState.setOverlayRunning(false)
        super.onDestroy()
    }

    private fun startForegroundOverlay() {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Nexa Floating Assistant")
            .setContentText("Tap floating orb to speak or read screen")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Nexa Overlay & Screen Context",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun attachBubble() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val density = resources.displayMetrics.density
        val padH = (16 * density).toInt()
        val padV = (10 * density).toInt()

        val pill = TextView(this).apply {
            text = "Nexa"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24 * density
                setColor(Color.parseColor("#1D4ED8"))
            }
            elevation = 8 * density
        }

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (24 * density).toInt()
            y = (220 * density).toInt()
        }

        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        pill.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startX = params.x
                    startY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) moved = true
                    params.x = startX + dx
                    params.y = startY + dy
                    windowManager?.updateViewLayout(pill, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        NexaVoiceService.triggerCommandListening(this)
                    }
                    true
                }
                else -> false
            }
        }

        windowManager?.addView(pill, params)
        bubbleView = pill
    }

    private fun updateBubbleAppearance(mode: AssistantMode) {
        val pill = bubbleView ?: return
        val bg = pill.background as? GradientDrawable ?: return
        val (label, colorHex) = when (mode) {
            AssistantMode.IDLE -> "Nexa" to "#334155"
            AssistantMode.WAKE_LISTENING -> "Nexa" to "#1D4ED8"
            AssistantMode.COMMAND_LISTENING -> "Listening..." to "#DC2626"
            AssistantMode.PROCESSING -> "Thinking..." to "#7C3AED"
            AssistantMode.SPEAKING -> "Speaking..." to "#059669"
        }
        pill.text = label
        bg.setColor(Color.parseColor(colorHex))
    }
}
