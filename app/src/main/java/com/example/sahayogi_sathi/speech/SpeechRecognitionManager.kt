package com.example.sahayogi_sathi.speech

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.example.sahayogi_sathi.BuildConfig
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class SpeechRecognitionError {
    UNAVAILABLE,
    PERMISSION_DENIED,
    NO_MATCH,
    NETWORK,
    TRY_AGAIN,
}

data class SpeechRecognitionUiState(
    val isListening: Boolean = false,
    val recognizedText: String? = null,
    val alternatives: List<String> = emptyList(),
    val error: SpeechRecognitionError? = null,
)

private const val MAX_RECOGNITION_ALTERNATIVES = 5

/**
 * Owns a one-shot English speech recognition session for the guided goal input.
 */
class SpeechRecognitionManager(context: Context) {

    private val appContext = context.applicationContext
    private var recognizer: SpeechRecognizer? = null
    private var micTapAtMs = 0L
    private var speechEndedAtMs = 0L

    private val _state = MutableStateFlow(SpeechRecognitionUiState())
    val state: StateFlow<SpeechRecognitionUiState> = _state.asStateFlow()

    fun startListening(
        prompt: String,
        micTapAtMs: Long = SystemClock.elapsedRealtime(),
    ) {
        if (ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.RECORD_AUDIO,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            _state.value = SpeechRecognitionUiState(error = SpeechRecognitionError.PERMISSION_DENIED)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            _state.value = SpeechRecognitionUiState(error = SpeechRecognitionError.UNAVAILABLE)
            return
        }
        if (_state.value.isListening) return

        try {
            val service = recognizer ?: SpeechRecognizer.createSpeechRecognizer(appContext).also {
                it.setRecognitionListener(createRecognitionListener())
                recognizer = it
            }
            this.micTapAtMs = micTapAtMs
            speechEndedAtMs = 0L
            _state.value = SpeechRecognitionUiState(isListening = true)
            service.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.US.toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale.US.toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, MAX_RECOGNITION_ALTERNATIVES)
                    putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
                },
            )
        } catch (_: SecurityException) {
            _state.value = SpeechRecognitionUiState(error = SpeechRecognitionError.PERMISSION_DENIED)
        } catch (_: RuntimeException) {
            _state.value = SpeechRecognitionUiState(error = SpeechRecognitionError.TRY_AGAIN)
        }
    }

    fun stopListening() {
        recognizer?.cancel()
        _state.value = _state.value.copy(isListening = false)
    }

    fun shutdown() {
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
        _state.value = SpeechRecognitionUiState()
    }

    private fun createRecognitionListener() = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            val elapsedMs = SystemClock.elapsedRealtime() - micTapAtMs
            if (BuildConfig.DEBUG) Log.d(TAG, "mic_tap_to_listening_ms=$elapsedMs")
            _state.value = _state.value.copy(isListening = true)
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            speechEndedAtMs = SystemClock.elapsedRealtime()
        }

        override fun onError(error: Int) {
            val mappedError = when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechRecognitionError.PERMISSION_DENIED
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                -> SpeechRecognitionError.NO_MATCH
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                -> SpeechRecognitionError.NETWORK
                SpeechRecognizer.ERROR_AUDIO,
                SpeechRecognizer.ERROR_CLIENT,
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                SpeechRecognizer.ERROR_SERVER,
                -> SpeechRecognitionError.TRY_AGAIN
                else -> SpeechRecognitionError.TRY_AGAIN
            }
            _state.value = SpeechRecognitionUiState(error = mappedError)
        }

        override fun onResults(results: Bundle?) {
            val endedAtMs = speechEndedAtMs
            if (endedAtMs != 0L && BuildConfig.DEBUG) {
                Log.d(
                    TAG,
                    "speech_end_to_result_ms=${SystemClock.elapsedRealtime() - endedAtMs}",
                )
            }
            val alternatives = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.map(String::trim)
                ?.filter(String::isNotEmpty)
                ?.distinct()
                .orEmpty()
            val recognizedText = alternatives.firstOrNull()

            _state.value = if (recognizedText == null) {
                SpeechRecognitionUiState(error = SpeechRecognitionError.NO_MATCH)
            } else {
                SpeechRecognitionUiState(
                    recognizedText = recognizedText,
                    alternatives = alternatives,
                )
            }
        }

        override fun onPartialResults(partialResults: Bundle?) = Unit

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private companion object {
        const val TAG = "SathiSpeech"
    }
}

object VoiceGoalParser {
    private val callPrefix = Regex(
        "^(?:(?:please|can you|i want to|i'd like to)\\s+)*(?:video\\s+)?call\\s+",
        RegexOption.IGNORE_CASE,
    )
    private val relationPrefix = Regex(
        "^(?:my\\s+)?(?:grandson|granddaughter|son|daughter|husband|wife|mother|father|mom|dad)\\s+",
        RegexOption.IGNORE_CASE,
    )
    private val whatsappSuffix = Regex(
        "\\s+(?:on|using)\\s+(?:the\\s+)?whatsapp\\.?$",
        RegexOption.IGNORE_CASE,
    )

    fun extractContactName(utterance: String): String {
        var contact = utterance.trim()
            .trimEnd('.', '!', '?', ',')
            .replace(callPrefix, "")
            .replace(relationPrefix, "")
            .replace(whatsappSuffix, "")
            .trim()

        contact = contact.trim('"', '\'')
        return contact
    }
}
