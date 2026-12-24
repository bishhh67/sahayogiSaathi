package com.sahayogisathi.app.engine

import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.core.NepaliPrompts
import com.sahayogisathi.app.di.ApplicationScope
import com.sahayogisathi.app.nlu.ConfirmationReply
import com.sahayogisathi.app.nlu.IntentParser
import com.sahayogisathi.app.nlu.RiskLevel
import com.sahayogisathi.app.screen.AccessibilityBridge
import com.sahayogisathi.app.screen.ScreenBounds
import com.sahayogisathi.app.screen.ScreenProvider
import com.sahayogisathi.app.screen.ScreenSnapshot
import com.sahayogisathi.app.screen.TargetMatchResult
import com.sahayogisathi.app.ui.overlay.OverlayPort
import com.sahayogisathi.app.voice.OperatingMode
import com.sahayogisathi.app.voice.VoiceCommandManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AccessibilityNodeActionPerformer @Inject constructor() : NodeActionPerformer {
    override suspend fun clickNode(nodeId: String, bounds: ScreenBounds): Boolean {
        val service = AccessibilityBridge.getService() ?: return false
        return service.clickNode(nodeId, bounds)
    }
}

/**
 * Deterministic teaching state machine:
 *
 * `IDLE → LOCATING_TARGET → TEACHING → WAITING_FOR_USER`
 *   - If user taps & screen transitions → `VERIFYING → NEXT_STEP → COMPLETED`
 *   - If user does not tap within [stuckTimeoutMs] (default 9s) → `CONFIRMING_DO_MODE`:
 *     asks `"मैले थिचिदिऊँ? हो भन्नुहोस्।"`, waits for explicit affirmative reply.
 *     - For `HIGH` risk steps, confirms the exact target name before executing.
 *     - Never executes automatically without explicit consent.
 *     - On `"होइन"` or silence, cancels safely and hides the overlay.
 */
@Singleton
class TeachingOrchestrator @Inject constructor(
    private val screenProvider: ScreenProvider,
    private val overlayPort: OverlayPort,
    private val voiceManager: VoiceCommandManager,
    private val intentParser: IntentParser,
    private val nodeActionPerformer: NodeActionPerformer,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _sessionState = MutableStateFlow(TeachingSessionState())
    val sessionState: StateFlow<TeachingSessionState> = _sessionState.asStateFlow()

    private var activeJob: Job? = null

    /** Configurable timeouts (shortened in JVM unit tests for fast deterministic execution). */
    var stuckTimeoutMs: Long = DEFAULT_STUCK_TIMEOUT_MS
    var consentListenTimeoutMs: Long = DEFAULT_CONSENT_TIMEOUT_MS
    var verifyWaitMs: Long = DEFAULT_VERIFY_WAIT_MS

    fun isActive(): Boolean = activeJob?.isActive == true

    /** Starts a multi-step guided session. When [autoExecute] is true (Do Mode), executes each step automatically. */
    fun startGuidedSteps(
        steps: List<TeachingStep>,
        completionPhrase: NepaliPhrase = DEFAULT_COMPLETION,
        excludePackage: String? = null,
        autoExecute: Boolean = false,
    ) {
        cancel(speakCancellation = false)
        if (steps.isEmpty()) return

        activeJob = scope.launch {
            runGuidedSteps(steps, completionPhrase, excludePackage, autoExecute)
        }
    }

    fun cancel(speakCancellation: Boolean = true) {
        activeJob?.cancel()
        activeJob = null
        overlayPort.hideHighlight()
        _sessionState.value = TeachingSessionState(
            state = TeachingState.IDLE,
            mode = OperatingMode.TEACH,
        )
        if (speakCancellation) {
            voiceManager.speak(NepaliPrompts.CANCELLED)
        }
    }

    private suspend fun runGuidedSteps(
        steps: List<TeachingStep>,
        completionPhrase: NepaliPhrase,
        excludePackage: String?,
        autoExecute: Boolean,
    ) {
        var doModeActive = autoExecute
        try {
            for ((index, step) in steps.withIndex()) {
                val (ok, switchedToDo) = executeSingleStep(
                    step = step,
                    stepIndex = index,
                    totalSteps = steps.size,
                    excludePackage = excludePackage,
                    autoExecute = doModeActive,
                )
                if (switchedToDo) doModeActive = true
                if (!ok) {
                    overlayPort.hideHighlight()
                    _sessionState.value = TeachingSessionState(state = TeachingState.IDLE)
                    return
                }
                if (index < steps.lastIndex) {
                    _sessionState.update { it.copy(state = TeachingState.NEXT_STEP) }
                    delay(650L)
                }
            }

            overlayPort.hideHighlight()
            _sessionState.value = TeachingSessionState(
                state = TeachingState.COMPLETED,
                mode = if (doModeActive) OperatingMode.DO else OperatingMode.TEACH,
                currentStepIndex = steps.size,
                totalSteps = steps.size,
                activeInstruction = completionPhrase,
            )
            voiceManager.speak(completionPhrase)
            delay(400L)
            _sessionState.update { it.copy(state = TeachingState.IDLE) }
        } finally {
            overlayPort.hideHighlight()
        }
    }

    /** Returns Pair(stepSucceeded, userSwitchedToDoMode). */
    private suspend fun executeSingleStep(
        step: TeachingStep,
        stepIndex: Int,
        totalSteps: Int,
        excludePackage: String?,
        autoExecute: Boolean,
    ): Pair<Boolean, Boolean> {
        _sessionState.value = TeachingSessionState(
            state = TeachingState.LOCATING_TARGET,
            mode = if (autoExecute) OperatingMode.DO else OperatingMode.TEACH,
            currentStepIndex = stepIndex + 1,
            totalSteps = totalSteps,
            activeInstruction = step.instruction,
        )

        val (beforeSnap, matchResult) = screenProvider.findTarget(
            query = step.targetQuery,
            allowOcrFallback = true,
            excludePackage = excludePackage,
        )

        val targetNode = when (matchResult) {
            is TargetMatchResult.Found -> matchResult.match.node
            is TargetMatchResult.Ambiguous -> {
                val first = matchResult.candidates.first().node
                AppLog.d(TAG, "Multiple UI matches; selecting first match: ${AppLog.sensitive(first.primaryLabel)}")
                first
            }
            TargetMatchResult.NotFound -> {
                if (step.skipIfNotFound) {
                    AppLog.d(TAG, "Optional step=${step.id} target not found; skipping cleanly")
                    return true to autoExecute
                }
                voiceManager.speak(
                    NepaliPhrase(
                        devanagari = "यो स्क्रिनमा “${step.targetQuery}” भेटिएन। अलि तल वा माथि सार्नुहोस् वा फेरि प्रयास गर्नुहोस्।",
                        roman = "Yo screen ma \"${step.targetQuery}\" bhetiyena. Ali tala wa mathi sarnuhos wa pheri prayas garnuhos.",
                    ),
                )
                return false to autoExecute
            }
        }

        val bounds = targetNode.highlightBounds

        // DO MODE (selected by user or triggered via "आफैँ गर्नुहोस्" / "do it yourself"):
        // Briefly highlight so the user sees what is happening, then automatically click!
        if (autoExecute) {
            val autoMsg = NepaliPhrase(
                devanagari = "म आफैँ “${targetNode.primaryLabel.ifBlank { step.targetQuery }}” मा थिच्दैछु।",
                roman = "Ma aafai \"${targetNode.primaryLabel.ifBlank { step.targetQuery }}\" ma thichdaichhu.",
            )
            _sessionState.update {
                it.copy(
                    state = TeachingState.EXECUTING,
                    mode = OperatingMode.DO,
                    highlightedBounds = bounds,
                    activeInstruction = autoMsg,
                )
            }
            overlayPort.showHighlight(bounds, autoMsg.devanagari) {
                cancel(speakCancellation = true)
            }
            voiceManager.speak(autoMsg)
            delay(450L)
            overlayPort.hideHighlight()

            val clicked = nodeActionPerformer.clickNode(targetNode.actionableNodeId, bounds)
            if (!clicked) {
                voiceManager.speak(
                    NepaliPhrase("बटन थिच्न सकिएन। कृपया फेरि प्रयास गर्नुहोस्।", "Button thichna sakiyena."),
                )
                return false to true
            }
            val verified = verifyStepOutcome(step, beforeSnap)
            if (verified) maybeTypeAfterTransition(step)
            return verified to true
        }

        // TEACH MODE: Highlight the actual bounds and speak the Nepali instruction.
        val spokenInstruction = if (matchResult is TargetMatchResult.Ambiguous && targetNode.primaryLabel.isNotBlank()) {
            NepaliPhrase(
                devanagari = "पहिलो भेटिएको “${targetNode.primaryLabel}” यहाँ छ। यहाँ थिच्नुहोस्।",
                roman = "Pahilo bhetiyeko \"${targetNode.primaryLabel}\" yaha chha. Yaha thichnuhos.",
            )
        } else {
            step.instruction
        }
        _sessionState.update {
            it.copy(
                state = TeachingState.TEACHING,
                highlightedBounds = bounds,
                activeInstruction = spokenInstruction,
            )
        }
        overlayPort.showHighlight(bounds, spokenInstruction.devanagari) {
            cancel(speakCancellation = true)
        }
        voiceManager.speak(spokenInstruction)

        // Wait for the user to tap themselves (detect real screen transition within stuckTimeoutMs).
        _sessionState.update { it.copy(state = TeachingState.WAITING_FOR_USER) }
        val userTransitioned = waitForScreenTransition(beforeSnap, step, stuckTimeoutMs)
        if (userTransitioned) {
            overlayPort.hideHighlight()
            val verified = verifyStepOutcome(step, beforeSnap)
            if (verified) maybeTypeAfterTransition(step)
            return verified to false
        }

        // User did not tap within 8–10s: offer consent-based Do Mode (NEVER act without permission!).
        _sessionState.update {
            it.copy(
                state = TeachingState.CONFIRMING_DO_MODE,
                mode = OperatingMode.DO,
                isAwaitingConsent = true,
            )
        }
        val consentPrompt = if (step.risk == RiskLevel.HIGH && !step.highRiskTargetLabel.isNullOrBlank()) {
            NepaliPhrase(
                devanagari = "मैले ${step.highRiskTargetLabel} मा थिचिदिऊँ? हो भन्नुहोस्।",
                roman = "Maile ${step.highRiskTargetLabel} ma thichidiu? Ho bhannuhos.",
            )
        } else {
            NepaliPhrase(
                devanagari = "मैले थिचिदिऊँ? हो भन्नुहोस्।",
                roman = "Maile thichidiu? Ho bhannuhos.",
            )
        }

        val consented = askForExplicitConsent(consentPrompt)
        _sessionState.update { it.copy(isAwaitingConsent = false) }

        if (!consented) {
            overlayPort.hideHighlight()
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "ठीक छ, मैले थिचिनँ। तपाईं आफैँ प्रयास गर्न सक्नुहुन्छ।",
                    roman = "Thik chha, maile thichina. Tapai aafai prayas garna saknuhunchha.",
                ),
            )
            return false to false
        }

        // Execute consented action
        _sessionState.update { it.copy(state = TeachingState.EXECUTING) }
        overlayPort.hideHighlight()
        val clicked = nodeActionPerformer.clickNode(targetNode.actionableNodeId, bounds)
        if (!clicked) {
            AppLog.w(TAG, "Consented clickNode returned false for step=${step.id}")
            voiceManager.speak(
                NepaliPhrase(
                    devanagari = "बटन थिच्न सकिएन। कृपया फेरि प्रयास गर्नुहोस्।",
                    roman = "Button thichna sakiyena. Kripaya pheri prayas garnuhos.",
                ),
            )
            return false to false
        }

        val verified = verifyStepOutcome(step, beforeSnap)
        if (verified) maybeTypeAfterTransition(step)
        return verified to false
    }

    private suspend fun maybeTypeAfterTransition(step: TeachingStep) {
        val toType = step.typeTextAfterTransition?.takeIf { it.isNotBlank() } ?: return
        delay(500L)
        val service = AccessibilityBridge.getService() ?: return
        val snap = screenProvider.getSnapshot(allowOcrFallback = false)
        val editable = snap.nodes.firstOrNull { it.isEditable && !it.isPassword }
        if (editable != null) {
            service.setTextOnNode(editable.id, toType)
            delay(700L)
        }
    }

    private suspend fun waitForScreenTransition(
        beforeSnap: ScreenSnapshot,
        step: TeachingStep,
        timeoutMs: Long,
    ): Boolean {
        val beforeLabels = beforeSnap.nodes.map { it.primaryLabel }
        val result = withTimeoutOrNull(timeoutMs) {
            screenProvider.screenChanges.first { evt ->
                if (evt.timestampMs <= beforeSnap.timestampMs) return@first false
                // Ignore status bar / systemui ticks when we are guiding inside another app
                if (evt.packageName == "com.android.systemui" && beforeSnap.packageName != "com.android.systemui") {
                    return@first false
                }
                val nowSnap = screenProvider.getSnapshot(allowOcrFallback = false)
                val pkgChanged = nowSnap.packageName != beforeSnap.packageName && nowSnap.packageName.isNotBlank()
                val labelsChanged = nowSnap.nodes.map { it.primaryLabel } != beforeLabels
                val expectedAppeared = step.expectedAnyLabelAfter.isNotEmpty() && nowSnap.nodes.any { node ->
                    val l = node.primaryLabel.lowercase()
                    step.expectedAnyLabelAfter.any { exp -> l.contains(exp.lowercase()) }
                }
                pkgChanged || labelsChanged || expectedAppeared
            }
        }
        return result != null
    }

    private suspend fun askForExplicitConsent(prompt: NepaliPhrase): Boolean {
        // Wait for TTS to finish speaking the full question before starting the microphone!
        voiceManager.speakAndWait(prompt)
        delay(200L)
        voiceManager.startListening()

        val reply = withTimeoutOrNull(consentListenTimeoutMs) {
            voiceManager.recognizedUtterances.first()
        } ?: return false

        return intentParser.parseConfirmation(reply.primary) == ConfirmationReply.YES
    }

    private suspend fun verifyStepOutcome(
        step: TeachingStep,
        beforeSnap: ScreenSnapshot,
    ): Boolean {
        _sessionState.update { it.copy(state = TeachingState.VERIFYING) }
        delay(verifyWaitMs)
        val afterSnap = screenProvider.getSnapshot(allowOcrFallback = false)

        if (!step.expectedPackageAfter.isNullOrBlank()) {
            val pkgOk = afterSnap.packageName.equals(step.expectedPackageAfter, ignoreCase = true)
            if (!pkgOk) {
                voiceManager.speak(
                    NepaliPhrase(
                        devanagari = "अर्को स्क्रिन खुलेको पक्का भएन। कृपया फेरि हेर्नुहोस्।",
                        roman = "Arko screen khuleko pakka bhayena. Kripaya pheri hernuhos.",
                    ),
                )
                return false
            }
        }

        if (step.expectedAnyLabelAfter.isNotEmpty()) {
            val foundExpected = afterSnap.nodes.any { node ->
                val label = node.primaryLabel.lowercase()
                step.expectedAnyLabelAfter.any { exp -> label.contains(exp.lowercase()) }
            }
            if (!foundExpected) {
                voiceManager.speak(
                    NepaliPhrase(
                        devanagari = "अपेक्षित स्क्रिन देखिएन। कृपया फेरि प्रयास गर्नुहोस्।",
                        roman = "Apekshit screen dekhiyena. Kripaya pheri prayas garnuhos.",
                    ),
                )
                return false
            }
        }

        // Generic evidence: either package changed, node count/labels changed, or a screen change arrived.
        val changed = afterSnap.packageName != beforeSnap.packageName ||
            afterSnap.nodes.map { it.primaryLabel } != beforeSnap.nodes.map { it.primaryLabel }
        return changed || step.expectedAnyLabelAfter.isEmpty()
    }

    companion object {
        private const val TAG = "TeachingOrch"
        const val DEFAULT_STUCK_TIMEOUT_MS = 9_000L
        const val DEFAULT_CONSENT_TIMEOUT_MS = 8_000L
        const val DEFAULT_VERIFY_WAIT_MS = 700L

        val DEFAULT_COMPLETION = NepaliPhrase(
            devanagari = "स्याबास! काम पूरा भयो।",
            roman = "Syabas! Kaam pura bhayo.",
        )
    }
}
