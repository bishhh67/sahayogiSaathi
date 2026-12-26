package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.llm.LlmConfig
import com.example.sahayogi_sathi.llm.LlmRecoveryClient
import com.example.sahayogi_sathi.voice.CorrectedSpeechIntent
import com.example.sahayogi_sathi.voice.SpeechCorrection
import com.example.sahayogi_sathi.voice.SpeechCorrectionClient
import com.example.sahayogi_sathi.voice.SpeechCorrectionResolver
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechCorrectionTest {

    @Test
    fun fakeClientCorrectsMisheardNameFromAllAlternatives() = runBlocking {
        val alternatives = listOf("call my grandson Keven on WhatsApp", "call my grandson Kevin")
        var received: List<String>? = null
        val fake = SpeechCorrectionClient { input ->
            received = input
            SpeechCorrection(
                intent = CorrectedSpeechIntent.CALL,
                correctedNameGuesses = listOf("Kevin Sharma"),
                confidence = 0.92f,
            )
        }

        val result = SpeechCorrectionResolver(fake).resolve(alternatives)

        assertEquals(alternatives, received)
        assertEquals("Kevin Sharma", result?.correctedNameGuesses?.single())
        assertEquals(CorrectedSpeechIntent.CALL, result?.intent)
    }

    @Test
    fun slowFakeClientTimesOut() = runBlocking {
        val fake = SpeechCorrectionClient {
            delay(250)
            null
        }

        assertNull(SpeechCorrectionResolver(fake, timeoutMs = 25).resolve(listOf("call Kevin")))
    }

    @Test
    fun rejectsInvalidOrNonStrictJson() {
        assertNull(LlmRecoveryClient.parseSpeechCorrectionJson("not json"))
        assertNull(
            LlmRecoveryClient.parseSpeechCorrectionJson(
                """{"intent":"CALL","corrected_name_guesses":["Kevin"],"relation":null,"confidence":1,"extra":"x"}""",
            ),
        )
        assertNull(
            LlmRecoveryClient.parseSpeechCorrectionJson(
                """{"intent":"PHONE","corrected_name_guesses":["Kevin"],"relation":null,"confidence":1}""",
            ),
        )
        assertNull(
            LlmRecoveryClient.parseSpeechCorrectionJson(
                """{"intent":"CALL","corrected_name_guesses":["Kevin"],"confidence":1}""",
            ),
        )
    }

    @Test
    fun parsesRelationAsCanonicalNepaliValue() {
        val parsed = LlmRecoveryClient.parseSpeechCorrectionJson(
            """{"intent":"CALL","corrected_name_guesses":[],"relation":"grandson","confidence":0.9}""",
        )

        assertEquals(com.example.sahayogi_sathi.voice.FamilyRelation.GRANDSON, parsed?.relation)
    }

    @Test
    fun missingApiKeySkipsCorrectionWithoutNetwork() = runBlocking {
        val client = LlmRecoveryClient(LlmConfig(apiKey = ""))

        assertNull(client.correct(listOf("call Kevin on WhatsApp")))
    }

    @Test
    fun requestPayloadContainsOnlyRecognitionAlternatives() {
        val payload = JSONObject(
            LlmRecoveryClient.buildSpeechCorrectionUserPayload(
                listOf("call my grandson Keven", "call my grandson Kevin"),
            ),
        )

        assertEquals(setOf("alternatives"), payload.keys().asSequence().toSet())
        assertTrue(payload.getJSONArray("alternatives").length() == 2)
    }
}
