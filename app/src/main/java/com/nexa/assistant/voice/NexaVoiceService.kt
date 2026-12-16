package com.nexa.assistant.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.nexa.assistant.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

class NexaVoiceService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_START_WAKE = "com.nexa.assistant.action.START_WAKE"
        const val ACTION_TRIGGER_COMMAND = "com.nexa.assistant.action.TRIGGER_COMMAND"
        const val ACTION_SUBMIT_TEXT = "com.nexa.assistant.action.SUBMIT_TEXT"
        const val ACTION_STOP = "com.nexa.assistant.action.STOP_VOICE"
        const val EXTRA_TEXT = "extra_text"

        private const val CHANNEL_ID = "nexa_voice_channel"
        private const val NOTIF_ID = 1001

        fun startWakeListening(context: Context) {
            val intent = Intent(context, NexaVoiceService::class.java).apply {
                action = ACTION_START_WAKE
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun triggerCommandListening(context: Context) {
            val intent = Intent(context, NexaVoiceService::class.java).apply {
                action = ACTION_TRIGGER_COMMAND
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun submitTextCommand(context: Context, text: String) {
            val intent = Intent(context, NexaVoiceService::class.java).apply {
                action = ACTION_SUBMIT_TEXT
                putExtra(EXTRA_TEXT, text)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, NexaVoiceService::class.java))
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var router: VoiceCommandRouter
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var currentListeningMode = AssistantMode.IDLE
    private var isDestroyed = false

    override fun onCreate() {
        super.onCreate()
        router = VoiceCommandRouter(this)
        tts = TextToSpeech(this, this)
        createNotificationChannel()
        startForegroundWithType()
        NexaVoiceState.setServiceRunning(true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SUBMIT_TEXT -> {
                val text = intent.getStringExtra(EXTRA_TEXT)?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    handleCommand(text)
                }
            }
            ACTION_TRIGGER_COMMAND -> {
                beginListening(AssistantMode.COMMAND_LISTENING)
            }
            else -> {
                if (WakeWordConfig.isWakeWordEnabled(this)) {
                    beginListening(AssistantMode.WAKE_LISTENING)
                } else {
                    NexaVoiceState.setMode(AssistantMode.IDLE, "Wake word paused. Tap mic to speak.")
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isDestroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        speechRecognizer?.destroy()
        speechRecognizer = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        serviceScope.cancel()
        NexaVoiceState.setServiceRunning(false)
        super.onDestroy()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.US
            ttsReady = true
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    mainHandler.post { onSpeechFinished(utteranceId == "followup") }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post { onSpeechFinished(false) }
                }
            })
        }
    }

    private fun startForegroundWithType() {
        val notification = buildNotification("Nexa is ready")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Nexa Voice Assistant",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Nexa Assistant")
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun hasAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun beginListening(targetMode: AssistantMode) {
        if (isDestroyed) return
        if (!hasAudioPermission()) {
            NexaVoiceState.setMode(AssistantMode.IDLE, "Microphone permission required")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            NexaVoiceState.setMode(AssistantMode.IDLE, "Speech recognition unavailable on device")
            return
        }

        mainHandler.post {
            if (isDestroyed) return@post
            currentListeningMode = targetMode
            val status = if (targetMode == AssistantMode.WAKE_LISTENING) {
                "Listening for \"${WakeWordConfig.getPrimaryPhrase(this)}\"..."
            } else {
                "Listening for command..."
            }
            NexaVoiceState.setMode(targetMode, status)

            speechRecognizer?.destroy()
            val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(createRecognitionListener())

            val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            }
            recognizer.startListening(recIntent)
        }
    }

    private fun createRecognitionListener() = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                .orEmpty()
            if (text.isNotBlank()) {
                NexaVoiceState.setPartialTranscript(text)
            }
        }

        override fun onResults(results: Bundle?) {
            val candidates = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val best = candidates.firstOrNull()?.trim().orEmpty()
            NexaVoiceState.setPartialTranscript("")

            if (best.isEmpty()) {
                resumeWakeIfEnabled(delayMs = 300L)
                return
            }

            if (currentListeningMode == AssistantMode.WAKE_LISTENING) {
                val match = WakeWordConfig.matchWakeWord(this@NexaVoiceService, best)
                if (match.matched) {
                    if (match.command.isNotEmpty()) {
                        handleCommand(match.command)
                    } else {
                        speakAndThen("Yes?", expectFollowup = true)
                    }
                } else {
                    resumeWakeIfEnabled(delayMs = 250L)
                }
            } else {
                val match = WakeWordConfig.matchWakeWord(this@NexaVoiceService, best)
                val commandText = if (match.matched && match.command.isNotEmpty()) match.command else best
                handleCommand(commandText)
            }
        }

        override fun onError(error: Int) {
            NexaVoiceState.setPartialTranscript("")
            val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 700L else 350L
            if (currentListeningMode == AssistantMode.WAKE_LISTENING) {
                resumeWakeIfEnabled(delay)
            } else {
                resumeWakeIfEnabled(delay)
            }
        }
    }

    private fun handleCommand(command: String) {
        NexaVoiceState.addUserMessage(command)
        NexaVoiceState.setMode(AssistantMode.PROCESSING, "Processing: $command")

        serviceScope.launch {
            val reply = try {
                router.route(command)
            } catch (_: Exception) {
                com.nexa.assistant.ai.NexaReply("Something went wrong while running that command.")
            }
            NexaVoiceState.addAssistantMessage(reply.text)
            speakAndThen(reply.text, reply.expectFollowup)
        }
    }

    private fun speakAndThen(text: String, expectFollowup: Boolean) {
        if (!WakeWordConfig.isSpeakResponsesEnabled(this) || !ttsReady) {
            onSpeechFinished(expectFollowup)
            return
        }
        NexaVoiceState.setMode(AssistantMode.SPEAKING, text)
        val uttId = if (expectFollowup) "followup" else "done"
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId)
    }

    private fun onSpeechFinished(expectFollowup: Boolean) {
        if (expectFollowup && WakeWordConfig.isAutoFollowUpEnabled(this)) {
            beginListening(AssistantMode.COMMAND_LISTENING)
        } else {
            resumeWakeIfEnabled(delayMs = 350L)
        }
    }

    private fun resumeWakeIfEnabled(delayMs: Long) {
        if (isDestroyed) return
        if (WakeWordConfig.isWakeWordEnabled(this)) {
            mainHandler.postDelayed({ beginListening(AssistantMode.WAKE_LISTENING) }, delayMs)
        } else {
            NexaVoiceState.setMode(AssistantMode.IDLE, "Tap mic to speak")
        }
    }
}
