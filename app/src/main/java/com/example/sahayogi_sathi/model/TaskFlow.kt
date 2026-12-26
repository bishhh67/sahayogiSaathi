package com.example.sahayogi_sathi.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class GuideOverlayType {
    NONE,
    HIGHLIGHT_RECT,
    SWIPE_UP,
    SCROLL_DOWN,
    SCROLL_UP,
    SWIPE_LEFT,
    SWIPE_RIGHT,
}

enum class StepActionType {
    WAIT_FOR_USER,
    AUTOFILL_SEARCH,
}

data class TargetMatcher(
    val textContains: List<String> = emptyList(),
    val descContains: List<String> = emptyList(),
    val viewIdContains: List<String> = emptyList(),
    val clickablePreferred: Boolean = false,
    val editablePreferred: Boolean = false,
    val excludeEditable: Boolean = false,
)

data class GuideStep(
    val id: String,
    val expectedScreen: String,
    val overlayType: GuideOverlayType,
    val actionType: StepActionType,
    val instructionText: String,
    val targetMatcher: TargetMatcher? = null,
    val autofillQuery: String? = null,
)

/**
 * Complete guided task flow loaded from assets JSON and parameterized at runtime.
 */
data class TaskFlow(
    val id: String,
    val title: String,
    val targetPackage: String,
    val steps: List<GuideStep>,
) {
    fun stepById(stepId: String): GuideStep? = steps.firstOrNull { it.id == stepId }
}

object TaskFlowLoader {

    const val WHATSAPP_VIDEO_CALL_ASSET = "flows/whatsapp_video_call.json"
    const val YOUTUBE_SEARCH_PLAY_ASSET = "flows/youtube_search_play.json"

    fun loadFromAssets(
        context: Context,
        assetPath: String,
        parameters: Map<String, String> = emptyMap(),
    ): TaskFlow {
        val rawJson = context.assets.open(assetPath).bufferedReader().use { it.readText() }
        return parseJson(rawJson, parameters)
    }

    fun parseJson(
        rawJson: String,
        parameters: Map<String, String> = emptyMap(),
    ): TaskFlow {
        val root = JSONObject(rawJson)
        val stepsArray = root.getJSONArray("steps")
        val steps = buildList(stepsArray.length()) {
            for (i in 0 until stepsArray.length()) {
                val obj = stepsArray.getJSONObject(i)
                add(parseStep(obj, parameters))
            }
        }
        return TaskFlow(
            id = root.getString("id"),
            title = applyParams(root.getString("title"), parameters),
            targetPackage = root.getString("targetPackage"),
            steps = steps,
        )
    }

    private fun parseStep(obj: JSONObject, parameters: Map<String, String>): GuideStep {
        val overlayType = runCatching {
            GuideOverlayType.valueOf(obj.optString("overlayType", "NONE"))
        }.getOrDefault(GuideOverlayType.NONE)

        val actionType = runCatching {
            StepActionType.valueOf(obj.optString("actionType", "WAIT_FOR_USER"))
        }.getOrDefault(StepActionType.WAIT_FOR_USER)

        val matcherObj = obj.optJSONObject("targetMatcher")
        val matcher = matcherObj?.let { json ->
            TargetMatcher(
                textContains = json.optStringList("textContains", parameters),
                descContains = json.optStringList("descContains", parameters),
                viewIdContains = json.optStringList("viewIdContains", parameters),
                clickablePreferred = json.optBoolean("clickablePreferred", false),
                editablePreferred = json.optBoolean("editablePreferred", false),
                excludeEditable = json.optBoolean("excludeEditable", false),
            )
        }

        val rawQuery = if (obj.isNull("autofillQuery")) null else obj.optString("autofillQuery")

        return GuideStep(
            id = obj.getString("id"),
            expectedScreen = obj.optString("expectedScreen", ""),
            overlayType = overlayType,
            actionType = actionType,
            instructionText = applyParams(obj.getString("instructionText"), parameters),
            targetMatcher = matcher,
            autofillQuery = rawQuery?.takeIf { it.isNotBlank() }?.let { applyParams(it, parameters) },
        )
    }

    private fun JSONObject.optStringList(
        key: String,
        parameters: Map<String, String>,
    ): List<String> {
        val arr: JSONArray = optJSONArray(key) ?: return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val value = applyParams(arr.getString(i), parameters).trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    }

    private fun applyParams(template: String, parameters: Map<String, String>): String {
        var result = template
        parameters.forEach { (key, value) ->
            result = result.replace("{$key}", value)
        }
        return result
    }
}
