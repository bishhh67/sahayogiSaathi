package com.sahayogisathi.app.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuzzyMatcherTest {

    @Test
    fun exactAndEditDistances() {
        assertEquals(0, FuzzyMatcher.levenshteinDistance("whatsapp", "whatsapp"))
        assertEquals(1, FuzzyMatcher.levenshteinDistance("whatsap", "whatsapp"))
        assertEquals(2, FuzzyMatcher.levenshteinDistance("watsap", "whatsapp"))
        assertEquals(1.0, FuzzyMatcher.similarity("youtube", "youtube"), 0.001)
        assertTrue(FuzzyMatcher.similarity("whatsap", "whatsapp") >= 0.85)
    }

    @Test
    fun bestMatchFindsTypoAndRejectsUnrelatedWords() {
        val match = FuzzyMatcher.bestMatch(listOf("whatsap", "kholnu"), listOf("whatsapp", "youtube"))
        assertNotNull(match)
        assertEquals("whatsapp", match!!.candidate)

        val noMatch = FuzzyMatcher.bestMatch(listOf("namaste", "kasto"), listOf("whatsapp", "youtube"))
        assertNull(noMatch)
    }
}
