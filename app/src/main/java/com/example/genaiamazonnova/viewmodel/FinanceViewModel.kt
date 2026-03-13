// viewmodel/FinanceViewModel.kt
package com.example.genaiamazonnova.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.financecoach.audio.AudioCaptureManager
import com.financecoach.audio.AudioPlaybackManager
import com.example.genaiamazonnova.aws.BedrockClient
import com.example.genaiamazonnova.aws.DynamoDBRepository
import com.example.genaiamazonnova.aws.NovaActAgent
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

// ── Data models ──────────────────────────────────────────────────────────────

data class ChatMessage(
    val id: Long = System.currentTimeMillis(),
    val text: String,
    val isUser: Boolean,
    val isLoading: Boolean = false
)

data class UiState(
    val messages: List<ChatMessage> = listOf(
        ChatMessage(
            text = "Hi! I'm your Finance Coach 💰 Ask me anything—" +
                   "'How much did I spend on food?' or 'Set a budget for movies'.",
            isUser = false
        )
    ),
    val isListening: Boolean = false,
    val isSpeaking: Boolean = false,
    val amplitude: Float = 0f,
    val micEnabled: Boolean = false,
    val statusText: String = "Tap mic to start"
)

// ── ViewModel ────────────────────────────────────────────────────────────────

class FinanceViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val bedrockClient   = BedrockClient()
    private val dynamoDB        = DynamoDBRepository()
    private val novaAct         = NovaActAgent()
    private val audioCapture    = AudioCaptureManager()
    private val audioPlayback   = AudioPlaybackManager()

    fun onMicPermissionResult(granted: Boolean) {
        _uiState.update { it.copy(micEnabled = granted) }
    }

    // ── Toggle recording ──────────────────────────────────────────────────
    fun toggleListening() {
        val state = _uiState.value
        if (state.isListening) stopListening() else startListening()
    }

    private fun startListening() {
        _uiState.update { it.copy(isListening = true, statusText = "Listening…") }
        viewModelScope.launch {
            // Stream raw PCM → Bedrock Nova Sonic ConverseStream
            bedrockClient.startSonicSession(
                audioChunkFlow = audioCapture.startCapture(),
                onAmplitude    = { amp -> _uiState.update { it.copy(amplitude = amp) } },
                onTranscript   = { text -> addUserBubble(text) },
                onReply        = { text, audioBytes ->
                    addAssistantBubble(text)
                    handleSideEffects(text)
                    viewModelScope.launch {
                        _uiState.update { it.copy(isSpeaking = true) }
                        audioPlayback.play(audioBytes)
                        _uiState.update { it.copy(isSpeaking = false) }
                    }
                },
                onError        = { err -> fallbackToLiteAndPolly(err) }
            )
        }
    }

    private fun stopListening() {
        audioCapture.stop()
        _uiState.update { it.copy(isListening = false, amplitude = 0f, statusText = "Tap mic to start") }
    }

    // ── Fallback: Nova 2 Lite + Polly TTS ────────────────────────────────
    private fun fallbackToLiteAndPolly(userQuery: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(statusText = "Thinking…") }
            addLoadingBubble()

            // Enrich query with DynamoDB spending context
            val spendingCtx = dynamoDB.getSpendingSummary()
            val reply = bedrockClient.invokeNovaLite(
                userQuery   = userQuery,
                contextJson = spendingCtx
            )
            replaceLoadingBubble(reply)
            handleSideEffects(reply)

            // Speak reply with Polly
            _uiState.update { it.copy(isSpeaking = true, statusText = "Speaking…") }
            val audio = bedrockClient.synthesizeSpeech(reply)
            audioPlayback.play(audio)
            _uiState.update { it.copy(isSpeaking = false, statusText = "Tap mic to start") }
        }
    }

    // ── Agentic side effects (Nova Act) ───────────────────────────────────
    private fun handleSideEffects(reply: String) {
        viewModelScope.launch {
            val lower = reply.lowercase()
            if ("remind" in lower || "reminder" in lower) {
                val confirmed = novaAct.setCalendarReminder(
                    title = "Budget Check 💰",
                    note  = reply
                )
                if (confirmed) addSystemNote("📅 Reminder added to your calendar!")
            }
            if ("budget" in lower && ("set" in lower || "cap" in lower)) {
                val category = extractCategory(reply)
                val amount   = extractAmount(reply)
                if (category != null && amount != null) {
                    dynamoDB.saveBudget(category, amount)
                    addSystemNote("✅ Budget saved: ₹$amount for $category")
                }
            }
        }
    }

    // ── Chat bubble helpers ───────────────────────────────────────────────
    private fun addUserBubble(text: String) {
        _uiState.update { s ->
            s.copy(messages = s.messages + ChatMessage(text = text, isUser = true))
        }
    }

    private fun addAssistantBubble(text: String) {
        _uiState.update { s ->
            s.copy(messages = s.messages.filter { !it.isLoading } +
                   ChatMessage(text = text, isUser = false))
        }
    }

    private fun addLoadingBubble() {
        _uiState.update { s ->
            s.copy(messages = s.messages + ChatMessage(text = "…", isUser = false, isLoading = true))
        }
    }

    private fun replaceLoadingBubble(text: String) {
        _uiState.update { s ->
            s.copy(messages = s.messages.filter { !it.isLoading } +
                   ChatMessage(text = text, isUser = false))
        }
    }

    private fun addSystemNote(note: String) {
        _uiState.update { s ->
            s.copy(messages = s.messages + ChatMessage(text = note, isUser = false))
        }
    }

    // ── Simple NLP helpers ────────────────────────────────────────────────
    private fun extractCategory(text: String): String? {
        val cats = listOf("food","coffee","movies","transport","groceries","dining","entertainment")
        return cats.firstOrNull { it in text.lowercase() }
    }

    private fun extractAmount(text: String): Int? {
        val regex = Regex("""₹?(\d+)""")
        return regex.find(text)?.groupValues?.get(1)?.toIntOrNull()
    }
}
