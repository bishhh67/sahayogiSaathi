package com.example.sahayogi_sathi.voice

import android.util.Log
import java.util.Locale

enum class NepaliPhraseType {
    WAKE_WORD,
    AFFIRMATIVE,
    NEGATIVE,
    STOP,
    REPEAT_HELP,
    GO_BACK,
    NONE,
}

enum class VoiceIntentType {
    WHATSAPP_CALL,
    YOUTUBE_SEARCH_PLAY,
    UNKNOWN,
}

data class ParsedVoiceIntent(
    val type: VoiceIntentType,
    val targetContact: String? = null,
    val query: String? = null,
    val speakNe: String? = null,
    val confidence: Float = 0f,
    val source: String = "local",
    val rawTranscript: String = "",
    val relation: FamilyRelation? = null,
)

/**
 * Fast local parser for Devanagari Nepali (`ne-NP`), Romanized Nepali, noisy Hindi/Nepali
 * STT misrecognitions, and English transcripts.
 *
 * Always outputs clean **English/ASCII** search text (`targetContact` / `query`) for search bars.
 */
object NepaliIntentParser {

    private const val TAG = "SathiVoiceParser"

    private val punctuation = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val multipleSpaces = Regex("\\s+")

    private val WAKE_PHRASES = listOf(
        "hey sathi",
        "hello sathi",
        "hi sathi",
        "ae babu",
        "oye babu",
        "hey babu",
        "ओए बाबु",
        "ए बाबु",
        "हे साथी",
        "बाबु",
        "साथी",
        "babu",
        "baabu",
        "sathi",
        "saathi",
    )

    private val AFFIRMATIVE_PHRASES = listOf(
        "thikai cha",
        "thikai chha",
        "tik cha",
        "thik cha",
        "thik chha",
        "ठीक छ",
        "ठिक छ",
        "hunchha",
        "huncha",
        "hajur",
        "gara",
        "gar",
        "garnu",
        "ho",
        "yeah",
        "yes",
        "okay",
        "ok",
        "sure",
        "हो",
        "हुन्छ",
        "हजुर",
        "गर",
        "गर्नु",
        "अँ",
    )

    private val EXACT_SINGLE_CHAR_AFFIRMATIVES = setOf("a", "aa", "अ")

    private val NEGATIVE_PHRASES = listOf(
        "do not call",
        "dont call",
        "hoina",
        "haina",
        "nagara",
        "wrong",
        "cancel",
        "nope",
        "no",
        "होइन",
        "हैन",
        "नगर",
        "नाइ",
        "नाई",
    )

    private val STOP_PHRASES = listOf(
        "banda gara",
        "band gara",
        "बन्द गर",
        "chorda",
        "chhoda",
        "choda",
        "chhod",
        "roka",
        "rok",
        "stop",
        "रोक",
        "रोक्नुस्",
        "छोड",
    )

    private val REPEAT_HELP_PHRASES = listOf(
        "feri bhana",
        "pheri bhana",
        "bujhena",
        "bujhina",
        "bujena",
        "sikaideu",
        "sikaidinu",
        "sikaideuna",
        "sikau",
        "kasari",
        "repeat",
        "help",
        "again",
        "फेरि भन",
        "बुझिन",
        "बुझेन",
        "सिकाइदेउ",
        "सिकाइदेउन",
        "सिकाइदिनु",
        "कसरी",
    )

    private val GO_BACK_PHRASES = listOf(
        "pachadi",
        "pachhadi",
        "pachadi jau",
        "phirta",
        "firta",
        "go back",
        "back",
        "पछाडि",
        "फिर्ता",
    )

    private val WHATSAPP_KEYWORDS = listOf(
        "whatsapp",
        "whats app",
        "what's app",
        "watsapp",
        "whatsap",
        "व्हाट्सएप",
        "ह्वाट्सएप",
        "वाट्सएप",
    )

    private val CALL_KEYWORDS = listOf(
        "call",
        "phone",
        "ring",
        "dial",
        "video",
        "kal",
        "koll",
        "कल",
        "फोन",
        "भिडियो",
    )

    private val YOUTUBE_KEYWORDS = listOf(
        "youtube",
        "you tube",
        "utube",
        "yutube",
        "u tube",
        "युट्युब",
        "युटुब",
        "यूट्यूब",
    )

    // Strong media/devotional terms that imply YouTube even when noisy STT drops "youtube".
    private val IMPLIED_YOUTUBE_TOPICS = setOf(
        "bhajan", "bhojan", "bajan", "bhajans", "bhajn", "bhajen", "भजन",
        "aarti", "arti", "आरती",
        "chalisa", "chalis", "चालीसा",
        "geet", "git", "गीत", "गित",
        "gana", "गाना",
        "dohori", "dohor", "दोहोरी",
        "pravachan", "pravchan", "प्रवचन",
        "katha", "कथा",
        "mantra", "mantar", "मन्त्र",
        "ramayan", "रामायण",
        "mahabharat", "महाभारत",
        "song", "music",
    )

    private val MEDIA_ACTION_HINTS = setOf(
        "search", "sarch", "serch", "srch", "sar", "khoj", "khojna", "khojdeu",
        "play", "open", "watch", "listen", "show",
        "laga", "lagau", "lagai", "lagauna", "lagaideu", "lagaideuna", "lagaaideu", "lagaidinu",
        "baja", "bajau", "bajai", "bajauna", "bajaideu", "bajaideuna",
        "khol", "khola", "kholna", "kholdeu", "kholdeuna",
        "her", "hera", "herna", "herdeu", "sun", "suna", "sunna", "sunideu",
        "sika", "sikau", "sikauna", "sikaideu", "sikaideuna", "sikha", "sikhai", "sikhade", "sikhao", "sikhaide",
        "garna", "gara", "gar", "karne", "karna", "gardeuna", "gardeu",
        "सिका", "सिकाउ", "सिकाउन", "सिकाइदेउ", "सिकाइदेउन", "लगा", "लगाउन", "लगाइदेउ", "लगाइदेउन",
        "बजा", "बजाउन", "बजाइदेउ", "खोल", "खोज", "सर्च", "प्ले",
    )

    private val CONTACT_CLAUSE_TERMINATORS = setOf(
        "lai", "लाई",
        "call", "kal", "koll", "phone", "ring", "dial", "video", "voice",
        "कल", "फोन", "भिडियो",
        "gar", "gara", "garna", "garne", "gardeu", "gardeuna", "garideu", "garideuna",
        "gardinus", "garidinus", "garidinu", "garnus", "garnuhos", "garnu", "hanideu", "handeu", "hannus",
        "गर्न", "गर", "गर्नु", "गर्नुस्", "गर्नुहोस्", "गरिदेउ", "गरिदेउन", "गर्देउ", "गर्देउन", "गर्दिनुस्", "गर्दिनु",
        "sika", "sikau", "sikauna", "sikaideu", "sikaideuna", "sikaidinu", "sikaidinus",
        "sikha", "sikhai", "sikhade", "sikhao", "karna", "karne",
        "सिकाउ", "सिकाउन", "सिकाइदेउ", "सिकाइदेउन", "सिकाइदिनु", "सिकाइदिनुस्",
        "whatsapp", "whats", "app", "watsapp", "whatsap",
        "व्हाट्सएप", "ह्वाट्सएप", "वाट्सएप", "व्हाट्सएपमा", "ह्वाट्सएपमा", "वाट्सएपमा",
        "ma", "mah", "mein", "me", "मा",
    )

    private val STOP_WORDS_FOR_CONTACT = setOf(
        "babu", "baabu", "sathi", "saathi", "hey", "hello", "hi", "ae", "oye", "sunnus", "sunna", "suna",
        "mero", "merai", "mera", "mere", "malai", "hamro", "hami", "hamilai", "maine", "mujhe", "hum", "ham",
        "tapai", "timi", "ekchoti", "ali", "ani", "pani", "aur",
        "nati", "natini", "chora", "chhoro", "chhori", "chori", "bhai", "bahini",
        "daju", "dai", "didi", "aama", "ama", "buba", "buwa", "ba", "baje", "bajai",
        "kaka", "kaki", "mama", "maiju", "sriman", "srimati", "budha", "budhi",
        "grandson", "granddaughter", "son", "daughter", "husband", "wife",
        "mother", "father", "mom", "dad", "brother", "sister", "uncle", "aunt",
        "cousin", "friend", "my", "please", "plz", "kripaya", "can", "could", "would",
        "want", "need", "like", "to", "you", "on", "in", "via", "using", "the",
        "older", "younger", "law",
        "ma", "mah", "mein", "me", "lai", "le", "ko", "ki", "ka", "ne", "ni", "na", "ta", "chai", "chha", "cha", "xa", "xha",
        "whatsapp", "whats", "app", "watsapp", "whatsap",
        "call", "video", "voice", "phone", "ring", "dial", "contact", "kal", "koll",
        "garna", "gara", "gar", "garne", "gardeu", "gardeuna", "garideu", "garideuna",
        "gardinus", "garidinus", "garidinu", "garnus", "garnuhos", "hanideu", "handeu", "hannus",
        "karna", "karne", "karo",
        "sikaideu", "sikaideuna", "sikaidinu", "sikaidinus", "sikau", "sikauna", "sika",
        "sikhai", "sikha", "sikhade", "sikhao", "bata", "batao", "bataideu",
        "lagi", "laga", "bhan", "bhana", "bhannus", "bhanideu", "deu", "deuna", "dinu", "dinus",
        "huncha", "hunchha", "ho", "hajur", "garnu",
        "बाबु", "साथी", "मेरो", "मलाई", "हाम्रो", "हामीलाई", "एकचोटि", "अलि", "कृपया", "अनि", "पनि",
        "नाति", "नातिनी", "छोरा", "छोरी", "बुहारी", "भाइ", "बहिनी", "दाजु", "दाइ", "दिदी", "आमा", "बुबा", "बुवा",
        "लाई", "मा", "ले", "को", "कि", "का", "न", "त", "चाहिँ",
        "व्हाट्सएप", "ह्वाट्सएप", "वाट्सएप",
        "व्हाट्सएपमा", "ह्वाट्सएपमा", "वाट्सएपमा",
        "कल", "फोन", "भिडियो",
        "गर्न", "गर", "गर्नु", "गर्नुस्", "गर्नुहोस्", "गरिदेउ", "गरिदेउन", "गर्देउ", "गर्देउन", "गर्दिनुस्", "गर्दिनु",
        "सिकाइदेउ", "सिकाइदेउन", "सिकाइदिनु", "सिकाइदिनुस्", "सिकाउ", "सिकाउन",
        "देउ", "देउन", "दिनु", "दिनुस्", "भन", "भन्नुस्", "भनिदेउ", "हजुर", "हुन्छ", "हो", "छ", "सुन्नुस्",
    )

    private val FILLER_WORDS_FOR_YOUTUBE = setOf(
        "babu", "baabu", "sathi", "saathi", "hey", "hello", "hi", "ae", "oye", "sunnus",
        "malai", "mero", "mera", "mere", "maine", "mujhe", "hum", "ham", "hamro", "hamilai",
        "ma", "mah", "mein", "me", "ko", "ki", "ka", "lai", "ne", "ni", "se", "na", "ta", "chai",
        "ekchoti", "ali", "ani", "aur", "pani", "please", "plz", "kripaya", "hajur", "ho",
        "youtube", "you", "tube", "utube", "yutube", "youtubema",
        "on", "in", "from", "the", "a", "an", "play", "open", "search", "sarch", "serch", "srch", "sar", "find",
        "watch", "show", "listen", "to", "for", "put",
        "lagauna", "lagaideu", "lagaideuna", "lagaaideu", "lagaidinu", "lagaidinus", "lagau", "lagai", "laga", "lagane", "lagaa",
        "bajau", "bajaideu", "bajaideuna", "bajaidinu", "bajaidinus", "bajauna", "baja", "bajai",
        "khol", "khola", "kholdeu", "kholdeuna", "kholidinu", "kholidinus", "kholna",
        "her", "hera", "herne", "herna", "herdeu", "herdeuna", "heridinu", "heridinus",
        "sun", "suna", "sunna", "sunne", "sunideu", "sundeuna", "sunidinu", "sunidinus",
        "sikaideu", "sikaideuna", "sikaidinu", "sikaidinus", "sikau", "sikauna", "sika",
        "sikhai", "sikha", "sikhade", "sikhao", "sikhaide", "bata", "batao", "bataideu",
        "khoj", "khojdeu", "khojdeuna", "khojna", "khojidinu",
        "garna", "gara", "gar", "garne", "gardeu", "gardeuna", "garideu", "garideuna",
        "gardinus", "garidinu", "garnus", "garnuhos", "karna", "karne", "karo",
        "deu", "deuna", "dinu", "dinus",
        "bhan", "bhana", "bhanideu", "bhannus", "chala", "chalau", "chalaideu", "chalaideuna", "chalauna",
        "बाबु", "साथी", "मलाई", "मेरो", "हाम्रो", "हामीलाई", "एकचोटि", "अलि", "कृपया", "न", "त", "चाहिँ",
        "युट्युब", "युटुब", "यूट्यूब", "युट्युबमा", "युटुबमा", "यूट्यूबमा",
        "मा", "लाई", "ले", "को",
        "लगाउन", "लगाइदेउ", "लगाइदेउन", "लगाइदिनु", "लगाइदिनुस्", "लगाउ", "लगाइ", "लगा",
        "बजाउन", "बजाउ", "बजाइदेउ", "बजाइदेउन", "बजाइदिनु", "बजाइ",
        "खोल", "खोल्देउ", "खोल्देउन", "खोलिदेउ", "खोल्न", "हेर्न", "हेर", "हेर्देउ", "हेर्देउन",
        "सुन्न", "सुन", "सुनिदेउ", "सुन्देउन", "चलाउ", "चलाउन", "चलाइदेउ", "चलाइदेउन",
        "सिकाइदेउ", "सिकाइदेउन", "सिकाइदिनु", "सिकाइदिनुस्", "सिकाउ", "सिकाउन",
        "खोज", "खोज्देउ", "खोज्न", "गर्न", "गर", "गर्देउ", "गर्देउन", "गरिदेउ", "गरिदेउन", "गर्दिनुस्", "गर्नुस्",
        "देउ", "देउन", "दिनु", "दिनुस्", "प्ले", "सर्च",
    )

    private val ATTACHED_VERB_PATTERNS = listOf(
        Regex("(.*?)(?:call|kal|phone)(?:gar|gardeu|gardeuna|gara|garna).*", RegexOption.IGNORE_CASE),
        Regex("(.*?)(?:lagaideuna|lagaideu|lagaaideu|bajaideuna|bajaideu|kholdeuna|kholdeu|sikaideuna|sikaideu|gardeuna|garideuna|gardeu|deuna)$", RegexOption.IGNORE_CASE),
    )

    private val NEPALI_POSTPOSITION_SUFFIXES = listOf("लाई", "मा", "ले", "को")
    private val ROMAN_LAI_PATTERN = Regex("([\\p{L}]{2,})lai$", RegexOption.IGNORE_CASE)
    private val ROMAN_MA_PATTERN = Regex("([\\p{L}]{2,})ma$", RegexOption.IGNORE_CASE)

    fun normalize(text: String): String = text
        .lowercase(Locale.ROOT)
        .replace(punctuation, " ")
        .replace(multipleSpaces, " ")
        .trim()

    fun containsWakeWord(transcript: String): Boolean {
        val norm = normalize(transcript)
        if (norm.isEmpty()) return false
        return WAKE_PHRASES.any { norm.containsPhrase(it) }
    }

    fun stripWakeWord(transcript: String): String {
        val trimmed = transcript.trim()
        val norm = normalize(trimmed)
        if (norm.isEmpty()) return ""

        var bestIndex = -1
        var bestLength = 0
        for (wake in WAKE_PHRASES) {
            val padded = " $norm "
            val target = " $wake "
            val idx = padded.indexOf(target)
            if (idx >= 0 && wake.length > bestLength) {
                bestIndex = idx
                bestLength = wake.length
            }
        }
        if (bestIndex < 0) return norm
        return norm.substring((bestIndex + bestLength).coerceAtMost(norm.length)).trim()
    }

    fun classifyPhrase(transcript: String, logResult: Boolean = true): NepaliPhraseType {
        val norm = normalize(transcript)
        if (norm.isEmpty()) return NepaliPhraseType.NONE

        val type = when {
            STOP_PHRASES.any { norm.containsPhrase(it) } -> NepaliPhraseType.STOP
            NEGATIVE_PHRASES.any { norm.containsPhrase(it) } -> NepaliPhraseType.NEGATIVE
            GO_BACK_PHRASES.any { norm.containsPhrase(it) } -> NepaliPhraseType.GO_BACK
            REPEAT_HELP_PHRASES.any { norm.containsPhrase(it) } -> NepaliPhraseType.REPEAT_HELP
            norm in EXACT_SINGLE_CHAR_AFFIRMATIVES ||
                AFFIRMATIVE_PHRASES.any { norm.containsPhrase(it) } -> NepaliPhraseType.AFFIRMATIVE
            WAKE_PHRASES.any { norm.containsPhrase(it) } -> NepaliPhraseType.WAKE_WORD
            else -> NepaliPhraseType.NONE
        }

        if (logResult && type != NepaliPhraseType.NONE) {
            safeLog("phrase=$type raw='$transcript' norm='$norm'")
        }
        return type
    }

    fun classifyAlternatives(alternatives: List<String>): NepaliPhraseType {
        val types = alternatives.map { classifyPhrase(it, logResult = false) }
        return types.firstOrNull {
            it == NepaliPhraseType.NEGATIVE || it == NepaliPhraseType.STOP
        } ?: types.firstOrNull { it != NepaliPhraseType.NONE }
            ?: NepaliPhraseType.NONE
    }

    fun parseIntent(transcript: String): ParsedVoiceIntent {
        val norm = normalize(transcript)
        val withoutWake = stripWakeWord(transcript)
        if (withoutWake.isEmpty()) {
            return ParsedVoiceIntent(type = VoiceIntentType.UNKNOWN, rawTranscript = transcript)
        }

        val tokens = withoutWake.split(' ').filter { it.isNotBlank() }
        val relation = FamilyRelationParser.findInTranscript(withoutWake)
        val hasWhatsApp = WHATSAPP_KEYWORDS.any { norm.contains(it) }
        val hasYouTube = YOUTUBE_KEYWORDS.any { norm.contains(it) }
        val hasCall = CALL_KEYWORDS.any { norm.containsPhrase(it) || norm.contains(it) }
        val hasImpliedYouTube = tokens.any { it in IMPLIED_YOUTUBE_TOPICS } &&
            tokens.any { it in MEDIA_ACTION_HINTS }

        if (hasYouTube || hasImpliedYouTube) {
            val rawQuery = extractYouTubeQuery(withoutWake)
            val englishQuery = EnglishSearchNormalizer.toEnglishQuery(rawQuery).ifBlank { "bhajan" }
            val result = ParsedVoiceIntent(
                type = VoiceIntentType.YOUTUBE_SEARCH_PLAY,
                query = englishQuery,
                speakNe = "YouTube ma $englishQuery lagaune ho?",
                confidence = if (hasYouTube && rawQuery.isNotBlank()) 0.94f else 0.84f,
                source = "local",
                rawTranscript = transcript,
            )
            safeLog("intent=${result.type} query='${result.query}' conf=${result.confidence} raw='$transcript'")
            return result
        }

        if (hasWhatsApp || (hasCall && tokens.size >= 2)) {
            val rawContact = extractWhatsAppContact(withoutWake)
            val englishContact = EnglishSearchNormalizer.toEnglishContact(rawContact)
            if (englishContact.isNotBlank()) {
                val result = ParsedVoiceIntent(
                    type = VoiceIntentType.WHATSAPP_CALL,
                    targetContact = englishContact,
                    speakNe = "WhatsApp ma $englishContact lai call garne ho?",
                    confidence = if (hasWhatsApp) 0.94f else 0.80f,
                    source = "local",
                    rawTranscript = transcript,
                    relation = relation,
                )
                safeLog("intent=${result.type} target='${result.targetContact}' conf=${result.confidence} raw='$transcript'")
                return result
            }
            if (relation != null) {
                val result = ParsedVoiceIntent(
                    type = VoiceIntentType.WHATSAPP_CALL,
                    relation = relation,
                    confidence = if (hasWhatsApp) 0.94f else 0.80f,
                    source = "local",
                    rawTranscript = transcript,
                )
                safeLog("intent=${result.type} relation=${relation.name} missing_contact=true raw='$transcript'")
                return result
            }
        }

        return ParsedVoiceIntent(type = VoiceIntentType.UNKNOWN, rawTranscript = transcript)
    }

    fun extractContactNamePublic(transcript: String): String =
        EnglishSearchNormalizer.toEnglishContact(extractWhatsAppContact(stripWakeWord(transcript)))

    fun isRelationCorrectionPhrase(alternatives: List<String>): Boolean = alternatives.any { phrase ->
        val normalized = normalize(phrase)
        normalized.containsPhrase("yo hoina") ||
            normalized.containsPhrase("यो होइन") ||
            normalized.containsPhrase("wrong relation") ||
            normalized.containsPhrase("not my")
    }

    fun shouldUseLlmFallback(transcript: String, localIntent: ParsedVoiceIntent): Boolean {
        if (localIntent.type != VoiceIntentType.UNKNOWN) return false
        val cleaned = stripWakeWord(transcript)
        if (cleaned.length < 5) return false
        val words = cleaned.split(' ').filter { it.isNotBlank() }
        if (words.size < 2) return false
        return classifyPhrase(cleaned, logResult = false) == NepaliPhraseType.NONE
    }

    private fun extractWhatsAppContact(normalizedWithoutWake: String): String {
        val tokens = normalizedWithoutWake.split(' ').filter { it.isNotBlank() }
        val kept = mutableListOf<String>()
        for (rawToken in tokens) {
            if (rawToken in CONTACT_CLAUSE_TERMINATORS) {
                if (kept.isNotEmpty()) break
                continue
            }
            if (rawToken in STOP_WORDS_FOR_CONTACT) continue

            val hadLaiSuffix = rawToken.endsWith("लाई") ||
                (rawToken.length > 4 && rawToken.endsWith("lai"))
            val stripped = stripNepaliPostposition(stripAttachedVerb(rawToken), stripMa = false)
            if (stripped.isBlank() || stripped in STOP_WORDS_FOR_CONTACT || stripped in CONTACT_CLAUSE_TERMINATORS) {
                if (kept.isNotEmpty() && hadLaiSuffix) break
                continue
            }
            kept.add(stripped)
            if (hadLaiSuffix) break
        }
        return kept.joinToString(" ").trim()
    }

    private fun extractYouTubeQuery(normalizedWithoutWake: String): String {
        val tokens = normalizedWithoutWake.split(' ').filter { it.isNotBlank() }
        val kept = mutableListOf<String>()
        for (rawToken in tokens) {
            val cleanedToken = stripAttachedVerb(rawToken)
            if (cleanedToken.isBlank() || cleanedToken in FILLER_WORDS_FOR_YOUTUBE) continue
            val stripped = stripNepaliPostposition(cleanedToken, stripMa = true)
            if (stripped.isBlank() || stripped in FILLER_WORDS_FOR_YOUTUBE) continue
            if (stripped.length == 1 && stripped.all { it.code < 128 }) continue
            kept.add(stripped)
        }
        return kept.joinToString(" ").trim()
    }

    private fun stripAttachedVerb(token: String): String {
        for (pattern in ATTACHED_VERB_PATTERNS) {
            val match = pattern.matchEntire(token)
            if (match != null) {
                return match.groupValues[1].trim()
            }
        }
        return token
    }

    private fun stripNepaliPostposition(token: String, stripMa: Boolean): String {
        for (suffix in NEPALI_POSTPOSITION_SUFFIXES) {
            if (!stripMa && suffix == "मा") continue
            if (token.endsWith(suffix) && token.length > suffix.length + 1) {
                return token.removeSuffix(suffix)
            }
        }
        val laiMatch = ROMAN_LAI_PATTERN.matchEntire(token)
        if (laiMatch != null) {
            val stem = laiMatch.groupValues[1]
            if (stem !in STOP_WORDS_FOR_CONTACT) return stem
        }
        if (stripMa) {
            val maMatch = ROMAN_MA_PATTERN.matchEntire(token)
            if (maMatch != null && token.lowercase(Locale.ROOT) != "ama" && token.lowercase(Locale.ROOT) != "mama") {
                val stem = maMatch.groupValues[1]
                if (stem in YOUTUBE_KEYWORDS || stem in WHATSAPP_KEYWORDS) return ""
            }
        }
        return token
    }

    private fun String.containsPhrase(phrase: String): Boolean =
        " $this ".contains(" $phrase ")

    private fun safeLog(message: String) {
        try {
            Log.i(TAG, message)
        } catch (_: RuntimeException) {
            // Ignored in local JVM unit tests where android.util.Log is stubbed.
        }
    }
}
