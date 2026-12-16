package com.nexa.assistant.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AssistantMode {
    IDLE,
    WAKE_LISTENING,
    COMMAND_LISTENING,
    PROCESSING,
    SPEAKING
}

data class ConversationEntry(
    val id: Long = System.currentTimeMillis(),
    val isUser: Boolean,
    val text: String
)

data class NexaUiState(
    val mode: AssistantMode = AssistantMode.IDLE,
    val partialTranscript: String = "",
    val statusMessage: String = "Tap mic or enable wake word",
    val serviceRunning: Boolean = false,
    val overlayRunning: Boolean = false,
    val history: List<ConversationEntry> = emptyList()
)

object NexaVoiceState {
    private val _state = MutableStateFlow(NexaUiState())
    val state: StateFlow<NexaUiState> = _state.asStateFlow()

    fun setMode(mode: AssistantMode, status: String? = null) {
        _state.update { current ->
            current.copy(
                mode = mode,
                statusMessage = status ?: defaultStatusFor(mode),
                partialTranscript = if (mode == AssistantMode.IDLE) "" else current.partialTranscript
            )
        }
    }

    fun setPartialTranscript(text: String) {
        _state.update { it.copy(partialTranscript = text) }
    }

    fun setServiceRunning(running: Boolean) {
        _state.update {
            it.copy(
                serviceRunning = running,
                mode = if (!running) AssistantMode.IDLE else it.mode,
                statusMessage = if (!running) "Voice service stopped" else it.statusMessage
            )
        }
    }

    fun setOverlayRunning(running: Boolean) {
        _state.update { it.copy(overlayRunning = running) }
    }

    fun addUserMessage(text: String) {
        appendEntry(ConversationEntry(isUser = true, text = text))
    }

    fun addAssistantMessage(text: String) {
        appendEntry(ConversationEntry(isUser = false, text = text))
    }

    fun clearHistory() {
        _state.update { it.copy(history = emptyList()) }
    }

    private fun appendEntry(entry: ConversationEntry) {
        _state.update { current ->
            val updated = (current.history + entry).takeLast(40)
            current.copy(history = updated)
        }
    }

    private fun defaultStatusFor(mode: AssistantMode): String = when (mode) {
        AssistantMode.IDLE -> "Idle"
        AssistantMode.WAKE_LISTENING -> "Listening for wake word..."
        AssistantMode.COMMAND_LISTENING -> "Listening for command..."
        AssistantMode.PROCESSING -> "Thinking..."
        AssistantMode.SPEAKING -> "Speaking..."
    }
}
