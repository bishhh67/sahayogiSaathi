package com.sahayogisathi.app.nlu

import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.core.NepaliPrompts
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Strictly typed wire schema returned by Gemini Flash-Lite fallback.
 *
 * Notice:
 * - The AI may ONLY return structured intent metadata — never executable code or raw Android actions.
 * - Any `risk` or `requires_confirmation` returned by the model is treated as informational only
 *   and is ALWAYS overridden locally by `RiskClassifier` + `SafetyValidator`.
 */
@Serializable
data class AiIntentResponse(
    val intent: String,
    val target: String? = null,
    @SerialName("secondary_target") val secondaryTarget: String? = null,
    val direction: String? = null,
    @SerialName("text_to_type") val textToType: String? = null,
    val risk: String? = null,
    @SerialName("requires_confirmation") val requiresConfirmation: Boolean? = null,
    val confidence: Double,
    @SerialName("nepali_prompt") val nepaliPrompt: String? = null,
    @SerialName("clarification_question") val clarificationQuestion: String? = null,
)

sealed interface AiSchemaParseResult {
    data class Valid(val intent: ParsedIntent) : AiSchemaParseResult
    data class Invalid(val reason: String) : AiSchemaParseResult
}

object AiIntentSchemaParser {

    private val strictJson = Json {
        ignoreUnknownKeys = false
        isLenient = false
        explicitNulls = false
    }

    private val ALLOWED_INTENTS: Set<String> = IntentType.entries.map { it.name }.toSet()

    fun parseStrict(rawJson: String, rawUtterance: String): AiSchemaParseResult {
        if (rawJson.isBlank() || rawJson.length > MAX_JSON_LENGTH) {
            return AiSchemaParseResult.Invalid("Empty or oversized AI JSON payload")
        }

        val dto = try {
            strictJson.decodeFromString<AiIntentResponse>(rawJson.trim())
        } catch (t: Throwable) {
            return AiSchemaParseResult.Invalid("JSON schema violation: ${t.message}")
        }

        // 1. Strict intent allowlist
        val intentName = dto.intent.trim().uppercase()
        if (intentName !in ALLOWED_INTENTS) {
            return AiSchemaParseResult.Invalid("Disallowed intent: $intentName")
        }
        val intentType = IntentType.valueOf(intentName)

        // 2. Confidence sanity check (must be finite and in [0.0, 1.0])
        if (dto.confidence.isNaN() || dto.confidence.isInfinite() || dto.confidence !in 0.0..1.0) {
            return AiSchemaParseResult.Invalid("Out-of-range confidence: ${dto.confidence}")
        }

        // 3. Direction validation
        val direction = dto.direction?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { dir ->
            runCatching { ScrollDirection.valueOf(dir) }.getOrElse {
                return AiSchemaParseResult.Invalid("Invalid direction: $dir")
            }
        }

        // 4. Reject suspiciously long or script-like fields
        val fields = listOfNotNull(dto.target, dto.secondaryTarget, dto.textToType, dto.nepaliPrompt, dto.clarificationQuestion)
        if (fields.any { it.length > MAX_FIELD_LENGTH || CONTAINS_CODE_REGEX.containsMatchIn(it) }) {
            return AiSchemaParseResult.Invalid("Field exceeded length or contained disallowed characters")
        }

        val prompt = dto.nepaliPrompt?.trim()?.takeIf { it.isNotEmpty() }?.let { NepaliPhrase(it, it) }
            ?: NepaliPrompts.DID_NOT_UNDERSTAND
        val clarification = dto.clarificationQuestion?.trim()?.takeIf { it.isNotEmpty() }?.let { NepaliPhrase(it, it) }

        return AiSchemaParseResult.Valid(
            ParsedIntent(
                intent = intentType,
                target = dto.target?.trim()?.takeIf { it.isNotEmpty() },
                secondaryTarget = dto.secondaryTarget?.trim()?.takeIf { it.isNotEmpty() },
                direction = direction,
                textToType = dto.textToType?.trim()?.takeIf { it.isNotEmpty() },
                confidence = dto.confidence,
                // Intentionally ignore AI-reported risk/confirmation; SafetyValidator always recomputes locally.
                requiresConfirmation = true,
                risk = RiskLevel.MEDIUM,
                nepaliResponse = prompt,
                clarificationQuestion = clarification,
                source = CommandSource.GEMINI_FALLBACK,
                rawUtterance = rawUtterance,
                normalizedUtterance = rawUtterance.trim().lowercase(),
            ),
        )
    }

    private const val MAX_JSON_LENGTH = 4_096
    private const val MAX_FIELD_LENGTH = 160
    private val CONTAINS_CODE_REGEX = Regex("[<>{};`$]|javascript:|adb\\s|shell\\s", RegexOption.IGNORE_CASE)
}
