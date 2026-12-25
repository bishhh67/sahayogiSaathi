package com.example.sahayogi_sathi.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.sahayogi_sathi.BuildConfig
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
 */
class SathiAccessibilityService : AccessibilityService() {

    private var lastCaptureElapsedMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isServiceConnected.value = true
        Log.i(TAG, "SathiAccessibilityService connected")
        updateNotificationShadeState()
        captureAndPublish(fallbackPkg = "", source = "service_connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val eventType = event.eventType
        val isWindowChange = eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val isWindowsChange = eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        val isTrackedEvent =
            isWindowChange ||
                isWindowsChange ||
                eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED ||
                eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED

        if (!isTrackedEvent) return

        updateNotificationShadeState()
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val sinceLastCaptureMs = nowElapsedMs - lastCaptureElapsedMs
        if (!isWindowChange && !isWindowsChange && sinceLastCaptureMs < CONTENT_THROTTLE_MS) {
            if (BuildConfig.DEBUG) {
                Log.d(
                    TAG,
                    "screen_event_throttled_elapsed_ms=$nowElapsedMs since_last_capture_ms=$sinceLastCaptureMs",
                )
            }
            return
        }

        val fallbackPkg = event.packageName?.toString().orEmpty()
        val eventName = when (eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> "window_state_changed"
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> "windows_changed"
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> "view_scrolled"
            else -> "window_content_changed"
        }
        captureAndPublish(
            fallbackPkg = fallbackPkg,
            source = eventName,
            eventElapsedMs = nowElapsedMs,
            isScrollEvent = eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED,
            scrollDeltaX = event.scrollDeltaX,
            scrollDeltaY = event.scrollDeltaY,
        )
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
    fun captureSnapshotNow(ignoreSelfPackage: Boolean = true): UiScreenSnapshot? {
        updateNotificationShadeState()
        return captureAndPublish(
            fallbackPkg = "",
            ignoreSelfPackage = ignoreSelfPackage,
            source = "manual_capture",
        )
    }

    fun findSystemBackButtonBounds(): RectF? {
        var backBounds: RectF? = null
        val interactiveWindows = try {
            windows
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to inspect interactive windows for the system Back button", e)
            return null
        }
        for (window in interactiveWindows) {
            try {
                if (backBounds == null && window.type == AccessibilityWindowInfo.TYPE_SYSTEM) {
                    val root = try {
                        window.root
                    } catch (e: SecurityException) {
                        Log.w(TAG, "Unable to inspect a system window for the Back button", e)
                        null
                    }
                    if (root != null) {
                        try {
                            backBounds = findBackControlBounds(root)
                        } finally {
                            recycleRootIfNeeded(root)
                        }
                    }
                }
            } finally {
                recycleWindowIfNeeded(window)
            }
        }
        return backBounds
    }

    private fun updateNotificationShadeState() {
        val (screenWidth, screenHeight) = getScreenDimensions()
        if (screenWidth <= 0 || screenHeight <= 0) return

        val interactiveWindows = try {
            windows
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to inspect interactive windows for the notification panel", e)
            return
        }
        val windowSnapshots = mutableListOf<InteractiveWindowSnapshot>()
        for (window in interactiveWindows) {
            try {
                if (window.type != AccessibilityWindowInfo.TYPE_SYSTEM) continue
                val root = try {
                    window.root
                } catch (e: SecurityException) {
                    Log.w(TAG, "Unable to inspect an interactive window for the notification panel", e)
                    null
                } ?: continue
                try {
                    val bounds = Rect()
                    window.getBoundsInScreen(bounds)
                    windowSnapshots += InteractiveWindowSnapshot(
                        packageName = root.packageName?.toString().orEmpty(),
                        left = bounds.left,
                        top = bounds.top,
                        right = bounds.right,
                        bottom = bounds.bottom,
                    )
                } finally {
                    recycleRootIfNeeded(root)
                }
            } finally {
                recycleWindowIfNeeded(window)
            }
        }

        val panelOpen = NotificationShadeDetector.isOpen(windowSnapshots, screenWidth, screenHeight)
        if (_isNotificationShadeOpen.value != panelOpen) {
            _isNotificationShadeOpen.value = panelOpen
            Log.i(TAG, "Notification panel ${if (panelOpen) "opened" else "closed"}")
        }
    }

    private fun captureAndPublish(
        fallbackPkg: String,
        ignoreSelfPackage: Boolean = true,
        source: String = "manual_capture",
        eventElapsedMs: Long = SystemClock.elapsedRealtime(),
        isScrollEvent: Boolean = false,
        scrollDeltaX: Int = 0,
        scrollDeltaY: Int = 0,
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
                isScrollEvent = isScrollEvent,
                scrollDeltaX = scrollDeltaX,
                scrollDeltaY = scrollDeltaY,
            )
        } finally {
            recycleRootIfNeeded(root)
        } ?: return null

        lastCaptureElapsedMs = SystemClock.elapsedRealtime()
        if (BuildConfig.DEBUG) {
            Log.d(
                TAG,
                "screen_change_elapsed_ms=$eventElapsedMs snapshot_capture_elapsed_ms=$lastCaptureElapsedMs " +
                    "snapshot_epoch_ms=${snapshot.timestampMillis} package=${snapshot.packageName} source=$source",
            )
        }
        _latestSnapshot.value = snapshot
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

    private fun findBackControlBounds(
        node: AccessibilityNodeInfo,
        depth: Int = 0,
    ): RectF? {
        if (depth > MAX_BACK_NODE_DEPTH) return null
        val label = "${node.text} ${node.contentDescription}".trim().lowercase()
        val viewId = node.viewIdResourceName.orEmpty().lowercase()
        val isBackControl = label == "back" ||
            label == "back button" ||
            label.contains("navigate back") ||
            viewId.contains("navigation_bar_back") ||
            viewId.contains("back_button")
        if (isBackControl) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (!bounds.isEmpty) return RectF(bounds)
        }

        for (index in 0 until node.childCount) {
            val child = try {
                node.getChild(index)
            } catch (_: Exception) {
                null
            } ?: continue
            try {
                findBackControlBounds(child, depth + 1)?.let { return it }
            } finally {
                recycleRootIfNeeded(child)
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun recycleWindowIfNeeded(window: AccessibilityWindowInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            window.recycle()
        }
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
        private const val CONTENT_THROTTLE_MS = 350L
        private const val MAX_BACK_NODE_DEPTH = 32

        @Volatile
        var instance: SathiAccessibilityService? = null
            private set

        private val _isServiceConnected = MutableStateFlow(false)
        val isServiceConnected: StateFlow<Boolean> = _isServiceConnected.asStateFlow()

        private val _latestSnapshot = MutableStateFlow<UiScreenSnapshot?>(null)
        val latestSnapshot: StateFlow<UiScreenSnapshot?> = _latestSnapshot.asStateFlow()

        private val _isNotificationShadeOpen = MutableStateFlow(false)
        val isNotificationShadeOpen: StateFlow<Boolean> = _isNotificationShadeOpen.asStateFlow()
    }
}
