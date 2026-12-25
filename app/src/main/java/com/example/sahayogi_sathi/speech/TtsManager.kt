package com.example.sahayogi_sathi.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

data class TtsUiState(
    val isReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val speechRate: Float = TtsManager.DEFAULT_SPEECH_RATE,
    val lastSpokenText: String? = null,
    val errorMessage: String? = null,
)

/**
 * Wrapper around Android's built-in [TextToSpeech] configured for clear, calm
 * English speech at a slower rate (0.85x) for elderly users.
 */
class TtsManager(context: Context) {

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var pendingUtterance: String? = null

    private val _state = MutableStateFlow(TtsUiState())
    val state: StateFlow<TtsUiState> = _state.asStateFlow()

    init {
        initialize()
    }

    private fun initialize() {
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status != TextToSpeech.SUCCESS) {
                    Log.e(TAG, "TextToSpeech init failed with status=$status")
                    _state.value = _state.value.copy(
                        isReady = false,
                        errorMessage = "TTS init failed (status $status)",
                    )
                    return@TextToSpeech
                }
                configureEngine()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to construct TextToSpeech: ${e.message}", e)
            _state.value = _state.value.copy(
                isReady = false,
                errorMessage = e.message ?: "Unable to start speech engine",
            )
        }
    }

    private fun configureEngine() {
        val engine = tts ?: return

        val languageResult = selectEnglishLocale(engine)
        if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
            languageResult == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            Log.w(TAG, "English TTS voice data missing or unsupported (code=$languageResult)")
            _state.value = _state.value.copy(
                isReady = false,
                errorMessage = "English voice data is not installed on this device.",
            )
            return
        }

        engine.setSpeechRate(_state.value.speechRate)
        engine.setPitch(1.0f)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _state.value = _state.value.copy(isSpeaking = true, errorMessage = null)
            }

            override fun onDone(utteranceId: String?) {
                _state.value = _state.value.copy(isSpeaking = false)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                _state.value = _state.value.copy(
                    isSpeaking = false,
                    errorMessage = "Could not play spoken message.",
                )
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                _state.value = _state.value.copy(
                    isSpeaking = false,
                    errorMessage = "Speech error (code $errorCode).",
                )
            }
        })

        _state.value = _state.value.copy(isReady = true, errorMessage = null)
        Log.i(TAG, "TtsManager ready (rate=${_state.value.speechRate})")

        pendingUtterance?.let { queued ->
            pendingUtterance = null
            speak(queued)
        }
    }

    private fun selectEnglishLocale(engine: TextToSpeech): Int {
        val candidates = listOf(Locale.US, Locale.UK, Locale.ENGLISH)
        var bestResult = TextToSpeech.LANG_NOT_SUPPORTED
        for (locale in candidates) {
            val result = engine.setLanguage(locale)
            if (result >= TextToSpeech.LANG_AVAILABLE) {
                return result
            }
            bestResult = result
        }
        return bestResult
    }

    fun speak(text: String, flushQueue: Boolean = true) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return

        val engine = tts
        if (engine == null || !_state.value.isReady) {
            pendingUtterance = cleaned
            _state.value = _state.value.copy(lastSpokenText = cleaned)
            return
        }

        val queueMode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val utteranceId = UUID.randomUUID().toString()
        _state.value = _state.value.copy(lastSpokenText = cleaned, errorMessage = null)

        val result = engine.speak(cleaned, queueMode, null, utteranceId)
        if (result == TextToSpeech.ERROR) {
            Log.e(TAG, "TextToSpeech.speak failed for utterance: $cleaned")
            _state.value = _state.value.copy(
                isSpeaking = false,
                errorMessage = "Failed to speak instruction.",
            )
        }
    }

    fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.6f, 1.25f)
        tts?.setSpeechRate(clamped)
        _state.value = _state.value.copy(speechRate = clamped)
    }

    fun stop() {
        pendingUtterance = null
        tts?.stop()
        _state.value = _state.value.copy(isSpeaking = false)
    }

    fun shutdown() {
        pendingUtterance = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Exception) {
            Log.w(TAG, "Error shutting down TTS: ${e.message}")
        } finally {
            tts = null
            _state.value = _state.value.copy(isReady = false, isSpeaking = false)
        }
    }

    companion object {
        private const val TAG = "SathiTts"
        const val DEFAULT_SPEECH_RATE = 0.85f
    }
}
