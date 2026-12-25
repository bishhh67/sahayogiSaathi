package com.example.sahayogi_sathi.llm

import android.util.Log
import android.os.SystemClock
import com.example.sahayogi_sathi.BuildConfig
import com.example.sahayogi_sathi.engine.DeviationEvent
import com.example.sahayogi_sathi.engine.DeviationType
import com.example.sahayogi_sathi.model.GuideOverlayType
import com.example.sahayogi_sathi.model.RecoveryAction
import com.example.sahayogi_sathi.model.RecoveryActionParser
import com.example.sahayogi_sathi.model.RecoveryStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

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
        if (LlmProvider.fromConfig(BuildConfig.LLM_PROVIDER) == LlmProvider.GEMINI) {
            "gemini-2.5-flash"
        } else {
            "gpt-4o-mini"
        }
    },
    val baseUrl: String = BuildConfig.LLM_BASE_URL,
) {
    val isConfigured: Boolean
        get() = apiKey.isNotBlank() && !apiKey.equals("your_api_key_here", ignoreCase = true)
}

data class RecoveryResult(
    val action: RecoveryAction,
    val source: String,
    val usedFallback: Boolean,
)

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
            Log.d(TAG, "llm_call_start_elapsed_ms=$startedAtMs provider=${config.provider} configured=${config.isConfigured}")
        }
        return withContext(Dispatchers.IO) {
            try {
                if (!config.isConfigured) {
                    Log.i(TAG, "LLM_API_KEY not configured; returning local fallback recovery action")
                    return@withContext RecoveryResult(
                        action = buildLocalFallback(deviation),
                        source = "Local fallback (no API key)",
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
                } catch (e: Exception) {
                    Log.w(TAG, "LLM recovery failed (${e.javaClass.simpleName}); using local fallback")
                    RecoveryResult(
                        action = buildLocalFallback(deviation),
                        source = "Local fallback (${e.javaClass.simpleName})",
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
        val root = JSONObject(responseJson)
        val candidates = root.getJSONArray("candidates")
        val content = candidates.getJSONObject(0).getJSONObject("content")
        val parts = content.getJSONArray("parts")
        return parts.getJSONObject(0).getString("text")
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
                throw IllegalStateException("HTTP $code from LLM endpoint")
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
    }
}
