package com.sahayogisathi.app.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.nlu.ScrollDirection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference

/**
 * Process-wide bridge to the currently running [SahayogiAccessibilityService], if enabled.
 * Keeps only a weak reference to the service so it can never leak across service restarts.
 */
object AccessibilityBridge {
    private var serviceRef: WeakReference<SahayogiAccessibilityService>? = null

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _foregroundPackage = MutableStateFlow("")
    val foregroundPackage: StateFlow<String> = _foregroundPackage.asStateFlow()

    private val _screenChanges = MutableSharedFlow<ScreenChangeEvent>(extraBufferCapacity = 32)
    val screenChanges: SharedFlow<ScreenChangeEvent> = _screenChanges.asSharedFlow()

    internal fun attach(service: SahayogiAccessibilityService) {
        serviceRef = WeakReference(service)
        _isConnected.value = true
        AppLog.i("A11yBridge", "Accessibility service connected")
    }

    internal fun detach(service: SahayogiAccessibilityService) {
        if (serviceRef?.get() === service) {
            serviceRef = null
            _isConnected.value = false
            AppLog.i("A11yBridge", "Accessibility service disconnected")
        }
    }

    internal fun onScreenEvent(packageName: String, eventType: Int) {
        if (packageName.isNotBlank()) {
            _foregroundPackage.value = packageName
        }
        _screenChanges.tryEmit(
            ScreenChangeEvent(
                packageName = packageName,
                eventType = eventType,
                timestampMs = System.currentTimeMillis(),
            ),
        )
    }

    fun getService(): SahayogiAccessibilityService? = serviceRef?.get()
}

/**
 * Genuine Android [AccessibilityService] for Sahayogi Sathi.
 *
 * Responsibilities:
 * 1. Detect active foreground application and screen transitions.
 * 2. Extract the visible UI node tree into [ScreenSnapshot]s.
 * 3. Perform ONLY permitted, validated accessibility actions (click, scroll, back, home, type).
 * 4. Capture screenshots on API 30+ for offline ML Kit OCR fallback when accessibility nodes are sparse.
 */
class SahayogiAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val extractor = ScreenTreeExtractor()

    override fun onServiceConnected() {
        super.onServiceConnected()
        AccessibilityBridge.attach(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        AccessibilityBridge.onScreenEvent(pkg, event.eventType)
    }

    override fun onInterrupt() {
        AppLog.w(TAG, "Accessibility service interrupted")
    }

    override fun onDestroy() {
        extractor.clearCache()
        AccessibilityBridge.detach(this)
        super.onDestroy()
    }

    /** Captures a fresh [ScreenSnapshot] from the active window on the main thread. */
    suspend fun captureSnapshot(): ScreenSnapshot {
        val deferred = CompletableDeferred<ScreenSnapshot>()
        runOnMain {
            val metrics = resources.displayMetrics
            val root = try {
                rootInActiveWindow
            } catch (t: Throwable) {
                AppLog.w(TAG, "rootInActiveWindow threw", t)
                null
            }
            val pkg = root?.packageName?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: AccessibilityBridge.foregroundPackage.value
            val snap = extractor.extract(
                root = root,
                fallbackPackage = pkg,
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels,
            )
            deferred.complete(snap)
        }
        return deferred.await()
    }

    fun performBack(): Boolean = runCatching {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }.getOrDefault(false)

    fun performHome(): Boolean = runCatching {
        performGlobalAction(GLOBAL_ACTION_HOME)
    }.getOrDefault(false)

    /** Clicks a node by its snapshot ID, falling back to a single-point gesture at its bounds if needed. */
    suspend fun clickNode(nodeId: String, fallbackBounds: ScreenBounds? = null): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        runOnMain {
            val live = extractor.getLiveNode(nodeId)
            val clicked = if (live != null) {
                var target: AccessibilityNodeInfo? = live
                var success = false
                var hops = 0
                while (target != null && hops < 5) {
                    if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        success = true
                        break
                    }
                    target = target.parent
                    hops++
                }
                success
            } else {
                false
            }

            if (clicked) {
                deferred.complete(true)
            } else if (fallbackBounds != null && !fallbackBounds.isEmpty) {
                dispatchTapGesture(fallbackBounds.centerX.toFloat(), fallbackBounds.centerY.toFloat()) { ok ->
                    deferred.complete(ok)
                }
            } else {
                deferred.complete(false)
            }
        }
        return deferred.await()
    }

    suspend fun scrollScreen(direction: ScrollDirection): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        runOnMain {
            val root = runCatching { rootInActiveWindow }.getOrNull()
            val scrollable = root?.let { findFirstScrollable(it, 0) }
            val action = when (direction) {
                ScrollDirection.DOWN, ScrollDirection.RIGHT -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                ScrollDirection.UP, ScrollDirection.LEFT -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (scrollable != null && scrollable.performAction(action)) {
                deferred.complete(true)
            } else {
                // Gesture swipe fallback for non-standard scrollable containers
                val w = resources.displayMetrics.widthPixels.toFloat()
                val h = resources.displayMetrics.heightPixels.toFloat()
                val (x1, y1, x2, y2) = when (direction) {
                    ScrollDirection.DOWN -> listOf(w * 0.5f, h * 0.72f, w * 0.5f, h * 0.28f)
                    ScrollDirection.UP -> listOf(w * 0.5f, h * 0.28f, w * 0.5f, h * 0.72f)
                    ScrollDirection.LEFT -> listOf(w * 0.8f, h * 0.5f, w * 0.2f, h * 0.5f)
                    ScrollDirection.RIGHT -> listOf(w * 0.2f, h * 0.5f, w * 0.8f, h * 0.5f)
                }
                dispatchSwipeGesture(x1, y1, x2, y2) { ok -> deferred.complete(ok) }
            }
        }
        return deferred.await()
    }

    suspend fun setTextOnNode(nodeId: String, text: String): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        runOnMain {
            val node = extractor.getLiveNode(nodeId)
                ?: runCatching { rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
            if (node == null || node.isPassword) {
                deferred.complete(false)
                return@runOnMain
            }
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            deferred.complete(ok)
        }
        return deferred.await()
    }

    /** Captures a screenshot via AccessibilityService.takeScreenshot on Android 11+ (API 30+). */
    suspend fun captureScreenshotBitmap(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            AppLog.d(TAG, "takeScreenshot requires API 30+; skipping OCR screenshot")
            return null
        }
        val deferred = CompletableDeferred<Bitmap?>()
        runOnMain {
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val bmp = try {
                                val hw = Bitmap.wrapHardwareBuffer(
                                    screenshot.hardwareBuffer,
                                    screenshot.colorSpace,
                                )
                                val copy = hw?.copy(Bitmap.Config.ARGB_8888, false)
                                hw?.recycle()
                                screenshot.hardwareBuffer.close()
                                copy
                            } catch (t: Throwable) {
                                AppLog.w(TAG, "Failed to wrap screenshot bitmap", t)
                                null
                            }
                            deferred.complete(bmp)
                        }

                        override fun onFailure(errorCode: Int) {
                            AppLog.w(TAG, "takeScreenshot failed errorCode=$errorCode")
                            deferred.complete(null)
                        }
                    },
                )
            } catch (t: Throwable) {
                AppLog.w(TAG, "takeScreenshot threw", t)
                deferred.complete(null)
            }
        }
        return withTimeoutOrNull(3_000L) { deferred.await() }
    }

    private fun findFirstScrollable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 16) return null
        if (node.isScrollable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            val found = findFirstScrollable(child, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun dispatchTapGesture(x: Float, y: Float, onComplete: (Boolean) -> Unit) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) = onComplete(true)
                override fun onCancelled(gestureDescription: GestureDescription?) = onComplete(false)
            },
            mainHandler,
        )
        if (!dispatched) onComplete(false)
    }

    private fun dispatchSwipeGesture(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        onComplete: (Boolean) -> Unit,
    ) {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) = onComplete(true)
                override fun onCancelled(gestureDescription: GestureDescription?) = onComplete(false)
            },
            mainHandler,
        )
        if (!dispatched) onComplete(false)
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    companion object {
        private const val TAG = "SahayogiA11y"
    }
}
