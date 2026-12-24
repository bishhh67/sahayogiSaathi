package com.sahayogisathi.app.engine

import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.nlu.IntentParser
import com.sahayogisathi.app.nlu.IntentType
import com.sahayogisathi.app.nlu.NepaliNormalizer
import com.sahayogisathi.app.nlu.RiskLevel
import com.sahayogisathi.app.nlu.RuleEngine
import com.sahayogisathi.app.safety.RiskClassifier
import com.sahayogisathi.app.safety.SafetyValidator
import com.sahayogisathi.app.safety.SensitiveScreenGuard
import com.sahayogisathi.app.safety.ValidationOutcome
import com.sahayogisathi.app.screen.ScreenBounds
import com.sahayogisathi.app.screen.ScreenNode
import com.sahayogisathi.app.screen.ScreenReader
import com.sahayogisathi.app.screen.ScreenSnapshot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies the full NLU -> SafetyValidator -> Target/Screen resolution chain for
 * Scenarios A through F from the specification.
 */
class EndToEndScenariosTest {

    private val normalizer = NepaliNormalizer()
    private val parser = IntentParser(RuleEngine(normalizer))
    private val validator = SafetyValidator(RiskClassifier(), SensitiveScreenGuard())
    private val screenReader = ScreenReader()

    @Test
    fun scenarioA_openYoutube() = runTest {
        val parsed = parser.parse("YouTube kholnu")
        val validated = validator.validate(parsed)
        assertTrue(validated is ValidationOutcome.Approved)
        val action = (validated as ValidationOutcome.Approved).action
        assertEquals(IntentType.OPEN_APP, action.intent)
        assertEquals("youtube", action.target)
        assertEquals(RiskLevel.LOW, action.risk)
        assertFalse(action.requiresConfirmation)
        assertEquals(listOf("com.google.android.youtube"), AppCatalog.find(action.target)?.packages)
    }

    @Test
    fun scenarioB_callContactRequiresHighRiskConfirmation() = runTest {
        val parsed = parser.parse("Chhora lai phone garnu chha")
        val validated = validator.validate(parsed)
        assertTrue(validated is ValidationOutcome.Approved)
        val action = (validated as ValidationOutcome.Approved).action
        assertEquals(IntentType.MAKE_CALL, action.intent)
        assertEquals("phone", action.target)
        assertEquals("chhora", action.secondaryTarget)
        assertEquals(RiskLevel.HIGH, action.risk)
        assertTrue(action.requiresConfirmation)
    }

    @Test
    fun scenarioC_whatsappVideoCallToChhora() = runTest {
        val parsed = parser.parse("Chhora lai WhatsApp ma video call garnu chha.")
        val validated = validator.validate(parsed)
        assertTrue(validated is ValidationOutcome.Approved)
        val action = (validated as ValidationOutcome.Approved).action
        assertEquals(IntentType.MAKE_CALL, action.intent)
        assertEquals("whatsapp_video", action.target)
        assertEquals("chhora", action.secondaryTarget)
        assertEquals(RiskLevel.HIGH, action.risk)
        assertTrue(action.requiresConfirmation)
    }

    @Test
    fun scenarioD_readScreenSafeVsSensitive() = runTest {
        val parsed = parser.parse("Yo screen ma ke lekheko chha?")
        val safeSnap = ScreenSnapshot(
            packageName = "com.whatsapp",
            timestampMs = 1L,
            nodes = listOf(
                ScreenNode("1", text = "WhatsApp", bounds = ScreenBounds(0, 0, 200, 80)),
                ScreenNode("2", text = "Ramesh Sharma", bounds = ScreenBounds(0, 120, 400, 200)),
            ),
        )
        val approved = validator.validate(parsed, safeSnap)
        assertTrue(approved is ValidationOutcome.Approved)
        val summary = screenReader.summarizeScreen(safeSnap)
        assertTrue(summary.devanagari.contains("Ramesh Sharma"))

        val sensitiveSnap = ScreenSnapshot(
            packageName = "com.f1soft.esewa",
            timestampMs = 2L,
            nodes = listOf(ScreenNode("1", text = "Enter MPIN", bounds = ScreenBounds(0, 0, 200, 80))),
        )
        assertTrue(validator.validate(parsed, sensitiveSnap) is ValidationOutcome.Blocked)
    }

    @Test
    fun scenarioE_navigateBack() = runTest {
        val parsed = parser.parse("Pachhadi jau.")
        val validated = validator.validate(parsed)
        assertTrue(validated is ValidationOutcome.Approved)
        assertEquals(IntentType.GO_BACK, (validated as ValidationOutcome.Approved).action.intent)
    }

    @Test
    fun scenarioF_unknownCommandAsksClarificationAndNeverInventsAction() = runTest {
        val parsed = parser.parse("आजको मौसम कस्तो छ?")
        val validated = validator.validate(parsed)
        assertTrue(validated is ValidationOutcome.NeedsClarification)
    }
}
