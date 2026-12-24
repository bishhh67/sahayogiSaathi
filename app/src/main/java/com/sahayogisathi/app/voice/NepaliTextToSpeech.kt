package com.sahayogisathi.app.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.core.NepaliPhrase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Nepali-first [TextToSpeech] wrapper.
 *
 * Language fallback chain:
 * 1. `ne-NP` (Nepali) — ideal.
 * 2. `hi-IN` (Hindi) — reads Devanagari clearly when Nepali voice pack isn't installed.
 * 3. Device default locale — speaks the Romanized Nepali fallback so elderly users still
 *    hear understandable guidance instead of silence.
 *
 * Speech rate defaults to [DEFAULT_SPEECH_RATE] (`0.85f`) for elderly clarity.
 */
@Singleton
class NepaliTextToSpeech @Inject constructor(
    @ApplicationContext private val context: Context,
) : SpeechOutput {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var speechRate: Float = DEFAULT_SPEECH_RATE

    private val _voiceSupport = MutableStateFlow(TtsVoiceSupport.INITIALIZING)
    override val voiceSupport: StateFlow<TtsVoiceSupport> = _voiceSupport.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    override val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _lastSpoken = MutableStateFlow<NepaliPhrase?>(null)
    override val lastSpoken: StateFlow<NepaliPhrase?> = _lastSpoken.asStateFlow()

    private val pendingQueue = ArrayDeque<PendingUtterance>()
    private val completionCallbacks = ConcurrentHashMap<String, () -> Unit>()

    private data class PendingUtterance(
        val phrase: NepaliPhrase,
        val flush: Boolean,
        val onDone: (() -> Unit)?,
    )

    init {
        initEngine()
    }

    private fun initEngine() {
        try {
            tts = TextToSpeech(context) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    configureEngine()
                } else {
                    AppLog.w(TAG, "TTS initialization failed with status=$status")
                    _voiceSupport.value = TtsVoiceSupport.UNAVAILABLE
                    flushPendingCallbacksOnFailure()
                }
            }
        } catch (t: Throwable) {
            AppLog.e(TAG, "Failed to construct TextToSpeech", t)
            _voiceSupport.value = TtsVoiceSupport.UNAVAILABLE
        }
    }

    private fun configureEngine() {
        val engine = tts ?: return
        val neLocale = Locale.forLanguageTag("ne-NP")
        val hiLocale = Locale.forLanguageTag("hi-IN")

        val support = when {
            isLanguageUsable(engine.setLanguage(neLocale)) -> TtsVoiceSupport.NEPALI
            isLanguageUsable(engine.setLanguage(hiLocale)) -> TtsVoiceSupport.HINDI_FALLBACK
            else -> {
                engine.setLanguage(Locale.getDefault())
                TtsVoiceSupport.ROMAN_FALLBACK
            }
        }
        engine.setSpeechRate(speechRate)
        engine.setPitch(1.0f)
        engine.setOnUtteranceProgressListener(progressListener)
        _voiceSupport.value = support
        AppLog.i(TAG, "TTS ready: voiceSupport=$support rate=$speechRate")

        synchronized(pendingQueue) {
            while (pendingQueue.isNotEmpty()) {
                val item = pendingQueue.removeFirst()
                speakNow(item.phrase, item.flush, item.onDone)
            }
        }
    }

    private fun isLanguageUsable(result: Int): Boolean =
        result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED

    override fun speak(phrase: NepaliPhrase, flush: Boolean, onDone: (() -> Unit)?) {
        _lastSpoken.value = phrase
        val support = _voiceSupport.value
        if (support == TtsVoiceSupport.INITIALIZING) {
            synchronized(pendingQueue) {
                if (flush) pendingQueue.clear()
                pendingQueue.addLast(PendingUtterance(phrase, flush, onDone))
            }
            return
        }
        if (support == TtsVoiceSupport.UNAVAILABLE) {
            onDone?.let { mainHandler.post(it) }
            return
        }
        speakNow(phrase, flush, onDone)
    }

    private fun speakNow(phrase: NepaliPhrase, flush: Boolean, onDone: (() -> Unit)?) {
        val engine = tts ?: run {
            onDone?.let { mainHandler.post(it) }
            return
        }
        val supportsDevanagari = _voiceSupport.value == TtsVoiceSupport.NEPALI ||
            _voiceSupport.value == TtsVoiceSupport.HINDI_FALLBACK
        val text = phrase.forTts(supportsDevanagari).trim()
        if (text.isEmpty()) {
            onDone?.let { mainHandler.post(it) }
            return
        }

        if (flush) {
            completionCallbacks.clear()
        }
        val utteranceId = UUID.randomUUID().toString()
        if (onDone != null) {
            completionCallbacks[utteranceId] = onDone
        }

        val queueMode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val res = engine.speak(text, queueMode, null, utteranceId)
        if (res != TextToSpeech.SUCCESS) {
            AppLog.w(TAG, "TTS speak() returned $res")
            completionCallbacks.remove(utteranceId)?.let { mainHandler.post(it) }
            _isSpeaking.value = false
        }
    }

    override fun repeatLast() {
        val phrase = _lastSpoken.value ?: return
        speak(phrase, flush = true)
    }

    override fun stop() {
        completionCallbacks.clear()
        synchronized(pendingQueue) { pendingQueue.clear() }
        try {
            tts?.stop()
        } catch (t: Throwable) {
            AppLog.w(TAG, "TTS stop failed", t)
        }
        _isSpeaking.value = false
    }

    override fun setSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.5f, 1.3f)
        tts?.setSpeechRate(speechRate)
    }

    override fun release() {
        stop()
        try {
            tts?.shutdown()
        } catch (t: Throwable) {
            AppLog.w(TAG, "TTS shutdown failed", t)
        }
        tts = null
    }

    private fun flushPendingCallbacksOnFailure() {
        synchronized(pendingQueue) {
            while (pendingQueue.isNotEmpty()) {
                pendingQueue.removeFirst().onDone?.let { mainHandler.post(it) }
            }
        }
    }

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            _isSpeaking.value = true
        }

        override fun onDone(utteranceId: String?) {
            _isSpeaking.value = false
            utteranceId?.let { id ->
                completionCallbacks.remove(id)?.let { mainHandler.post(it) }
            }
        }

        @Deprecated("Deprecated in API 21")
        override fun onError(utteranceId: String?) {
            _isSpeaking.value = false
            utteranceId?.let { id ->
                completionCallbacks.remove(id)?.let { mainHandler.post(it) }
            }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            AppLog.w(TAG, "TTS utterance error code=$errorCode")
            _isSpeaking.value = false
            utteranceId?.let { id ->
                completionCallbacks.remove(id)?.let { mainHandler.post(it) }
            }
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            _isSpeaking.value = false
            utteranceId?.let { completionCallbacks.remove(it) }
        }
    }

    companion object {
        private const val TAG = "NepaliTTS"
        const val DEFAULT_SPEECH_RATE = 0.85f
    }
}
