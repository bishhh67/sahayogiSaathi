package com.sahayogisathi.app.nlu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NepaliNormalizerTest {

    private val normalizer = NepaliNormalizer()

    @Test
    fun normalizesDevanagariAndRomanWhatsappEquivalently() {
        val variants = listOf(
            "व्हाट्सएप खोल्नु",
            "WhatsApp kholnu",
            "watts up kholnu",
            "whatsapp open gara",
            "ह्वाट्सएप खोल्नुहोस्।",
        )
        for (v in variants) {
            val res = normalizer.normalize(v)
            assertTrue("Expected whatsapp in '${res.normalized}' for '$v'", res.tokens.contains("whatsapp"))
            assertTrue("Expected kholnu in '${res.normalized}' for '$v'", res.tokens.contains("kholnu"))
        }
    }

    @Test
    fun splitsAttachedDevanagariPostpositions() {
        val res = normalizer.normalize("छोरालाई व्हाट्सएपमा भिडियो कल गर्नुहोस्।")
        assertTrue(res.tokens.contains("chhora"))
        assertTrue(res.tokens.contains("lai"))
        assertTrue(res.tokens.contains("whatsapp"))
        assertTrue(res.tokens.contains("ma"))
        assertTrue(res.tokens.contains("video"))
        assertTrue(res.tokens.contains("call"))
    }

    @Test
    fun transliteratesOutOfVocabularyDevanagariNames() {
        assertEquals("ramesh", normalizer.transliterateDevanagari("रमेश"))
        assertEquals("sita", normalizer.transliterateDevanagari("सीता"))
        assertEquals("ram", normalizer.transliterateDevanagari("राम"))
    }

    @Test
    fun fixesCommonSttMistakes() {
        assertEquals("youtube kholnu", normalizer.normalize("you tube khol").normalized)
        assertEquals("pachhadi jau", normalizer.normalize("pachadi jau").normalized)
        assertEquals("home jau", normalizer.normalize("घर जाऊ").normalized)
        assertEquals("phone gara", normalizer.normalize("फोन लगाऊ").normalized)
    }
}
