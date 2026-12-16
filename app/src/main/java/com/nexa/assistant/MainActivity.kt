package com.nexa.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.nexa.assistant.overlay.NexaOverlayService
import com.nexa.assistant.permissions.PermissionManager
import com.nexa.assistant.permissions.PermissionStatus
import com.nexa.assistant.vision.ScreenVisionManager
import com.nexa.assistant.voice.AssistantMode
import com.nexa.assistant.voice.NexaVoiceService
import com.nexa.assistant.voice.NexaVoiceState
import com.nexa.assistant.voice.WakeWordConfig

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0F172A)) {
                    NexaHomeScreen()
                }
            }
        }
    }
}

@Composable
fun NexaHomeScreen() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by NexaVoiceState.state.collectAsState()

    var permStatus by remember { mutableStateOf(PermissionManager.getStatus(context)) }
    var wakeEnabled by remember { mutableStateOf(WakeWordConfig.isWakeWordEnabled(context)) }
    var primaryPhrase by remember { mutableStateOf(WakeWordConfig.getPrimaryPhrase(context)) }
    var aliasPhrases by remember { mutableStateOf(WakeWordConfig.getAliasesRaw(context)) }
    var speakEnabled by remember { mutableStateOf(WakeWordConfig.isSpeakResponsesEnabled(context)) }
    var commandInput by remember { mutableStateOf("") }

    val runtimeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permStatus = PermissionManager.getStatus(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permStatus = PermissionManager.getStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            HeaderStatusCard(
                mode = uiState.mode,
                statusMessage = uiState.statusMessage,
                partialTranscript = uiState.partialTranscript,
                serviceRunning = uiState.serviceRunning,
                overlayRunning = uiState.overlayRunning,
                onToggleService = {
                    if (uiState.serviceRunning) {
                        NexaVoiceService.stop(context)
                    } else {
                        if (!permStatus.recordAudio) {
                            runtimeLauncher.launch(PermissionManager.requiredRuntimePermissions())
                        } else {
                            NexaVoiceService.startWakeListening(context)
                        }
                    }
                },
                onListenNow = {
                    if (!permStatus.recordAudio) {
                        runtimeLauncher.launch(PermissionManager.requiredRuntimePermissions())
                    } else {
                        NexaVoiceService.triggerCommandListening(context)
                    }
                },
                onToggleOverlay = {
                    if (uiState.overlayRunning) {
                        NexaOverlayService.stop(context)
                    } else {
                        NexaOverlayService.start(context)
                    }
                }
            )
        }

        item {
            PermissionsCard(
                status = permStatus,
                onRequestRuntime = { runtimeLauncher.launch(PermissionManager.requiredRuntimePermissions()) },
                onOpenAccessibility = { context.startActivity(PermissionManager.accessibilitySettingsIntent()) },
                onOpenOverlay = { context.startActivity(PermissionManager.overlaySettingsIntent(context)) },
                onRequestScreenCapture = {
                    if (!uiState.overlayRunning) {
                        NexaOverlayService.start(context)
                    }
                    ScreenVisionManager.requestConsent(context) {
                        permStatus = PermissionManager.getStatus(context)
                    }
                }
            )
        }

        item {
            WakeWordSettingsCard(
                wakeEnabled = wakeEnabled,
                primaryPhrase = primaryPhrase,
                aliasPhrases = aliasPhrases,
                speakEnabled = speakEnabled,
                onWakeEnabledChange = {
                    wakeEnabled = it
                    WakeWordConfig.setWakeWordEnabled(context, it)
                },
                onPrimaryChange = { primaryPhrase = it },
                onAliasesChange = { aliasPhrases = it },
                onSpeakChange = {
                    speakEnabled = it
                    WakeWordConfig.setSpeakResponsesEnabled(context, it)
                },
                onSavePhrases = {
                    WakeWordConfig.setPrimaryPhrase(context, primaryPhrase)
                    WakeWordConfig.setAliasesRaw(context, aliasPhrases)
                    if (uiState.serviceRunning && wakeEnabled) {
                        NexaVoiceService.startWakeListening(context)
                    }
                }
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Type a command (e.g. What's on my screen?)") },
                    singleLine = true
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = {
                        val trimmed = commandInput.trim()
                        if (trimmed.isNotEmpty()) {
                            NexaVoiceService.submitTextCommand(context, trimmed)
                            commandInput = ""
                        }
                    }
                ) {
                    Icon(Icons.Default.Send, contentDescription = "Send command", tint = Color(0xFF60A5FA))
                }
            }
        }

        if (uiState.history.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Activity Log",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                    OutlinedButton(onClick = { NexaVoiceState.clearHistory() }) {
                        Text("Clear")
                    }
                }
            }
            items(uiState.history.reversed(), key = { it.id }) { entry ->
                val bg = if (entry.isUser) Color(0xFF1E3A8A) else Color(0xFF1E293B)
                val prefix = if (entry.isUser) "You: " else "Nexa: "
                Text(
                    text = "$prefix${entry.text}",
                    color = Color.White,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(bg, RoundedCornerShape(12.dp))
                        .padding(12.dp)
                )
            }
        }
    }
}

@Composable
private fun HeaderStatusCard(
    mode: AssistantMode,
    statusMessage: String,
    partialTranscript: String,
    serviceRunning: Boolean,
    overlayRunning: Boolean,
    onToggleService: () -> Unit,
    onListenNow: () -> Unit,
    onToggleOverlay: () -> Unit
) {
    val badgeColor = when (mode) {
        AssistantMode.IDLE -> Color(0xFF475569)
        AssistantMode.WAKE_LISTENING -> Color(0xFF2563EB)
        AssistantMode.COMMAND_LISTENING -> Color(0xFFDC2626)
        AssistantMode.PROCESSING -> Color(0xFF7C3AED)
        AssistantMode.SPEAKING -> Color(0xFF059669)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Nexa Voice Assistant",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = mode.name.replace('_', ' '),
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .background(badgeColor, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }

            Text(statusMessage, color = Color(0xFFCBD5E1))
            if (partialTranscript.isNotBlank()) {
                Text("Heard: \"$partialTranscript\"", color = Color(0xFF93C5FD))
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onListenNow,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB))
                ) {
                    Icon(Icons.Default.Mic, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Speak")
                }
                FilledTonalButton(onClick = onToggleService) {
                    Text(if (serviceRunning) "Stop Service" else "Start Wake Service")
                }
                OutlinedButton(onClick = onToggleOverlay) {
                    Text(if (overlayRunning) "Hide Orb" else "Show Orb")
                }
            }
        }
    }
}

@Composable
private fun PermissionsCard(
    status: PermissionStatus,
    onRequestRuntime: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenOverlay: () -> Unit,
    onRequestScreenCapture: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Permissions Setup",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
            PermissionRow("Microphone", status.recordAudio, "Grant", onRequestRuntime)
            PermissionRow("Contacts & Phone", status.contactsAndPhone, "Grant", onRequestRuntime)
            PermissionRow("Accessibility Service", status.accessibility, "Enable", onOpenAccessibility)
            PermissionRow("Floating Overlay", status.overlay, "Allow", onOpenOverlay)
            PermissionRow("Screen Capture (Vision)", status.screenCapture, "Grant", onRequestScreenCapture)
        }
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, actionText: String, onAction: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text(label, color = Color.White)
            Text(
                if (granted) "Granted" else "Required",
                color = if (granted) Color(0xFF34D399) else Color(0xFFFBBF24),
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (!granted) {
            OutlinedButton(onClick = onAction) {
                Text(actionText)
            }
        }
    }
}

@Composable
private fun WakeWordSettingsCard(
    wakeEnabled: Boolean,
    primaryPhrase: String,
    aliasPhrases: String,
    speakEnabled: Boolean,
    onWakeEnabledChange: (Boolean) -> Unit,
    onPrimaryChange: (String) -> Unit,
    onAliasesChange: (String) -> Unit,
    onSpeakChange: (Boolean) -> Unit,
    onSavePhrases: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Wake-Word & Voice Settings",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Continuous Wake-Word Detection", color = Color.White)
                Switch(checked = wakeEnabled, onCheckedChange = onWakeEnabledChange)
            }
            OutlinedTextField(
                value = primaryPhrase,
                onValueChange = onPrimaryChange,
                label = { Text("Primary Wake Phrase") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = aliasPhrases,
                onValueChange = onAliasesChange,
                label = { Text("Alias Phrases (comma-separated)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Spoken TTS Responses", color = Color.White)
                Switch(checked = speakEnabled, onCheckedChange = onSpeakChange)
            }
            Button(onClick = onSavePhrases, modifier = Modifier.align(Alignment.End)) {
                Text("Save Wake-Word Config")
            }
        }
    }
}
