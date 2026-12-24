package com.sahayogisathi.app.screen

import kotlin.math.max
import kotlin.math.min

/** Pure-Kotlin screen rectangle in physical screen pixels so screen logic is JVM-testable. */
data class ScreenBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = left + width / 2
    val centerY: Int get() = top + height / 2
    val area: Long get() = width.toLong() * height.toLong()
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    fun intersectionOverUnion(other: ScreenBounds): Double {
        val interLeft = max(left, other.left)
        val interTop = max(top, other.top)
        val interRight = min(right, other.right)
        val interBottom = min(bottom, other.bottom)
        if (interRight <= interLeft || interBottom <= interTop) return 0.0
        val interArea = (interRight - interLeft).toLong() * (interBottom - interTop).toLong()
        val unionArea = area + other.area - interArea
        return if (unionArea <= 0L) 0.0 else interArea.toDouble() / unionArea.toDouble()
    }
}

enum class NodeSource {
    ACCESSIBILITY,
    OCR,
}

/** Normalized representation of a visible UI element on screen. */
data class ScreenNode(
    val id: String,
    val text: String = "",
    val contentDescription: String = "",
    val className: String = "",
    val bounds: ScreenBounds = ScreenBounds(0, 0, 0, 0),
    val isClickable: Boolean = false,
    val isScrollable: Boolean = false,
    val isEnabled: Boolean = true,
    val isPassword: Boolean = false,
    val isEditable: Boolean = false,
    val packageName: String = "",
    val viewIdResourceName: String? = null,
    val clickableAncestorId: String? = null,
    val clickableAncestorBounds: ScreenBounds? = null,
    val source: NodeSource = NodeSource.ACCESSIBILITY,
) {
    /** Best human-readable label for matching and reading aloud. */
    val primaryLabel: String
        get() = when {
            text.isNotBlank() -> text.trim()
            contentDescription.isNotBlank() -> contentDescription.trim()
            else -> ""
        }

    /** Bounds to highlight: prefers the node's own bounds if reasonably sized, else clickable ancestor. */
    val highlightBounds: ScreenBounds
        get() = if (!bounds.isEmpty) bounds else (clickableAncestorBounds ?: bounds)

    /** Node ID to click when performing an accessibility action. */
    val actionableNodeId: String
        get() = if (isClickable) id else (clickableAncestorId ?: id)
}

data class ScreenSnapshot(
    val packageName: String,
    val timestampMs: Long,
    val nodes: List<ScreenNode>,
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
) {
    val isEmpty: Boolean get() = nodes.isEmpty()
}

data class ScreenChangeEvent(
    val packageName: String,
    val eventType: Int,
    val timestampMs: Long,
)
