package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.speech.VoiceGoalParser
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceGoalParserTest {

    @Test
    fun extractsContactFromNaturalCallRequest() {
        assertEquals(
            "Kevin",
            VoiceGoalParser.extractContactName("Call my grandson Kevin on WhatsApp."),
        )
    }

    @Test
    fun preservesMultiWordContactName() {
        assertEquals(
            "Shan Paudel",
            VoiceGoalParser.extractContactName("Please call Shan Paudel on WhatsApp"),
        )
    }

    @Test
    fun acceptsContactNameWithoutCommand() {
        assertEquals("Mom", VoiceGoalParser.extractContactName("Mom"))
    }
}
