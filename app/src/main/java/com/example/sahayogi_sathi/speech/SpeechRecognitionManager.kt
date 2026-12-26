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

enum class ConfirmationResponse {
    YES,
    NO,
    UNCLEAR,
}

object ConfirmationResponseParser {

    private val punctuation = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val contractions = Regex("\\bdon['’]?t\\b", RegexOption.IGNORE_CASE)
    private val negativePhrases = listOf(
        "no", "do not call", "cancel", "stop", "wrong",
        "hoina", "haina", "nagara", "rok", "roka", "banda gara", "chorda",
        "होइन", "हैन", "नगर", "रोक", "बन्द गर", "छोड",
    )
    private val unclearPhrases = listOf("maybe", "not sure", "do not know", "i do not know")
    private val positivePhrases = listOf(
        "yes", "yeah", "okay", "ok", "sure", "call",
        "ho", "huncha", "hunchha", "hajur", "thikai cha", "tik cha", "gara",
        "हो", "हुन्छ", "हजुर", "ठीक छ", "गर",
    )

    fun parse(alternatives: List<String>): ConfirmationResponse {
        val normalized = alternatives.map(::normalize)
        return when {
            normalized.any { text -> negativePhrases.any { phrase -> text.containsPhrase(phrase) } } -> ConfirmationResponse.NO
            normalized.any { text -> unclearPhrases.any { phrase -> text.containsPhrase(phrase) } } -> ConfirmationResponse.UNCLEAR
            normalized.any { text -> positivePhrases.any { phrase -> text.containsPhrase(phrase) } } -> ConfirmationResponse.YES
            else -> ConfirmationResponse.UNCLEAR
        }
    }

    private fun normalize(text: String): String = text.lowercase(Locale.ROOT)
        .replace(contractions, "do not")
        .replace(punctuation, " ")
        .trim()
        .replace(Regex("\\s+"), " ")

    private fun String.containsPhrase(phrase: String): Boolean =
        " $this ".contains(" $phrase ")
}

object VoiceGoalParser {
    private val callPrefix = Regex(
        "^(?:(?:please|can|could|would|i|want|need|like|to|you)\\s+)*(?:(?:video|voice)\\s+)?(?:call|phone|ring|dial|contact)\\s+",
        RegexOption.IGNORE_CASE,
    )
    private val relationPrefix = Regex(
        "^(?:my\\s+)?(?:grandson|granddaughter|son|daughter|husband|wife|mother|father|mom|dad|brother|sister|uncle|aunt|cousin|friend)\\s+",
        RegexOption.IGNORE_CASE,
    )
    private val whatsappSuffix = Regex(
        "\\s+(?:on|using|via)\\s+(?:the\\s+)?whatsapp\\.?$",
        RegexOption.IGNORE_CASE,
    )
    private val requestWords = Regex(
        "\\b(?:please|can|could|would|i|want|need|like|to|you|call|video|voice|phone|ring|dial|contact|my|grandson|granddaughter|son|daughter|husband|wife|mother|father|brother|sister|uncle|aunt|cousin|friend|on|using|via|the|whatsapp)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val contractions = Regex("\\b(?:i['’]d|i['’]ll|i['’]m|i['’]ve)\\b", RegexOption.IGNORE_CASE)
    private val punctuation = Regex("[,!?;:]+")
    private val multipleSpaces = Regex("\\s+")

    fun extractContactName(utterance: String): String {
        // First delegate Nepali/Romanized Nepali sentences (e.g., "Babu mero nati Kevin lai call gardeuna")
        // so both the manual mic button and the always-on voice bubble share the same clean extraction.
        val trimmed = utterance.trim().trim('"', '\'')
        val lower = trimmed.lowercase(Locale.ROOT)
        val hasNepaliContext = lower.contains("lai") ||
            lower.contains("mero") ||
            lower.contains("nati") ||
            lower.contains("gar") ||
            lower.contains("babu") ||
            lower.contains("sathi") ||
            lower.contains("sikaideu") ||
            trimmed.any { it in '\u0900'..'\u097F' }
        if (hasNepaliContext) {
            val nepaliExtracted = com.example.sahayogi_sathi.voice.NepaliIntentParser
                .extractContactNamePublic(trimmed)
            if (nepaliExtracted.isNotBlank()) return nepaliExtracted
        }

        var contact = trimmed
            .replace(contractions, " ")
            .replace(punctuation, " ")
            .replace(callPrefix, "")
            .replace(whatsappSuffix, "")
            .trim()

        val withoutRelation = contact.replace(relationPrefix, "").trim()
        if (withoutRelation.isNotEmpty()) contact = withoutRelation

        return contact.replace(requestWords, " ")
            .trim('"', '\'', '.', '!', '?', ',')
            .replace(multipleSpaces, " ")
            .trim()
    }
}
