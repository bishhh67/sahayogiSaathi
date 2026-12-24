package com.sahayogisathi.app.safety

import com.sahayogisathi.app.nlu.CommandSource
import com.sahayogisathi.app.nlu.IntentType
import com.sahayogisathi.app.nlu.ParsedIntent
import com.sahayogisathi.app.nlu.RiskLevel
import com.sahayogisathi.app.screen.ScreenBounds
import com.sahayogisathi.app.screen.ScreenNode
import com.sahayogisathi.app.screen.ScreenSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyValidatorTest {

    private val validator = SafetyValidator(RiskClassifier(), SensitiveScreenGuard())

    @Test
    fun aiLowRiskClaimCannotOverrideLocalHighOrCriticalClassification() {
        // AI claims MAKE_CALL is LOW risk and requiresConfirmation = false -> MUST be overridden to HIGH + true!
        val aiCall = ParsedIntent(
            intent = IntentType.MAKE_CALL,
            target = "phone",
            secondaryTarget = "Chhora",
            confidence = 0.91,
            risk = RiskLevel.LOW,
            requiresConfirmation = false,
            source = CommandSource.GEMINI_FALLBACK,
            rawUtterance = "chhora lai phone gara",
        )
        val outcome = validator.validate(aiCall)
        assertTrue(outcome is ValidationOutcome.Approved)
        val action = (outcome as ValidationOutcome.Approved).action
        assertEquals(RiskLevel.HIGH, action.risk)
        assertTrue(action.requiresConfirmation)

        // AI claims opening eSewa is LOW risk -> MUST be hard-blocked as CRITICAL!
        val aiEsewa = ParsedIntent(
            intent = IntentType.OPEN_APP,
            target = "esewa",
            confidence = 0.95,
            risk = RiskLevel.LOW,
            requiresConfirmation = false,
            source = CommandSource.GEMINI_FALLBACK,
            rawUtterance = "esewa kholnu",
        )
        val blocked = validator.validate(aiEsewa)
        assertTrue(blocked is ValidationOutcome.Blocked)
    }

    @Test
    fun enforcesConfidenceThresholdAndRejectsUnknown() {
        val lowConf = ParsedIntent(
            intent = IntentType.OPEN_APP,
            target = "youtube",
            confidence = 0.64,
        )
        assertTrue(validator.validate(lowConf) is ValidationOutcome.NeedsClarification)

        val unknown = ParsedIntent(intent = IntentType.UNKNOWN, confidence = 0.99)
        assertTrue(validator.validate(unknown) is ValidationOutcome.NeedsClarification)
    }

    @Test
    fun blocksNonEscapeActionsOnSensitiveScreenButAllowsGoBackAndGoHome() {
        val bankingScreen = ScreenSnapshot(
            packageName = "com.f1soft.esewa",
            timestampMs = 1L,
            nodes = listOf(ScreenNode("1", text = "Confirm Payment", bounds = ScreenBounds(0, 0, 200, 100))),
        )

        val tap = ParsedIntent(intent = IntentType.TAP_ELEMENT, target = "Confirm", confidence = 0.90)
        assertTrue(validator.validate(tap, bankingScreen) is ValidationOutcome.Blocked)

        val read = ParsedIntent(intent = IntentType.READ_SCREEN, confidence = 0.92)
        assertTrue(validator.validate(read, bankingScreen) is ValidationOutcome.Blocked)

        val back = ParsedIntent(intent = IntentType.GO_BACK, confidence = 0.95)
        assertTrue(validator.validate(back, bankingScreen) is ValidationOutcome.Approved)

        val home = ParsedIntent(intent = IntentType.GO_HOME, confidence = 0.95)
        assertTrue(validator.validate(home, bankingScreen) is ValidationOutcome.Approved)
    }

    @Test
    fun approvesLowRiskOpenAppWithoutConfirmationAndRequiresConfirmationForMedium() {
        val yt = ParsedIntent(intent = IntentType.OPEN_APP, target = "youtube", confidence = 0.95)
        val ytOutcome = validator.validate(yt) as ValidationOutcome.Approved
        assertEquals(RiskLevel.LOW, ytOutcome.action.risk)
        assertFalse(ytOutcome.action.requiresConfirmation)

        val type = ParsedIntent(intent = IntentType.TYPE_TEXT, textToType = "namaste", confidence = 0.88)
        val typeOutcome = validator.validate(type) as ValidationOutcome.Approved
        assertEquals(RiskLevel.MEDIUM, typeOutcome.action.risk)
        assertTrue(typeOutcome.action.requiresConfirmation)
    }

    @Test
    fun blocksUnapprovedAppsAndCriticalDeleteCommands() {
        val unknownApp = ParsedIntent(intent = IntentType.OPEN_APP, target = "random_bank_app", confidence = 0.95)
        assertTrue(validator.validate(unknownApp) is ValidationOutcome.Blocked)

        val deleteTap = ParsedIntent(
            intent = IntentType.TAP_ELEMENT,
            target = "Delete all",
            confidence = 0.92,
            rawUtterance = "delete button thichnu",
        )
        assertTrue(validator.validate(deleteTap) is ValidationOutcome.Blocked)
    }
}
