package com.example.sahayogi_sathi.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.sahayogi_sathi.model.UiScreenSnapshot
import com.example.sahayogi_sathi.overlay.OverlayManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Core AccessibilityService for Sahayogi Sathi.
 *
 * - Exposes the active instance so [OverlayManager] can attach `TYPE_ACCESSIBILITY_OVERLAY`.
 * - Reads and flattens the live UI tree via [UiTreeSerializer] on window state/content/scroll
 *   events, throttling noisy updates so the device stays responsive.
 * - Logs simplified JSON snapshots to Logcat under tag [TREE_LOG_TAG] when debug logging is on.
 */
class SathiAccessibilityService : AccessibilityService() {

    private var lastCaptureTimeMillis: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isServiceConnected.value = true
        Log.i(TAG, "SathiAccessibilityService connected")
        captureAndPublish(eventType = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, fallbackPkg = "")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val eventType = event.eventType
        val isWindowChange = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val isTrackedEvent =
            isWindowChange ||
                eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED

        if (!isTrackedEvent) return

        val now = System.currentTimeMillis()
        if (!isWindowChange && (now - lastCaptureTimeMillis) < CONTENT_THROTTLE_MS) {
            return
        }

        val fallbackPkg = event.packageName?.toString().orEmpty()
        captureAndPublish(eventType = eventType, fallbackPkg = fallbackPkg)
    }

    override fun onInterrupt() {
        Log.w(TAG, "SathiAccessibilityService interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        clearServiceReference()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearServiceReference()
        super.onDestroy()
    }

    /**
     * Triggers an immediate UI tree capture outside of an event callback.
     */
    fun captureSnapshotNow(ignoreSelfPackage: Boolean = true): UiScreenSnapshot? =
        captureAndPublish(
            eventType = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            fallbackPkg = "",
            ignoreSelfPackage = ignoreSelfPackage,
        )

    private fun captureAndPublish(
        eventType: Int,
        fallbackPkg: String,
        ignoreSelfPackage: Boolean = true,
    ): UiScreenSnapshot? {
        val root = try {
            rootInActiveWindow
        } catch (e: Exception) {
            Log.w(TAG, "Unable to access rootInActiveWindow: ${e.message}")
            null
        } ?: return null

        val rootPkg = root.packageName?.toString().orEmpty()
        if (ignoreSelfPackage && (rootPkg == packageName || (rootPkg.isBlank() && fallbackPkg == packageName))) {
            recycleRootIfNeeded(root)
            return null
        }

        val (screenWidth, screenHeight) = getScreenDimensions()
        val snapshot = try {
            UiTreeSerializer.capture(
                rootNode = root,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                fallbackPackageName = fallbackPkg,
            )
        } finally {
            recycleRootIfNeeded(root)
        } ?: return null

        lastCaptureTimeMillis = snapshot.timestampMillis
        _latestSnapshot.value = snapshot

        val compactJson = snapshot.toJson(prettyPrint = false)
        _latestSnapshotJson.value = snapshot.toJson(prettyPrint = true)

        if (_debugLoggingEnabled.value) {
            val eventLabel = eventTypeName(eventType)
            logChunked(
                tag = TREE_LOG_TAG,
                header = "[$eventLabel] pkg=${snapshot.packageName} nodes=${snapshot.nodes.size}",
                body = compactJson,
            )
        }

        return snapshot
    }

    private fun getScreenDimensions(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return 0 to 0
        val bounds = wm.currentWindowMetrics.bounds
        return bounds.width() to bounds.height()
    }

    @Suppress("DEPRECATION")
    private fun recycleRootIfNeeded(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            try {
                node.recycle()
            } catch (_: Exception) {
            }
        }
    }

    private fun logChunked(tag: String, header: String, body: String) {
        Log.d(tag, header)
        if (body.length <= LOGCAT_CHUNK_SIZE) {
            Log.d(tag, body)
            return
        }
        var start = 0
        var chunkIndex = 1
        while (start < body.length) {
            val end = (start + LOGCAT_CHUNK_SIZE).coerceAtMost(body.length)
            Log.d(tag, "(part $chunkIndex) ${body.substring(start, end)}")
            start = end
            chunkIndex++
        }
    }

    private fun eventTypeName(eventType: Int): String = when (eventType) {
        AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> "WINDOW_STATE"
        AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> "CONTENT_CHANGED"
        AccessibilityEvent.TYPE_VIEW_SCROLLED -> "VIEW_SCROLLED"
        else -> "EVENT_$eventType"
    }

    private fun clearServiceReference() {
        OverlayManager.hide()
        if (instance === this) {
            instance = null
        }
        _isServiceConnected.value = false
        Log.i(TAG, "SathiAccessibilityService disconnected")
    }

    companion object {
        private const val TAG = "SathiAccessibility"
        const val TREE_LOG_TAG = "SathiUiTree"
        private const val CONTENT_THROTTLE_MS = 350L
        private const val LOGCAT_CHUNK_SIZE = 3500

        @Volatile
        var instance: SathiAccessibilityService? = null
            private set

        private val _isServiceConnected = MutableStateFlow(false)
        val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

        private val _debugLoggingEnabled = MutableStateFlow(true)
        val debugLoggingEnabled: StateFlow<Boolean> = _debugLoggingEnabled.asStateFlow()

        private val _latestSnapshot = MutableStateFlow<UiScreenSnapshot?>(null)
        val latestSnapshot: StateFlow<UiScreenSnapshot?> = _latestSnapshot.asStateFlow()

        private val _latestSnapshotJson = MutableStateFlow("")
        val latestSnapshotJson: StateFlow<String> = _latestSnapshotJson.asStateFlow()

        fun setDebugLoggingEnabled(enabled: Boolean) {
            _debugLoggingEnabled.value = enabled
            Log.i(TAG, "UI tree Logcat debug logging set to $enabled")
        }
    }
}
