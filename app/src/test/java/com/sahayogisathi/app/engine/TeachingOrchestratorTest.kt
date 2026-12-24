package com.sahayogisathi.app.engine

import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.nlu.IntentParser
import com.sahayogisathi.app.nlu.NepaliNormalizer
import com.sahayogisathi.app.nlu.RiskLevel
import com.sahayogisathi.app.nlu.RuleEngine
import com.sahayogisathi.app.screen.ScreenBounds
import com.sahayogisathi.app.screen.ScreenChangeEvent
import com.sahayogisathi.app.screen.ScreenNode
import com.sahayogisathi.app.screen.ScreenProvider
import com.sahayogisathi.app.screen.ScreenSnapshot
import com.sahayogisathi.app.screen.TargetMatchResult
import com.sahayogisathi.app.screen.TargetMatcher
import com.sahayogisathi.app.ui.overlay.OverlayPort
import com.sahayogisathi.app.voice.SpeechError
import com.sahayogisathi.app.voice.SpeechEvent
import com.sahayogisathi.app.voice.SpeechInput
import com.sahayogisathi.app.voice.SpeechOutput
import com.sahayogisathi.app.voice.TtsVoiceSupport
import com.sahayogisathi.app.voice.VoiceCommandManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TeachingOrchestratorTest {

    private class FakeScreenProvider(
        private val matcher: TargetMatcher,
    ) : ScreenProvider {
        override val isAccessibilityConnected = MutableStateFlow(true)
        override val foregroundPackage = MutableStateFlow("com.whatsapp")
        val mutableChanges = MutableSharedFlow<ScreenChangeEvent>(extraBufferCapacity = 8)
        override val screenChanges: SharedFlow<ScreenChangeEvent> = mutableChanges
        var currentSnapshot = ScreenSnapshot(
            packageName = "com.whatsapp",
            timestampMs = 100L,
            nodes = listOf(
                ScreenNode(
                    id = "n1",
                    text = "Ramesh Sharma",
                    bounds = ScreenBounds(20, 200, 900, 340),
                    isClickable = true,
                    packageName = "com.whatsapp",
                ),
            ),
        )

        override suspend fun getSnapshot(allowOcrFallback: Boolean): ScreenSnapshot = currentSnapshot

        override suspend fun findTarget(
            query: String,
            allowOcrFallback: Boolean,
            excludePackage: String?,
        ): Pair<ScreenSnapshot, TargetMatchResult> {
            val res = matcher.findTarget(currentSnapshot, query, excludePackage = excludePackage)
            return currentSnapshot to res
        }

        override suspend fun readCurrentScreen(): NepaliPhrase = NepaliPhrase("WhatsApp")
    }

    private class FakeOverlay : OverlayPort {
        var shownBounds: ScreenBounds? = null
        var hideCount = 0
        var lastCancelCallback: (() -> Unit)? = null

        override fun showHighlight(bounds: ScreenBounds, instruction: String, onCancel: (() -> Unit)?) {
            shownBounds = bounds
            lastCancelCallback = onCancel
        }

        override fun hideHighlight() {
            shownBounds = null
            hideCount++
        }
    }

    private class FakeSpeechInput : SpeechInput {
        val mutableEvents = MutableSharedFlow<SpeechEvent>(extraBufferCapacity = 8)
        override val events: Flow<SpeechEvent> = mutableEvents
        override val isListening = MutableStateFlow(false)
        override val isNepaliSupported = true
        override val isRecognitionAvailable = true
        override fun hasMicrophonePermission() = true
        override fun startListening(): Boolean {
            isListening.value = true
            return true
        }
        override fun stopListening() { isListening.value = false }
        override fun cancel() { isListening.value = false }
        override fun release() = Unit
    }

    private class FakeSpeechOutput : SpeechOutput {
        override val voiceSupport = MutableStateFlow(TtsVoiceSupport.NEPALI)
        override val isSpeaking = MutableStateFlow(false)
        override val lastSpoken = MutableStateFlow<NepaliPhrase?>(null)
        val spoken = mutableListOf<NepaliPhrase>()
        override fun speak(phrase: NepaliPhrase, flush: Boolean, onDone: (() -> Unit)?) {
            lastSpoken.value = phrase
            spoken.add(phrase)
            onDone?.invoke()
        }
        override fun repeatLast() = Unit
        override fun stop() = Unit
        override fun setSpeechRate(rate: Float) = Unit
        override fun release() = Unit
    }

    private class FakePerformer : NodeActionPerformer {
        val clickedIds = mutableListOf<String>()
        override suspend fun clickNode(nodeId: String, bounds: ScreenBounds): Boolean {
            clickedIds.add(nodeId)
            return true
        }
    }

    private fun buildFixture(scope: TestScope): Fixture {
        val normalizer = NepaliNormalizer()
        val matcher = TargetMatcher(normalizer)
        val screen = FakeScreenProvider(matcher)
        val overlay = FakeOverlay()
        val speechIn = FakeSpeechInput()
        val speechOut = FakeSpeechOutput()
        val voice = VoiceCommandManager(speechIn, speechOut, scope.backgroundScope)
        val parser = IntentParser(RuleEngine(normalizer))
        val performer = FakePerformer()
        val orchestrator = TeachingOrchestrator(
            screenProvider = screen,
            overlayPort = overlay,
            voiceManager = voice,
            intentParser = parser,
            nodeActionPerformer = performer,
            scope = scope.backgroundScope,
        ).apply {
            stuckTimeoutMs = 1_000L
            consentListenTimeoutMs = 1_000L
            verifyWaitMs = 100L
        }
        return Fixture(orchestrator, screen, overlay, speechIn, speechOut, performer)
    }

    private data class Fixture(
        val orchestrator: TeachingOrchestrator,
        val screen: FakeScreenProvider,
        val overlay: FakeOverlay,
        val speechIn: FakeSpeechInput,
        val speechOut: FakeSpeechOutput,
        val performer: FakePerformer,
    )

    @Test
    fun teachModeAdvancesWhenUserTapsAndScreenChanges() = runTest(UnconfinedTestDispatcher()) {
        val f = buildFixture(this)
        val step = TeachingStep(
            id = "tap_contact",
            targetQuery = "Ramesh Sharma",
            instruction = NepaliPhrase("छोराको नाममा थिच्नुहोस्।"),
            expectedAnyLabelAfter = listOf("Video call"),
        )

        f.orchestrator.startGuidedSteps(listOf(step))
        assertEquals(ScreenBounds(20, 200, 900, 340), f.overlay.shownBounds)
        assertTrue(f.performer.clickedIds.isEmpty())

        // Simulate user tapping the contact -> WhatsApp opens chat screen with Video call button
        f.screen.currentSnapshot = ScreenSnapshot(
            packageName = "com.whatsapp",
            timestampMs = 500L,
            nodes = listOf(
                ScreenNode("v1", contentDescription = "Video call", bounds = ScreenBounds(700, 50, 820, 150), isClickable = true),
            ),
        )
        f.screen.mutableChanges.tryEmit(ScreenChangeEvent("com.whatsapp", 1, 500L))
        advanceTimeBy(1_000L)
        advanceUntilIdle()

        assertTrue("Teach mode must not auto-click when user tapped", f.performer.clickedIds.isEmpty())
        assertEquals(TeachingState.IDLE, f.orchestrator.sessionState.value.state)
        assertTrue(f.speechOut.spoken.contains(TeachingOrchestrator.DEFAULT_COMPLETION))
    }

    @Test
    fun stuckTimeoutOffersDoModeAndExecutesOnlyAfterAffirmativeConsent() = runTest(UnconfinedTestDispatcher()) {
        val f = buildFixture(this)
        val step = TeachingStep(
            id = "tap_contact",
            targetQuery = "Ramesh Sharma",
            instruction = NepaliPhrase("छोराको नाममा थिच्नुहोस्।"),
            risk = RiskLevel.HIGH,
            highRiskTargetLabel = "Ramesh Sharma",
        )

        f.orchestrator.startGuidedSteps(listOf(step))

        // Wait past stuckTimeoutMs so Do Mode consent prompt triggers
        advanceTimeBy(1_400L)
        assertEquals(TeachingState.CONFIRMING_DO_MODE, f.orchestrator.sessionState.value.state)
        assertTrue(f.performer.clickedIds.isEmpty())

        // User says "हो" (affirmative consent)
        f.screen.currentSnapshot = ScreenSnapshot("com.whatsapp", 2000L, emptyList())
        f.speechIn.mutableEvents.tryEmit(SpeechEvent.FinalResult("हो"))
        advanceTimeBy(1_000L)
        advanceUntilIdle()

        assertEquals(listOf("n1"), f.performer.clickedIds)
        assertTrue(f.speechOut.spoken.contains(TeachingOrchestrator.DEFAULT_COMPLETION))
    }

    @Test
    fun decliningDoModeNeverExecutesAction() = runTest(UnconfinedTestDispatcher()) {
        val f = buildFixture(this)
        val step = TeachingStep(
            id = "tap_contact",
            targetQuery = "Ramesh Sharma",
            instruction = NepaliPhrase("छोराको नाममा थिच्नुहोस्।"),
        )

        f.orchestrator.startGuidedSteps(listOf(step))
        advanceTimeBy(1_400L)
        assertEquals(TeachingState.CONFIRMING_DO_MODE, f.orchestrator.sessionState.value.state)

        // User says "होइन" (decline)
        f.speechIn.mutableEvents.tryEmit(SpeechEvent.FinalResult("होइन"))
        advanceUntilIdle()

        assertTrue("Must NEVER click when user declines", f.performer.clickedIds.isEmpty())
        assertEquals(TeachingState.IDLE, f.orchestrator.sessionState.value.state)
    }

    @Test
    fun cancelHidesOverlayAndStopsSessionImmediately() = runTest(UnconfinedTestDispatcher()) {
        val f = buildFixture(this)
        val step = TeachingStep(
            id = "tap_contact",
            targetQuery = "Ramesh Sharma",
            instruction = NepaliPhrase("छोराको नाममा थिच्नुहोस्।"),
        )

        f.orchestrator.startGuidedSteps(listOf(step))
        assertTrue(f.orchestrator.isActive())
        f.orchestrator.cancel()
        advanceUntilIdle()

        assertFalse(f.orchestrator.isActive())
        assertEquals(null, f.overlay.shownBounds)
        assertEquals(TeachingState.IDLE, f.orchestrator.sessionState.value.state)
        assertTrue(f.performer.clickedIds.isEmpty())
    }
}
