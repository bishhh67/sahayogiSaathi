package com.example.sahayogi_sathi.speech

import android.content.Context
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.TextToSpeech
import android.os.SystemClock
import android.util.Log
import com.example.sahayogi_sathi.BuildConfig
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Wrapper around Android's built-in [TextToSpeech] configured for clear, calm
 * English speech at a slower rate (0.85x) for elderly users.
 */
class TtsManager(context: Context) {

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var pendingUtterance: PendingUtterance? = null
    private var isReady = false
    private val requestedAtByUtterance = ConcurrentHashMap<String, Long>()

    init {
        initialize()
    }

    private fun initialize() {
        val startedAtMs = SystemClock.elapsedRealtime()
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status != TextToSpeech.SUCCESS) {
                    Log.e(TAG, "TextToSpeech init failed with status=$status")
                    return@TextToSpeech
                }
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "tts_initialization_ms=${SystemClock.elapsedRealtime() - startedAtMs}")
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
        engine.setOnUtteranceProgressListener(createUtteranceProgressListener())
        isReady = true
        Log.i(TAG, "TtsManager ready (rate=$DEFAULT_SPEECH_RATE)")

        pendingUtterance?.let { queued ->
            pendingUtterance = null
            submit(queued, TextToSpeech.QUEUE_FLUSH)
        }
    }

    private fun selectEnglishLocale(engine: TextToSpeech): Int {
        val candidates = listOf(Locale.US, Locale.UK, Locale.ENGLISH)
        var bestResult = TextToSpeech.LANG_NOT_SUPPORTED
        for (locale in candidates) {
            val result = engine.setLanguage(locale)
            if (result >= TextToSpeech.LANG_AVAILABLE) {
                val offlineVoice = engine.voices
                    .orEmpty()
                    .filter { it.locale.language == locale.language && !it.isNetworkConnectionRequired }
                    .maxByOrNull { it.quality }
                if (offlineVoice != null) {
                    engine.voice = offlineVoice
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "preferred_offline_voice=${offlineVoice.name}")
                    }
                } else if (BuildConfig.DEBUG) {
                    Log.d(TAG, "offline_english_voice_unavailable")
                }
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
        val utterance = PendingUtterance(cleaned, SystemClock.elapsedRealtime())
        if (engine == null || !isReady) {
            pendingUtterance = utterance
            return
        }

        val queueMode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        submit(utterance, queueMode)
    }

    private fun submit(utterance: PendingUtterance, queueMode: Int) {
        val engine = tts ?: return
        val utteranceId = UUID.randomUUID().toString()
        requestedAtByUtterance[utteranceId] = utterance.requestedAtMs
        val result = engine.speak(utterance.text, queueMode, null, utteranceId)
        if (result == TextToSpeech.ERROR) {
            requestedAtByUtterance.remove(utteranceId)
            Log.e(TAG, "TextToSpeech.speak failed")
        }
    }

    private fun createUtteranceProgressListener() = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val requestedAtMs = utteranceId?.let(requestedAtByUtterance::get) ?: return
            if (BuildConfig.DEBUG) {
                Log.d(
                    TAG,
                    "text_to_speech_start_ms=${SystemClock.elapsedRealtime() - requestedAtMs}",
                )
            }
        }

        override fun onDone(utteranceId: String?) {
            utteranceId?.let(requestedAtByUtterance::remove)
        }

        override fun onError(utteranceId: String?) {
            utteranceId?.let(requestedAtByUtterance::remove)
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
            requestedAtByUtterance.clear()
        }
    }

    private data class PendingUtterance(
        val text: String,
        val requestedAtMs: Long,
    )

    companion object {
        private const val TAG = "SathiTts"
        const val DEFAULT_SPEECH_RATE = 0.85f
    }
}
