package com.sahayogisathi.app.safety

import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.screen.ScreenSnapshot
import javax.inject.Inject
import javax.inject.Singleton

data class SensitiveScreenResult(
    val isSensitive: Boolean,
    val reason: String? = null,
    val nepaliWarning: NepaliPhrase = DEFAULT_WARNING,
) {
    companion object {
        val DEFAULT_WARNING = NepaliPhrase(
            devanagari = "यो गोप्य वा बैंकिङ स्क्रिन हो। तपाईंको सुरक्षाको लागि म यहाँ काम गर्न सक्दिनँ।",
            roman = "Yo gopya wa banking screen ho. Tapaiko surakshako lagi ma yaha kaam garna sakdina.",
        )
        val SAFE = SensitiveScreenResult(isSensitive = false, nepaliWarning = DEFAULT_WARNING)
    }
}

/**
 * Inspects a [ScreenSnapshot] before any cloud request or automated action.
 *
 * Checks:
 * 1. Foreground package against Nepali financial/banking/wallet and system credential packages.
 * 2. Any node with `isPassword == true`.
 * 3. Visible text / content descriptions for OTP, PIN, MPIN, Password, CVV, Payment, Transfer.
 *
 * When sensitive: blocks cloud AI, blocks automated actions, and avoids logging screen text.
 */
@Singleton
class SensitiveScreenGuard @Inject constructor() {

    fun inspect(snapshot: ScreenSnapshot): SensitiveScreenResult {
        val pkg = snapshot.packageName.trim().lowercase()

        // 1. Package-level blocklist
        if (pkg.isNotEmpty()) {
            if (pkg in SENSITIVE_PACKAGES || SENSITIVE_PACKAGE_SUBSTRINGS.any { pkg.contains(it) }) {
                return SensitiveScreenResult(
                    isSensitive = true,
                    reason = "sensitive_package",
                )
            }
        }

        // 2. Password input field check
        if (snapshot.nodes.any { it.isPassword }) {
            return SensitiveScreenResult(
                isSensitive = true,
                reason = "password_field",
            )
        }

        // 3. Sensitive label / dialog text check
        for (node in snapshot.nodes) {
            val label = node.primaryLabel.lowercase()
            if (label.isEmpty()) continue
            if (SENSITIVE_PHRASES.any { label.contains(it) }) {
                return SensitiveScreenResult(
                    isSensitive = true,
                    reason = "sensitive_text",
                )
            }
            if (SENSITIVE_EXACT_WORDS.any { word ->
                    Regex("\\b${Regex.escape(word)}\\b").containsMatchIn(label)
                }
            ) {
                return SensitiveScreenResult(
                    isSensitive = true,
                    reason = "sensitive_keyword",
                )
            }
        }

        return SensitiveScreenResult.SAFE
    }

    fun isSafeForCloud(snapshot: ScreenSnapshot): Boolean = !inspect(snapshot).isSensitive

    companion object {
        private val SENSITIVE_PACKAGES = setOf(
            "com.f1soft.esewa",
            "com.khalti",
            "com.swifttechnology.imepay",
            "com.nchl.connectips",
            "com.fonepay.android",
            "com.prabhu.prabhupay",
            "com.nicasiabank.mobank",
            "com.nabilbank.nbank",
            "com.globalime.smart",
            "com.google.android.apps.walletnfcrel",
            "com.android.vending.billing",
            "com.android.systemui.keyguard",
        )

        private val SENSITIVE_PACKAGE_SUBSTRINGS = listOf(
            "esewa",
            "khalti",
            "imepay",
            "connectips",
            "fonepay",
            "mobank",
            "mbank",
            "banking",
            "bank.",
            ".bank",
            "wallet",
            "payment",
            "authenticator",
            "passwordmanager",
            "keyguard",
        )

        private val SENSITIVE_EXACT_WORDS = setOf(
            "otp",
            "pin",
            "mpin",
            "cvv",
            "cvc",
            "password",
            "passcode",
            "tpin",
            "esewa",
            "khalti",
            "fonepay",
            "connectips",
        )

        private val SENSITIVE_PHRASES = listOf(
            "enter pin",
            "enter otp",
            "verification code",
            "one time password",
            "confirm payment",
            "send money",
            "fund transfer",
            "bank transfer",
            "transaction pin",
            "mobile banking",
            "credit card",
            "debit card",
            "ओटीपी",
            "पासवर्ड",
            "पिन नम्बर",
            "भुक्तानी",
            "पैसा पठाउनु",
        )
    }
}
