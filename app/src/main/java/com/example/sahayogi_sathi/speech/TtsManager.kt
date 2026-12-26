package com.example.sahayogi_sathi.speech

import android.content.Context
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.TextToSpeech
import android.os.Handler
import android.os.Looper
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
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var pendingUtterance: PendingUtterance? = null
    private var isReady = false
    private var isNepaliVoiceActive = false
    private var initializationComplete = false
    private val initializationListeners = mutableListOf<(hasNepaliVoice: Boolean, canSpeak: Boolean) -> Unit>()
    private var speakingStateListener: ((Boolean) -> Unit)? = null
    private val requestedAtByUtterance = ConcurrentHashMap<String, Long>()
    private val startedAtByUtterance = ConcurrentHashMap<String, Long>()
    private val completionByUtterance = ConcurrentHashMap<String, () -> Unit>()

    /** True when the installed TTS engine actively selected a `ne-NP` / Nepali voice. */
    val hasNepaliVoice: Boolean
        get() = isNepaliVoiceActive

    fun setOnSpeakingChangedListener(listener: ((Boolean) -> Unit)?) {
        speakingStateListener = listener
    }

    fun whenInitialized(listener: (hasNepaliVoice: Boolean, canSpeak: Boolean) -> Unit) {
        mainHandler.post {
            if (initializationComplete) {
                listener(isNepaliVoiceActive, isReady)
            } else {
                initializationListeners += listener
            }
        }
    }

    init {
        initialize()
    }

    private fun initialize() {
        val startedAtMs = SystemClock.elapsedRealtime()
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "tts_initialization_start_elapsed_ms=$startedAtMs")
        }
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status != TextToSpeech.SUCCESS) {
                    Log.e(TAG, "TextToSpeech init failed with status=$status")
                    completeInitialization()
                    return@TextToSpeech
                }
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "tts_initialization_ms=${SystemClock.elapsedRealtime() - startedAtMs}")
                }
                configureEngine()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to construct TextToSpeech: ${e.message}", e)
            completeInitialization()
        }
    }

    private fun configureEngine() {
        val engine = tts ?: run {
            completeInitialization()
            return
        }

        val languageResult = selectPreferredLocale(engine)
        if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
            languageResult == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            Log.w(TAG, "TTS voice data missing or unsupported (code=$languageResult)")
            completeInitialization()
            return
        }

        val speechRate = if (isNepaliVoiceActive) NEPALI_SPEECH_RATE else ENGLISH_SPEECH_RATE
        engine.setSpeechRate(speechRate)
        engine.setPitch(1.0f)
        engine.setOnUtteranceProgressListener(createUtteranceProgressListener())
        isReady = true
        Log.i(
            TAG,
            "TtsManager ready (rate=$speechRate nepaliVoice=$isNepaliVoiceActive " +
                "voice=${engine.voice?.name} locale=${engine.voice?.locale} quality=${engine.voice?.quality})",
        )

        pendingUtterance?.let { queued ->
            pendingUtterance = null
            submit(queued, TextToSpeech.QUEUE_FLUSH)
        }
        completeInitialization()
    }

    private fun completeInitialization() {
        mainHandler.post {
            if (initializationComplete) return@post
            initializationComplete = true
            initializationListeners.toList().also { initializationListeners.clear() }
                .forEach { it(isNepaliVoiceActive, isReady) }
        }
    }

    private fun selectPreferredLocale(engine: TextToSpeech): Int {
        // Check Nepali voice pack first (optional on Poco M2; falls back calmly to English).
        val nepaliLocale = Locale.forLanguageTag("ne-NP")
        val nepaliResult = engine.isLanguageAvailable(nepaliLocale)
        if (nepaliResult >= TextToSpeech.LANG_COUNTRY_AVAILABLE) {
            val hasInstalledNepali = engine.voices
                .orEmpty()
                .any { it.locale.language == "ne" && !it.isNetworkConnectionRequired }
            if (hasInstalledNepali) {
                val applied = engine.setLanguage(nepaliLocale)
                if (applied >= TextToSpeech.LANG_AVAILABLE) {
                    val offlineNepali = engine.voices
                        .orEmpty()
                        .filter { it.locale.language == "ne" && !it.isNetworkConnectionRequired }
                        .maxByOrNull { it.quality }
                    if (offlineNepali != null) {
                        engine.voice = offlineNepali
                    }
                    isNepaliVoiceActive = true
                    Log.i(TAG, "Selected offline Nepali TTS voice: ${engine.voice?.name}")
                    return applied
                }
            }
        }
        isNepaliVoiceActive = false
        return selectEnglishLocale(engine)
    }

    private fun selectEnglishLocale(engine: TextToSpeech): Int {
        val candidates = listOf(Locale.forLanguageTag("en-IN"), Locale.US, Locale.UK, Locale.ENGLISH)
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
                }
                if (BuildConfig.DEBUG) {
                    Log.d(
                        TAG,
                        "tts_voice_network_required=${engine.voice?.isNetworkConnectionRequired ?: true}",
                    )
                }
                return result
            }
            bestResult = result
        }
        return bestResult
    }

    fun speak(
        text: String,
        flushQueue: Boolean = true,
        onDone: (() -> Unit)? = null,
    ) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return

        val engine = tts
        val requestedAtMs = SystemClock.elapsedRealtime()
        val utterance = PendingUtterance(cleaned, requestedAtMs, onDone)
        if (BuildConfig.DEBUG) {
            val queueMode = if (flushQueue) "QUEUE_FLUSH" else "QUEUE_ADD"
            Log.d(TAG, "speak_call_elapsed_ms=$requestedAtMs queue=$queueMode ready=$isReady")
        }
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
        utterance.onDone?.let { completionByUtterance[utteranceId] = it }
        val result = engine.speak(utterance.text, queueMode, null, utteranceId)
        if (result == TextToSpeech.ERROR) {
            requestedAtByUtterance.remove(utteranceId)
            startedAtByUtterance.remove(utteranceId)
            val completion = completionByUtterance.remove(utteranceId)
            Log.e(TAG, "TextToSpeech.speak failed")
            completion?.invoke()
        }
    }

    private fun createUtteranceProgressListener() = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val startedAtMs = SystemClock.elapsedRealtime()
            val requestedAtMs = utteranceId?.let(requestedAtByUtterance::get) ?: return
            startedAtByUtterance[utteranceId] = startedAtMs
            mainHandler.post { speakingStateListener?.invoke(true) }
            if (BuildConfig.DEBUG) {
                Log.d(
                    TAG,
                    "speech_start_elapsed_ms=$startedAtMs request_to_start_ms=${startedAtMs - requestedAtMs}",
                )
            }
        }

        override fun onDone(utteranceId: String?) {
            val completion = logUtteranceEnd(utteranceId, "speech_end")
            mainHandler.post {
                if (requestedAtByUtterance.isEmpty()) speakingStateListener?.invoke(false)
                completion?.invoke()
            }
        }

        override fun onError(utteranceId: String?) {
            val completion = logUtteranceEnd(utteranceId, "speech_error")
            mainHandler.post {
                if (requestedAtByUtterance.isEmpty()) speakingStateListener?.invoke(false)
                completion?.invoke()
            }
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            logUtteranceEnd(utteranceId, "speech_stopped interrupted=$interrupted")
            mainHandler.post {
                if (requestedAtByUtterance.isEmpty()) speakingStateListener?.invoke(false)
            }
        }
    }

    private fun logUtteranceEnd(utteranceId: String?, event: String): (() -> Unit)? {
        val id = utteranceId ?: return null
        val endedAtMs = SystemClock.elapsedRealtime()
        val requestedAtMs = requestedAtByUtterance.remove(id) ?: return null
        val startedAtMs = startedAtByUtterance.remove(id)
        val completion = completionByUtterance.remove(id)
        if (BuildConfig.DEBUG) {
            val speechDurationMs = startedAtMs?.let { endedAtMs - it }
            Log.d(
                TAG,
                "$event elapsed_ms=$endedAtMs request_to_end_ms=${endedAtMs - requestedAtMs} " +
                    "speech_duration_ms=${speechDurationMs ?: -1L}",
            )
        }
        return completion
    }

    fun stop() {
        pendingUtterance = null
        tts?.stop()
        mainHandler.post { speakingStateListener?.invoke(false) }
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
            startedAtByUtterance.clear()
            completionByUtterance.clear()
            initializationListeners.clear()
            speakingStateListener?.invoke(false)
            speakingStateListener = null
        }
    }

    private data class PendingUtterance(
        val text: String,
        val requestedAtMs: Long,
        val onDone: (() -> Unit)?,
    )

    companion object {
        private const val TAG = "SathiTts"
        const val DEFAULT_SPEECH_RATE = 1.0f
        const val NEPALI_SPEECH_RATE = 1.1f
        const val ENGLISH_SPEECH_RATE = 0.98f
    }
}
