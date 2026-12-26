package com.example.sahayogi_sathi.voice

import kotlinx.coroutines.withTimeoutOrNull

enum class CorrectedSpeechIntent {
    CALL,
    YES,
    NO,
    CANCEL,
    UNKNOWN,
}

data class SpeechCorrection(
    val intent: CorrectedSpeechIntent,
    val correctedNameGuesses: List<String>,
    val confidence: Float,
    val relation: FamilyRelation? = null,
)

fun interface SpeechCorrectionClient {
    suspend fun correct(alternatives: List<String>): SpeechCorrection?
}

class SpeechCorrectionResolver(
    private val client: SpeechCorrectionClient,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    suspend fun resolve(alternatives: List<String>): SpeechCorrection? {
        val cleanedAlternatives = alternatives.map(String::trim).filter(String::isNotEmpty).distinct()
        if (cleanedAlternatives.isEmpty()) return null
        return withTimeoutOrNull(timeoutMs) {
            client.correct(cleanedAlternatives)
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 3_000L
    }
}
