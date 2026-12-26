package com.example.sahayogi_sathi.voice

import java.util.Locale

/**
 * Normalizes extracted voice queries and contact names into clean, short English/ASCII text
 * suitable for typing into Android search bars (YouTube / WhatsApp).
 *
 * Also repairs common noisy Nepali/Hindi speech-to-text misrecognitions
 * (e.g., "bhojan" -> "bhajan", "भजन" -> "bhajan", "केभिन" -> "Kevin").
 */
object EnglishSearchNormalizer {

    private val DEVANAGARI_WORD_MAP = mapOf(
        "भजन" to "bhajan",
        "भजनहरू" to "bhajan",
        "गीत" to "geet",
        "गित" to "geet",
        "गाना" to "gana",
        "नेपाली" to "nepali",
        "हिन्दी" to "hindi",
        "आरती" to "aarti",
        "शिव" to "shiva",
        "महादेव" to "mahadev",
        "कृष्ण" to "krishna",
        "गणेश" to "ganesh",
        "हनुमान" to "hanuman",
        "चालीसा" to "chalisa",
        "प्रवचन" to "pravachan",
        "कथा" to "katha",
        "लोक" to "lok",
        "दोहोरी" to "dohori",
        "समाचार" to "news",
        "मन्त्र" to "mantra",
        "मन्तर" to "mantra",
        "रामायण" to "ramayan",
        "महाभारत" to "mahabharat",
        "पुराण" to "puran",
        "धुन" to "dhun",
        "गायत्री" to "gayatri",
        "दुर्गा" to "durga",
        "राम" to "ram",
        "केभिन" to "kevin",
        "केबिन" to "kevin",
        "रोहन" to "rohan",
        "अर्जुन" to "arjun",
        "सीता" to "sita",
        "गीता" to "gita",
        "माया" to "maya",
        "मञ्जिल" to "manjil",
        "मनजिल" to "manjil",
    )

    private val PHONETIC_QUERY_CORRECTIONS = mapOf(
        "bhojan" to "bhajan",
        "bhajans" to "bhajan",
        "bajan" to "bhajan",
        "bhajn" to "bhajan",
        "bhajen" to "bhajan",
        "bhajanam" to "bhajan",
        "bajhan" to "bhajan",
        "bhajon" to "bhajan",
        "arti" to "aarti",
        "aartee" to "aarti",
        "git" to "geet",
        "geeth" to "geet",
        "dohor" to "dohori",
        "duhori" to "dohori",
        "pravchan" to "pravachan",
        "chalis" to "chalisa",
        "chalisha" to "chalisa",
        "mantar" to "mantra",
    )

    private val PHONETIC_CONTACT_CORRECTIONS = mapOf(
        "kebin" to "Kevin",
        "kavin" to "Kevin",
        "keven" to "Kevin",
        "kevin" to "Kevin",
        "kabin" to "Kevin",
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

    private val INDEPENDENT_VOWELS = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee",
        'उ' to "u", 'ऊ' to "oo", 'ऋ' to "ri",
        'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au",
    )

    private val MATRAS = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i",
        'ु' to "u", 'ू' to "u", 'ृ' to "ri",
        'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au",
    )

    private const val VIRAMA = '्'
    private val ANUSVARA_CHARS = setOf('ं', 'ँ')
    private val MAX_WORDS = 3

    fun toEnglishQuery(raw: String): String {
        val tokens = raw.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .mapNotNull { token ->
                val cleaned = token.trim('.', ',', '!', '?', '"', '\'', ':', ';')
                if (cleaned.isEmpty()) return@mapNotNull null
                val mapped = DEVANAGARI_WORD_MAP[cleaned]
                    ?: transliterateIfDevanagari(cleaned)
                val lower = mapped.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
                if (lower.isEmpty()) return@mapNotNull null
                PHONETIC_QUERY_CORRECTIONS[lower] ?: lower
            }
            .distinct()
            .take(MAX_WORDS)
        return tokens.joinToString(" ").trim()
    }

    fun toEnglishContact(raw: String): String {
        val tokens = raw.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .mapNotNull { token ->
                val cleaned = token.trim('.', ',', '!', '?', '"', '\'', ':', ';')
                if (cleaned.isEmpty()) return@mapNotNull null
                val mapped = DEVANAGARI_WORD_MAP[cleaned]
                    ?: transliterateIfDevanagari(cleaned)
                val ascii = mapped.replace(Regex("[^A-Za-z0-9]"), "")
                if (ascii.isEmpty()) return@mapNotNull null
                val lower = ascii.lowercase(Locale.ROOT)
                PHONETIC_CONTACT_CORRECTIONS[lower]
                    ?: lower.replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
            .take(MAX_WORDS)
        return tokens.joinToString(" ").trim()
    }

    internal fun transliterateIfDevanagari(input: String): String {
        if (input.none { it in '\u0900'..'\u097F' }) return input
        val sb = StringBuilder()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                ch in CONSONANTS -> {
                    sb.append(CONSONANTS[ch])
                    val next = input.getOrNull(i + 1)
                    if (next == VIRAMA) {
                        i++ // suppress inherent 'a'
                    } else if (next != null && next in MATRAS) {
                        sb.append(MATRAS[next])
                        i++
                    } else if (next != null && (next in CONSONANTS || next in ANUSVARA_CHARS)) {
                        sb.append('a')
                    }
                }
                ch in INDEPENDENT_VOWELS -> sb.append(INDEPENDENT_VOWELS[ch])
                ch in MATRAS -> sb.append(MATRAS[ch])
                ch in ANUSVARA_CHARS -> sb.append('n')
                ch.isLetterOrDigit() && ch.code < 128 -> sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }
}
