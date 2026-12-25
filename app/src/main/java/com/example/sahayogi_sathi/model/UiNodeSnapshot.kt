package com.example.sahayogi_sathi.model

import android.graphics.RectF
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight, flattened representation of a single visible AccessibilityNodeInfo.
 * Matches the Section 5.1 contract for both the local Rule Engine and LLM recovery.
 */
data class UiNodeSnapshot(
    val id: Int,
    val text: String,
    val desc: String,
    val className: String,
    val clickable: Boolean,
    val editable: Boolean,
    val bounds: IntArray,
    val scrollable: Boolean = false,
    val viewId: String? = null,
) {
    fun toRectF(): RectF = RectF(
        bounds[0].toFloat(),
        bounds[1].toFloat(),
        bounds[2].toFloat(),
        bounds[3].toFloat(),
    )

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("text", text)
        put("desc", desc)
        put("class", className)
        put("clickable", clickable)
        put("editable", editable)
        put("bounds", JSONArray().apply {
            bounds.forEach { put(it) }
        })
        if (scrollable) {
            put("scrollable", true)
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UiNodeSnapshot) return false
        return id == other.id &&
            text == other.text &&
            desc == other.desc &&
            className == other.className &&
            clickable == other.clickable &&
            editable == other.editable &&
            bounds.contentEquals(other.bounds) &&
            scrollable == other.scrollable &&
            viewId == other.viewId
    }

    override fun hashCode(): Int {
        var result = id
        result = 31 * result + text.hashCode()
        result = 31 * result + desc.hashCode()
        result = 31 * result + className.hashCode()
        result = 31 * result + clickable.hashCode()
        result = 31 * result + editable.hashCode()
        result = 31 * result + bounds.contentHashCode()
        result = 31 * result + scrollable.hashCode()
        result = 31 * result + (viewId?.hashCode() ?: 0)
        return result
    }
}

/**
 * Snapshot of the active foreground screen at a given instant.
 */
data class UiScreenSnapshot(
    val packageName: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val nodes: List<UiNodeSnapshot>,
    val timestampMillis: Long = System.currentTimeMillis(),
) {
    fun toJson(prettyPrint: Boolean = false): String {
        val root = JSONObject().apply {
            put("packageName", packageName)
            put("screenWidth", screenWidth)
            put("screenHeight", screenHeight)
            put("nodes", JSONArray().apply {
                nodes.forEach { put(it.toJsonObject()) }
            })
        }
        return if (prettyPrint) root.toString(2) else root.toString()
    }
}
