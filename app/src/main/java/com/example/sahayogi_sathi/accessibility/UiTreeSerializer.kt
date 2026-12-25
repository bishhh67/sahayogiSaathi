package com.example.sahayogi_sathi.accessibility

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.example.sahayogi_sathi.model.ScrollAction
import com.example.sahayogi_sathi.model.UiNodeSnapshot
import com.example.sahayogi_sathi.model.UiScreenSnapshot

/**
 * Flattens and trims an [AccessibilityNodeInfo] tree into a compact [UiScreenSnapshot]
 * containing only visible, meaningful nodes with absolute screen bounds.
 */
object UiTreeSerializer {

    private const val MAX_DEPTH = 40
    private const val MAX_NODES = 250
    private const val MAX_TEXT_LENGTH = 160

    fun capture(
        rootNode: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int,
        fallbackPackageName: String = "",
        isScrollEvent: Boolean = false,
        scrollDeltaX: Int = 0,
        scrollDeltaY: Int = 0,
    ): UiScreenSnapshot? {
        if (rootNode == null) return null

        val packageName = rootNode.packageName?.toString()?.takeIf { it.isNotBlank() }
            ?: fallbackPackageName
        val nodes = mutableListOf<UiNodeSnapshot>()
        val tempBounds = Rect()

        traverse(
            node = rootNode,
            depth = 0,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            tempBounds = tempBounds,
            outNodes = nodes,
        )

        return UiScreenSnapshot(
            packageName = packageName,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            nodes = nodes,
            isScrollEvent = isScrollEvent,
            scrollDeltaX = scrollDeltaX,
            scrollDeltaY = scrollDeltaY,
        )
    }

    private fun traverse(
        node: AccessibilityNodeInfo,
        depth: Int,
        screenWidth: Int,
        screenHeight: Int,
        tempBounds: Rect,
        outNodes: MutableList<UiNodeSnapshot>,
    ) {
        if (depth > MAX_DEPTH || outNodes.size >= MAX_NODES) return

        val isVisible = node.isVisibleToUser
        if (isVisible) {
            node.getBoundsInScreen(tempBounds)
            val hasValidBounds =
                tempBounds.width() > 0 &&
                    tempBounds.height() > 0 &&
                    tempBounds.right > 0 &&
                    tempBounds.bottom > 0 &&
                    (screenWidth <= 0 || tempBounds.left < screenWidth) &&
                    (screenHeight <= 0 || tempBounds.top < screenHeight)

            if (hasValidBounds) {
                val text = node.text?.toString()?.trim().orEmpty().take(MAX_TEXT_LENGTH)
                val desc = node.contentDescription?.toString()?.trim().orEmpty().take(MAX_TEXT_LENGTH)
                val clickable = node.isClickable
                val editable = node.isEditable
                val scrollable = node.isScrollable
                val scrollActions = readScrollActions(node)

                val isMeaningful =
                    text.isNotEmpty() ||
                        desc.isNotEmpty() ||
                        clickable ||
                        editable ||
                        scrollable

                if (isMeaningful) {
                    val left = tempBounds.left.coerceAtLeast(0)
                    val top = tempBounds.top.coerceAtLeast(0)
                    val right = if (screenWidth > 0) {
                        tempBounds.right.coerceAtMost(screenWidth)
                    } else {
                        tempBounds.right
                    }
                    val bottom = if (screenHeight > 0) {
                        tempBounds.bottom.coerceAtMost(screenHeight)
                    } else {
                        tempBounds.bottom
                    }

                    if (right > left && bottom > top) {
                        outNodes.add(
                            UiNodeSnapshot(
                                id = outNodes.size + 1,
                                text = text,
                                desc = desc,
                                className = simplifyClassName(node.className?.toString()),
                                clickable = clickable,
                                editable = editable,
                                bounds = intArrayOf(left, top, right, bottom),
                                scrollable = scrollable,
                                viewId = node.viewIdResourceName,
                                scrollActions = scrollActions,
                            ),
                        )
                    }
                }
            }
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (outNodes.size >= MAX_NODES) break
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            } ?: continue

            try {
                traverse(
                    node = child,
                    depth = depth + 1,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                    tempBounds = tempBounds,
                    outNodes = outNodes,
                )
            } finally {
                recycleIfNeeded(child)
            }
        }
    }

    private fun simplifyClassName(rawClassName: String?): String {
        if (rawClassName.isNullOrBlank()) return "View"
        return rawClassName.substringAfterLast('.')
    }

    @Suppress("DEPRECATION")
    private fun readScrollActions(node: AccessibilityNodeInfo) =
        node.actionList.mapNotNull { action ->
            when (action.id) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> ScrollAction.FORWARD
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> ScrollAction.BACKWARD
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id -> ScrollAction.UP
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id -> ScrollAction.DOWN
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id -> ScrollAction.LEFT
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id -> ScrollAction.RIGHT
                AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_UP.id -> ScrollAction.PAGE_UP
                AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_DOWN.id -> ScrollAction.PAGE_DOWN
                AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT.id -> ScrollAction.PAGE_LEFT
                AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT.id -> ScrollAction.PAGE_RIGHT
                else -> null
            }
        }.toSet()

    @Suppress("DEPRECATION")
    private fun recycleIfNeeded(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            try {
                node.recycle()
            } catch (_: Exception) {
            }
        }
    }
}
