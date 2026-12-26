package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.llm.LlmRecoveryClient
import com.example.sahayogi_sathi.voice.VoiceIntentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceIntentJsonParserTest {

    @Test
    fun parsesWhatsAppCallJson() {
        val raw = """
            {"intent":"WHATSAPP_CALL","target":"Kevin","query":null,"speak_ne":"WhatsApp ma Kevin lai call garne ho?"}
        """.trimIndent()
        val parsed = LlmRecoveryClient.parseVoiceIntentJson(raw, "call kevin")
        assertNotNull(parsed)
        assertEquals(VoiceIntentType.WHATSAPP_CALL, parsed?.type)
        assertEquals("Kevin", parsed?.targetContact)
        assertNull(parsed?.query)
        assertEquals("WhatsApp ma Kevin lai call garne ho?", parsed?.speakNe)
    }

    @Test
    fun parsesYouTubeJsonWrappedInCodeFence() {
        val raw = """
            ```json
            {"intent":"YOUTUBE_SEARCH_PLAY","target":null,"query":"nepali bhajan","speak_ne":"YouTube ma nepali bhajan lagaune ho?"}
            ```
        """.trimIndent()
        val parsed = LlmRecoveryClient.parseVoiceIntentJson(raw)
        assertNotNull(parsed)
        assertEquals(VoiceIntentType.YOUTUBE_SEARCH_PLAY, parsed?.type)
        assertEquals("nepali bhajan", parsed?.query)
        assertNull(parsed?.targetContact)
    }

    @Test
    fun normalizesDevanagariFieldsToEnglishAscii() {
        val raw = """
            {"intent":"YOUTUBE_SEARCH_PLAY","target":null,"query":"भजन","speak_ne":"YouTube ma bhajan lagaune ho?"}
        """.trimIndent()
        val parsed = LlmRecoveryClient.parseVoiceIntentJson(raw)
        assertEquals(VoiceIntentType.YOUTUBE_SEARCH_PLAY, parsed?.type)
        assertEquals("bhajan", parsed?.query)

        val callRaw = """
            {"intent":"WHATSAPP_CALL","target":"केभिन","query":null,"speak_ne":"WhatsApp ma Kevin lai call garne ho?"}
        """.trimIndent()
        val parsedCall = LlmRecoveryClient.parseVoiceIntentJson(callRaw)
        assertEquals(VoiceIntentType.WHATSAPP_CALL, parsedCall?.type)
        assertEquals("Kevin", parsedCall?.targetContact)
    }

    @Test
    fun prefersContactNameExtractedFromTranscriptOverNoisyLlmTarget() {
        val raw = """
            {"intent":"WHATSAPP_CALL","target":"mero nati Kushal Mishra","query":null,"speak_ne":"..."}
        """.trimIndent()
        val parsed = LlmRecoveryClient.parseVoiceIntentJson(
            raw,
            "babu mero nati kushal mishra lai call garna sikai deuna",
        )

        assertEquals(VoiceIntentType.WHATSAPP_CALL, parsed?.type)
        assertEquals("Kushal Mishra", parsed?.targetContact)
    }

    @Test
    fun returnsNullForMalformedJson() {
        assertNull(LlmRecoveryClient.parseVoiceIntentJson("not json at all"))
    }
}
