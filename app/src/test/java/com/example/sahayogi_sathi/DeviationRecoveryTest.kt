package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.engine.DeviationDetector
import com.example.sahayogi_sathi.engine.DeviationEvent
import com.example.sahayogi_sathi.engine.DeviationType
import com.example.sahayogi_sathi.llm.LlmConfig
import com.example.sahayogi_sathi.llm.LlmProvider
import com.example.sahayogi_sathi.llm.LlmRecoveryClient
import com.example.sahayogi_sathi.model.GuideOverlayType
import com.example.sahayogi_sathi.model.RecoveryActionParser
import com.example.sahayogi_sathi.model.RecoveryStatus
import com.example.sahayogi_sathi.model.UiNodeSnapshot
import com.example.sahayogi_sathi.model.UiScreenSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviationRecoveryTest {

    @Test
    fun wrongPackageTriggersOnceForFacebook() {
        val detector = DeviationDetector(
            minCooldownMs = 8_000L,
            stuckThresholdMs = 6_000L,
        )
        val snapshot = snapshot(packageName = "com.facebook.katana")

        val first = detector.checkWrongPackage(
            snapshot = snapshot,
            expectedPackage = "com.whatsapp",
            launcherPackages = setOf("com.miui.home"),
            selfPackage = "com.example.sahayogi_sathi",
            expectedStepId = "whatsapp_open",
            nowMs = 10_000L,
        )
        val repeated = detector.checkWrongPackage(
            snapshot = snapshot,
            expectedPackage = "com.whatsapp",
            launcherPackages = setOf("com.miui.home"),
            selfPackage = "com.example.sahayogi_sathi",
            expectedStepId = "whatsapp_open",
            nowMs = 11_000L,
        )

        assertNotNull(first)
        assertEquals(DeviationType.WRONG_PACKAGE, first?.type)
        assertNull(repeated)
    }

    @Test
    fun launcherAndExpectedPackageAreNotDeviations() {
        val detector = DeviationDetector()

        val launcher = detector.checkWrongPackage(
            snapshot("com.miui.home"),
            "com.whatsapp",
            setOf("com.miui.home"),
            "com.example.sahayogi_sathi",
            "app_drawer",
            1_000L,
        )
        val expected = detector.checkWrongPackage(
            snapshot("com.whatsapp"),
            "com.whatsapp",
            setOf("com.miui.home"),
            "com.example.sahayogi_sathi",
            "whatsapp_open",
            2_000L,
        )

        assertNull(launcher)
        assertNull(expected)
    }

    @Test
    fun recoveryParserAcceptsStrictJson() {
        val raw = """
            {
              "status": "RECOVER",
              "speak": "Tap the back button, then open WhatsApp.",
              "overlayType": "HIGHLIGHT_RECT",
              "targetNodeId": null,
              "fallbackBounds": [734, 2153, 1015, 2317],
              "autofillText": null,
              "reason": "Wrong app opened"
            }
        """.trimIndent()

        val action = RecoveryActionParser.parse(raw)

        assertEquals(RecoveryStatus.RECOVER, action.status)
        assertEquals(GuideOverlayType.HIGHLIGHT_RECT, action.overlayType)
        assertNull(action.targetNodeId)
        assertTrue(action.speak.contains("back"))
        assertTrue(action.fallbackBounds?.contentEquals(intArrayOf(734, 2153, 1015, 2317)) == true)
    }

    @Test
    fun localRecoveryFallbackDoesNotGuessBackPosition() {
        val snapshot = snapshot(packageName = "com.facebook.katana")
        val deviation = DeviationEvent(
            type = DeviationType.WRONG_PACKAGE,
            actualPackage = snapshot.packageName,
            expectedPackage = "com.whatsapp",
            expectedStepId = "open_whatsapp",
            reason = "Wrong app opened",
            snapshot = snapshot,
        )

        val action = LlmRecoveryClient().buildLocalFallback(deviation)

        assertEquals(RecoveryStatus.RECOVER, action.status)
        assertEquals(GuideOverlayType.NONE, action.overlayType)
        assertNull(action.targetNodeId)
        assertNull(action.fallbackBounds)
        assertTrue(action.speak.contains("Back"))
    }

    @Test
    fun englishLlmSpeechIsReplacedWithLocalNepaliGuidance() {
        val action = RecoveryActionParser.parse(
            """
                {"status":"RECOVER","speak":"Tap Back and open WhatsApp.","overlayType":"NONE",
                 "targetNodeId":null,"fallbackBounds":null,"autofillText":null,"reason":"Wrong app"}
            """.trimIndent(),
        )

        val sanitized = LlmRecoveryClient.ensureNepaliSpeech(
            action = action,
            nepaliFallback = "पछाडि थिच्नुहोस्।",
        )

        assertEquals("पछाडि थिच्नुहोस्।", sanitized.speak)
        assertEquals(RecoveryStatus.RECOVER, sanitized.status)
    }

    @Test
    fun recoveryParserExtractsJsonFromMarkdownFence() {
        val raw = """
            ```json
            {"status":"RESUME_RULE","speak":"Continue the WhatsApp call.","overlayType":"NONE","targetNodeId":null,"fallbackBounds":null,"autofillText":null,"reason":"Back on WhatsApp"}
            ```
        """.trimIndent()

        val action = RecoveryActionParser.parse(raw)

        assertEquals(RecoveryStatus.RESUME_RULE, action.status)
        assertEquals(GuideOverlayType.NONE, action.overlayType)
    }

    @Test
    fun geminiDefaultModelIsGemini35FlashLite() {
        assertEquals("gemini-3.5-flash-lite", LlmConfig.defaultModelFor(LlmProvider.GEMINI))
        assertEquals("gemini-3.5-flash-lite", LlmConfig(model = "").let {
            LlmConfig.defaultModelFor(LlmProvider.GEMINI)
        })
    }

    @Test
    fun geminiParserExtractsJsonAndSkipsThoughtParts() {
        val rawResponse = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      {"text": "thinking...", "thought": true},
                      {"text": "{\"status\":\"RECOVER\",\"speak\":\"Tap Back.\",\"overlayType\":\"NONE\",\"targetNodeId\":null,\"fallbackBounds\":null,\"autofillText\":null,\"reason\":\"Wrong app\"}"}
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val extracted = LlmRecoveryClient.extractGeminiText(rawResponse)
        val parsed = RecoveryActionParser.parse(extracted)

        assertEquals(RecoveryStatus.RECOVER, parsed.status)
        assertEquals("Tap Back.", parsed.speak)
    }

    @Test
    fun secretSanitizerRedactsApiKeysFromUrlsAndBodies() {
        val secret = "AIzaSyTestSecretKey123"
        val raw = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent?key=$secret failed for $secret"

        val sanitized = LlmRecoveryClient.sanitizeSecrets(raw, secret)

        assertFalse(sanitized.contains(secret))
        assertTrue(sanitized.contains("key=<REDACTED>"))
        assertFalse(LlmRecoveryClient.LOCAL_FALLBACK_SOURCE.contains("Exception"))
    }

    private fun snapshot(packageName: String) = UiScreenSnapshot(
        packageName = packageName,
        screenWidth = 1080,
        screenHeight = 2340,
        nodes = listOf(
            UiNodeSnapshot(
                id = 1,
                text = "Back",
                desc = "Back",
                className = "Button",
                clickable = true,
                editable = false,
                bounds = intArrayOf(760, 2190, 980, 2320),
            ),
        ),
    )
}
