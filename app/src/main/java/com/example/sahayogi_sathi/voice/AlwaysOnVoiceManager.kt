package com.example.sahayogi_sathi.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.sahayogi_sathi.overlay.VoiceBubbleState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AlwaysOnVoiceState {
    IDLE_LISTENING,
    COMMAND_CAPTURE,
    CONFIRMING,
    CHECKING,
    GUIDING,
    PAUSED,
}

/**
 * Resilient always-listening voice loop designed for Android 11 (MIUI 12.5).
 *
 * Wraps [SpeechRecognizer] in a restart-on-end / restart-on-error loop with smart backoff
 * so it behaves as hands-free "always listening" whenever the screen is on and TTS is idle.
 * All wake-word gating and phrase recognition happen locally via [NepaliIntentParser]
 * before any Gemini API call is considered.
 */
class AlwaysOnVoiceManager(
    context: Context,
    private val onTranscript: (state: AlwaysOnVoiceState, alternatives: List<String>) -> Unit,
    private val onBubbleStateChanged: (VoiceBubbleState) -> Unit,
    private val onCaptureTimeout: () -> Unit = {},
) {

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager

    private var recognizer: SpeechRecognizer? = null
    private var isStarted = false
    private var isManuallyPaused = false
    private var isPausedForExternalStt = false
    private var isTtsSpeaking = false
    private var isListeningNow = false
    private var isScreenOn = true
    private var consecutiveHardErrors = 0
    private var useNepaliLocale = true

    private val _state = MutableStateFlow(AlwaysOnVoiceState.PAUSED)
    val state: StateFlow<AlwaysOnVoiceState> = _state.asStateFlow()

    private val restartRunnable = Runnable {
        startRecognitionInternal()
    }

    private val captureTimeoutRunnable = Runnable {
        if (_state.value == AlwaysOnVoiceState.COMMAND_CAPTURE ||
            _state.value == AlwaysOnVoiceState.CONFIRMING
        ) {
            Log.i(TAG, "Capture timeout in state=${_state.value}; returning to IDLE_LISTENING")
            onCaptureTimeout()
        }
    }

    private val ttsSafetyResumeRunnable = Runnable {
        if (isTtsSpeaking) {
            Log.w(TAG, "TTS speaking safety timeout elapsed; resuming listener")
            setTtsSpeaking(false)
        }
    }

    fun start() {
        runOnMain {
            isStarted = true
            isManuallyPaused = false
            isScreenOn = powerManager?.isInteractive ?: true
            if (_state.value == AlwaysOnVoiceState.PAUSED) {
                _state.value = AlwaysOnVoiceState.IDLE_LISTENING
            }
            emitBubbleState()
            scheduleRestart(delayMs = 150L)
            Log.i(TAG, "AlwaysOnVoiceManager started (state=${_state.value}, screenOn=$isScreenOn)")
        }
    }

    fun stop() {
        runOnMain {
            isStarted = false
            isListeningNow = false
            clearCallbacks()
            destroyRecognizer()
            _state.value = AlwaysOnVoiceState.PAUSED
            emitBubbleState()
            Log.i(TAG, "AlwaysOnVoiceManager stopped")
        }
    }

    fun setState(newState: AlwaysOnVoiceState) {
        runOnMain {
            val changed = _state.value != newState
            _state.value = newState
            mainHandler.removeCallbacks(captureTimeoutRunnable)
            if (newState == AlwaysOnVoiceState.COMMAND_CAPTURE) {
                mainHandler.postDelayed(captureTimeoutRunnable, COMMAND_CAPTURE_TIMEOUT_MS)
            } else if (newState == AlwaysOnVoiceState.CONFIRMING) {
                mainHandler.postDelayed(captureTimeoutRunnable, CONFIRM_CAPTURE_TIMEOUT_MS)
            }
            if (newState == AlwaysOnVoiceState.PAUSED) {
                isManuallyPaused = true
                cancelListeningNow()
            } else if (changed && isManuallyPaused) {
                isManuallyPaused = false
            }
            emitBubbleState()
            if (canListenNow() && !isListeningNow) {
                scheduleRestart(delayMs = RESTART_AFTER_TTS_MS)
            }
            if (changed) {
                Log.i(TAG, "Voice state -> $newState")
            }
        }
    }

    fun toggleManualPause(): Boolean {
        return if (Looper.myLooper() == Looper.getMainLooper()) {
            togglePauseInternal()
        } else {
            runOnMain { togglePauseInternal() }
            !isManuallyPaused
        }
    }

    private fun togglePauseInternal(): Boolean {
        isManuallyPaused = !isManuallyPaused
        if (isManuallyPaused) {
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(captureTimeoutRunnable)
            cancelListeningNow()
            _state.value = AlwaysOnVoiceState.PAUSED
            Log.i(TAG, "Voice listener manually paused")
        } else {
            _state.value = AlwaysOnVoiceState.IDLE_LISTENING
            scheduleRestart(delayMs = 150L)
            Log.i(TAG, "Voice listener manually resumed")
        }
        emitBubbleState()
        return isManuallyPaused
    }

    fun setExternalSttActive(active: Boolean) {
        runOnMain {
            isPausedForExternalStt = active
            if (active) {
                mainHandler.removeCallbacks(restartRunnable)
                cancelListeningNow()
                Log.d(TAG, "Paused continuous listener for foreground manual STT")
            } else if (canListenNow()) {
                scheduleRestart(delayMs = 350L)
                Log.d(TAG, "Resumed continuous listener after foreground manual STT")
            }
        }
    }

    fun setScreenOn(screenOn: Boolean) {
        runOnMain {
            isScreenOn = screenOn
            if (!screenOn) {
                mainHandler.removeCallbacks(restartRunnable)
                cancelListeningNow()
                Log.d(TAG, "Screen turned off; pausing STT loop")
            } else if (canListenNow()) {
                scheduleRestart(delayMs = 400L)
                Log.d(TAG, "Screen turned on; restarting STT loop")
            }
        }
    }

    fun setTtsSpeaking(speaking: Boolean) {
        runOnMain {
            if (isTtsSpeaking == speaking) return@runOnMain
            isTtsSpeaking = speaking
            mainHandler.removeCallbacks(ttsSafetyResumeRunnable)
            if (speaking) {
                mainHandler.removeCallbacks(restartRunnable)
                cancelListeningNow()
                mainHandler.postDelayed(ttsSafetyResumeRunnable, TTS_SAFETY_TIMEOUT_MS)
            } else if (canListenNow()) {
                scheduleRestart(delayMs = RESTART_AFTER_TTS_MS)
            }
            emitBubbleState()
        }
    }

    fun shutdown() {
        stop()
    }

    private fun canListenNow(): Boolean =
        isStarted &&
            !isManuallyPaused &&
            !isPausedForExternalStt &&
            !isTtsSpeaking &&
            isScreenOn &&
            _state.value != AlwaysOnVoiceState.PAUSED &&
            _state.value != AlwaysOnVoiceState.CHECKING

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (!canListenNow()) return
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun startRecognitionInternal() {
        if (!canListenNow() || isListeningNow) return

        if (ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.RECORD_AUDIO,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "RECORD_AUDIO missing; pausing continuous listener")
            _state.value = AlwaysOnVoiceState.PAUSED
            emitBubbleState()
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
            Log.w(TAG, "SpeechRecognizer unavailable on this device")
            scheduleRestart(delayMs = HARD_ERROR_MAX_BACKOFF_MS)
            return
        }

        try {
            val sr = recognizer ?: SpeechRecognizer.createSpeechRecognizer(appContext).also {
                it.setRecognitionListener(createListener())
                recognizer = it
            }
            val langTag = if (useNepaliLocale) LOCALE_NEPALI else LOCALE_ENGLISH_IN
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, MAX_RESULTS)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            }
            isListeningNow = true
            sr.startListening(intent)
        } catch (e: SecurityException) {
            isListeningNow = false
            Log.w(TAG, "SecurityException starting SpeechRecognizer: ${e.message}")
            _state.value = AlwaysOnVoiceState.PAUSED
            emitBubbleState()
        } catch (e: RuntimeException) {
            isListeningNow = false
            Log.w(TAG, "RuntimeException starting SpeechRecognizer: ${e.message}")
            destroyRecognizer()
            scheduleRestart(delayMs = nextHardErrorBackoffMs())
        }
    }

    private fun createListener() = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            isListeningNow = true
            consecutiveHardErrors = 0
        }

        override fun onBeginningOfSpeech() {
            if (_state.value == AlwaysOnVoiceState.COMMAND_CAPTURE ||
                _state.value == AlwaysOnVoiceState.CONFIRMING
            ) {
                mainHandler.removeCallbacks(captureTimeoutRunnable)
            }
        }

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            isListeningNow = false
        }

        override fun onError(error: Int) {
            isListeningNow = false
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                -> {
                    // Normal quiet window — restart cleanly after 300ms.
                    scheduleRestart(delayMs = QUIET_RESTART_BACKOFF_MS)
                }

                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    Log.w(TAG, "STT ERROR_INSUFFICIENT_PERMISSIONS; pausing loop")
                    _state.value = AlwaysOnVoiceState.PAUSED
                    emitBubbleState()
                }

                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                -> {
                    if (useNepaliLocale) {
                        Log.w(TAG, "ne-NP STT unavailable (code=$error); falling back to en-IN")
                        useNepaliLocale = false
                        scheduleRestart(delayMs = QUIET_RESTART_BACKOFF_MS)
                    } else {
                        scheduleRestart(delayMs = nextHardErrorBackoffMs())
                    }
                }

                else -> {
                    Log.d(TAG, "STT error=$error; scheduling backoff restart")
                    if (error == SpeechRecognizer.ERROR_CLIENT ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                    ) {
                        destroyRecognizer()
                    }
                    scheduleRestart(delayMs = nextHardErrorBackoffMs())
                }
            }
        }

        override fun onResults(results: Bundle?) {
            isListeningNow = false
            consecutiveHardErrors = 0
            val alternatives = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.map(String::trim)
                ?.filter(String::isNotEmpty)
                ?.distinct()
                .orEmpty()

            if (alternatives.isNotEmpty()) {
                onTranscript(_state.value, alternatives)
            }
            if (canListenNow()) {
                scheduleRestart(delayMs = QUIET_RESTART_BACKOFF_MS)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) = Unit

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun nextHardErrorBackoffMs(): Long {
        consecutiveHardErrors = (consecutiveHardErrors + 1).coerceAtMost(5)
        return when (consecutiveHardErrors) {
            1 -> 800L
            2 -> 1500L
            else -> HARD_ERROR_MAX_BACKOFF_MS
        }
    }

    private fun cancelListeningNow() {
        isListeningNow = false
        try {
            recognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    private fun destroyRecognizer() {
        try {
            recognizer?.cancel()
            recognizer?.destroy()
        } catch (_: Exception) {
        } finally {
            recognizer = null
            isListeningNow = false
        }
    }

    private fun clearCallbacks() {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.removeCallbacks(captureTimeoutRunnable)
        mainHandler.removeCallbacks(ttsSafetyResumeRunnable)
    }

    private fun emitBubbleState() {
        val bubbleState = when {
            isManuallyPaused || _state.value == AlwaysOnVoiceState.PAUSED -> VoiceBubbleState.MUTED
            isTtsSpeaking -> VoiceBubbleState.SPEAKING
            _state.value == AlwaysOnVoiceState.COMMAND_CAPTURE ||
                _state.value == AlwaysOnVoiceState.CONFIRMING -> VoiceBubbleState.ACTIVE_HEARING
            _state.value == AlwaysOnVoiceState.CHECKING -> VoiceBubbleState.CHECKING
            else -> VoiceBubbleState.IDLE_LISTENING
        }
        onBubbleStateChanged(bubbleState)
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        private const val TAG = "SathiVoiceService"
        private const val LOCALE_NEPALI = "ne-NP"
        private const val LOCALE_ENGLISH_IN = "en-IN"
        private const val MAX_RESULTS = 5
        private const val QUIET_RESTART_BACKOFF_MS = 300L
        private const val RESTART_AFTER_TTS_MS = 250L
        private const val HARD_ERROR_MAX_BACKOFF_MS = 3_000L
        private const val COMMAND_CAPTURE_TIMEOUT_MS = 12_000L
        private const val CONFIRM_CAPTURE_TIMEOUT_MS = 10_000L
        private const val TTS_SAFETY_TIMEOUT_MS = 8_000L
    }
}
