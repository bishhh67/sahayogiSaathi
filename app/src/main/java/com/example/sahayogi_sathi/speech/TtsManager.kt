package com.example.sahayogi_sathi.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale
import java.util.UUID

/**
 * Wrapper around Android's built-in [TextToSpeech] configured for clear, calm
 * English speech at a slower rate (0.85x) for elderly users.
 */
class TtsManager(context: Context) {

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var pendingUtterance: String? = null
    private var isReady = false

    init {
        initialize()
    }

    private fun initialize() {
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status != TextToSpeech.SUCCESS) {
                    Log.e(TAG, "TextToSpeech init failed with status=$status")
                    return@TextToSpeech
                }
                configureEngine()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to construct TextToSpeech: ${e.message}", e)
        }
    }

    private fun configureEngine() {
        val engine = tts ?: return

        val languageResult = selectEnglishLocale(engine)
        if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
            languageResult == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            Log.w(TAG, "English TTS voice data missing or unsupported (code=$languageResult)")
            return
        }

        engine.setSpeechRate(DEFAULT_SPEECH_RATE)
        engine.setPitch(1.0f)
        isReady = true
        Log.i(TAG, "TtsManager ready (rate=$DEFAULT_SPEECH_RATE)")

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
        if (engine == null || !isReady) {
            pendingUtterance = cleaned
            return
        }

        val queueMode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val utteranceId = UUID.randomUUID().toString()
        val result = engine.speak(cleaned, queueMode, null, utteranceId)
        if (result == TextToSpeech.ERROR) {
            Log.e(TAG, "TextToSpeech.speak failed for utterance: $cleaned")
        }
    }

    fun stop() {
        pendingUtterance = null
        tts?.stop()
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
            isReady = false
        }
    }

    companion object {
        private const val TAG = "SathiTts"
        const val DEFAULT_SPEECH_RATE = 0.85f
    }
}
