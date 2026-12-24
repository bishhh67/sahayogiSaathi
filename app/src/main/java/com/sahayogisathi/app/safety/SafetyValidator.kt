package com.sahayogisathi.app.safety

import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.core.NepaliPrompts
import com.sahayogisathi.app.nlu.IntentType
import com.sahayogisathi.app.nlu.ParsedIntent
import com.sahayogisathi.app.nlu.RiskLevel
import com.sahayogisathi.app.screen.ScreenSnapshot
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A safety-approved action that can ONLY be constructed by [SafetyValidator].
 * Execution layers accept [ValidatedAction] rather than raw [ParsedIntent] or AI responses,
 * guaranteeing at compile time that unvalidated AI output can never trigger an Android action.
 */
class ValidatedAction internal constructor(
    val intent: IntentType,
    val target: String?,
    val secondaryTarget: String?,
    val direction: com.sahayogisathi.app.nlu.ScrollDirection?,
    val textToType: String?,
    val risk: RiskLevel,
    val requiresConfirmation: Boolean,
    val nepaliResponse: NepaliPhrase,
    val parsed: ParsedIntent,
)

sealed interface ValidationOutcome {
    data class Approved(val action: ValidatedAction) : ValidationOutcome
    data class NeedsClarification(val prompt: NepaliPhrase, val reason: String) : ValidationOutcome
    data class Blocked(val prompt: NepaliPhrase, val reason: String) : ValidationOutcome
}

/**
 * Central safety gate enforcing:
 * 1. Strict intent allowlist.
 * 2. Confidence threshold (>= 0.65).
 * 3. Local [RiskClassifier] override (AI risk is NEVER trusted).
 * 4. Target validation (approved apps, non-empty call/type targets).
 * 5. [SensitiveScreenGuard] check on the live screen.
 * 6. Risk-based confirmation policy (MEDIUM & HIGH always require confirmation).
 */
@Singleton
class SafetyValidator @Inject constructor(
    private val riskClassifier: RiskClassifier,
    private val sensitiveScreenGuard: SensitiveScreenGuard,
) {
    fun validate(
        parsed: ParsedIntent,
        currentScreen: ScreenSnapshot? = null,
    ): ValidationOutcome {
        // 1. Always recompute risk locally — never trust AI-supplied risk
        val localRisk = riskClassifier.classify(parsed)
        if (localRisk == RiskLevel.CRITICAL) {
            AppLog.w(TAG, "Blocked CRITICAL action (intent=${parsed.intent})")
            return ValidationOutcome.Blocked(
                prompt = CRITICAL_BLOCK_PROMPT,
                reason = "critical_risk",
            )
        }

        // 2. Sensitive screen check (if a live screen snapshot is present)
        if (currentScreen != null) {
            val screenCheck = sensitiveScreenGuard.inspect(currentScreen)
            if (screenCheck.isSensitive) {
                // Allow only GO_BACK and GO_HOME so the elderly user can safely leave a sensitive screen!
                if (parsed.intent != IntentType.GO_BACK && parsed.intent != IntentType.GO_HOME) {
                    AppLog.w(TAG, "Blocked action on sensitive screen: reason=${screenCheck.reason}")
                    return ValidationOutcome.Blocked(
                        prompt = screenCheck.nepaliWarning,
                        reason = "sensitive_screen:${screenCheck.reason}",
                    )
                }
            }
        }

        // 3. Reject UNKNOWN intents
        if (parsed.intent == IntentType.UNKNOWN) {
            return ValidationOutcome.NeedsClarification(
                prompt = parsed.clarificationQuestion ?: NepaliPrompts.DID_NOT_UNDERSTAND,
                reason = "unknown_intent",
            )
        }

        // 4. Confidence threshold
        if (parsed.confidence.isNaN() || parsed.confidence < MIN_CONFIDENCE) {
            return ValidationOutcome.NeedsClarification(
                prompt = parsed.clarificationQuestion ?: NepaliPrompts.DID_NOT_UNDERSTAND,
                reason = "low_confidence:${parsed.confidence}",
            )
        }

        // 5. Target validation per intent
        when (parsed.intent) {
            IntentType.OPEN_APP -> {
                val app = parsed.target?.lowercase()?.trim()
                if (app.isNullOrEmpty() || app !in APPROVED_APPS) {
                    return ValidationOutcome.Blocked(
                        prompt = NepaliPhrase(
                            devanagari = "यो एप खोल्ने अनुमति अहिले राखिएको छैन।",
                            roman = "Yo app kholne anumati ahile rakhieko chhaina.",
                        ),
                        reason = "unapproved_app:$app",
                    )
                }
            }
            IntentType.MAKE_CALL -> {
                if (parsed.secondaryTarget.isNullOrBlank()) {
                    return ValidationOutcome.NeedsClarification(
                        prompt = parsed.clarificationQuestion ?: NepaliPhrase(
                            devanagari = "कसलाई फोन गर्ने हो? कृपया नाम भन्नुहोस्।",
                            roman = "Kaslai phone garne ho? Kripaya naam bhannuhos.",
                        ),
                        reason = "missing_call_target",
                    )
                }
            }
            IntentType.TYPE_TEXT -> {
                if (parsed.textToType.isNullOrBlank()) {
                    return ValidationOutcome.NeedsClarification(
                        prompt = NepaliPhrase(
                            devanagari = "के लेख्ने हो? कृपया फेरि भन्नुहोस्।",
                            roman = "Ke lekhne ho? Kripaya pheri bhannuhos.",
                        ),
                        reason = "missing_text_to_type",
                    )
                }
            }
            IntentType.TAP_ELEMENT,
            IntentType.FIND_ELEMENT,
            -> {
                if (parsed.target.isNullOrBlank()) {
                    return ValidationOutcome.NeedsClarification(
                        prompt = NepaliPrompts.DID_NOT_UNDERSTAND,
                        reason = "missing_element_target",
                    )
                }
            }
            else -> Unit
        }

        // 6. Confirmation policy (MEDIUM & HIGH always require explicit confirmation)
        val requiresConfirmation = localRisk == RiskLevel.MEDIUM || localRisk == RiskLevel.HIGH

        return ValidationOutcome.Approved(
            ValidatedAction(
                intent = parsed.intent,
                target = parsed.target,
                secondaryTarget = parsed.secondaryTarget,
                direction = parsed.direction,
                textToType = parsed.textToType,
                risk = localRisk,
                requiresConfirmation = requiresConfirmation,
                nepaliResponse = parsed.nepaliResponse,
                parsed = parsed.copy(risk = localRisk, requiresConfirmation = requiresConfirmation),
            ),
        )
    }

    companion object {
        private const val TAG = "SafetyValidator"
        const val MIN_CONFIDENCE = 0.65

        val APPROVED_APPS = setOf(
            "whatsapp",
            "youtube",
            "camera",
            "gallery",
            "settings",
            "contacts",
            "clock",
            "phone",
        )

        val CRITICAL_BLOCK_PROMPT = NepaliPhrase(
            devanagari = "सुरक्षाको कारणले पैसा, बैंकिङ, ओटीपी, पासवर्ड वा मेटाउने काम म गर्न सक्दिनँ।",
            roman = "Surakshako karane paisa, banking, OTP, password wa metaune kaam ma garna sakdina.",
        )
    }
}
