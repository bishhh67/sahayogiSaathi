package com.sahayogisathi.app.engine

import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.nlu.RiskLevel
import com.sahayogisathi.app.screen.ScreenBounds
import com.sahayogisathi.app.voice.OperatingMode

enum class TeachingState {
    IDLE,
    LISTENING,
    UNDERSTANDING,
    VALIDATING,
    LOCATING_TARGET,
    TEACHING,
    WAITING_FOR_USER,
    CONFIRMING_DO_MODE,
    EXECUTING,
    VERIFYING,
    NEXT_STEP,
    COMPLETED,
}

/** One atomic guided UI step inside a multi-step teaching workflow. */
data class TeachingStep(
    val id: String,
    val targetQuery: String,
    val instruction: NepaliPhrase,
    val risk: RiskLevel = RiskLevel.LOW,
    val highRiskTargetLabel: String? = null,
    val expectedPackageAfter: String? = null,
    val expectedAnyLabelAfter: List<String> = emptyList(),
    /** Optional text to type into the newly focused input field after this step succeeds (e.g. WhatsApp Search). */
    val typeTextAfterTransition: String? = null,
    /** If true and target is not found, skip smoothly instead of aborting the whole flow. */
    val skipIfNotFound: Boolean = false,
)

data class TeachingSessionState(
    val state: TeachingState = TeachingState.IDLE,
    val mode: OperatingMode = OperatingMode.TEACH,
    val currentStepIndex: Int = 0,
    val totalSteps: Int = 0,
    val activeInstruction: NepaliPhrase? = null,
    val highlightedBounds: ScreenBounds? = null,
    val isAwaitingConsent: Boolean = false,
)

/** Abstraction over executing a consented accessibility tap so [TeachingOrchestrator] is unit-testable. */
interface NodeActionPerformer {
    suspend fun clickNode(nodeId: String, bounds: ScreenBounds): Boolean
}
