package com.example.sahayogi_sathi

import com.example.sahayogi_sathi.voice.FamilyRelation
import com.example.sahayogi_sathi.voice.FamilyRelationParser
import com.example.sahayogi_sathi.voice.NepaliIntentParser
import com.example.sahayogi_sathi.voice.NepaliPhraseType
import com.example.sahayogi_sathi.voice.VoiceIntentType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NepaliIntentParserTest {

    @Test
    fun detectsWakeWordsInRomanAndDevanagari() {
        assertTrue(NepaliIntentParser.containsWakeWord("Babu"))
        assertTrue(NepaliIntentParser.containsWakeWord("baabu sunnus"))
        assertTrue(NepaliIntentParser.containsWakeWord("बाबु"))
        assertTrue(NepaliIntentParser.containsWakeWord("Hey sathi"))
        assertTrue(NepaliIntentParser.containsWakeWord("साथी"))
        assertFalse(NepaliIntentParser.containsWakeWord("hello world"))
    }

    @Test
    fun classifiesCommonNepaliPhrases() {
        assertEquals(NepaliPhraseType.AFFIRMATIVE, NepaliIntentParser.classifyPhrase("ho"))
        assertEquals(NepaliPhraseType.AFFIRMATIVE, NepaliIntentParser.classifyPhrase("huncha"))
        assertEquals(NepaliPhraseType.AFFIRMATIVE, NepaliIntentParser.classifyPhrase("हजुर"))
        assertEquals(NepaliPhraseType.AFFIRMATIVE, NepaliIntentParser.classifyPhrase("गर्नु"))
        assertEquals(NepaliPhraseType.AFFIRMATIVE, NepaliIntentParser.classifyPhrase("ठीक छ"))
        assertEquals(NepaliPhraseType.AFFIRMATIVE, NepaliIntentParser.classifyPhrase("a"))

        assertEquals(NepaliPhraseType.NEGATIVE, NepaliIntentParser.classifyPhrase("hoina"))
        assertEquals(NepaliPhraseType.NEGATIVE, NepaliIntentParser.classifyPhrase("होइन"))
        assertEquals(NepaliPhraseType.NEGATIVE, NepaliIntentParser.classifyPhrase("nagara"))

        assertEquals(NepaliPhraseType.STOP, NepaliIntentParser.classifyPhrase("rok"))
        assertEquals(NepaliPhraseType.STOP, NepaliIntentParser.classifyPhrase("banda gara"))
        assertEquals(NepaliPhraseType.STOP, NepaliIntentParser.classifyPhrase("रोक"))

        assertEquals(NepaliPhraseType.REPEAT_HELP, NepaliIntentParser.classifyPhrase("feri bhana"))
        assertEquals(NepaliPhraseType.REPEAT_HELP, NepaliIntentParser.classifyPhrase("फेरि भन"))

        assertEquals(NepaliPhraseType.GO_BACK, NepaliIntentParser.classifyPhrase("pachadi"))
        assertEquals(NepaliPhraseType.GO_BACK, NepaliIntentParser.classifyPhrase("पछाडि"))
    }

    @Test
    fun singleCharAffirmativeDoesNotMatchInsideSentences() {
        assertEquals(
            NepaliPhraseType.NONE,
            NepaliIntentParser.classifyPhrase("open a video please"),
        )
    }

    @Test
    fun negativeAlternativeTakesPrecedenceOverAffirmativeAlternative() {
        assertEquals(
            NepaliPhraseType.NEGATIVE,
            NepaliIntentParser.classifyAlternatives(listOf("ho", "hoina")),
        )
    }

    @Test
    fun extractsWhatsAppCallIntentFromRomanNepali() {
        val intent = NepaliIntentParser.parseIntent(
            "Babu mero nati Kevin lai WhatsApp ma call garna sikaideu",
        )
        assertEquals(VoiceIntentType.WHATSAPP_CALL, intent.type)
        assertEquals("Kevin", intent.targetContact)
    }

    @Test
    fun removesWakeWordAndKinshipTermsFromMultiWordContactName() {
        val intent = NepaliIntentParser.parseIntent(
            "babu mero nati kushal mishra lai call garna sikai deuna",
        )

        assertEquals(VoiceIntentType.WHATSAPP_CALL, intent.type)
        assertEquals("Kushal Mishra", intent.targetContact)
    }

    @Test
    fun extractsWhatsAppCallIntentFromAttachedLaiSuffix() {
        val intent = NepaliIntentParser.parseIntent("WhatsApp ma Kevinlai call gara")
        assertEquals(VoiceIntentType.WHATSAPP_CALL, intent.type)
        assertEquals("Kevin", intent.targetContact)
    }

    @Test
    fun extractsWhatsAppCallIntentFromDevanagariNepali() {
        val intent = NepaliIntentParser.parseIntent(
            "बाबु मेरो नाति केभिनलाई व्हाट्सएपमा कल गर्न सिकाइदेउ",
        )
        assertEquals(VoiceIntentType.WHATSAPP_CALL, intent.type)
        assertEquals("Kevin", intent.targetContact)
    }

    @Test
    fun recognizesLocalRelationCallsWithoutSendingThemToTheLlm() {
        val nepali = NepaliIntentParser.parseIntent("नाति लाई कल गर्नु छ")
        val romanized = NepaliIntentParser.parseIntent("nati lai call garnu xa")
        val english = NepaliIntentParser.parseIntent("call my grandson")

        listOf(nepali, romanized, english).forEach { intent ->
            assertEquals(VoiceIntentType.WHATSAPP_CALL, intent.type)
            assertEquals(FamilyRelation.GRANDSON, intent.relation)
            assertTrue(intent.targetContact.isNullOrBlank())
        }
    }

    @Test
    fun mapsCommonRelationSynonymsToOneLocalValue() {
        val cases = mapOf(
            "छोरा" to FamilyRelation.SON,
            "chhori" to FamilyRelation.DAUGHTER,
            "grandson" to FamilyRelation.GRANDSON,
            "नातिनीलाई" to FamilyRelation.GRANDDAUGHTER,
            "daughter-in-law" to FamilyRelation.DAUGHTER_IN_LAW,
            "दाइ" to FamilyRelation.OLDER_BROTHER,
            "bhai" to FamilyRelation.BROTHER,
            "older sister" to FamilyRelation.OLDER_SISTER,
            "बहिनी" to FamilyRelation.YOUNGER_SISTER,
        )

        cases.forEach { (spoken, expected) ->
            assertEquals(expected, FamilyRelationParser.findInTranscript(spoken))
        }
    }

    @Test
    fun relationCorrectionPhraseIsRecognizedLocally() {
        assertTrue(NepaliIntentParser.isRelationCorrectionPhrase(listOf("यो होइन")))
        assertTrue(NepaliIntentParser.isRelationCorrectionPhrase(listOf("yo hoina")))
        assertFalse(NepaliIntentParser.isRelationCorrectionPhrase(listOf("no")))
    }

    @Test
    fun extractsYouTubeBhajanIntentFromRomanNepali() {
        val intent = NepaliIntentParser.parseIntent(
            "Babu malai YouTube ma bhajan lagauna sikaideu",
        )
        assertEquals(VoiceIntentType.YOUTUBE_SEARCH_PLAY, intent.type)
        assertEquals("bhajan", intent.query)
    }

    @Test
    fun extractsYouTubeIntentFromDevanagariNepali() {
        val intent = NepaliIntentParser.parseIntent(
            "बाबु मलाई युट्युबमा भजन लगाउन सिकाइदेउ",
        )
        assertEquals(VoiceIntentType.YOUTUBE_SEARCH_PLAY, intent.type)
        assertEquals("bhajan", intent.query)
    }

    @Test
    fun extractsWhatsAppCallIntentFromGardeunaWithoutWhatsAppKeyword() {
        val intent1 = NepaliIntentParser.parseIntent("Babu mero nati kevin lai call gardeuna")
        assertEquals(VoiceIntentType.WHATSAPP_CALL, intent1.type)
        assertEquals("Kevin", intent1.targetContact)

        val intent2 = NepaliIntentParser.parseIntent("kevin lai call gardeuna")
        assertEquals(VoiceIntentType.WHATSAPP_CALL, intent2.type)
        assertEquals("Kevin", intent2.targetContact)

        val intent3 = NepaliIntentParser.parseIntent("Kevinlai call gardeuna")
        assertEquals(VoiceIntentType.WHATSAPP_CALL, intent3.type)
        assertEquals("Kevin", intent3.targetContact)

        val intent4 = NepaliIntentParser.parseIntent("बाबु मेरो नाति केभिनलाई कल गर्देउन")
        assertEquals(VoiceIntentType.WHATSAPP_CALL, intent4.type)
        assertEquals("Kevin", intent4.targetContact)
    }

    @Test
    fun extractsYouTubeQueryWithConversationalNepaliVerbs() {
        val intent1 = NepaliIntentParser.parseIntent("Babu malai YouTube ma bhajan lagaideuna")
        assertEquals(VoiceIntentType.YOUTUBE_SEARCH_PLAY, intent1.type)
        assertEquals("bhajan", intent1.query)

        val intent2 = NepaliIntentParser.parseIntent("youtube ma nepali geet bajai deuna")
        assertEquals(VoiceIntentType.YOUTUBE_SEARCH_PLAY, intent2.type)
        assertEquals("nepali geet", intent2.query)

        val intent3 = NepaliIntentParser.parseIntent("बाबु मलाई युट्युबमा भजन लगाइदेउन")
        assertEquals(VoiceIntentType.YOUTUBE_SEARCH_PLAY, intent3.type)
        assertEquals("bhajan", intent3.query)
    }

    @Test
    fun extractsBhajanFromMahSearchAndNoisyHindiSttTranscript() {
        val exact = NepaliIntentParser.parseIntent("malai youtube mah bhajan search garna sikaideu")
        assertEquals(VoiceIntentType.YOUTUBE_SEARCH_PLAY, exact.type)
        assertEquals("bhajan", exact.query)

        val noisy = NepaliIntentParser.parseIntent("maine mein bhojan aur sar ne sikhai")
        assertEquals(VoiceIntentType.YOUTUBE_SEARCH_PLAY, noisy.type)
        assertEquals("bhajan", noisy.query)
    }

    @Test
    fun llmFallbackSkipsWakeOnlyAndControlPhrases() {
        val unknown = NepaliIntentParser.parseIntent("babu")
        assertFalse(NepaliIntentParser.shouldUseLlmFallback("babu", unknown))
        assertFalse(NepaliIntentParser.shouldUseLlmFallback("hoina", unknown))
        assertTrue(NepaliIntentParser.shouldUseLlmFallback("mero mobile ko awaz badhaideu", unknown))
    }
}
