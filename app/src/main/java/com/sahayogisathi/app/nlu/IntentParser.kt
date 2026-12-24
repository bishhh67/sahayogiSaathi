package com.sahayogisathi.app.nlu

import com.sahayogisathi.app.core.AppLog
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates local NLU ([RuleEngine]) and (from Phase 6) optional cloud fallback
 * ([GeminiFallbackClient]) when local confidence is low and the screen is non-sensitive.
 */
@Singleton
class IntentParser @Inject constructor(
    private val ruleEngine: RuleEngine,
) {
    /**
     * Parses [rawUtterance] using the offline rule engine first.
     * In Phase 6, [cloudFallback] will be invoked only if local confidence < threshold,
     * network is available, and `SensitiveScreenGuard` allows it.
     */
    suspend fun parse(
        rawUtterance: String,
        alternatives: List<String> = emptyList(),
        cloudFallback: (suspend (String) -> ParsedIntent?)? = null,
    ): ParsedIntent {
        var best = ruleEngine.evaluate(rawUtterance)
        if (best.risk == RiskLevel.CRITICAL) {
            AppLog.w(TAG, "Critical command blocked locally")
            return best
        }

        // Check STT alternatives if the primary hypothesis didn't match confidently.
        if (best.confidence < CONFIDENT_LOCAL_THRESHOLD && alternatives.isNotEmpty()) {
            for (alt in alternatives) {
                val candidate = ruleEngine.evaluate(alt)
                if (candidate.risk == RiskLevel.CRITICAL) return candidate
                if (candidate.confidence > best.confidence) {
                    best = candidate
                }
            }
        }

        if (best.confidence >= CONFIDENT_LOCAL_THRESHOLD && best.intent != IntentType.UNKNOWN) {
            AppLog.d(TAG, "Local RuleEngine matched intent=${best.intent} conf=${best.confidence}")
            return best
        }

        // Optional cloud fallback (Phase 6)
        if (cloudFallback != null) {
            val aiResult = runCatching { cloudFallback(rawUtterance) }.getOrNull()
            if (aiResult != null && aiResult.intent != IntentType.UNKNOWN) {
                return aiResult
            }
        }

        return best
    }

    fun parseConfirmation(rawUtterance: String): ConfirmationReply =
        ruleEngine.parseConfirmation(rawUtterance)

    companion object {
        private const val TAG = "IntentParser"
        const val CONFIDENT_LOCAL_THRESHOLD = 0.70
    }
}
