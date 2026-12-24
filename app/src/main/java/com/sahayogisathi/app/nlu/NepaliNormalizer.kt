package com.sahayogisathi.app.nlu

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Normalizes Devanagari Nepali, Romanized Nepali, English app names, and common STT errors
 * into a clean, canonical lowercase token stream for offline matching.
 *
 * Pure Kotlin (zero Android dependencies) so it can be thoroughly JVM unit-tested.
 */
@Singleton
class NepaliNormalizer @Inject constructor() {

    data class NormalizedResult(
        val raw: String,
        val normalized: String,
        val tokens: List<String>,
    )

    fun normalize(raw: String): NormalizedResult {
        if (raw.isBlank()) return NormalizedResult(raw, "", emptyList())

        // 1. Strip punctuation (Devanagari danda, English punctuation) and collapse whitespace.
        var text = raw
            .replace(PUNCTUATION_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .lowercase()

        // 2. Replace multi-word STT mistakes & phrases before token-level mapping.
        for ((pattern, replacement) in PHRASE_REPLACEMENTS) {
            text = text.replace(pattern, replacement)
        }

        // 3. Split and normalize each token: handle Devanagari words, attached postpositions,
        //    Devanagari->Roman transliteration, and Romanized spelling variants.
        val outTokens = mutableListOf<String>()
        for (rawToken in text.split(' ').filter { it.isNotBlank() }) {
            val expanded = normalizeToken(rawToken)
            for (t in expanded) {
                if (t.isNotBlank()) outTokens.add(t)
            }
        }

        val joined = outTokens.joinToString(" ")
        return NormalizedResult(
            raw = raw,
            normalized = joined,
            tokens = outTokens,
        )
    }

    private fun normalizeToken(token: String): List<String> {
        // Direct dictionary lookup first (handles both Devanagari and Romanized variants)
        WORD_MAP[token]?.let { return it.split(' ') }

        // Handle attached Devanagari postpositions like "छोरालाई", "व्हाट्सएपमा", "छोराको"
        if (containsDevanagari(token)) {
            for ((suffix, romanSuffix) in DEVANAGARI_SUFFIXES) {
                if (token.length > suffix.length + 1 && token.endsWith(suffix)) {
                    val stem = token.dropLast(suffix.length)
                    val mappedStem = WORD_MAP[stem] ?: transliterateDevanagari(stem)
                    return mappedStem.split(' ') + romanSuffix
                }
            }
            val transliterated = transliterateDevanagari(token)
            val canonical = WORD_MAP[transliterated] ?: transliterated
            return canonical.split(' ')
        }

        // Handle attached Roman postpositions like "chhoralai", "whatsappma"
        for (suffix in ROMAN_SUFFIXES) {
            if (token.length > suffix.length + 3 && token.endsWith(suffix)) {
                val stem = token.dropLast(suffix.length)
                val mappedStem = WORD_MAP[stem]
                if (mappedStem != null) {
                    return mappedStem.split(' ') + suffix
                }
            }
        }

        return listOf(token)
    }

    fun containsDevanagari(text: String): Boolean =
        text.any { it in '\u0900'..'\u097F' }

    /**
     * Lightweight, deterministic Devanagari-to-Roman transliterator for Nepali names and
     * out-of-vocabulary words (e.g., "रमेश" -> "ramesh", "सीता" -> "sita", "छोरा" -> "chhora").
     */
    fun transliterateDevanagari(input: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            val next = input.getOrNull(i + 1)

            val vowel = INDEPENDENT_VOWELS[ch]
            if (vowel != null) {
                sb.append(vowel)
                i++
                continue
            }

            val cons = CONSONANTS[ch]
            if (cons != null) {
                sb.append(cons)
                when {
                    next == HALANT -> {
                        i += 2
                    }
                    next != null && MATRAS.containsKey(next) -> {
                        sb.append(MATRAS[next])
                        i += 2
                    }
                    else -> {
                        // Inherent 'a' except at word end (schwa deletion in Nepali)
                        val isLast = i == input.lastIndex || input[i + 1] == ' '
                        if (!isLast) sb.append('a')
                        i++
                    }
                }
                continue
            }

            val matra = MATRAS[ch]
            if (matra != null) {
                sb.append(matra)
                i++
                continue
            }

            val digit = DEVANAGARI_DIGITS[ch]
            if (digit != null) {
                sb.append(digit)
                i++
                continue
            }

            when (ch) {
                '\u0902', '\u0901' -> sb.append('n') // anusvara / chandrabindu
                '\u0903' -> sb.append('h') // visarga
                '\u093C' -> Unit // nukta
                else -> if (ch.isLetterOrDigit()) sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }

    companion object {
        private val PUNCTUATION_REGEX = Regex("[।,!?;:\"'()\\[\\]{}\\-_/\\\\।॥]+")
        private val WHITESPACE_REGEX = Regex("\\s+")

        private val PHRASE_REPLACEMENTS = listOf(
            "whats app" to "whatsapp",
            "watts up" to "whatsapp",
            "what's up" to "whatsapp",
            "whats up" to "whatsapp",
            "what sup" to "whatsapp",
            "you tube" to "youtube",
            "u tube" to "youtube",
            "video call" to "video call",
            "bideo call" to "video call",
            "vidiyo call" to "video call",
            "भिडियो कल" to "video call",
            "भिडियो फोन" to "video call",
            "गो ब्याक" to "pachhadi",
            "गो होम" to "home",
            "नेभिगेट ब्याक" to "pachhadi",
            "मनी ट्रान्सफर" to "money transfer",
            "पैसा पठाउनु" to "money transfer",
            "पैसा पठाउन" to "money transfer",
            "paisa pathaunu" to "money transfer",
            "paisa pathau" to "money transfer",
        )

        private val DEVANAGARI_SUFFIXES = listOf(
            "लाई" to "lai",
            "मा" to "ma",
            "को" to "ko",
            "का" to "ko",
            "की" to "ko",
            "सँग" to "sanga",
            "बाट" to "bata",
        )

        private val ROMAN_SUFFIXES = listOf("lai", "ma", "ko")

        private val WORD_MAP = mapOf(
            // Apps
            "व्हाट्सएप" to "whatsapp",
            "व्हाट्सएप्प" to "whatsapp",
            "वाट्सएप" to "whatsapp",
            "ह्वाट्सएप" to "whatsapp",
            "भ्वाट्सएप" to "whatsapp",
            "वाटसप" to "whatsapp",
            "whatsup" to "whatsapp",
            "watsap" to "whatsapp",
            "watsapp" to "whatsapp",
            "whasapp" to "whatsapp",
            "whatapp" to "whatsapp",
            "युट्युब" to "youtube",
            "यूट्यूब" to "youtube",
            "युटुब" to "youtube",
            "युट्यूब" to "youtube",
            "utube" to "youtube",
            "youtub" to "youtube",
            "youtoob" to "youtube",
            "क्यामेरा" to "camera",
            "कैमरा" to "camera",
            "ग्यालरी" to "gallery",
            "ग्यालेरी" to "gallery",
            "फोटो" to "gallery",
            "सेटिङ" to "settings",
            "सेटिंग" to "settings",
            "सेटिङ्स" to "settings",
            "घडी" to "clock",
            "सम्पर्क" to "contacts",
            "कन्ट्याक्ट" to "contacts",

            // Open / Launch verbs
            "खोल" to "kholnu",
            "खोल्नु" to "kholnu",
            "खोल्नुहोस्" to "kholnu",
            "खोल्नुस" to "kholnu",
            "खोल्नुस्" to "kholnu",
            "खोली" to "kholnu",
            "खोलिदिनुहोस्" to "kholnu",
            "खोलिदिनुस्" to "kholnu",
            "खोलिदेऊ" to "kholnu",
            "खोलेर" to "kholera",
            "चलाउनुहोस्" to "kholnu",
            "khol" to "kholnu",
            "kholnus" to "kholnu",
            "kholnuhos" to "kholnu",
            "kholdinus" to "kholnu",
            "kholdinuhos" to "kholnu",
            "kholdeu" to "kholnu",
            "open" to "kholnu",
            "launch" to "kholnu",

            // Calling / Phone
            "फोन" to "phone",
            "कल" to "call",
            "भिडियो" to "video",
            "आवाज" to "voice",
            "भ्वाइस" to "voice",
            "लगाऊ" to "gara",
            "लगाउनु" to "gara",
            "लगाउनुहोस्" to "gara",
            "लगाउनुस्" to "gara",
            "लगाइदेऊ" to "gara",
            "लगाइदिनुहोस्" to "gara",
            "लगाइदिनुस्" to "gara",
            "लगाइदेउ" to "gara",
            "गर्नु" to "gara",
            "गर्नुहोस्" to "gara",
            "गर्नुस्" to "gara",
            "गर" to "gara",
            "गरिदिनुहोस्" to "gara",
            "गर्दिनुहोस्" to "gara",
            "गर्दिनुस्" to "gara",
            "गरिदेऊ" to "gara",
            "गरिदेउ" to "gara",
            "गर्नुछ" to "gara",
            "आफैँ" to "aafai",
            "आफै" to "aafai",
            "आफैं" to "aafai",
            "तपाईं" to "tapai",
            "तपाई" to "tapai",
            "तिमी" to "timi",
            "तिमीले" to "timi",
            "मम्मी" to "mummy",
            "मामु" to "mamu",
            "पापा" to "papa",
            "डैडी" to "daddy",
            "afai" to "aafai",
            "aphai" to "aafai",
            "aaphai" to "aafai",
            "gardinus" to "gara",
            "gardinuhos" to "gara",
            "garideu" to "gara",
            "lagaideu" to "gara",
            "lagaidinus" to "gara",
            "lagaidinuhos" to "gara",
            "छ" to "chha",
            "fone" to "phone",
            "fon" to "phone",
            "phn" to "phone",
            "bideo" to "video",
            "vidiyo" to "video",
            "vidio" to "video",
            "gar" to "gara",
            "garnu" to "gara",
            "garnus" to "gara",
            "garnuhos" to "gara",
            "lagau" to "gara",
            "lagaunu" to "gara",
            "lagaunuhos" to "gara",
            "dial" to "call",

            // Navigation
            "पछाडि" to "pachhadi",
            "पछाडी" to "pachhadi",
            "फिर्ता" to "pachhadi",
            "ब्याक" to "pachhadi",
            "pachadi" to "pachhadi",
            "paxadi" to "pachhadi",
            "firta" to "pachhadi",
            "phirta" to "pachhadi",
            "back" to "pachhadi",
            "घर" to "home",
            "होम" to "home",
            "मुख्य" to "home",
            "सुरु" to "home",
            "ghar" to "home",
            "mukhya" to "home",
            "suru" to "home",
            "जाऊ" to "jau",
            "जान" to "jau",
            "जानु" to "jau",
            "जानुहोस्" to "jau",
            "जानुस्" to "jau",
            "janu" to "jau",
            "januhos" to "jau",
            "janus" to "jau",
            "go" to "jau",

            // Scroll
            "स्क्रोल" to "scroll",
            "सार्नुहोस्" to "scroll",
            "सार्नु" to "scroll",
            "तल" to "tala",
            "मुनि" to "tala",
            "माथि" to "mathi",
            "बायाँ" to "baya",
            "देब्रे" to "baya",
            "दायाँ" to "daya",
            "दाहिने" to "daya",
            "down" to "tala",
            "up" to "mathi",
            "left" to "baya",
            "right" to "daya",

            // Screen reading
            "पढ" to "padha",
            "पढ्नु" to "padha",
            "पढ्नुहोस्" to "padha",
            "पढ्नुस्" to "padha",
            "पढिदिनुहोस्" to "padha",
            "पढिदिनुस्" to "padha",
            "सुनाउनुहोस्" to "padha",
            "लेखेको" to "lekheko",
            "स्क्रिन" to "screen",
            "स्क्रिनमा" to "screen ma",
            "के" to "ke",
            "padh" to "padha",
            "padhnu" to "padha",
            "padhnuhos" to "padha",
            "padhidinus" to "padha",
            "padhidinuhos" to "padha",
            "read" to "padha",

            // Tap / Find / Type
            "थिच" to "thich",
            "थिच्नु" to "thich",
            "थिच्नुहोस्" to "thich",
            "थिच्नुस्" to "thich",
            "थिचिदिनुहोस्" to "thich",
            "थिचिदेऊ" to "thich",
            "दबाउनुहोस्" to "thich",
            "thichnu" to "thich",
            "thichnuhos" to "thich",
            "thichnus" to "thich",
            "thichidiu" to "thich",
            "press" to "thich",
            "tap" to "thich",
            "click" to "thich",
            "खोज" to "khoja",
            "खोज्नु" to "khoja",
            "खोज्नुहोस्" to "khoja",
            "कहाँ" to "kaha",
            "कहा" to "kaha",
            "देखाउनुहोस्" to "dekhaunu",
            "देखाऊ" to "dekhaunu",
            "khoj" to "khoja",
            "khojnu" to "khoja",
            "khojnuhos" to "khoja",
            "find" to "khoja",
            "where" to "kaha",
            "लेख" to "lekha",
            "लेख्नु" to "lekha",
            "लेख्नुहोस्" to "lekha",
            "टाइप" to "type",
            "lekh" to "lekha",
            "lekhnu" to "lekha",
            "lekhnuhos" to "lekha",

            // Family aliases (preserve consistent Romanized form)
            "छोरा" to "chhora",
            "छोरी" to "chhori",
            "भाइ" to "bhai",
            "भाई" to "bhai",
            "दाइ" to "dai",
            "दाई" to "dai",
            "दिदी" to "didi",
            "बहिनी" to "bahini",
            "आमा" to "aama",
            "बुबा" to "buba",
            "बाबा" to "baba",
            "बुवा" to "buba",
            "नाति" to "nati",
            "नातिनी" to "natini",
            "श्रीमान्" to "shriman",
            "श्रीमती" to "shrimati",
            "chora" to "chhora",
            "chori" to "chhori",

            // Postpositions / fillers
            "लाई" to "lai",
            "मा" to "ma",
            "को" to "ko",
            "यो" to "yo",
            "मेरो" to "mero",

            // Confirmation words
            "हो" to "ho",
            "हुन्छ" to "hunchha",
            "ठीक" to "thik",
            "ठिक" to "thik",
            "होइन" to "haina",
            "हैन" to "haina",
            "नगर्नुहोस्" to "nagara",
            "नपर्ने" to "naparne",
            "रोक" to "roka",
            "रोक्नुहोस्" to "roka",
            "बन्द" to "banda",
            "रद्द" to "cancel",

            // Critical / blocked financial & destructive keywords
            "इसेवा" to "esewa",
            "खल्ती" to "khalti",
            "बैंक" to "bank",
            "बैंकिङ" to "banking",
            "पैसा" to "paisa",
            "भुक्तानी" to "payment",
            "तिर्नु" to "pay",
            "ओटीपी" to "otp",
            "पिन" to "pin",
            "पासवर्ड" to "password",
            "मेट्नुहोस्" to "delete",
            "मेटाउनुहोस्" to "delete",
            "हटाउनुहोस्" to "delete",
            "अनइन्स्टल" to "uninstall",
        )

        private const val HALANT = '\u094D'

        private val INDEPENDENT_VOWELS = mapOf(
            'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "i",
            'उ' to "u", 'ऊ' to "u", 'ऋ' to "ri", 'ए' to "e",
            'ऐ' to "ai", 'ओ' to "o", 'औ' to "au",
        )

        private val CONSONANTS = mapOf(
            'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
            'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "ny",
            'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
            'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
            'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
            'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "w",
            'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        )

        private val MATRAS = mapOf(
            'ा' to "a", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u",
            'ृ' to "ri", 'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au",
        )

        private val DEVANAGARI_DIGITS = mapOf(
            '०' to "0", '१' to "1", '२' to "2", '३' to "3", '४' to "4",
            '५' to "5", '६' to "6", '७' to "7", '८' to "8", '९' to "9",
        )
    }
}
