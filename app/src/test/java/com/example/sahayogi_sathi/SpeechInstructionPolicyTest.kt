package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.speech.SpeechInstructionDeduplicator
import com.example.sahayogi_sathi.speech.SpeechTransitionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechInstructionPolicyTest {
    @Test
    fun repeatedInstructionKeysAreSuppressedUntilReset() {
        val deduplicator = SpeechInstructionDeduplicator()

        assertTrue(deduplicator.shouldSpeak("step_search"))
        assertTrue(deduplicator.shouldSpeak("step_results"))
        assertFalse(deduplicator.shouldSpeak("step_search"))

        deduplicator.reset()
        assertTrue(deduplicator.shouldSpeak("step_search"))
    }

    @Test
    fun transitionPauseOnlyAppliesWhenReplacingActiveFlushedSpeech() {
        assertTrue(SpeechTransitionPolicy.shouldPauseBeforeReplacement(flushQueue = true, speechActive = true))
        assertFalse(SpeechTransitionPolicy.shouldPauseBeforeReplacement(flushQueue = true, speechActive = false))
        assertFalse(SpeechTransitionPolicy.shouldPauseBeforeReplacement(flushQueue = false, speechActive = true))
        assertEquals(200L, SpeechTransitionPolicy.PAUSE_MS)
    }
}
