package com.example.sahayogi_sathi.llm

import android.os.SystemClock
import android.util.Log
import com.example.sahayogi_sathi.BuildConfig
import com.example.sahayogi_sathi.engine.DeviationEvent
import com.example.sahayogi_sathi.engine.DeviationType
import com.example.sahayogi_sathi.engine.GuideSpeech
import com.example.sahayogi_sathi.model.GuideOverlayType
import com.example.sahayogi_sathi.model.RecoveryAction
import com.example.sahayogi_sathi.model.RecoveryActionParser
import com.example.sahayogi_sathi.model.RecoveryStatus
import com.example.sahayogi_sathi.voice.ParsedVoiceIntent
import com.example.sahayogi_sathi.voice.VoiceIntentType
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
        preferNepali: Boolean = false,
    ): RecoveryResult {
        val startedAtMs = SystemClock.elapsedRealtime()
        if (BuildConfig.DEBUG) {
            Log.d(
                TAG,
                "llm_call_start_elapsed_ms=$startedAtMs provider=${config.provider} " +
                    "model=${config.model} configured=${config.isConfigured} preferNepali=$preferNepali",
            )
        }
        return withContext(Dispatchers.IO) {
            try {
                if (!config.isConfigured) {
                    Log.i(TAG, "LLM_API_KEY not configured; returning local fallback recovery action")
                    return@withContext RecoveryResult(
                        action = buildLocalFallback(deviation, preferNepali),
                        source = LOCAL_FALLBACK_SOURCE,
                        usedFallback = true,
                    )
                }

                val prompt = RecoveryPromptBuilder.build(goal, deviation, lastInstruction, preferNepali)
                try {
                    val rawResponseText = when (config.provider) {
                        LlmProvider.GEMINI -> callGemini(prompt)
                        LlmProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(prompt)
                    }
                    val parsed = RecoveryActionParser.parse(rawResponseText)
                    val spokenAction = if (preferNepali) {
                        ensureNepaliSpeech(
                            action = parsed,
                            nepaliFallback = buildLocalFallback(deviation, preferNepali = true).speak,
                        )
                    } else {
                        parsed
                    }
                    Log.i(TAG, "LLM recovery succeeded via ${config.provider}: status=${parsed.status}")
                    RecoveryResult(
                        action = spokenAction,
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
                        action = buildLocalFallback(deviation, preferNepali),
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
                        action = buildLocalFallback(deviation, preferNepali),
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

    /**
     * Fallback structured Nepali/English voice intent extraction via Gemini.
     * Called strictly when local [com.example.sahayogi_sathi.voice.NepaliIntentParser]
     * cannot confidently match a spoken command.
     */
    suspend fun parseVoiceIntent(transcript: String): ParsedVoiceIntent? = withContext(Dispatchers.IO) {
        if (!config.isConfigured || transcript.isBlank()) return@withContext null
        try {
            val prompt = RecoveryPrompt(
                systemPrompt = VOICE_INTENT_SYSTEM_PROMPT,
                userPrompt = JSONObject().put("transcript", transcript).toString(),
            )
            val rawResponseText = when (config.provider) {
                LlmProvider.GEMINI -> callGemini(prompt)
                LlmProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(prompt)
            }
            val parsed = parseVoiceIntentJson(rawResponseText, transcript)
            Log.i(TAG, "Voice intent via ${config.provider}: type=${parsed?.type} target=${parsed?.targetContact} query=${parsed?.query}")
            parsed
        } catch (e: LlmHttpException) {
            val safeBody = sanitizeSecrets(e.responseBody, config.apiKey)
            Log.e(TAG, "Voice intent HTTP error: status=${e.statusCode} body=$safeBody")
            null
        } catch (e: Exception) {
            val safeMessage = sanitizeSecrets(e.message.orEmpty(), config.apiKey)
            Log.e(TAG, "Voice intent failed (${e.javaClass.simpleName}): $safeMessage")
            null
        }
    }

    private fun callGemini(prompt: RecoveryPrompt): String {
        val endpoint = config.baseUrl.ifBlank {
            "https://generativelanguage.googleapis.com/v1beta/models/${config.model}:generateContent"
        }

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

        val responseJson = postJson(
            endpoint = endpoint,
            payload = body.toString(),
            headers = mapOf("x-goog-api-key" to config.apiKey),
        )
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
    internal fun buildLocalFallback(
        deviation: DeviationEvent,
        preferNepali: Boolean = false,
    ): RecoveryAction {
        val actualAppName = friendlyAppLabel(deviation.actualPackage)
        val expectedAppName = friendlyAppLabel(deviation.expectedPackage)
        val speakText = when (deviation.type) {
            DeviationType.WRONG_PACKAGE ->
                GuideSpeech.wrongAppFallback(actualAppName, expectedAppName, preferNepali)
            DeviationType.UNEXPECTED_SCREEN ->
                GuideSpeech.unexpectedScreenFallback(expectedAppName, preferNepali)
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
        packageName.contains("whatsapp", ignoreCase = true) -> "WhatsApp"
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
        private val VOICE_INTENT_SYSTEM_PROMPT = """
            You are Sahayogi Sathi, a Nepali voice assistant for elderly Android users.
            Input JSON contains a speech transcript from Android STT in Devanagari Nepali, Romanized Nepali,
            English, OR noisy Hindi-phonetic misrecognitions of Nepali speech.
            Return ONLY valid JSON matching this exact schema:
            {
              "intent": "WHATSAPP_CALL | YOUTUBE_SEARCH_PLAY | UNKNOWN",
              "target": "short English/ASCII contact name or null",
              "query": "short English/ASCII YouTube search query (1-3 words max) or null",
              "speak_ne": "Short friendly confirmation question in Devanagari Nepali"
            }
            Rules:
            - Respond with JSON ONLY. No markdown, no extra text.
            - CRITICAL: "target" and "query" MUST ALWAYS be clean English/ASCII letters only (NEVER Devanagari,
              NEVER full sentences, NEVER filler words like lai, ma, mah, garna, sikaideu, search, call, gardeuna).
            - Understand noisy STT phonetics:
              - "maine mein bhojan aur sar ne sikhai" -> sounds like "malai youtube ma bhajan search garna sikaideu"
                -> intent="YOUTUBE_SEARCH_PLAY", target=null, query="bhajan".
              - "mero nati kevin lai call gardeuna"
                -> intent="WHATSAPP_CALL", target="Kevin", query=null.
              - "babu mero nati kushal mishra lai call garna sikai deuna"
                -> intent="WHATSAPP_CALL", target="Kushal Mishra", query=null.
            - For calls, remove wake words, possessives, and relationship terms such as "mero", "nati",
              "grandson", and "my". The target is only the person's actual name before "lai"/"call".
            - If the utterance is unrelated or unclear, set intent="UNKNOWN", target=null, query=null, speak_ne="मैले बुझिनँ, फेरि भन्नुहोस्।".
        """.trimIndent()

        internal fun parseVoiceIntentJson(
            rawText: String,
            rawTranscript: String = "",
        ): ParsedVoiceIntent? = try {
            val cleaned = RecoveryActionParser.extractJsonObject(rawText)
            val obj = JSONObject(cleaned)
            val intentType = runCatching {
                VoiceIntentType.valueOf(obj.optString("intent", "UNKNOWN").trim().uppercase())
            }.getOrDefault(VoiceIntentType.UNKNOWN)
            val rawTarget = obj.optString("target", "").trim()
                .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            val rawQuery = obj.optString("query", "").trim()
                .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            val speakNe = obj.optString("speak_ne", "").trim()
                .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }

            val transcriptTarget = if (
                intentType == VoiceIntentType.WHATSAPP_CALL && rawTranscript.isNotBlank()
            ) {
                com.example.sahayogi_sathi.voice.NepaliIntentParser
                    .extractContactNamePublic(rawTranscript)
                    .takeIf { it.isNotBlank() }
            } else {
                null
            }
            val target = transcriptTarget
                ?: rawTarget
                    ?.let(com.example.sahayogi_sathi.voice.EnglishSearchNormalizer::toEnglishContact)
                    ?.takeIf { it.isNotBlank() }
            val query = rawQuery?.let(com.example.sahayogi_sathi.voice.EnglishSearchNormalizer::toEnglishQuery)
                ?.takeIf { it.isNotBlank() }

            ParsedVoiceIntent(
                type = intentType,
                targetContact = target,
                query = query,
                speakNe = speakNe,
                confidence = if (intentType != VoiceIntentType.UNKNOWN) 0.85f else 0f,
                source = "llm",
                rawTranscript = rawTranscript,
            )
        } catch (e: Exception) {
            try {
                Log.w(TAG, "Failed to parse voice intent JSON: ${e.message}")
            } catch (_: RuntimeException) {
            }
            null
        }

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

        internal fun ensureNepaliSpeech(
            action: RecoveryAction,
            nepaliFallback: String,
        ): RecoveryAction {
            if (action.speak.none { it in 'a'..'z' || it in 'A'..'Z' }) return action
            try {
                Log.w(TAG, "LLM recovery speech was not Nepali; using local Nepali guidance")
            } catch (_: RuntimeException) {
            }
            return action.copy(speak = nepaliFallback)
        }
    }
}
