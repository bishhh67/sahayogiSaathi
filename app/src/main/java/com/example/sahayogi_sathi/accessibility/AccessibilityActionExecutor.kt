package com.example.sahayogi_sathi.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import com.example.sahayogi_sathi.model.UiNodeSnapshot
import kotlinx.coroutines.delay
import kotlin.math.abs

sealed interface AutofillResult {
    data class Success(val method: String) : AutofillResult
    data class ExpandedOnly(val reason: String) : AutofillResult
    data class Failed(val reason: String) : AutofillResult
}

/**
 * Executes accessibility actions safely against the live node hierarchy.
 *
 * Milestone 3 priority: Smart Search Bar Autofill using `ACTION_SET_TEXT`,
 * with automatic click-to-expand and clipboard `ACTION_PASTE` fallback.
 */
object AccessibilityActionExecutor {

    private const val TAG = "SathiActionExec"
    private const val EXPAND_POLL_INTERVAL_MS = 140L
    private const val EXPAND_MAX_ATTEMPTS = 16 // ~2.2 seconds
    private const val MAX_SEARCH_DEPTH = 32

    suspend fun autofillSearchBar(
        service: AccessibilityService,
        targetSnapshot: UiNodeSnapshot,
        query: String,
    ): AutofillResult {
        val cleanedQuery = query.trim()
        if (cleanedQuery.isEmpty()) {
            return AutofillResult.Failed("Search query is empty")
        }

        // Fast path: an editable search field is already visible on screen
        val directRoot = safeRoot(service) ?: return AutofillResult.Failed("No active window")
        val directResult = try {
            val matchedNode = findLiveNodeForSnapshot(directRoot, targetSnapshot)
            if (matchedNode != null && matchedNode.isEditable) {
                try {
                    return setTextWithFallback(service, matchedNode, cleanedQuery)
                } finally {
                    recycleIfNeeded(matchedNode)
                }
            }

            // Otherwise, try clicking the search bar/icon to expand its EditText first
            val clickTarget = matchedNode?.let { findClickableSelfOrParent(it) }
            val clicked = if (clickTarget != null) {
                try {
                    clickTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } finally {
                    if (clickTarget !== matchedNode) recycleIfNeeded(clickTarget)
                    recycleIfNeeded(matchedNode)
                }
            } else {
                false
            }
            clicked
        } finally {
            recycleIfNeeded(directRoot)
        }

        if (!directResult) {
            return AutofillResult.Failed("Could not click search bar to expand it")
        }

        Log.i(TAG, "Clicked search bar to expand; waiting for editable field...")

        // Wait briefly for WhatsApp's search EditText to appear and accept text
        repeat(EXPAND_MAX_ATTEMPTS) {
            delay(EXPAND_POLL_INTERVAL_MS)
            val root = safeRoot(service) ?: return@repeat
            try {
                val editableNode = findBestEditableSearchNode(root)
                if (editableNode != null) {
                    try {
                        return setTextWithFallback(service, editableNode, cleanedQuery)
                    } finally {
                        recycleIfNeeded(editableNode)
                    }
                }
            } finally {
                recycleIfNeeded(root)
            }
        }

        return AutofillResult.ExpandedOnly("Search bar opened, but editable field did not appear in time")
    }

    private fun setTextWithFallback(
        context: Context,
        editableNode: AccessibilityNodeInfo,
        query: String,
    ): AutofillResult {
        editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)

        // Primary: ACTION_SET_TEXT
        val args = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                query,
            )
        }
        val setTextOk = editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (setTextOk) {
            editableNode.refresh()
            val currentText = editableNode.text?.toString().orEmpty()
            if (currentText.contains(query, ignoreCase = true) || currentText.isBlank()) {
                Log.i(TAG, "Autofilled '$query' using ACTION_SET_TEXT")
                return AutofillResult.Success("ACTION_SET_TEXT")
            }
        }

        // Fallback: Clipboard + ACTION_PASTE
        Log.w(TAG, "ACTION_SET_TEXT did not succeed; falling back to clipboard ACTION_PASTE")
        return try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return AutofillResult.Failed("ClipboardManager unavailable")
            clipboard.setPrimaryClip(ClipData.newPlainText("Sahayogi Search", query))

            editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val existingLength = editableNode.text?.length ?: 0
            if (existingLength > 0) {
                val selectArgs = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, existingLength)
                }
                editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selectArgs)
            }

            val pasted = editableNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            if (pasted) {
                Log.i(TAG, "Autofilled '$query' using ACTION_PASTE fallback")
                AutofillResult.Success("ACTION_PASTE")
            } else {
                AutofillResult.Failed("Both ACTION_SET_TEXT and ACTION_PASTE were rejected")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Clipboard fallback failed: ${e.message}", e)
            AutofillResult.Failed(e.message ?: "Paste fallback failed")
        }
    }

    private fun findLiveNodeForSnapshot(
        root: AccessibilityNodeInfo,
        target: UiNodeSnapshot,
    ): AccessibilityNodeInfo? {
        val targetBounds = Rect(
            target.bounds[0],
            target.bounds[1],
            target.bounds[2],
            target.bounds[3],
        )
        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = Int.MIN_VALUE

        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_SEARCH_DEPTH) return
            if (node.isVisibleToUser) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val centerDist =
                    abs(rect.centerX() - targetBounds.centerX()) +
                        abs(rect.centerY() - targetBounds.centerY())

                if (centerDist < 220) {
                    var score = 1000 - centerDist
                    if (!target.viewId.isNullOrBlank() && node.viewIdResourceName == target.viewId) {
                        score += 500
                    }
                    if (target.text.isNotBlank() && node.text?.toString()?.trim() == target.text) {
                        score += 300
                    }
                    if (target.desc.isNotBlank() &&
                        node.contentDescription?.toString()?.trim() == target.desc
                    ) {
                        score += 300
                    }
                    if (node.isEditable && target.editable) {
                        score += 400
                    }
                    if (node.isClickable && target.clickable) {
                        score += 100
                    }
                    if (score > bestScore) {
                        bestNode?.let { recycleIfNeeded(it) }
                        bestNode = obtainCopy(node)
                        bestScore = score
                    }
                }
            }

            for (i in 0 until node.childCount) {
                val child = try {
                    node.getChild(i)
                } catch (_: Exception) {
                    null
                } ?: continue
                try {
                    visit(child, depth + 1)
                } finally {
                    recycleIfNeeded(child)
                }
            }
        }

        visit(root, 0)
        return bestNode
    }

    private fun findBestEditableSearchNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = Int.MIN_VALUE

        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_SEARCH_DEPTH) return
            if (node.isVisibleToUser && node.isEditable) {
                val viewId = node.viewIdResourceName?.lowercase().orEmpty()
                val text = node.text?.toString()?.lowercase().orEmpty()
                val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
                val hint = node.hintText?.toString()?.lowercase().orEmpty()

                var score = 100
                if (viewId.contains("search")) score += 400
                if (desc.contains("search") || hint.contains("search") || text.contains("search")) {
                    score += 300
                }
                if (node.isFocused) score += 200

                if (score > bestScore) {
                    bestNode?.let { recycleIfNeeded(it) }
                    bestNode = obtainCopy(node)
                    bestScore = score
                }
            }

            for (i in 0 until node.childCount) {
                val child = try {
                    node.getChild(i)
                } catch (_: Exception) {
                    null
                } ?: continue
                try {
                    visit(child, depth + 1)
                } finally {
                    recycleIfNeeded(child)
                }
            }
        }

        visit(root, 0)
        return bestNode
    }

    private fun findClickableSelfOrParent(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isClickable) return node
        var current = node.parent
        var hops = 0
        while (current != null && hops < 4) {
            if (current.isClickable) return current
            val next = current.parent
            recycleIfNeeded(current)
            current = next
            hops++
        }
        current?.let { recycleIfNeeded(it) }
        return null
    }

    private fun safeRoot(service: AccessibilityService): AccessibilityNodeInfo? = try {
        service.rootInActiveWindow
    } catch (e: Exception) {
        Log.w(TAG, "Unable to read rootInActiveWindow: ${e.message}")
        null
    }

    @Suppress("DEPRECATION")
    private fun obtainCopy(node: AccessibilityNodeInfo): AccessibilityNodeInfo =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            AccessibilityNodeInfo.obtain(node)
        } else {
            AccessibilityNodeInfo(node)
        }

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
