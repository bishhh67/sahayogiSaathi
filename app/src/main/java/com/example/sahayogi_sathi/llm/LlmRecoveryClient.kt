package com.example.sahayogi_sathi.llm

import android.os.SystemClock
import android.util.Log
import com.example.sahayogi_sathi.BuildConfig
import com.example.sahayogi_sathi.engine.DeviationEvent
import com.example.sahayogi_sathi.engine.DeviationType
import com.example.sahayogi_sathi.model.GuideOverlayType
import com.example.sahayogi_sathi.model.RecoveryAction
import com.example.sahayogi_sathi.model.RecoveryActionParser
import com.example.sahayogi_sathi.model.RecoveryStatus
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class LlmProvider {
    GEMINI,
    OPENAI_COMPATIBLE,
    ;

    companion object {
        fun fromConfig(raw: String): LlmProvider =
            if (raw.trim().equals("OPENAI_COMPATIBLE", ignoreCase = true)) {
                OPENAI_COMPATIBLE
            } else {
                GEMINI
            }
    }
}

data class LlmConfig(
    val apiKey: String = BuildConfig.LLM_API_KEY,
    val provider: LlmProvider = LlmProvider.fromConfig(BuildConfig.LLM_PROVIDER),
    val model: String = BuildConfig.LLM_MODEL.ifBlank {
        defaultModelFor(LlmProvider.fromConfig(BuildConfig.LLM_PROVIDER))
    },
    val baseUrl: String = BuildConfig.LLM_BASE_URL,
) {
    val isConfigured: Boolean
        get() = apiKey.isNotBlank() && !apiKey.equals("your_api_key_here", ignoreCase = true)

    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_OPENAI_MODEL = "gpt-4o-mini"

        fun defaultModelFor(provider: LlmProvider): String =
            if (provider == LlmProvider.GEMINI) DEFAULT_GEMINI_MODEL else DEFAULT_OPENAI_MODEL
    }
}

data class RecoveryResult(
    val action: RecoveryAction,
    val source: String,
    val usedFallback: Boolean,
)

private class LlmHttpException(
    val statusCode: Int,
    val responseBody: String,
) : IllegalStateException("HTTP $statusCode from LLM endpoint")

/**
 * Calls either the Gemini REST API or an OpenAI-compatible chat-completions endpoint
 * strictly when a deviation is detected. Falls back to calm local recovery guidance
 * if no API key is configured or the network request fails.
 */
class LlmRecoveryClient(
    private val config: LlmConfig = LlmConfig(),
) {
    suspend fun requestRecovery(
        goal: String,
        deviation: DeviationEvent,
        lastInstruction: String,
    ): RecoveryResult {
        val startedAtMs = SystemClock.elapsedRealtime()
        if (BuildConfig.DEBUG) {
            Log.d(
                TAG,
                "llm_call_start_elapsed_ms=$startedAtMs provider=${config.provider} " +
                    "model=${config.model} configured=${config.isConfigured}",
            )
        }
        return withContext(Dispatchers.IO) {
            try {
                if (!config.isConfigured) {
                    Log.i(TAG, "LLM_API_KEY not configured; returning local fallback recovery action")
                    return@withContext RecoveryResult(
                        action = buildLocalFallback(deviation),
                        source = LOCAL_FALLBACK_SOURCE,
                        usedFallback = true,
                    )
                }

                val prompt = RecoveryPromptBuilder.build(goal, deviation, lastInstruction)
                try {
                    val rawResponseText = when (config.provider) {
                        LlmProvider.GEMINI -> callGemini(prompt)
                        LlmProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(prompt)
                    }
                    val parsed = RecoveryActionParser.parse(rawResponseText)
                    Log.i(TAG, "LLM recovery succeeded via ${config.provider}: status=${parsed.status}")
                    RecoveryResult(
                        action = parsed,
                        source = "LLM (${config.provider.name})",
                        usedFallback = false,
                    )
                } catch (e: LlmHttpException) {
                    val safeBody = sanitizeSecrets(e.responseBody, config.apiKey)
                    Log.e(
                        TAG,
                        "LLM recovery HTTP error: model=${config.model} status=${e.statusCode} body=$safeBody",
                        e,
                    )
                    RecoveryResult(
                        action = buildLocalFallback(deviation),
                        source = LOCAL_FALLBACK_SOURCE,
                        usedFallback = true,
                    )
                } catch (e: Exception) {
                    val safeMessage = sanitizeSecrets(e.message.orEmpty(), config.apiKey)
                    Log.e(
                        TAG,
                        "LLM recovery failed (${e.javaClass.simpleName}): $safeMessage",
                        e,
                    )
                    RecoveryResult(
                        action = buildLocalFallback(deviation),
                        source = LOCAL_FALLBACK_SOURCE,
                        usedFallback = true,
                    )
                }
            } finally {
                if (BuildConfig.DEBUG) {
                    val endedAtMs = SystemClock.elapsedRealtime()
                    Log.d(
                        TAG,
                        "llm_call_end_elapsed_ms=$endedAtMs " +
                            "duration_ms=${endedAtMs - startedAtMs} provider=${config.provider}",
                    )
                }
            }
        }
    }

    private fun callGemini(prompt: RecoveryPrompt): String {
        val endpoint = config.baseUrl.ifBlank {
            "https://generativelanguage.googleapis.com/v1beta/models/${config.model}:generateContent"
        }
        val separator = if (endpoint.contains('?')) '&' else '?'
        val urlWithKey = "$endpoint${separator}key=${config.apiKey}"

        val body = JSONObject().apply {
            put("systemInstruction", JSONObject().apply {
                put("parts", JSONArray().apply {
                    put(JSONObject().apply { put("text", prompt.systemPrompt) })
                })
            })
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", prompt.userPrompt) })
                    })
                })
            })
            put("generationConfig", JSONObject().apply {
                put("responseMimeType", "application/json")
                put("temperature", 0.1)
            })
        }

        val responseJson = postJson(urlWithKey, body.toString(), headers = emptyMap())
        return extractGeminiText(responseJson)
    }

    private fun callOpenAiCompatible(prompt: RecoveryPrompt): String {
        val endpoint = config.baseUrl.ifBlank {
            "https://api.openai.com/v1/chat/completions"
        }
        val body = JSONObject().apply {
            put("model", config.model)
            put("temperature", 0.1)
            put("response_format", JSONObject().apply { put("type", "json_object") })
            put("messages", JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", prompt.systemPrompt)
                })
                put(JSONObject().apply {
                    put("role", "user")
                    put("content", prompt.userPrompt)
                })
            })
        }

        val responseJson = postJson(
            endpoint = endpoint,
            payload = body.toString(),
            headers = mapOf("Authorization" to "Bearer ${config.apiKey}"),
        )
        val root = JSONObject(responseJson)
        return root.getJSONArray("choices")
            .getJSONObject(0)
            .getJSONObject("message")
            .getString("content")
    }

    private fun postJson(
        endpoint: String,
        payload: String,
        headers: Map<String, String>,
    ): String {
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }

        try {
            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload)
                writer.flush()
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bodyText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw LlmHttpException(statusCode = code, responseBody = bodyText)
            }
            return bodyText
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Builds local recovery guidance when the API is unavailable or not configured.
     */
    internal fun buildLocalFallback(deviation: DeviationEvent): RecoveryAction {
        val friendlyAppName = friendlyAppLabel(deviation.actualPackage)
        val speakText = when (deviation.type) {
            DeviationType.WRONG_PACKAGE ->
                "You opened $friendlyAppName by mistake. Tap Back to return, then we will open WhatsApp."
            DeviationType.UNEXPECTED_SCREEN ->
                "This screen looks different than expected. Tap Back to return to the chat list."
        }

        return RecoveryAction(
            status = RecoveryStatus.RECOVER,
            speak = speakText,
            overlayType = GuideOverlayType.NONE,
            targetNodeId = null,
            fallbackBounds = null,
            autofillText = null,
            reason = deviation.reason,
        )
    }

    private fun friendlyAppLabel(packageName: String): String = when {
        packageName.contains("facebook", ignoreCase = true) -> "Facebook"
        packageName.contains("youtube", ignoreCase = true) -> "YouTube"
        packageName.contains("chrome", ignoreCase = true) -> "Chrome"
        packageName.contains("instagram", ignoreCase = true) -> "Instagram"
        packageName.contains("settings", ignoreCase = true) -> "Settings"
        packageName.contains("camera", ignoreCase = true) -> "Camera"
        else -> packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }

    companion object {
        private const val TAG = "SathiLlmRecovery"
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 12_000
        internal const val LOCAL_FALLBACK_SOURCE = "Local guidance"
        private val QUERY_KEY_PATTERN = Regex("([?&]key=)[^&\\s]+", RegexOption.IGNORE_CASE)

        internal fun extractGeminiText(responseJson: String): String {
            val root = JSONObject(responseJson)
            val candidates = root.optJSONArray("candidates")
                ?: throw IllegalStateException("Gemini response missing candidates: $responseJson")
            if (candidates.length() == 0) {
                throw IllegalStateException("Gemini response had empty candidates: $responseJson")
            }
            val content = candidates.getJSONObject(0).optJSONObject("content")
                ?: throw IllegalStateException("Gemini response missing content: $responseJson")
            val parts = content.optJSONArray("parts")
                ?: throw IllegalStateException("Gemini response missing parts: $responseJson")

            var fallbackText: String? = null
            for (index in 0 until parts.length()) {
                val part = parts.optJSONObject(index) ?: continue
                val text = part.optString("text", "")
                if (text.isBlank()) continue
                if (!part.optBoolean("thought", false)) {
                    return text
                }
                if (fallbackText == null) fallbackText = text
            }
            return fallbackText
                ?: throw IllegalStateException("Gemini response missing text part: $responseJson")
        }

        internal fun sanitizeSecrets(text: String, apiKey: String): String {
            var sanitized = text.replace(QUERY_KEY_PATTERN, "$1<REDACTED>")
            if (apiKey.isNotBlank()) {
                sanitized = sanitized.replace(apiKey, "<REDACTED>")
            }
            return sanitized
        }
    }
}
