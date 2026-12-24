package com.sahayogisathi.app.voice

import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.core.NepaliPrompts
import com.sahayogisathi.app.di.ApplicationScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

enum class VoiceStatus {
    IDLE,
    LISTENING,
    PROCESSING,
    SPEAKING,
    ERROR,
}

data class VoiceSessionState(
    val status: VoiceStatus = VoiceStatus.IDLE,
    val partialText: String = "",
    val recognizedText: String = "",
    val assistantMessage: NepaliPhrase = NepaliPrompts.GREETING,
    val error: SpeechError? = null,
    val ttsSupport: TtsVoiceSupport = TtsVoiceSupport.INITIALIZING,
    val isNepaliSttSupported: Boolean = true,
)

/**
 * Coordinates [SpeechInput] and [SpeechOutput] cleanly:
 * - Stops TTS before starting STT so the phone never listens to its own voice.
 * - Prevents duplicate listening sessions.
 * - Publishes final recognized utterances on [recognizedUtterances] for NLU/Orchestrator.
 */
@Singleton
class VoiceCommandManager @Inject constructor(
    private val speechInput: SpeechInput,
    private val speechOutput: SpeechOutput,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(
        VoiceSessionState(
            ttsSupport = speechOutput.voiceSupport.value,
            isNepaliSttSupported = speechInput.isNepaliSupported,
        ),
    )
    val state: StateFlow<VoiceSessionState> = _state.asStateFlow()

    private val _recognizedUtterances = MutableSharedFlow<RecognizedUtterance>(extraBufferCapacity = 8)
    val recognizedUtterances: SharedFlow<RecognizedUtterance> = _recognizedUtterances.asSharedFlow()

    data class RecognizedUtterance(
        val primary: String,
        val alternatives: List<String> = emptyList(),
    )

    init {
        scope.launch {
            speechInput.events.collect { event -> handleSpeechEvent(event) }
        }
        scope.launch {
            speechOutput.voiceSupport.collect { support ->
                _state.update { it.copy(ttsSupport = support) }
            }
        }
        scope.launch {
            speechOutput.isSpeaking.collect { speaking ->
                _state.update { current ->
                    when {
                        speaking && current.status != VoiceStatus.LISTENING ->
                            current.copy(status = VoiceStatus.SPEAKING)
                        !speaking && current.status == VoiceStatus.SPEAKING ->
                            current.copy(status = VoiceStatus.IDLE)
                        else -> current
                    }
                }
            }
        }
    }

    fun hasMicrophonePermission(): Boolean = speechInput.hasMicrophonePermission()

    fun toggleListening() {
        if (speechInput.isListening.value || _state.value.status == VoiceStatus.LISTENING) {
            stopListening()
        } else {
            startListening()
        }
    }

    fun startListening(): Boolean {
        if (_state.value.status == VoiceStatus.LISTENING || speechInput.isListening.value) {
            AppLog.d(TAG, "Already listening; ignoring startListening()")
            return false
        }
        speechOutput.stop()
        _state.update {
            it.copy(
                partialText = "",
                error = null,
                assistantMessage = NepaliPrompts.LISTENING,
            )
        }
        val started = speechInput.startListening()
        if (started) {
            _state.update { it.copy(status = VoiceStatus.LISTENING) }
        }
        return started
    }

    fun stopListening() {
        speechInput.stopListening()
    }

    fun cancel() {
        speechInput.cancel()
        speechOutput.stop()
        _state.update {
            it.copy(
                status = VoiceStatus.IDLE,
                partialText = "",
                error = null,
                assistantMessage = NepaliPrompts.CANCELLED,
            )
        }
    }

    fun speak(phrase: NepaliPhrase, onDone: (() -> Unit)? = null) {
        _state.update { it.copy(assistantMessage = phrase) }
        speechOutput.speak(phrase, flush = true, onDone = onDone)
    }

    /**
     * Speaks [phrase] and suspends until TTS finishes (or [timeoutMs] elapses) so we never
     * cut off our own voice prompt by opening the microphone too early.
     */
    suspend fun speakAndWait(phrase: NepaliPhrase, timeoutMs: Long = 7_000L) {
        val done = CompletableDeferred<Unit>()
        speak(phrase) { done.complete(Unit) }
        withTimeoutOrNull(timeoutMs) { done.await() }
    }

    fun repeatLastMessage() {
        val last = speechOutput.lastSpoken.value ?: _state.value.assistantMessage
        speak(last)
    }

    fun onPermissionDenied() {
        _state.update {
            it.copy(
                status = VoiceStatus.ERROR,
                error = SpeechError.PERMISSION_DENIED,
                assistantMessage = NepaliPrompts.MIC_PERMISSION_NEEDED,
            )
        }
        speechOutput.speak(NepaliPrompts.MIC_PERMISSION_NEEDED, flush = true)
    }

    /** Injects a recognized text utterance (used by text fallback or debug testing). */
    fun submitTextUtterance(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        speechInput.cancel()
        speechOutput.stop()
        _state.update {
            it.copy(
                status = VoiceStatus.PROCESSING,
                partialText = "",
                recognizedText = cleaned,
                error = null,
            )
        }
        _recognizedUtterances.tryEmit(RecognizedUtterance(primary = cleaned))
    }

    private fun handleSpeechEvent(event: SpeechEvent) {
        when (event) {
            SpeechEvent.Ready,
            SpeechEvent.BeginningOfSpeech,
            -> _state.update { it.copy(status = VoiceStatus.LISTENING, error = null) }

            is SpeechEvent.PartialResult ->
                _state.update { it.copy(status = VoiceStatus.LISTENING, partialText = event.text) }

            is SpeechEvent.FinalResult -> {
                _state.update {
                    it.copy(
                        status = VoiceStatus.PROCESSING,
                        partialText = "",
                        recognizedText = event.text,
                        error = null,
                    )
                }
                _recognizedUtterances.tryEmit(
                    RecognizedUtterance(event.text, event.alternatives),
                )
            }

            is SpeechEvent.Error -> {
                val prompt = promptForError(event.error)
                _state.update {
                    it.copy(
                        status = VoiceStatus.ERROR,
                        partialText = "",
                        error = event.error,
                        assistantMessage = prompt,
                    )
                }
                speechOutput.speak(prompt, flush = true)
            }

            SpeechEvent.Stopped -> {
                _state.update { current ->
                    if (current.status == VoiceStatus.LISTENING) {
                        current.copy(status = VoiceStatus.IDLE, partialText = "")
                    } else {
                        current
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "VoiceCmdMgr"

        fun promptForError(error: SpeechError): NepaliPhrase = when (error) {
            SpeechError.PERMISSION_DENIED -> NepaliPrompts.MIC_PERMISSION_NEEDED
            SpeechError.SERVICE_UNAVAILABLE -> NepaliPrompts.STT_UNAVAILABLE
            SpeechError.NO_MATCH -> NepaliPrompts.DID_NOT_UNDERSTAND
            SpeechError.TIMEOUT -> NepaliPrompts.NO_SPEECH_HEARD
            SpeechError.NETWORK -> NepaliPrompts.NETWORK_NEEDED_FOR_STT
            SpeechError.AUDIO,
            SpeechError.BUSY,
            SpeechError.UNKNOWN,
            -> NepaliPrompts.DID_NOT_UNDERSTAND
        }
    }
}
