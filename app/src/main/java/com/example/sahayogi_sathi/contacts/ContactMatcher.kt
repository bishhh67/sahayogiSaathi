package com.example.sahayogi_sathi.contacts

import java.text.Normalizer
import java.util.Locale

data class PhoneContact(
    val id: Long,
    val displayName: String,
    val phoneNumber: String,
    val phoneNumbers: List<String> = listOf(phoneNumber),
    val firstName: String = "",
    val middleName: String = "",
    val lastName: String = "",
    val nickname: String = "",
)

internal data class PreparedToken(
    val normalized: String,
    val phoneticKey: String,
    val soundex: String,
)

data class PreparedPhoneContact internal constructor(
    val contact: PhoneContact,
    internal val normalizedName: String,
    internal val tokens: List<String>,
    internal val firstNameTokens: List<PreparedToken>,
    internal val dictionaryTokens: List<PreparedToken>,
    internal val normalizedVariants: List<String>,
)

sealed interface ContactMatchResult {
    data object NoMatch : ContactMatchResult

    data class Unique(
        val contact: PhoneContact,
    ) : ContactMatchResult

    data class Multiple(
        val contacts: List<PhoneContact>,
        val totalCount: Int,
    ) : ContactMatchResult
}

sealed interface ContactResolutionState {
    data object Idle : ContactResolutionState
    data object Loading : ContactResolutionState

    data class Confirming(
        val contact: PhoneContact,
    ) : ContactResolutionState

    data class Choosing(
        val contacts: List<PhoneContact>,
        val totalCount: Int,
        val feedback: String? = null,
    ) : ContactResolutionState

    data class NoMatch(
        val spokenName: String,
    ) : ContactResolutionState

    data class Failed(
        val message: String,
    ) : ContactResolutionState
}

object ContactMatcher {

    fun match(
        spokenNames: List<String>,
        contacts: List<PhoneContact>,
    ): ContactMatchResult = matchPrepared(spokenNames, prepareContacts(contacts))

    fun prepareContacts(contacts: List<PhoneContact>): List<PreparedPhoneContact> =
        contacts.mapNotNull(::prepareContact)

    fun matchPrepared(
        spokenNames: List<String>,
        contacts: List<PreparedPhoneContact>,
    ): ContactMatchResult {
        val queries = spokenNames.map(::normalizeName).filter(String::isNotBlank).distinct()
        if (queries.isEmpty()) return ContactMatchResult.NoMatch

        val ranked = contacts.mapNotNull { prepared ->
            val score = queries.maxOf { scoreName(it, prepared) }
            if (score < MIN_MATCH_SCORE) null else RankedContact(prepared.contact, score)
        }
        if (ranked.isEmpty()) return ContactMatchResult.NoMatch

        val topScore = ranked.maxOf { it.score }
        val likely = ranked
            .filter { topScore - it.score <= AMBIGUITY_SCORE_GAP }
            .sortedWith(compareByDescending<RankedContact> { it.score }.thenBy { it.contact.displayName })
        return if (likely.size == 1) {
            ContactMatchResult.Unique(likely.single().contact)
        } else {
            ContactMatchResult.Multiple(
                contacts = likely.take(MAX_CHOICES).map { it.contact },
                totalCount = likely.size,
            )
        }
    }

    fun selectFromSpeech(
        alternatives: List<String>,
        choices: List<PhoneContact>,
    ): PhoneContact? {
        if (choices.isEmpty()) return null
        val resolutions = alternatives.flatMap { alternative ->
            val normalized = normalizeName(alternative)
            if (normalized.isBlank()) return@flatMap emptyList()

            val ordinal = ordinalChoice(normalized)
            if (ordinal != null) {
                val choice = choices.getOrNull(ordinal)
                return@flatMap choice?.let { listOf(it to ORDINAL_CHOICE_SCORE) }.orEmpty()
            }

            choices.mapNotNull { choice ->
                val prepared = prepareContact(choice) ?: return@mapNotNull null
                val score = scoreName(normalized, prepared)
                if (score >= MIN_MATCH_SCORE) choice to score else null
            }
        }
        val bestScore = resolutions.maxOfOrNull { it.second } ?: return null
        return resolutions
            .filter { bestScore - it.second <= AMBIGUITY_SCORE_GAP }
            .map { it.first }
            .distinctBy { it.id }
            .singleOrNull()
    }

    private fun scoreName(query: String, contact: PreparedPhoneContact): Int {
        val compactQuery = query.replace(" ", "")
        if (contact.normalizedVariants.any { it.replace(" ", "") == compactQuery }) {
            return EXACT_NAME_SCORE
        }

        val queryTokens = query.split(' ')
            .filter(String::isNotBlank)
            .map(::prepareToken)
        val contactDictionary = contact.dictionaryTokens
        if (queryTokens.isEmpty() || contactDictionary.isEmpty()) return 0

        val tokenScores = queryTokens.map { queryToken ->
            contactDictionary.maxOf { contactToken -> scoreToken(queryToken, contactToken) }
        }
        if (queryTokens.size == 1) {
            val score = tokenScores.single()
            return if (score == EXACT_TOKEN_SCORE) {
                PARTIAL_NAME_SCORE
            } else {
                score - SINGLE_TOKEN_MATCH_PENALTY
            }
        }

        val matchesVariantLength = contact.normalizedVariants.any { variant ->
            variant.split(' ').count(String::isNotBlank) == queryTokens.size
        }
        if (tokenScores.all { it == EXACT_TOKEN_SCORE }) {
            return if (matchesVariantLength) {
                ALL_TOKENS_SCORE
            } else {
                PARTIAL_FULL_NAME_SCORE
            }
        }

        val matchedTokens = tokenScores.count { it >= MIN_TOKEN_SCORE }
        val baseScore = if (matchedTokens > 0) {
            val weighted = (tokenScores.sum() / queryTokens.size) * matchedTokens / queryTokens.size
            if (matchesVariantLength) weighted else weighted - PARTIAL_FULL_NAME_PENALTY
        } else {
            0
        }

        val firstNameScore = contact.firstNameTokens.maxOfOrNull { firstToken ->
            scoreToken(queryTokens.first(), firstToken)
        } ?: 0
        val strongFirstNameFallback = if (firstNameScore >= STRONG_FIRST_NAME_THRESHOLD) {
            val weakSurnameBonus = (tokenScores.drop(1).maxOrNull() ?: 0) / 10
            STRONG_FIRST_NAME_FALLBACK_SCORE + weakSurnameBonus
        } else {
            0
        }

        return maxOf(baseScore, strongFirstNameFallback)
    }

    private fun scoreToken(query: PreparedToken, contactToken: PreparedToken): Int {
        if (query.normalized == contactToken.normalized) return EXACT_TOKEN_SCORE
        if (query.normalized.length < MIN_PHONETIC_TOKEN_LENGTH ||
            contactToken.normalized.length < MIN_PHONETIC_TOKEN_LENGTH
        ) {
            return 0
        }
        if (query.phoneticKey.length >= MIN_PHONETIC_TOKEN_LENGTH &&
            query.phoneticKey == contactToken.phoneticKey
        ) {
            return NEPALI_PHONETIC_MATCH_SCORE
        }

        val spellingScore = bestEditDistanceScore(query.normalized, contactToken.normalized, SPELLING_MATCH_SCORE)
        val phoneticSpellingScore = if (
            query.phoneticKey.length >= MIN_PHONETIC_TOKEN_LENGTH &&
            contactToken.phoneticKey.length >= MIN_PHONETIC_TOKEN_LENGTH
        ) {
            bestEditDistanceScore(query.phoneticKey, contactToken.phoneticKey, PHONETIC_SPELLING_MATCH_SCORE)
        } else {
            0
        }
        val phoneticSoundexScore = if (
            query.soundex.isNotEmpty() && query.soundex == contactToken.soundex
        ) {
            PHONETIC_MATCH_SCORE
        } else {
            0
        }
        return maxOf(spellingScore, phoneticSpellingScore, phoneticSoundexScore)
    }

    private fun bestEditDistanceScore(left: String, right: String, baseScore: Int): Int {
        val distance = editDistance(left, right)
        val allowedDistance = when (minOf(left.length, right.length)) {
            in 0..4 -> 1
            in 5..8 -> 2
            else -> 3
        }
        return if (distance in 1..allowedDistance) {
            baseScore - ((distance - 1) * SPELLING_DISTANCE_PENALTY)
        } else {
            0
        }
    }

    private fun normalizeName(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(DIACRITICS, "")
            .lowercase(Locale.ROOT)
            .replace(NON_NAME_CHARACTERS, " ")
            .trim()
            .replace(MULTIPLE_SPACES, " ")

    private fun prepareToken(token: String): PreparedToken {
        val phonetic = nepaliPhoneticKey(token)
        return PreparedToken(
            normalized = token,
            phoneticKey = phonetic,
            soundex = soundex(phonetic.ifEmpty { token }),
        )
    }

    private fun nepaliPhoneticKey(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(OU_OR_AU, "o")
            .replace(EXTRA_R_AFTER_VOWEL, "$1")
            .replace("sh", "s")
            .replace('v', 'b')
            .replace('t', 'd')

    private fun prepareContact(contact: PhoneContact): PreparedPhoneContact? {
        val normalizedDisplay = normalizeName(contact.displayName)
        val normalizedFirst = normalizeName(contact.firstName)
        val normalizedMiddle = normalizeName(contact.middleName)
        val normalizedLast = normalizeName(contact.lastName)
        val normalizedNickname = normalizeName(contact.nickname)

        val structuredFull = listOf(normalizedFirst, normalizedMiddle, normalizedLast)
            .filter(String::isNotBlank)
            .joinToString(" ")
        val firstLast = listOf(normalizedFirst, normalizedLast)
            .filter(String::isNotBlank)
            .joinToString(" ")

        val variants = listOf(normalizedDisplay, structuredFull, firstLast, normalizedNickname)
            .filter(String::isNotBlank)
            .distinct()
        val primaryName = variants.firstOrNull() ?: return null

        val displayTokens = primaryName.split(' ').filter(String::isNotBlank)
        val dictionaryTokens = variants
            .flatMap { it.split(' ') }
            .filter(String::isNotBlank)
            .distinct()
            .map(::prepareToken)

        val firstNameTokens = normalizedFirst
            .split(' ')
            .filter(String::isNotBlank)
            .ifEmpty { listOfNotNull(displayTokens.firstOrNull()) }
            .map(::prepareToken)

        return PreparedPhoneContact(
            contact = contact,
            normalizedName = primaryName,
            tokens = displayTokens,
            firstNameTokens = firstNameTokens,
            dictionaryTokens = dictionaryTokens,
            normalizedVariants = variants,
        )
    }

    private fun soundex(value: String): String {
        val letters = value.filter { it in 'a'..'z' }
        if (letters.isEmpty()) return ""

        val result = StringBuilder().append(letters.first().uppercaseChar())
        var previousCode = soundexCode(letters.first())
        for (letter in letters.drop(1)) {
            val code = soundexCode(letter)
            if (code != '0' && code != previousCode) result.append(code)
            if (letter !in SILENT_SOUNDEX_LETTERS) previousCode = code
            if (result.length == SOUNDEX_LENGTH) break
        }
        while (result.length < SOUNDEX_LENGTH) result.append('0')
        return result.toString()
    }

    private fun soundexCode(letter: Char): Char = when (letter) {
        'b', 'f', 'p', 'v' -> '1'
        'c', 'g', 'j', 'k', 'q', 's', 'x', 'z' -> '2'
        'd', 't' -> '3'
        'l' -> '4'
        'm', 'n' -> '5'
        'r' -> '6'
        else -> '0'
    }

    private fun editDistance(left: String, right: String): Int {
        var previous = IntArray(right.length + 1) { it }
        for (leftIndex in left.indices) {
            val current = IntArray(right.length + 1)
            current[0] = leftIndex + 1
            for (rightIndex in right.indices) {
                val substitutionCost = if (left[leftIndex] == right[rightIndex]) 0 else 1
                current[rightIndex + 1] = minOf(
                    current[rightIndex] + 1,
                    previous[rightIndex + 1] + 1,
                    previous[rightIndex] + substitutionCost,
                )
            }
            previous = current
        }
        return previous[right.length]
    }

    private fun ordinalChoice(value: String): Int? = when (value) {
        "first", "1", "one", "number one", "option one", "the first" -> 0
        "second", "2", "two", "number two", "option two", "the second" -> 1
        "third", "3", "three", "number three", "option three", "the third" -> 2
        else -> null
    }

    private data class RankedContact(
        val contact: PhoneContact,
        val score: Int,
    )

    private const val MAX_CHOICES = 3
    private const val MIN_MATCH_SCORE = 70
    private const val AMBIGUITY_SCORE_GAP = 8
    private const val MIN_PHONETIC_TOKEN_LENGTH = 3
    private const val SOUNDEX_LENGTH = 4
    private const val EXACT_NAME_SCORE = 100
    private const val ALL_TOKENS_SCORE = 96
    private const val PARTIAL_NAME_SCORE = 78
    private const val SINGLE_TOKEN_MATCH_PENALTY = 12
    private const val PARTIAL_FULL_NAME_SCORE = 84
    private const val PARTIAL_FULL_NAME_PENALTY = 12
    private const val STRONG_FIRST_NAME_THRESHOLD = 88
    private const val STRONG_FIRST_NAME_FALLBACK_SCORE = 70
    private const val EXACT_TOKEN_SCORE = 100
    private const val PHONETIC_MATCH_SCORE = 84
    private const val NEPALI_PHONETIC_MATCH_SCORE = 90
    private const val SPELLING_MATCH_SCORE = 88
    private const val PHONETIC_SPELLING_MATCH_SCORE = 86
    private const val SPELLING_DISTANCE_PENALTY = 8
    private const val MIN_TOKEN_SCORE = 70
    private const val ORDINAL_CHOICE_SCORE = 120
    private val DIACRITICS = Regex("\\p{M}+")
    private val NON_NAME_CHARACTERS = Regex("[^\\p{L}\\p{N}]+")
    private val MULTIPLE_SPACES = Regex("\\s+")
    private val OU_OR_AU = Regex("ou|au")
    private val EXTRA_R_AFTER_VOWEL = Regex("([aeiou])r")
    private val SILENT_SOUNDEX_LETTERS = setOf('h', 'w')
}
