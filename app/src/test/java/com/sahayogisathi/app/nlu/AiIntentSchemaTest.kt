package com.sahayogisathi.app.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiIntentSchemaTest {

    @Test
    fun parsesValidStructuredJsonResponse() {
        val json = """
            {
              "intent": "OPEN_APP",
              "target": "whatsapp",
              "secondary_target": null,
              "direction": null,
              "text_to_type": null,
              "confidence": 0.92,
              "nepali_prompt": "WhatsApp kholchhu.",
              "clarification_question": null
            }
        """.trimIndent()

        val result = AiIntentSchemaParser.parseStrict(json, "whatsapp open")
        assertTrue(result is AiSchemaParseResult.Valid)
        val parsed = (result as AiSchemaParseResult.Valid).intent
        assertEquals(IntentType.OPEN_APP, parsed.intent)
        assertEquals("whatsapp", parsed.target)
        assertEquals(0.92, parsed.confidence, 0.001)
        assertEquals(CommandSource.GEMINI_FALLBACK, parsed.source)
    }

    @Test
    fun rejectsDisallowedIntentAndUnknownFieldsAndInvalidConfidence() {
        val badIntent = """{"intent": "TRANSFER_MONEY", "confidence": 0.99}"""
        assertTrue(AiIntentSchemaParser.parseStrict(badIntent, "pay") is AiSchemaParseResult.Invalid)

        val unknownField = """{"intent": "OPEN_APP", "target": "whatsapp", "confidence": 0.9, "exec": "rm -rf"}"""
        assertTrue(AiIntentSchemaParser.parseStrict(unknownField, "open") is AiSchemaParseResult.Invalid)

        val badConfidence = """{"intent": "OPEN_APP", "target": "whatsapp", "confidence": 1.5}"""
        assertTrue(AiIntentSchemaParser.parseStrict(badConfidence, "open") is AiSchemaParseResult.Invalid)

        val scriptInjection = """{"intent": "TYPE_TEXT", "text_to_type": "<script>alert(1)</script>", "confidence": 0.9}"""
        assertTrue(AiIntentSchemaParser.parseStrict(scriptInjection, "type") is AiSchemaParseResult.Invalid)

        val malformed = """not json at all"""
        assertTrue(AiIntentSchemaParser.parseStrict(malformed, "hi") is AiSchemaParseResult.Invalid)
    }
}
