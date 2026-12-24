package com.sahayogisathi.app.nlu

import com.sahayogisathi.app.BuildConfig
import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.core.DispatcherProvider
import com.sahayogisathi.app.core.NepaliPhrase
import com.sahayogisathi.app.safety.SensitiveScreenGuard
import com.sahayogisathi.app.screen.ScreenSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

sealed interface GeminiFallbackOutcome {
    data class Success(val parsed: ParsedIntent) : GeminiFallbackOutcome
    data class BlockedSensitive(val warning: NepaliPhrase) : GeminiFallbackOutcome
    data object NotConfigured : GeminiFallbackOutcome
    data object QuotaExhausted : GeminiFallbackOutcome
    data class Failed(val reason: String) : GeminiFallbackOutcome
}

@Serializable
private data class ProxyIntentRequest(
    val utterance: String,
    val foregroundApp: String? = null,
    val visibleLabels: List<String> = emptyList(),
)

/**
 * Cloud NLU fallback using Gemini Flash-Lite.
 *
 * Supports:
 * 1. Production mode: calling the secure backend proxy (`aiProxyUrl` / `BuildConfig.AI_PROXY_URL`)
 *    so no API key is ever shipped in the APK.
 * 2. Local device testing mode: if no proxy URL is configured, a developer/tester can enter their
 *    own Gemini API key in Settings (stored only in local DataStore, never in source code).
 *
 * Security invariants:
 * - [SensitiveScreenGuard] is checked BEFORE any network call; if sensitive, zero bytes leave the device.
 * - Every response is validated through [AiIntentSchemaParser.parseStrict].
 * - Retries at most once on transient 5xx/network failures; never retries on 429 quota exhaustion.
 */
@Singleton
class GeminiFallbackClient @Inject constructor(
    private val httpClient: OkHttpClient,
    private val sensitiveScreenGuard: SensitiveScreenGuard,
    private val dispatchers: DispatcherProvider,
) {
    /** Overridable for tests; defaults to BuildConfig.AI_PROXY_URL (set via local.properties). */
    var proxyUrlOverride: String? = null

    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    suspend fun classify(
        utterance: String,
        currentScreen: ScreenSnapshot? = null,
        configuredProxyUrl: String = "",
        userGeminiApiKey: String = "",
    ): GeminiFallbackOutcome {
        val proxyUrl = (proxyUrlOverride ?: configuredProxyUrl.ifBlank { BuildConfig.AI_PROXY_URL }).trim()
        val apiKey = userGeminiApiKey.trim()

        if (proxyUrl.isEmpty() && apiKey.isEmpty()) {
            return GeminiFallbackOutcome.NotConfigured
        }

        // Hard privacy gate: NEVER send anything to cloud if a sensitive screen is visible.
        if (currentScreen != null) {
            val check = sensitiveScreenGuard.inspect(currentScreen)
            if (check.isSensitive) {
                AppLog.w(TAG, "Blocked cloud AI call on sensitive screen (${check.reason})")
                return GeminiFallbackOutcome.BlockedSensitive(check.nepaliWarning)
            }
        }

        // Data minimization: send only non-password, short visible labels (max 10) if screen is safe.
        val safeLabels = currentScreen?.nodes
            ?.asSequence()
            ?.filter { !it.isPassword && it.primaryLabel.isNotBlank() }
            ?.map { it.primaryLabel.take(40) }
            ?.distinct()
            ?.take(10)
            ?.toList()
            .orEmpty()

        return withContext(dispatchers.io) {
            if (proxyUrl.isNotEmpty()) {
                val payload = json.encodeToString(
                    ProxyIntentRequest(
                        utterance = utterance.take(200),
                        foregroundApp = currentScreen?.packageName?.takeIf { it.isNotBlank() },
                        visibleLabels = safeLabels,
                    ),
                )
                executeRequest(
                    url = proxyUrl,
                    payload = payload,
                    rawUtterance = utterance,
                    isDirectGemini = false,
                    clientToken = BuildConfig.AI_CLIENT_TOKEN,
                )
            } else {
                val directUrl =
                    "https://generativelanguage.googleapis.com/v1beta/models/$GEMINI_MODEL:generateContent?key=$apiKey"
                val prompt = buildDirectPrompt(utterance.take(200), currentScreen?.packageName.orEmpty(), safeLabels)
                val payload = buildDirectGeminiBody(prompt)
                executeRequest(
                    url = directUrl,
                    payload = payload,
                    rawUtterance = utterance,
                    isDirectGemini = true,
                    clientToken = "",
                )
            }
        }
    }

    private suspend fun executeRequest(
        url: String,
        payload: String,
        rawUtterance: String,
        isDirectGemini: Boolean,
        clientToken: String,
    ): GeminiFallbackOutcome {
        var lastError = "unknown"
        for (attempt in 0..MAX_RETRIES) {
            try {
                val requestBuilder = Request.Builder()
                    .url(url)
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                if (clientToken.isNotBlank()) {
                    requestBuilder.header("X-Sahayogi-Client", clientToken)
                }

                httpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val code = response.code
                    val body = response.body.string()

                    when {
                        code == 429 -> {
                            AppLog.w(TAG, "Gemini quota exhausted (HTTP 429)")
                            return GeminiFallbackOutcome.QuotaExhausted
                        }
                        code in 200..299 -> {
                            val rawText = if (isDirectGemini) extractGeminiText(body) else body
                            val intentJson = rawText?.let { stripCodeFences(it) }
                            if (intentJson.isNullOrBlank()) {
                                return GeminiFallbackOutcome.Failed("empty_model_response")
                            }
                            return when (val parsed = AiIntentSchemaParser.parseStrict(intentJson, rawUtterance)) {
                                is AiSchemaParseResult.Valid -> {
                                    val fixed = normalizeAiIntent(parsed.intent)
                                    GeminiFallbackOutcome.Success(fixed)
                                }
                                is AiSchemaParseResult.Invalid -> {
                                    AppLog.w(TAG, "Rejected invalid AI response: ${parsed.reason}")
                                    GeminiFallbackOutcome.Failed("invalid_schema:${parsed.reason}")
                                }
                            }
                        }
                        code in 500..599 && attempt < MAX_RETRIES -> {
                            lastError = "http_$code"
                            delay(350L)
                        }
                        else -> {
                            return GeminiFallbackOutcome.Failed("http_$code")
                        }
                    }
                }
            } catch (t: Throwable) {
                lastError = t.javaClass.simpleName
                AppLog.w(TAG, "Gemini fallback network error (attempt $attempt): $lastError")
                if (attempt < MAX_RETRIES) {
                    delay(350L)
                }
            }
        }
        return GeminiFallbackOutcome.Failed(lastError)
    }

    private fun stripCodeFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        return trimmed
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
    }

    private fun normalizeAiIntent(parsed: ParsedIntent): ParsedIntent {
        if (parsed.intent == IntentType.MAKE_CALL && parsed.target.equals("whatsapp", ignoreCase = true)) {
            return parsed.copy(target = "whatsapp_voice")
        }
        return parsed
    }

    private fun extractGeminiText(responseBody: String): String? = runCatching {
        val root = json.parseToJsonElement(responseBody).jsonObject
        val candidates = root["candidates"]?.jsonArray ?: return null
        val first = candidates.firstOrNull()?.jsonObject ?: return null
        val parts = first["content"]?.jsonObject?.get("parts")?.jsonArray ?: return null
        parts.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content
    }.getOrNull()

    private fun buildDirectPrompt(utterance: String, foregroundApp: String, labels: List<String>): String =
        "User said: \"$utterance\"\nForeground app: $foregroundApp\nVisible labels: ${labels.joinToString(", ")}"

    private fun buildDirectGeminiBody(userPrompt: String): String {
        val escapedSystem = Json.encodeToString(SYSTEM_PROMPT)
        val escapedUser = Json.encodeToString(userPrompt)
        return """
            {
              "systemInstruction": { "parts": [{ "text": $escapedSystem }] },
              "contents": [{ "role": "user", "parts": [{ "text": $escapedUser }] }],
              "generationConfig": {
                "temperature": 0.1,
                "responseMimeType": "application/json",
                "responseSchema": {
                  "type": "OBJECT",
                  "properties": {
                    "intent": { "type": "STRING", "enum": ["OPEN_APP","MAKE_CALL","GO_BACK","GO_HOME","SCROLL","TAP_ELEMENT","READ_SCREEN","FIND_ELEMENT","TYPE_TEXT","UNKNOWN"] },
                    "target": { "type": "STRING", "nullable": true },
                    "secondary_target": { "type": "STRING", "nullable": true },
                    "direction": { "type": "STRING", "enum": ["UP","DOWN","LEFT","RIGHT"], "nullable": true },
                    "text_to_type": { "type": "STRING", "nullable": true },
                    "confidence": { "type": "NUMBER" },
                    "nepali_prompt": { "type": "STRING" },
                    "clarification_question": { "type": "STRING", "nullable": true }
                  },
                  "required": ["intent", "confidence", "nepali_prompt"]
                }
              }
            }
        """.trimIndent()
    }

    companion object {
        private const val TAG = "GeminiFallback"
        private const val GEMINI_MODEL = "gemini-flash-lite-latest"
        private const val MAX_RETRIES = 1
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val SYSTEM_PROMPT =
            "You are the NLU classifier for Sahayogi Sathi, a Nepali smartphone teaching assistant for elderly users. " +
                "Convert the user's Nepali (Devanagari or Romanized) utterance into ONE intent from the JSON schema. " +
                "For MAKE_CALL set target to 'phone', 'whatsapp_voice', or 'whatsapp_video', and secondary_target to the person's name/alias. " +
                "For OPEN_APP set target to one of: whatsapp, youtube, camera, gallery, settings, contacts, clock, phone. " +
                "Never support payments, banking, OTP, PIN, passwords, or deletions — return UNKNOWN with confidence 0.0. " +
                "Keep nepali_prompt short and polite in Nepali."
    }
}
