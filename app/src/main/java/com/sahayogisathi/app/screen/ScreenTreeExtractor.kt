package com.sahayogisathi.app.screen

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.sahayogisathi.app.core.AppLog
import java.util.concurrent.atomic.AtomicInteger

/**
 * Traverses an [AccessibilityNodeInfo] hierarchy safely and extracts an immutable [ScreenSnapshot].
 *
 * Maintains a snapshot-scoped map of `nodeId -> AccessibilityNodeInfo` so actions only ever
 * operate on the latest snapshot and never reuse stale nodes after a screen transition.
 */
class ScreenTreeExtractor {

    private val nodeCache = HashMap<String, AccessibilityNodeInfo>()
    private var snapshotVersion: Long = 0L

    fun extract(
        root: AccessibilityNodeInfo?,
        fallbackPackage: String,
        screenWidth: Int,
        screenHeight: Int,
    ): ScreenSnapshot {
        clearCache()
        snapshotVersion++
        val now = System.currentTimeMillis()
        if (root == null) {
            return ScreenSnapshot(
                packageName = fallbackPackage,
                timestampMs = now,
                nodes = emptyList(),
                screenWidth = screenWidth,
                screenHeight = screenHeight,
            )
        }

        val pkg = root.packageName?.toString().orEmpty().ifBlank { fallbackPackage }
        val nodes = mutableListOf<ScreenNode>()
        val counter = AtomicInteger(0)

        try {
            traverse(
                node = root,
                depth = 0,
                counter = counter,
                clickableAncestorId = null,
                clickableAncestorBounds = null,
                out = nodes,
            )
        } catch (t: Throwable) {
            AppLog.w(TAG, "Accessibility traversal interrupted safely", t)
        }

        return ScreenSnapshot(
            packageName = pkg,
            timestampMs = now,
            nodes = nodes,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
        )
    }

    fun getLiveNode(nodeId: String): AccessibilityNodeInfo? = nodeCache[nodeId]

    fun clearCache() {
        nodeCache.clear()
    }

    private fun traverse(
        node: AccessibilityNodeInfo,
        depth: Int,
        counter: AtomicInteger,
        clickableAncestorId: String?,
        clickableAncestorBounds: ScreenBounds?,
        out: MutableList<ScreenNode>,
    ) {
        if (depth > MAX_DEPTH || counter.get() >= MAX_NODES) return
        if (!node.isVisibleToUser) return

        val rect = Rect()
        node.getBoundsInScreen(rect)
        val bounds = ScreenBounds(rect.left, rect.top, rect.right, rect.bottom)

        val id = "v${snapshotVersion}_n${counter.incrementAndGet()}"
        val text = node.text?.toString().orEmpty().trim()
        val desc = node.contentDescription?.toString().orEmpty().trim()
        val isClickable = node.isClickable
        val isScrollable = node.isScrollable
        val isEditable = node.isEditable
        val isPassword = node.isPassword

        val effectiveClickableId = if (isClickable) id else clickableAncestorId
        val effectiveClickableBounds = if (isClickable && !bounds.isEmpty) bounds else clickableAncestorBounds

        val isMeaningful = text.isNotEmpty() || desc.isNotEmpty() || isClickable || isScrollable || isEditable || isPassword
        if (isMeaningful && !bounds.isEmpty) {
            nodeCache[id] = node
            out.add(
                ScreenNode(
                    id = id,
                    text = if (isPassword) "" else text, // never copy password characters
                    contentDescription = desc,
                    className = node.className?.toString().orEmpty(),
                    bounds = bounds,
                    isClickable = isClickable,
                    isScrollable = isScrollable,
                    isEnabled = node.isEnabled,
                    isPassword = isPassword,
                    isEditable = isEditable,
                    packageName = node.packageName?.toString().orEmpty(),
                    viewIdResourceName = node.viewIdResourceName,
                    clickableAncestorId = clickableAncestorId,
                    clickableAncestorBounds = clickableAncestorBounds,
                    source = NodeSource.ACCESSIBILITY,
                ),
            )
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            if (counter.get() >= MAX_NODES) break
            val child = try {
                node.getChild(i)
            } catch (_: Throwable) {
                null
            } ?: continue
            traverse(
                node = child,
                depth = depth + 1,
                counter = counter,
                clickableAncestorId = effectiveClickableId,
                clickableAncestorBounds = effectiveClickableBounds,
                out = out,
            )
        }
    }

    companion object {
        private const val TAG = "TreeExtractor"
        private const val MAX_DEPTH = 28
        private const val MAX_NODES = 350
    }
}
