package com.sahayogisathi.app.voice

import com.sahayogisathi.app.core.NepaliPhrase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Operating mode for Sahayogi Sathi. Always defaults to [TEACH]. */
enum class OperatingMode {
    TEACH,
    DO,
}

enum class SpeechError {
    PERMISSION_DENIED,
    SERVICE_UNAVAILABLE,
    NO_MATCH,
    TIMEOUT,
    NETWORK,
    AUDIO,
    BUSY,
    UNKNOWN,
}

sealed interface SpeechEvent {
    data object Ready : SpeechEvent
    data object BeginningOfSpeech : SpeechEvent
    data class PartialResult(val text: String) : SpeechEvent
    data class FinalResult(val text: String, val alternatives: List<String> = emptyList()) : SpeechEvent
    data class Error(val error: SpeechError, val rawCode: Int = -1) : SpeechEvent
    data object Stopped : SpeechEvent
}

enum class TtsVoiceSupport {
    INITIALIZING,
    NEPALI,
    HINDI_FALLBACK,
    ROMAN_FALLBACK,
    UNAVAILABLE,
}

/**
 * Abstraction over Android SpeechRecognizer so VoiceCommandManager and TeachingOrchestrator
 * can be unit-tested deterministically without Android framework classes.
 */
interface SpeechInput {
    val events: Flow<SpeechEvent>
    val isListening: StateFlow<Boolean>
    val isNepaliSupported: Boolean
    val isRecognitionAvailable: Boolean
    fun hasMicrophonePermission(): Boolean
    fun startListening(): Boolean
    fun stopListening()
    fun cancel()
    fun release()
}

/**
 * Abstraction over Android TextToSpeech.
 */
interface SpeechOutput {
    val voiceSupport: StateFlow<TtsVoiceSupport>
    val isSpeaking: StateFlow<Boolean>
    val lastSpoken: StateFlow<NepaliPhrase?>
    fun speak(phrase: NepaliPhrase, flush: Boolean = true, onDone: (() -> Unit)? = null)
    fun speakText(devanagari: String, roman: String = devanagari, flush: Boolean = true, onDone: (() -> Unit)? = null) {
        speak(NepaliPhrase(devanagari, roman), flush, onDone)
    }
    fun repeatLast()
    fun stop()
    fun setSpeechRate(rate: Float)
    fun release()
}
