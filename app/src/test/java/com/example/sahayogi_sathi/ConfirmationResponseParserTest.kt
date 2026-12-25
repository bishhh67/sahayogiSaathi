package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.speech.ConfirmationResponse
import com.example.sahayogi_sathi.speech.ConfirmationResponseParser
import org.junit.Assert.assertEquals
import org.junit.Test

class ConfirmationResponseParserTest {

    @Test
    fun recognizesAffirmativeEnglishAndNepaliPhrases() {
        listOf("yes", "Yeah!", "okay", "sure", "call", "हो", "हो!", "huncha").forEach { answer ->
            assertEquals(answer, ConfirmationResponse.YES, ConfirmationResponseParser.parse(listOf(answer)))
        }
    }

    @Test
    fun recognizesNegativeEnglishAndNepaliPhrases() {
        listOf("no", "don't call", "cancel", "stop", "wrong person", "होइन", "होइन!", "hoina").forEach { answer ->
            assertEquals(answer, ConfirmationResponse.NO, ConfirmationResponseParser.parse(listOf(answer)))
        }
    }

    @Test
    fun negativeAnswerWinsOverAffirmativeWordsAndAlternatives() {
        assertEquals(
            ConfirmationResponse.NO,
            ConfirmationResponseParser.parse(listOf("no, don't call")),
        )
        assertEquals(
            ConfirmationResponse.NO,
            ConfirmationResponseParser.parse(listOf("yes, no, don't call")),
        )
        assertEquals(
            ConfirmationResponse.NO,
            ConfirmationResponseParser.parse(listOf("yeah", "no")),
        )
    }

    @Test
    fun unclearAndSilenceNeverBecomeYes() {
        listOf("", "maybe", "yes, maybe", "not sure", "I think so", "Kevin").forEach { answer ->
            assertEquals(answer, ConfirmationResponse.UNCLEAR, ConfirmationResponseParser.parse(listOf(answer)))
        }
        assertEquals(ConfirmationResponse.UNCLEAR, ConfirmationResponseParser.parse(emptyList()))
    }
}
