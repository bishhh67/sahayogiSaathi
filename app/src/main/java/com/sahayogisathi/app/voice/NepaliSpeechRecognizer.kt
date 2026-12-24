package com.sahayogisathi.app.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.sahayogisathi.app.core.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wrapper around Android's [SpeechRecognizer] configured for Nepali (`ne-NP`).
 *
 * Guarantees:
 * - All [SpeechRecognizer] calls run on the main looper.
 * - Single active session at a time (duplicate [startListening] calls are ignored while active).
 * - Runtime check for [Manifest.permission.RECORD_AUDIO] before starting.
 * - Graceful detection of availability and Nepali locale support.
 * - Watchdog timeout so a stuck recognizer never leaves the UI permanently "listening".
 */
@Singleton
class NepaliSpeechRecognizer @Inject constructor(
    @ApplicationContext private val context: Context,
) : SpeechInput {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    private val _events = MutableSharedFlow<SpeechEvent>(extraBufferCapacity = 16)
    override val events: Flow<SpeechEvent> = _events.asSharedFlow()

    private val _isListening = MutableStateFlow(false)
    override val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    override val isRecognitionAvailable: Boolean
        get() = SpeechRecognizer.isRecognitionAvailable(context)

    override val isNepaliSupported: Boolean
        get() = isRecognitionAvailable && Locale.getAvailableLocales().any {
            it.language.equals("ne", ignoreCase = true)
        }

    private var watchdogRunnable: Runnable? = null

    override fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    override fun startListening(): Boolean {
        if (!hasMicrophonePermission()) {
            AppLog.w(TAG, "RECORD_AUDIO permission not granted")
            _events.tryEmit(SpeechEvent.Error(SpeechError.PERMISSION_DENIED))
            return false
        }
        if (!isRecognitionAvailable) {
            AppLog.w(TAG, "SpeechRecognizer service unavailable on device")
            _events.tryEmit(SpeechEvent.Error(SpeechError.SERVICE_UNAVAILABLE))
            return false
        }
        if (!_isListening.compareAndSet(false, true)) {
            AppLog.d(TAG, "Ignoring duplicate startListening() while already listening")
            return false
        }

        runOnMain {
            try {
                destroyInternal()
                val sr = SpeechRecognizer.createSpeechRecognizer(context)
                sr.setRecognitionListener(listener)
                recognizer = sr

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, NEPALI_LOCALE)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, NEPALI_LOCALE)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
                }
                sr.startListening(intent)
                scheduleWatchdog()
                AppLog.d(TAG, "Started Nepali speech recognition (locale=$NEPALI_LOCALE)")
            } catch (t: Throwable) {
                AppLog.e(TAG, "Failed to start SpeechRecognizer", t)
                finishSession()
                _events.tryEmit(SpeechEvent.Error(SpeechError.UNKNOWN))
            }
        }
        return true
    }

    override fun stopListening() {
        if (!_isListening.value) return
        runOnMain {
            try {
                recognizer?.stopListening()
            } catch (t: Throwable) {
                AppLog.w(TAG, "stopListening failed", t)
                finishSession()
                _events.tryEmit(SpeechEvent.Stopped)
            }
        }
    }

    override fun cancel() {
        runOnMain {
            val wasListening = _isListening.value
            try {
                recognizer?.cancel()
            } catch (t: Throwable) {
                AppLog.w(TAG, "cancel failed", t)
            }
            finishSession()
            if (wasListening) {
                _events.tryEmit(SpeechEvent.Stopped)
            }
        }
    }

    override fun release() {
        runOnMain {
            finishSession()
            destroyInternal()
        }
    }

    private fun scheduleWatchdog() {
        cancelWatchdog()
        val runnable = Runnable {
            if (_isListening.value) {
                AppLog.w(TAG, "Speech recognition watchdog timeout")
                try {
                    recognizer?.cancel()
                } catch (_: Throwable) {
                }
                finishSession()
                _events.tryEmit(SpeechEvent.Error(SpeechError.TIMEOUT))
            }
        }
        watchdogRunnable = runnable
        mainHandler.postDelayed(runnable, WATCHDOG_TIMEOUT_MS)
    }

    private fun cancelWatchdog() {
        watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        watchdogRunnable = null
    }

    private fun finishSession() {
        cancelWatchdog()
        _isListening.value = false
    }

    private fun destroyInternal() {
        try {
            recognizer?.setRecognitionListener(null)
            recognizer?.destroy()
        } catch (t: Throwable) {
            AppLog.w(TAG, "Error destroying recognizer", t)
        }
        recognizer = null
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            _events.tryEmit(SpeechEvent.Ready)
        }

        override fun onBeginningOfSpeech() {
            scheduleWatchdog()
            _events.tryEmit(SpeechEvent.BeginningOfSpeech)
        }

        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            val best = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (best.isNotEmpty()) {
                AppLog.d(TAG, "Partial STT: ${AppLog.sensitive(best)}")
                _events.tryEmit(SpeechEvent.PartialResult(best))
            }
        }

        override fun onResults(results: Bundle?) {
            finishSession()
            val matches = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()

            if (matches.isEmpty()) {
                _events.tryEmit(SpeechEvent.Error(SpeechError.NO_MATCH))
            } else {
                AppLog.d(TAG, "Final STT: ${AppLog.sensitive(matches.first())}")
                _events.tryEmit(SpeechEvent.FinalResult(matches.first(), matches.drop(1)))
            }
        }

        override fun onError(error: Int) {
            finishSession()
            val mapped = mapAndroidError(error)
            AppLog.w(TAG, "STT error code=$error mapped=$mapped")
            _events.tryEmit(SpeechEvent.Error(mapped, error))
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    companion object {
        private const val TAG = "NepaliSTT"
        private const val NEPALI_LOCALE = "ne-NP"
        private const val WATCHDOG_TIMEOUT_MS = 14_000L

        internal fun mapAndroidError(errorCode: Int): SpeechError = when (errorCode) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechError.PERMISSION_DENIED
            SpeechRecognizer.ERROR_NO_MATCH -> SpeechError.NO_MATCH
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechError.TIMEOUT
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            -> SpeechError.NETWORK
            SpeechRecognizer.ERROR_AUDIO -> SpeechError.AUDIO
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> SpeechError.BUSY
            else -> SpeechError.UNKNOWN
        }
    }
}
