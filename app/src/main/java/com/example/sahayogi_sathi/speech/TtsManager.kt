package com.example.sahayogi_sathi.speech

import android.content.Context
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.example.sahayogi_sathi.BuildConfig
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Wrapper around Android's built-in [TextToSpeech] with cached offline Nepali
 * and English voices and interruption-aware speech transitions.
 */
class TtsManager(context: Context) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var pendingUtterance: PendingUtterance? = null
    private var isReady = false
    private var initializationComplete = false
    private var nepaliVoice: Voice? = null
    private var englishVoice: Voice? = null
    private var selectedVoice: Voice? = null
    private var transitionPending = false
    private var transitionGeneration = 0L
    private var pendingTransition: Runnable? = null
    private val initializationListeners = mutableListOf<(hasNepaliVoice: Boolean, canSpeak: Boolean) -> Unit>()
    private var speakingStateListener: ((Boolean) -> Unit)? = null
    private val requestedAtByUtterance = ConcurrentHashMap<String, Long>()
    private val startedAtByUtterance = ConcurrentHashMap<String, Long>()
    private val completionByUtterance = ConcurrentHashMap<String, () -> Unit>()

    val hasNepaliVoice: Boolean
        get() = nepaliVoice != null

    val hasLowQualityOfflineVoice: Boolean
        get() = listOfNotNull(nepaliVoice, englishVoice)
            .any { it.quality < Voice.QUALITY_NORMAL }

    fun setOnSpeakingChangedListener(listener: ((Boolean) -> Unit)?) {
        speakingStateListener = listener
    }

    fun whenInitialized(listener: (hasNepaliVoice: Boolean, canSpeak: Boolean) -> Unit) {
        mainHandler.post {
            if (initializationComplete) {
                listener(hasNepaliVoice, isReady)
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

        val offlineVoices = engine.voices.orEmpty().filterNot { it.isNetworkConnectionRequired }
        nepaliVoice = offlineVoices
            .filter { it.locale.language == "ne" }
            .maxByOrNull { it.quality }
        englishVoice = offlineVoices
            .filter { it.locale.language == "en" }
            .maxByOrNull { it.quality }
        val initialVoice = nepaliVoice ?: englishVoice
        if (initialVoice == null) {
            Log.w(TAG, "No installed offline Nepali or English TTS voice is available")
            completeInitialization()
            return
        }

        val languageResult = engine.setLanguage(initialVoice.locale)
        if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
            languageResult == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            Log.w(TAG, "TTS language data missing or unsupported (code=$languageResult)")
        }
        engine.voice = initialVoice
        selectedVoice = initialVoice
        engine.setSpeechRate(speechRateFor(initialVoice))
        engine.setPitch(1.0f)
        engine.setOnUtteranceProgressListener(createUtteranceProgressListener())
        isReady = true
        Log.i(
            TAG,
            "TtsManager ready (offline=true nepaliVoice=${nepaliVoice != null} " +
                "voice=${initialVoice.name} locale=${initialVoice.locale} quality=${initialVoice.quality})",
        )

        pendingUtterance?.let { queued ->
            pendingUtterance = null
            submit(queued, TextToSpeech.QUEUE_FLUSH)
        }
        completeInitialization()
    }

    private fun speechRateFor(voice: Voice): Float =
        if (voice.locale.language == "ne") NEPALI_SPEECH_RATE else ENGLISH_SPEECH_RATE

    private fun voiceFor(text: String): Voice? {
        val devanagariText = text.any { it.code in 0x0900..0x097F }
        return if (devanagariText) {
            nepaliVoice ?: englishVoice
        } else {
            englishVoice ?: nepaliVoice
        }
    }

    private fun selectVoiceForText(engine: TextToSpeech, text: String) {
        val voice = voiceFor(text) ?: return
        if (selectedVoice != voice) {
            engine.voice = voice
            engine.setSpeechRate(speechRateFor(voice))
            selectedVoice = voice
        }
    }

    private fun completeInitialization() {
        mainHandler.post {
            if (initializationComplete) return@post
            initializationComplete = true
            if (!isReady && transitionPending) {
                transitionPending = false
                speakingStateListener?.invoke(false)
            }
            initializationListeners.toList().also { initializationListeners.clear() }
                .forEach { it(hasNepaliVoice, isReady) }
        }
    }

    fun speak(
        text: String,
        flushQueue: Boolean = true,
        onDone: (() -> Unit)? = null,
    ) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        val speechActive = requestedAtByUtterance.isNotEmpty() || transitionPending
        if (SpeechTransitionPolicy.shouldPauseBeforeReplacement(flushQueue, speechActive)) {
            speakAfterTransition(cleaned, onDone = onDone)
            return
        }
        cancelPendingTransition()
        transitionPending = false

        val requestedAtMs = SystemClock.elapsedRealtime()
        val utterance = PendingUtterance(cleaned, requestedAtMs, onDone)
        if (BuildConfig.DEBUG) {
            val queueMode = if (flushQueue) "QUEUE_FLUSH" else "QUEUE_ADD"
            Log.d(TAG, "speak_call_elapsed_ms=$requestedAtMs queue=$queueMode ready=$isReady")
        }
        if (tts == null || !isReady) {
            pendingUtterance = utterance
            return
        }

        val queueMode = if (flushQueue) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        submit(utterance, queueMode)
    }

    private fun speakAfterTransition(
        text: String,
        pauseMs: Long = SpeechTransitionPolicy.PAUSE_MS,
        onDone: (() -> Unit)? = null,
    ) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        mainHandler.post {
            cancelPendingTransition()
            val generation = transitionGeneration
            pendingUtterance = null
            transitionPending = true
            speakingStateListener?.invoke(true)
            tts?.stop()
            val transition = Runnable {
                if (generation != transitionGeneration) return@Runnable
                pendingTransition = null
                submit(
                    PendingUtterance(cleaned, SystemClock.elapsedRealtime(), onDone),
                    TextToSpeech.QUEUE_FLUSH,
                )
            }
            pendingTransition = transition
            mainHandler.postDelayed(transition, pauseMs.coerceAtLeast(0L))
        }
    }

    private fun cancelPendingTransition() {
        transitionGeneration += 1
        pendingTransition?.let(mainHandler::removeCallbacks)
        pendingTransition = null
    }

    private fun submit(utterance: PendingUtterance, queueMode: Int) {
        val engine = tts ?: run {
            pendingUtterance = utterance
            return
        }
        if (!isReady) {
            pendingUtterance = utterance
            return
        }
        selectVoiceForText(engine, utterance.text)
        val utteranceId = UUID.randomUUID().toString()
        requestedAtByUtterance[utteranceId] = utterance.requestedAtMs
        utterance.onDone?.let { completionByUtterance[utteranceId] = it }
        val result = engine.speak(utterance.text, queueMode, null, utteranceId)
        if (result == TextToSpeech.ERROR) {
            requestedAtByUtterance.remove(utteranceId)
            startedAtByUtterance.remove(utteranceId)
            val completion = completionByUtterance.remove(utteranceId)
            Log.e(TAG, "TextToSpeech.speak failed")
            transitionPending = false
            speakingStateListener?.invoke(false)
            completion?.invoke()
        }
    }

    private fun createUtteranceProgressListener() = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val startedAtMs = SystemClock.elapsedRealtime()
            val requestedAtMs = utteranceId?.let(requestedAtByUtterance::get) ?: return
            startedAtByUtterance[utteranceId] = startedAtMs
            mainHandler.post {
                if (pendingTransition == null) {
                    transitionPending = false
                }
                speakingStateListener?.invoke(true)
            }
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
                if (requestedAtByUtterance.isEmpty() && !transitionPending) {
                    speakingStateListener?.invoke(false)
                }
                completion?.invoke()
            }
        }

        override fun onError(utteranceId: String?) {
            val completion = logUtteranceEnd(utteranceId, "speech_error")
            mainHandler.post {
                if (requestedAtByUtterance.isEmpty() && !transitionPending) {
                    speakingStateListener?.invoke(false)
                }
                completion?.invoke()
            }
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            logUtteranceEnd(utteranceId, "speech_stopped interrupted=$interrupted")
            mainHandler.post {
                if (requestedAtByUtterance.isEmpty() && !transitionPending) {
                    speakingStateListener?.invoke(false)
                }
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
        cancelPendingTransition()
        transitionPending = false
        pendingUtterance = null
        tts?.stop()
        mainHandler.post { speakingStateListener?.invoke(false) }
    }

    fun shutdown() {
        stop()
        try {
            tts?.shutdown()
        } catch (e: Exception) {
            Log.w(TAG, "Error shutting down TTS: ${e.message}")
        } finally {
            tts = null
            isReady = false
            initializationComplete = false
            nepaliVoice = null
            englishVoice = null
            selectedVoice = null
            requestedAtByUtterance.clear()
            startedAtByUtterance.clear()
            completionByUtterance.clear()
            initializationListeners.clear()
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

object TtsManagerProvider {
    private var sharedManager: TtsManager? = null
    private var ownerCount = 0

    @Synchronized
    fun acquire(context: Context): TtsManager {
        val manager = sharedManager ?: TtsManager(context.applicationContext).also {
            sharedManager = it
        }
        ownerCount += 1
        return manager
    }

    @Synchronized
    fun release(manager: TtsManager) {
        if (sharedManager !== manager || ownerCount <= 0) {
            Log.w("SathiTts", "Ignoring unmatched TTS manager release")
            return
        }
        ownerCount -= 1
        if (ownerCount == 0) {
            sharedManager = null
            manager.shutdown()
        }
    }
}
