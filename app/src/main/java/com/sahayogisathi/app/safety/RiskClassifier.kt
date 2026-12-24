package com.sahayogisathi.app.safety

import com.sahayogisathi.app.nlu.IntentType
import com.sahayogisathi.app.nlu.ParsedIntent
import com.sahayogisathi.app.nlu.RiskLevel
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Deterministic local risk classifier.
 *
 * CRITICAL SECURITY INVARIANT:
 * Never trusts `ParsedIntent.risk` supplied by any cloud model. Always recomputes the risk
 * tier locally from the intent type, target, textToType, and raw/normalized utterance.
 */
@Singleton
class RiskClassifier @Inject constructor() {

    fun classify(parsed: ParsedIntent): RiskLevel {
        val combinedText = listOfNotNull(
            parsed.rawUtterance,
            parsed.normalizedUtterance,
            parsed.target,
            parsed.secondaryTarget,
            parsed.textToType,
        ).joinToString(" ").lowercase()

        // 1. CRITICAL — hard-blocked in MVP regardless of what intent was proposed
        if (containsCriticalTerm(combinedText)) {
            return RiskLevel.CRITICAL
        }

        // 2. Intent-based local classification
        return when (parsed.intent) {
            IntentType.MAKE_CALL -> RiskLevel.HIGH

            IntentType.TYPE_TEXT,
            IntentType.TAP_ELEMENT,
            -> RiskLevel.MEDIUM

            IntentType.OPEN_APP -> {
                val target = parsed.target?.lowercase().orEmpty()
                when {
                    target in BLOCKED_APP_TARGETS -> RiskLevel.CRITICAL
                    target == "settings" -> RiskLevel.MEDIUM
                    else -> RiskLevel.LOW
                }
            }

            IntentType.GO_BACK,
            IntentType.GO_HOME,
            IntentType.SCROLL,
            IntentType.READ_SCREEN,
            IntentType.FIND_ELEMENT,
            -> RiskLevel.LOW

            IntentType.UNKNOWN -> {
                if (parsed.risk == RiskLevel.CRITICAL) RiskLevel.CRITICAL else RiskLevel.LOW
            }
        }
    }

    private fun containsCriticalTerm(text: String): Boolean {
        if (CRITICAL_TERMS.any { term -> Regex("\\b${Regex.escape(term)}\\b").containsMatchIn(text) }) {
            return true
        }
        return CRITICAL_SUBSTRINGS.any { text.contains(it) }
    }

    companion object {
        private val BLOCKED_APP_TARGETS = setOf(
            "esewa", "khalti", "imepay", "connectips", "fonepay", "bank", "banking", "wallet",
        )

        private val CRITICAL_TERMS = setOf(
            "esewa", "khalti", "imepay", "connectips", "fonepay",
            "bank", "banking", "payment", "pay", "transfer", "paisa",
            "otp", "pin", "mpin", "password", "cvv",
            "delete", "uninstall", "erase", "format", "reset",
        )

        private val CRITICAL_SUBSTRINGS = listOf(
            "send money",
            "money transfer",
            "bank transfer",
            "mobile banking",
            "factory reset",
            "इसेवा",
            "खल्ती",
            "बैंकिङ",
            "ओटीपी",
            "पासवर्ड",
            "भुक्तानी",
            "पैसा पठाउनु",
            "मेट्नुहोस्",
            "मेटाउनुहोस्",
            "अनइन्स्टल",
        )
    }
}
