package com.sahayogisathi.app.voice

import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.core.NepaliPrompts
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceCommandManagerTest {

    private class FakeSpeechInput(
        var micPermission: Boolean = true,
        var available: Boolean = true,
    ) : SpeechInput {
        val mutableEvents = MutableSharedFlow<SpeechEvent>(extraBufferCapacity = 16)
        override val events: Flow<SpeechEvent> = mutableEvents
        override val isListening = MutableStateFlow(false)
        override val isNepaliSupported: Boolean = true
        override val isRecognitionAvailable: Boolean get() = available
        var startCalls = 0
        var stopCalls = 0
        var cancelCalls = 0

        override fun hasMicrophonePermission(): Boolean = micPermission

        override fun startListening(): Boolean {
            if (!micPermission) {
                mutableEvents.tryEmit(SpeechEvent.Error(SpeechError.PERMISSION_DENIED))
                return false
            }
            if (!available) {
                mutableEvents.tryEmit(SpeechEvent.Error(SpeechError.SERVICE_UNAVAILABLE))
                return false
            }
            if (isListening.value) return false
            startCalls++
            isListening.value = true
            return true
        }

        override fun stopListening() {
            stopCalls++
            isListening.value = false
            mutableEvents.tryEmit(SpeechEvent.Stopped)
        }

        override fun cancel() {
            cancelCalls++
            isListening.value = false
            mutableEvents.tryEmit(SpeechEvent.Stopped)
        }

        override fun release() = Unit

        fun emitFinal(text: String, alternatives: List<String> = emptyList()) {
            isListening.value = false
            mutableEvents.tryEmit(SpeechEvent.FinalResult(text, alternatives))
        }

        fun emitError(error: SpeechError) {
            isListening.value = false
            mutableEvents.tryEmit(SpeechEvent.Error(error))
        }
    }

    private class FakeSpeechOutput : SpeechOutput {
        override val voiceSupport = MutableStateFlow(TtsVoiceSupport.NEPALI)
        override val isSpeaking = MutableStateFlow(false)
        override val lastSpoken = MutableStateFlow<NepaliPhrase?>(null)
        val spoken = mutableListOf<NepaliPhrase>()
        var stopCalls = 0

        override fun speak(phrase: NepaliPhrase, flush: Boolean, onDone: (() -> Unit)?) {
            lastSpoken.value = phrase
            spoken.add(phrase)
            onDone?.invoke()
        }

        override fun repeatLast() {
            lastSpoken.value?.let { speak(it, flush = true) }
        }

        override fun stop() {
            stopCalls++
            isSpeaking.value = false
        }

        override fun setSpeechRate(rate: Float) = Unit
        override fun release() = Unit
    }

    private fun createManager(
        scope: TestScope,
        input: FakeSpeechInput = FakeSpeechInput(),
        output: FakeSpeechOutput = FakeSpeechOutput(),
    ): Triple<VoiceCommandManager, FakeSpeechInput, FakeSpeechOutput> {
        val manager = VoiceCommandManager(input, output, scope.backgroundScope)
        return Triple(manager, input, output)
    }

    @Test
    fun startListeningStopsTtsAndPreventsDuplicateSessions() = runTest(UnconfinedTestDispatcher()) {
        val (manager, input, output) = createManager(this)

        assertTrue(manager.startListening())
        assertEquals(VoiceStatus.LISTENING, manager.state.value.status)
        assertEquals(1, output.stopCalls)
        assertEquals(1, input.startCalls)

        // Duplicate start while already listening must be ignored.
        assertFalse(manager.startListening())
        assertEquals(1, input.startCalls)
    }

    @Test
    fun partialAndFinalResultsUpdateStateAndEmitUtterance() = runTest(UnconfinedTestDispatcher()) {
        val (manager, input, _) = createManager(this)
        val received = mutableListOf<VoiceCommandManager.RecognizedUtterance>()
        val job = backgroundScope.launch {
            manager.recognizedUtterances.collect { received.add(it) }
        }

        manager.startListening()
        input.mutableEvents.tryEmit(SpeechEvent.PartialResult("व्हाट्सएप"))
        assertEquals("व्हाट्सएप", manager.state.value.partialText)
        assertEquals(VoiceStatus.LISTENING, manager.state.value.status)

        input.emitFinal("व्हाट्सएप खोल्नु", listOf("WhatsApp kholnu"))
        assertEquals("व्हाट्सएप खोल्नु", manager.state.value.recognizedText)
        assertEquals("", manager.state.value.partialText)
        assertEquals(VoiceStatus.PROCESSING, manager.state.value.status)
        assertEquals(1, received.size)
        assertEquals("व्हाट्सएप खोल्नु", received.first().primary)
        job.cancel()
    }

    @Test
    fun timeoutErrorSpeaksNepaliPromptAndSetsErrorState() = runTest(UnconfinedTestDispatcher()) {
        val (manager, input, output) = createManager(this)
        manager.startListening()
        input.emitError(SpeechError.TIMEOUT)

        assertEquals(VoiceStatus.ERROR, manager.state.value.status)
        assertEquals(SpeechError.TIMEOUT, manager.state.value.error)
        assertEquals(NepaliPrompts.NO_SPEECH_HEARD, manager.state.value.assistantMessage)
        assertEquals(NepaliPrompts.NO_SPEECH_HEARD, output.spoken.last())
    }

    @Test
    fun permissionDeniedUpdatesStateAndSpeaksGuidance() = runTest(UnconfinedTestDispatcher()) {
        val (manager, _, output) = createManager(this, input = FakeSpeechInput(micPermission = false))
        manager.onPermissionDenied()

        assertEquals(VoiceStatus.ERROR, manager.state.value.status)
        assertEquals(SpeechError.PERMISSION_DENIED, manager.state.value.error)
        assertEquals(NepaliPrompts.MIC_PERMISSION_NEEDED, output.spoken.last())
    }

    @Test
    fun repeatLastMessageReplaysSpokenPhrase() = runTest(UnconfinedTestDispatcher()) {
        val (manager, _, output) = createManager(this)
        manager.speak(NepaliPrompts.OPENING_YOUTUBE)
        manager.repeatLastMessage()

        assertEquals(2, output.spoken.size)
        assertEquals(NepaliPrompts.OPENING_YOUTUBE, output.spoken[0])
        assertEquals(NepaliPrompts.OPENING_YOUTUBE, output.spoken[1])
    }

    @Test
    fun cancelStopsListeningAndTtsAndResetsToIdle() = runTest(UnconfinedTestDispatcher()) {
        val (manager, input, output) = createManager(this)
        manager.startListening()
        manager.cancel()

        assertEquals(VoiceStatus.IDLE, manager.state.value.status)
        assertEquals(1, input.cancelCalls)
        assertTrue(output.stopCalls >= 2)
    }
}
