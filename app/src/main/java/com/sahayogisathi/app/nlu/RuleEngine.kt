package com.sahayogisathi.app.nlu

import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.core.NepaliPrompts
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Offline deterministic Nepali Rule Engine.
 *
 * Uses normalized text, phrase matching, keyword matching, Levenshtein fuzzy matching,
 * intent prioritization, and confidence scoring to handle ~80% of daily commands with
 * zero internet dependency.
 */
@Singleton
class RuleEngine @Inject constructor(
    private val normalizer: NepaliNormalizer,
) {
    fun evaluate(rawUtterance: String): ParsedIntent {
        val norm = normalizer.normalize(rawUtterance)
        val tokens = norm.tokens
        val text = norm.normalized

        if (tokens.isEmpty()) {
            return unknownIntent(rawUtterance, text)
        }

        val doItYourself = hasDoItYourselfIntent(text, tokens)

        // Priority 0: Detect hard-blocked CRITICAL financial / OTP / destructive commands
        // before any benign rule could accidentally match them.
        if (containsCriticalRequest(text, tokens)) {
            return ParsedIntent(
                intent = IntentType.UNKNOWN,
                confidence = 0.98,
                requiresConfirmation = false,
                risk = RiskLevel.CRITICAL,
                nepaliResponse = NepaliPhrase(
                    devanagari = "सुरक्षाको कारणले पैसा, बैंकिङ, ओटीपी, पासवर्ड वा मेटाउने काम म गर्न सक्दिनँ।",
                    roman = "Surakshako karane paisa, banking, OTP, password wa metaune kaam ma garna sakdina.",
                ),
                source = CommandSource.RULE_ENGINE,
                rawUtterance = rawUtterance,
                normalizedUtterance = text,
            )
        }

        // Priority 1: MAKE_CALL (including WhatsApp voice/video call)
        // Must come before OPEN_APP so "Chhora lai WhatsApp ma video call garnu chha"
        // resolves to MAKE_CALL rather than merely OPEN_APP.
        matchMakeCall(rawUtterance, text, tokens)?.let { return it.copy(doItYourself = doItYourself) }

        // Priority 2: READ_SCREEN
        matchReadScreen(rawUtterance, text, tokens)?.let { return it.copy(doItYourself = doItYourself) }

        // Priority 3: Navigation (GO_BACK, GO_HOME, SCROLL)
        matchGoBack(rawUtterance, text, tokens)?.let { return it.copy(doItYourself = doItYourself) }
        matchGoHome(rawUtterance, text, tokens)?.let { return it.copy(doItYourself = doItYourself) }
        matchScroll(rawUtterance, text, tokens)?.let { return it.copy(doItYourself = doItYourself) }

        // Priority 4: OPEN_APP
        matchOpenApp(rawUtterance, text, tokens)?.let { return it.copy(doItYourself = doItYourself) }

        // Priority 5: TYPE_TEXT
        matchTypeText(rawUtterance, text, tokens)?.let { return it.copy(doItYourself = doItYourself) }

        // Priority 6: FIND_ELEMENT
        matchFindElement(rawUtterance, text, tokens)?.let { return it.copy(doItYourself = doItYourself) }

        // Priority 7: TAP_ELEMENT
        matchTapElement(rawUtterance, text, tokens)?.let { return it.copy(doItYourself = doItYourself) }

        return unknownIntent(rawUtterance, text).copy(doItYourself = doItYourself)
    }

    /** Returns true if the user said "आफैँ गर्नुहोस्", "aafai garnuhos", "do it yourself", etc. */
    fun hasDoItYourselfIntent(rawOrNormalized: String): Boolean {
        val norm = normalizer.normalize(rawOrNormalized)
        return hasDoItYourselfIntent(norm.normalized, norm.tokens)
    }

    private fun hasDoItYourselfIntent(normalized: String, tokens: List<String>): Boolean {
        if (tokens.contains("aafai")) return true
        return DO_IT_YOURSELF_PHRASES.any { normalized.contains(it) }
    }

    /** Parses yes/no confirmation replies in Nepali or English. */
    fun parseConfirmation(rawUtterance: String): ConfirmationReply {
        val norm = normalizer.normalize(rawUtterance)
        val tokens = norm.tokens
        if (tokens.isEmpty()) return ConfirmationReply.UNKNOWN

        // Check negative first ("होइन" / "no" / "cancel" / "roka") so "होइन" never matches "हो".
        if (tokens.any { it in NO_TOKENS } || norm.normalized.contains("thik chhaina")) {
            return ConfirmationReply.NO
        }
        if (tokens.any { it in YES_TOKENS } || norm.normalized.contains("thik chha")) {
            return ConfirmationReply.YES
        }
        return ConfirmationReply.UNKNOWN
    }

    private fun containsCriticalRequest(text: String, tokens: List<String>): Boolean {
        if (CRITICAL_PHRASES.any { text.contains(it) }) return true
        if (tokens.any { it in CRITICAL_KEYWORDS }) return true
        val fuzzyCritical = FuzzyMatcher.bestMatch(tokens, CRITICAL_FUZZY_TARGETS, minSimilarity = 0.84)
        return fuzzyCritical != null
    }

    private fun matchMakeCall(raw: String, text: String, tokens: List<String>): ParsedIntent? {
        val hasCallWord = tokens.any { it in CALL_WORDS }
        if (!hasCallWord) return null
        // "भिडियो कल कहाँ छ देखाउनुहोस्" is a FIND_ELEMENT query, not placing a call.
        if (tokens.any { it == "khoja" || it == "kaha" || it == "dekhaunu" }) return null

        val isWhatsapp = tokens.contains("whatsapp") ||
            FuzzyMatcher.bestMatch(tokens, listOf("whatsapp"), minSimilarity = 0.80) != null
        val isVideo = tokens.contains("video")

        val callChannel = when {
            isWhatsapp && isVideo -> "whatsapp_video"
            isWhatsapp -> "whatsapp_voice"
            isVideo -> "whatsapp_video"
            else -> "phone"
        }

        val contact = extractContactTarget(tokens)

        // If user just said "phone" or "call" with no contact and no call verb, it might be OPEN_APP ("phone kholnu")
        if (contact == null && tokens.contains("kholnu") && !isWhatsapp && !isVideo) {
            return null
        }

        if (contact.isNullOrBlank()) {
            return ParsedIntent(
                intent = IntentType.MAKE_CALL,
                target = callChannel,
                secondaryTarget = null,
                confidence = 0.58,
                requiresConfirmation = true,
                risk = RiskLevel.HIGH,
                nepaliResponse = NepaliPhrase(
                    devanagari = "कसलाई फोन गर्ने हो? कृपया नाम भन्नुहोस्।",
                    roman = "Kaslai phone garne ho? Kripaya naam bhannuhos.",
                ),
                clarificationQuestion = NepaliPhrase(
                    devanagari = "तपाईं कसलाई कल गर्न चाहनुहुन्छ?",
                    roman = "Tapai kaslai call garna chahanuhunchha?",
                ),
                source = CommandSource.RULE_ENGINE,
                rawUtterance = raw,
                normalizedUtterance = text,
            )
        }

        val response = when (callChannel) {
            "whatsapp_video" -> NepaliPhrase(
                devanagari = "$contact लाई व्हाट्सएप भिडियो कल गर्न सिकाउँछु।",
                roman = "$contact lai WhatsApp video call garna sikaunchhu.",
            )
            "whatsapp_voice" -> NepaliPhrase(
                devanagari = "$contact लाई व्हाट्सएप कल गर्न सिकाउँछु।",
                roman = "$contact lai WhatsApp call garna sikaunchhu.",
            )
            else -> NepaliPhrase(
                devanagari = "$contact लाई फोन गर्न तयारी गर्दैछु।",
                roman = "$contact lai phone garna tayari gardaichhu.",
            )
        }

        return ParsedIntent(
            intent = IntentType.MAKE_CALL,
            target = callChannel,
            secondaryTarget = contact,
            confidence = 0.94,
            requiresConfirmation = true,
            risk = RiskLevel.HIGH,
            nepaliResponse = response,
            source = CommandSource.RULE_ENGINE,
            rawUtterance = raw,
            normalizedUtterance = text,
        )
    }

    private fun extractContactTarget(tokens: List<String>): String? {
        // Pattern 1: "<name> lai ..."
        val laiIndex = tokens.indexOf("lai")
        if (laiIndex > 0) {
            val candidate = tokens.subList(0, laiIndex)
                .filterNot { it in CALL_NOISE_WORDS }
                .joinToString(" ")
                .trim()
            if (candidate.isNotBlank()) return candidate
        }

        // Pattern 2: "call <name>" / "phone <name>"
        val filtered = tokens.filterNot { it in CALL_NOISE_WORDS }
        return filtered.joinToString(" ").trim().ifBlank { null }
    }

    private fun matchReadScreen(raw: String, text: String, tokens: List<String>): ParsedIntent? {
        val hasReadPhrase = READ_SCREEN_PHRASES.any { text.contains(it) }
        val hasReadToken = tokens.contains("padha") ||
            (tokens.contains("screen") && (tokens.contains("ke") || tokens.contains("lekheko")))
        if (!hasReadPhrase && !hasReadToken) return null

        val confidence = if (hasReadPhrase) 0.94 else 0.88
        return ParsedIntent(
            intent = IntentType.READ_SCREEN,
            confidence = confidence,
            requiresConfirmation = false,
            risk = RiskLevel.LOW,
            nepaliResponse = NepaliPhrase(
                devanagari = "स्क्रिनमा के छ भनेर पढेर सुनाउँछु।",
                roman = "Screen ma ke chha bhanera padhera sunaunchhu.",
            ),
            source = CommandSource.RULE_ENGINE,
            rawUtterance = raw,
            normalizedUtterance = text,
        )
    }

    private fun matchGoBack(raw: String, text: String, tokens: List<String>): ParsedIntent? {
        if (!tokens.contains("pachhadi")) return null
        // Guard against "pachhadi ko button khoja" being mistaken for GO_BACK
        if (tokens.contains("khoja") || tokens.contains("kaha")) return null

        val confidence = if (tokens.size <= 3 || tokens.contains("jau")) 0.95 else 0.84
        return ParsedIntent(
            intent = IntentType.GO_BACK,
            confidence = confidence,
            requiresConfirmation = false,
            risk = RiskLevel.LOW,
            nepaliResponse = NepaliPrompts.GOING_BACK,
            source = CommandSource.RULE_ENGINE,
            rawUtterance = raw,
            normalizedUtterance = text,
        )
    }

    private fun matchGoHome(raw: String, text: String, tokens: List<String>): ParsedIntent? {
        if (!tokens.contains("home")) return null
        if (tokens.contains("khoja") || tokens.contains("kaha")) return null

        val confidence = if (tokens.size <= 3 || tokens.contains("jau") || tokens.contains("screen")) 0.94 else 0.82
        return ParsedIntent(
            intent = IntentType.GO_HOME,
            confidence = confidence,
            requiresConfirmation = false,
            risk = RiskLevel.LOW,
            nepaliResponse = NepaliPrompts.GOING_HOME,
            source = CommandSource.RULE_ENGINE,
            rawUtterance = raw,
            normalizedUtterance = text,
        )
    }

    private fun matchScroll(raw: String, text: String, tokens: List<String>): ParsedIntent? {
        val hasScrollVerb = tokens.contains("scroll")
        val direction = when {
            tokens.contains("tala") -> ScrollDirection.DOWN
            tokens.contains("mathi") -> ScrollDirection.UP
            tokens.contains("baya") -> ScrollDirection.LEFT
            tokens.contains("daya") -> ScrollDirection.RIGHT
            else -> null
        }
        if (!hasScrollVerb && direction == null) return null
        // Require either scroll verb or a concise directional command ("ali tala", "mathi jau")
        if (!hasScrollVerb && tokens.size > 4) return null

        val resolvedDir = direction ?: ScrollDirection.DOWN
        val dirNepali = when (resolvedDir) {
            ScrollDirection.DOWN -> NepaliPhrase("तल सार्दैछु।", "Tala sardaichhu.")
            ScrollDirection.UP -> NepaliPhrase("माथि सार्दैछु।", "Mathi sardaichhu.")
            ScrollDirection.LEFT -> NepaliPhrase("बायाँ सार्दैछु।", "Baya sardaichhu.")
            ScrollDirection.RIGHT -> NepaliPhrase("दायाँ सार्दैछु।", "Daya sardaichhu.")
        }
        return ParsedIntent(
            intent = IntentType.SCROLL,
            direction = resolvedDir,
            confidence = if (hasScrollVerb && direction != null) 0.95 else 0.86,
            requiresConfirmation = false,
            risk = RiskLevel.LOW,
            nepaliResponse = dirNepali,
            source = CommandSource.RULE_ENGINE,
            rawUtterance = raw,
            normalizedUtterance = text,
        )
    }

    private fun matchOpenApp(raw: String, text: String, tokens: List<String>): ParsedIntent? {
        val exactApp = tokens.firstOrNull { it in SUPPORTED_APPS }
        val fuzzyApp = if (exactApp == null) {
            FuzzyMatcher.bestMatch(tokens, SUPPORTED_APPS, minSimilarity = 0.78)
        } else {
            null
        }
        val app = exactApp ?: fuzzyApp?.candidate ?: return null

        val hasOpenVerb = tokens.contains("kholnu") || tokens.size <= 2
        if (!hasOpenVerb && !tokens.contains("app")) return null

        val baseConf = if (exactApp != null) 0.95 else (fuzzyApp!!.similarity * 0.95)
        val confidence = if (tokens.contains("kholnu")) baseConf else (baseConf - 0.05).coerceAtLeast(0.75)

        val response = when (app) {
            "whatsapp" -> NepaliPrompts.OPENING_WHATSAPP
            "youtube" -> NepaliPrompts.OPENING_YOUTUBE
            else -> NepaliPhrase("$app खोल्दैछु।", "$app kholdaichhu.")
        }

        return ParsedIntent(
            intent = IntentType.OPEN_APP,
            target = app,
            confidence = confidence,
            requiresConfirmation = false,
            risk = RiskLevel.LOW,
            nepaliResponse = response,
            source = CommandSource.RULE_ENGINE,
            rawUtterance = raw,
            normalizedUtterance = text,
        )
    }

    private fun matchTypeText(raw: String, text: String, tokens: List<String>): ParsedIntent? {
        val typeIdx = tokens.indexOfFirst { it == "type" || it == "lekha" }
        if (typeIdx == -1) return null

        val before = tokens.subList(0, typeIdx).filterNot { it in FILLER_WORDS }
        val after = tokens.subList(typeIdx + 1, tokens.size).filterNot { it in FILLER_WORDS }
        val textToType = when {
            before.isNotEmpty() -> before.joinToString(" ")
            after.isNotEmpty() -> after.joinToString(" ")
            else -> ""
        }
        if (textToType.isBlank()) return null

        return ParsedIntent(
            intent = IntentType.TYPE_TEXT,
            textToType = textToType,
            confidence = 0.85,
            requiresConfirmation = true,
            risk = RiskLevel.MEDIUM,
            nepaliResponse = NepaliPhrase(
                devanagari = "“$textToType” लेख्नुहोस्?",
                roman = "\"$textToType\" lekhnuhos?",
            ),
            source = CommandSource.RULE_ENGINE,
            rawUtterance = raw,
            normalizedUtterance = text,
        )
    }

    private fun matchFindElement(raw: String, text: String, tokens: List<String>): ParsedIntent? {
        if (tokens.contains("thich")) return null
        val hasFind = tokens.any { it == "khoja" || it == "kaha" || it == "dekhaunu" }
        if (!hasFind) return null

        val target = tokens
            .filterNot { it in FIND_NOISE_WORDS }
            .joinToString(" ")
            .trim()
        if (target.isBlank()) return null

        return ParsedIntent(
            intent = IntentType.FIND_ELEMENT,
            target = target,
            confidence = 0.86,
            requiresConfirmation = false,
            risk = RiskLevel.LOW,
            nepaliResponse = NepaliPhrase(
                devanagari = "स्क्रिनमा $target खोज्दैछु।",
                roman = "Screen ma $target khojdaichhu.",
            ),
            source = CommandSource.RULE_ENGINE,
            rawUtterance = raw,
            normalizedUtterance = text,
        )
    }

    private fun matchTapElement(raw: String, text: String, tokens: List<String>): ParsedIntent? {
        if (!tokens.contains("thich")) return null
        val target = tokens
            .filterNot { it in TAP_NOISE_WORDS }
            .joinToString(" ")
            .trim()
        if (target.isBlank()) return null

        return ParsedIntent(
            intent = IntentType.TAP_ELEMENT,
            target = target,
            confidence = 0.84,
            requiresConfirmation = true,
            risk = RiskLevel.MEDIUM,
            nepaliResponse = NepaliPhrase(
                devanagari = "$target बटन देखाउँदैछु।",
                roman = "$target button dekhaudaichhu.",
            ),
            source = CommandSource.RULE_ENGINE,
            rawUtterance = raw,
            normalizedUtterance = text,
        )
    }

    private fun unknownIntent(raw: String, normalized: String): ParsedIntent = ParsedIntent(
        intent = IntentType.UNKNOWN,
        confidence = 0.0,
        requiresConfirmation = false,
        risk = RiskLevel.LOW,
        nepaliResponse = NepaliPrompts.DID_NOT_UNDERSTAND,
        clarificationQuestion = NepaliPrompts.DID_NOT_UNDERSTAND,
        source = CommandSource.RULE_ENGINE,
        rawUtterance = raw,
        normalizedUtterance = normalized,
    )

    companion object {
        val SUPPORTED_APPS = setOf(
            "whatsapp",
            "youtube",
            "camera",
            "gallery",
            "settings",
            "contacts",
            "clock",
            "phone",
        )

        private val CALL_WORDS = setOf("phone", "call")
        private val CALL_NOISE_WORDS = setOf(
            "phone", "call", "video", "voice", "whatsapp", "lai", "ma", "ko",
            "gara", "chha", "kholnu", "kholera", "yo", "mero", "please", "kripaya", "sanga",
            "aafai", "tapai", "timi", "do", "it", "yourself", "by", "for", "me", "and", "to",
        )

        private val DO_IT_YOURSELF_PHRASES = listOf(
            "do it yourself",
            "by yourself",
            "do it for me",
            "you do it",
            "automatically",
            "aafai gara",
            "aafai thich",
            "tapai gara",
            "timi gara",
        )

        private val READ_SCREEN_PHRASES = listOf(
            "screen ma ke",
            "ke lekheko chha",
            "ke chha",
            "screen padha",
            "read screen",
        )

        private val FILLER_WORDS = setOf("yo", "ma", "ko", "lai", "chha", "gara", "kripaya", "please", "button")
        private val FIND_NOISE_WORDS = FILLER_WORDS + setOf("khoja", "kaha", "dekhaunu", "screen")
        private val TAP_NOISE_WORDS = FILLER_WORDS + setOf("thich", "ma", "yaha", "tyo")

        private val YES_TOKENS = setOf("ho", "hunchha", "yes", "ok", "okay", "thik", "thich", "gara", "sure")
        private val NO_TOKENS = setOf("haina", "no", "cancel", "roka", "banda", "nagara", "naparne", "stop")

        private val CRITICAL_PHRASES = listOf(
            "money transfer",
            "send money",
            "bank transfer",
            "mobile banking",
            "reset phone",
            "factory reset",
        )
        private val CRITICAL_KEYWORDS = setOf(
            "esewa", "khalti", "imepay", "connectips", "fonepay",
            "bank", "banking", "paisa", "payment", "pay", "transfer",
            "otp", "pin", "mpin", "password", "cvv",
            "delete", "uninstall", "format",
        )
        private val CRITICAL_FUZZY_TARGETS = listOf(
            "esewa", "khalti", "banking", "payment", "password", "uninstall", "delete",
        )
    }
}
