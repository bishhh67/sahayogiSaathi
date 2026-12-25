package com.example.sahayogi_sathi.model

import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject

enum class RecoveryStatus {
    RECOVER,
    RESUME_RULE,
    DONE,
    CANNOT_HELP,
}

/**
 * Structured recovery instruction returned by the LLM (or local fallback)
 * when the user deviates from the Rule Engine's expected flow.
 * Matches Section 5.2 of the Sahayogi Sathi specification.
 */
data class RecoveryAction(
    val status: RecoveryStatus,
    val speak: String,
    val overlayType: GuideOverlayType,
    val targetNodeId: Int?,
    val fallbackBounds: IntArray?,
    val autofillText: String?,
    val reason: String,
) {
    /**
     * Resolves the pixel bounds to highlight: prefers exact bounds from [snapshot]
     * matching [targetNodeId], otherwise falls back to [fallbackBounds].
     */
    fun resolveTargetNode(snapshot: UiScreenSnapshot): UiNodeSnapshot? {
        val id = targetNodeId ?: return null
        return snapshot.nodes.firstOrNull { it.id == id }
    }

    fun resolveBounds(snapshot: UiScreenSnapshot): RectF? {
        val node = resolveTargetNode(snapshot)
        if (node != null) return node.toRectF()

        val fb = fallbackBounds ?: return null
        if (fb.size != 4) return null
        val left = fb[0].toFloat()
        val top = fb[1].toFloat()
        val right = fb[2].toFloat()
        val bottom = fb[3].toFloat()
        return if (right > left && bottom > top) RectF(left, top, right, bottom) else null
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RecoveryAction) return false
        return status == other.status &&
            speak == other.speak &&
            overlayType == other.overlayType &&
            targetNodeId == other.targetNodeId &&
            fallbackBounds.contentEquals(other.fallbackBounds) &&
            autofillText == other.autofillText &&
            reason == other.reason
    }

    override fun hashCode(): Int {
        var result = status.hashCode()
        result = 31 * result + speak.hashCode()
        result = 31 * result + overlayType.hashCode()
        result = 31 * result + (targetNodeId ?: 0)
        result = 31 * result + (fallbackBounds?.contentHashCode() ?: 0)
        result = 31 * result + (autofillText?.hashCode() ?: 0)
        result = 31 * result + reason.hashCode()
        return result
    }
}

object RecoveryActionParser {

    fun parse(rawText: String): RecoveryAction {
        val cleanedJson = extractJsonObject(rawText)
        val obj = JSONObject(cleanedJson)

        val status = runCatching {
            RecoveryStatus.valueOf(obj.optString("status", "RECOVER").trim().uppercase())
        }.getOrDefault(RecoveryStatus.RECOVER)

        val overlayType = runCatching {
            GuideOverlayType.valueOf(obj.optString("overlayType", "NONE").trim().uppercase())
        }.getOrDefault(GuideOverlayType.NONE)

        val targetNodeId = obj.opt("targetNodeId")
            ?.takeUnless { it == JSONObject.NULL }
            ?.toString()
            ?.toIntOrNull()
            ?.takeIf { it > 0 }

        val fallbackBounds = parseBounds(obj.optJSONArray("fallbackBounds"))

        val autofillValue = obj.opt("autofillText")
        val autofillText = autofillValue
            ?.takeUnless { it == JSONObject.NULL }
            ?.toString()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        return RecoveryAction(
            status = status,
            speak = obj.optString("speak", "Please tap the back button to return and try again.").trim(),
            overlayType = overlayType,
            targetNodeId = targetNodeId,
            fallbackBounds = fallbackBounds,
            autofillText = autofillText,
            reason = obj.optString("reason", "").trim(),
        )
    }

    private fun parseBounds(arr: JSONArray?): IntArray? {
        if (arr == null || arr.length() != 4) return null
        val values = IntArray(4) { i -> arr.optInt(i, -1) }
        return if (values[0] >= 0 && values[1] >= 0 && values[2] > values[0] && values[3] > values[1]) {
            values
        } else {
            null
        }
    }

    /**
     * Extracts the JSON object even if the model wraps it in markdown code fences.
     */
    internal fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return trimmed.substring(start, end + 1)
        }
        return trimmed
    }
}
