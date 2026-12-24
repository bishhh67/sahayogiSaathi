package com.sahayogisathi.app.nlu

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {

    private val normalizer = NepaliNormalizer()
    private val engine = RuleEngine(normalizer)
    private val parser = IntentParser(engine)

    @Test
    fun whatsappVideoCallResolvesToMakeCallNotOpenApp() {
        val res = engine.evaluate("Chhora lai WhatsApp ma video call garnu chha")
        assertEquals(IntentType.MAKE_CALL, res.intent)
        assertEquals("whatsapp_video", res.target)
        assertEquals("chhora", res.secondaryTarget)
        assertEquals(RiskLevel.HIGH, res.risk)
        assertTrue(res.requiresConfirmation)
        assertTrue(res.confidence >= 0.9)
    }

    @Test
    fun devanagariWhatsappCallResolvesCorrectly() {
        val res = engine.evaluate("छोरालाई व्हाट्सएपमा फोन गर्नु छ")
        assertEquals(IntentType.MAKE_CALL, res.intent)
        assertEquals("whatsapp_voice", res.target)
        assertEquals("chhora", res.secondaryTarget)
        assertEquals(RiskLevel.HIGH, res.risk)
    }

    @Test
    fun regularPhoneCallExtractsContact() {
        val res = engine.evaluate("रमेशलाई फोन लगाऊ")
        assertEquals(IntentType.MAKE_CALL, res.intent)
        assertEquals("phone", res.target)
        assertEquals("ramesh", res.secondaryTarget)
        assertEquals(RiskLevel.HIGH, res.risk)
        assertTrue(res.requiresConfirmation)
    }

    @Test
    fun ambiguousPhoneCallWithoutTargetLowersConfidenceAndAsksClarification() {
        val res = engine.evaluate("फोन लगाऊ")
        assertEquals(IntentType.MAKE_CALL, res.intent)
        assertEquals(null, res.secondaryTarget)
        assertTrue(res.confidence < 0.65)
        assertNotNull(res.clarificationQuestion)
    }

    @Test
    fun openAppHandlesExactSttMistakesAndFuzzyTypos() {
        val r1 = engine.evaluate("व्हाट्सएप खोल्नु")
        assertEquals(IntentType.OPEN_APP, r1.intent)
        assertEquals("whatsapp", r1.target)
        assertEquals(RiskLevel.LOW, r1.risk)

        val r2 = engine.evaluate("watts up kholnu")
        assertEquals(IntentType.OPEN_APP, r2.intent)
        assertEquals("whatsapp", r2.target)

        val r3 = engine.evaluate("whatsap kholnu")
        assertEquals(IntentType.OPEN_APP, r3.intent)
        assertEquals("whatsapp", r3.target)
        assertTrue(r3.confidence >= 0.75)

        val r4 = engine.evaluate("युट्युब खोल")
        assertEquals(IntentType.OPEN_APP, r4.intent)
        assertEquals("youtube", r4.target)
    }

    @Test
    fun navigationCommandsResolveWithHighConfidence() {
        assertEquals(IntentType.GO_BACK, engine.evaluate("पछाडि जाऊ").intent)
        assertEquals(IntentType.GO_BACK, engine.evaluate("Pachhadi jau").intent)
        assertEquals(IntentType.GO_HOME, engine.evaluate("घर जाऊ").intent)
        assertEquals(IntentType.GO_HOME, engine.evaluate("Home jau").intent)

        val scrollDown = engine.evaluate("तल स्क्रोल गर्नुहोस्")
        assertEquals(IntentType.SCROLL, scrollDown.intent)
        assertEquals(ScrollDirection.DOWN, scrollDown.direction)

        val scrollUp = engine.evaluate("अलि माथि सार्नुहोस्")
        assertEquals(IntentType.SCROLL, scrollUp.intent)
        assertEquals(ScrollDirection.UP, scrollUp.direction)
    }

    @Test
    fun readFindTapAndTypeIntentsWork() {
        val read = engine.evaluate("यो स्क्रिनमा के लेखेको छ?")
        assertEquals(IntentType.READ_SCREEN, read.intent)
        assertTrue(read.confidence >= 0.85)

        val find = engine.evaluate("भिडियो कल कहाँ छ देखाउनुहोस्")
        assertEquals(IntentType.FIND_ELEMENT, find.intent)
        assertTrue(find.target!!.contains("video"))

        val tap = engine.evaluate("search मा थिच्नुहोस्")
        assertEquals(IntentType.TAP_ELEMENT, tap.intent)
        assertEquals("search", tap.target)
        assertEquals(RiskLevel.MEDIUM, tap.risk)

        val type = engine.evaluate("नमस्ते लेख्नुहोस्")
        assertEquals(IntentType.TYPE_TEXT, type.intent)
        assertEquals("namaste", type.textToType)
        assertEquals(RiskLevel.MEDIUM, type.risk)
    }

    @Test
    fun criticalFinancialAndDestructiveRequestsAreHardBlocked() {
        val blocked = listOf(
            "eSewa बाट पैसा पठाउनुहोस्",
            "Khalti open gara",
            "मेरो OTP राख्नुहोस्",
            "WhatsApp uninstall garnus",
            "यो फोटो delete गर्नुहोस्",
            "मोबाइल बैंकिङ खोल्नु",
        )
        for (cmd in blocked) {
            val res = engine.evaluate(cmd)
            assertEquals("Expected CRITICAL for '$cmd'", RiskLevel.CRITICAL, res.risk)
            assertEquals("Expected UNKNOWN intent for blocked '$cmd'", IntentType.UNKNOWN, res.intent)
        }
    }

    @Test
    fun unknownCommandReturnsUnknownWithZeroConfidence() {
        val res = engine.evaluate("आजको मौसम कस्तो छ")
        assertEquals(IntentType.UNKNOWN, res.intent)
        assertEquals(0.0, res.confidence, 0.001)
    }

    @Test
    fun confirmationParserDistinguishesYesNoAndUnknown() {
        assertEquals(ConfirmationReply.YES, engine.parseConfirmation("हो"))
        assertEquals(ConfirmationReply.YES, engine.parseConfirmation("हुन्छ थिचिदिनुहोस्"))
        assertEquals(ConfirmationReply.NO, engine.parseConfirmation("होइन"))
        assertEquals(ConfirmationReply.NO, engine.parseConfirmation("रोक्नुहोस्"))
        assertEquals(ConfirmationReply.NO, engine.parseConfirmation("cancel"))
        assertEquals(ConfirmationReply.UNKNOWN, engine.parseConfirmation("के भन्नुभयो"))
    }

    @Test
    fun intentParserUsesAlternativesWhenPrimaryIsUnclear() = runTest {
        val res = parser.parse(
            rawUtterance = "garbled noise",
            alternatives = listOf("YouTube kholnu"),
        )
        assertEquals(IntentType.OPEN_APP, res.intent)
        assertEquals("youtube", res.target)
    }
}
