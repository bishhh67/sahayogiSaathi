package com.example.sahayogi_sathi.llm

import com.example.sahayogi_sathi.engine.DeviationEvent
import org.json.JSONArray
import org.json.JSONObject

data class RecoveryPrompt(
    val systemPrompt: String,
    val userPrompt: String,
)

/**
 * Builds concise, strict prompts for the LLM deviation-recovery module.
 * Limits node count so latency and token cost remain low.
 */
object RecoveryPromptBuilder {

    private const val MAX_PROMPT_NODES = 80

    val SYSTEM_PROMPT = """
        You are Sahayogi Sathi, a calm digital-literacy assistant helping an elderly Android user.
        The user deviated from the expected step in a guided task.
        Inspect the simplified UI snapshot and return ONLY valid JSON matching this exact schema:
        {
          "status": "RECOVER | RESUME_RULE | DONE | CANNOT_HELP",
          "speak": "One short, calm, plain-English instruction for an elderly user.",
          "overlayType": "HIGHLIGHT_RECT | SWIPE_UP | SCROLL_DOWN | SCROLL_UP | SWIPE_LEFT | SWIPE_RIGHT | NONE",
          "targetNodeId": null,
          "fallbackBounds": [left, top, right, bottom],
          "autofillText": null,
          "reason": "Brief explanation of why this recovery step was chosen"
        }
        Rules:
        - Respond with JSON ONLY. No markdown, no extra text.
        - If the user opened the wrong app (e.g., Facebook instead of WhatsApp), set status to "RECOVER"
          and speak calmly mentioning the wrong app and using Back. Set overlayType to "NONE",
          targetNodeId to null, and fallbackBounds to null; the app selects button or gesture guidance
          from the current Android navigation mode.
        - Never guess system navigation coordinates or assume the Back button is on a particular side.
        - If the user is already back on the expected app/screen and ready to continue, set status to "RESUME_RULE".
        - Never invent node IDs that are not in the provided nodes array.
        - Keep "speak" under 28 words and reassuring.
    """.trimIndent()

    fun build(
        goal: String,
        deviation: DeviationEvent,
        lastInstruction: String,
    ): RecoveryPrompt {
        val snapshot = deviation.snapshot
        val trimmedNodes = JSONArray().apply {
            snapshot.nodes.take(MAX_PROMPT_NODES).forEach { put(it.toJsonObject()) }
        }

        val payload = JSONObject().apply {
            put("goal", goal)
            put("deviationType", deviation.type.name)
            put("expectedPackage", deviation.expectedPackage)
            put("actualPackage", deviation.actualPackage)
            put("expectedStepId", deviation.expectedStepId ?: JSONObject.NULL)
            put("lastInstruction", lastInstruction)
            put("reason", deviation.reason)
            put("screen", JSONObject().apply {
                put("packageName", snapshot.packageName)
                put("screenWidth", snapshot.screenWidth)
                put("screenHeight", snapshot.screenHeight)
                put("nodes", trimmedNodes)
            })
        }

        return RecoveryPrompt(
            systemPrompt = SYSTEM_PROMPT,
            userPrompt = payload.toString(),
        )
    }
}
