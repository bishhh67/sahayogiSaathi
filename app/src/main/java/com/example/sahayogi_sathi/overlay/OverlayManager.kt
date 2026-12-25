package com.example.sahayogi_sathi.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import com.example.sahayogi_sathi.accessibility.SathiAccessibilityService

private enum class OverlayWindowMode {
    NONE,
    ACCESSIBILITY_OVERLAY,
    APPLICATION_OVERLAY,
}

internal object OverlayPausePolicy {
    fun shouldHideHighlightOnPause(
        command: OverlayCommand,
        panelOverlayActive: Boolean,
    ): Boolean = !panelOverlayActive && command is OverlayCommand.HighlightRect
}

/**
 * Manages a single full-screen, non-touchable, non-focusable overlay window
 * via [WindowManager]. Prefers `TYPE_ACCESSIBILITY_OVERLAY` when the
 * [SathiAccessibilityService] is connected (best compatibility on MIUI 12.5.7)
 * and falls back to `TYPE_APPLICATION_OVERLAY` if granted.
 */
object OverlayManager {

    private const val TAG = "OverlayManager"
    private val mainHandler = Handler(Looper.getMainLooper())

    private var windowManager: WindowManager? = null
    private var overlayView: GuidanceOverlayView? = null
    private var attachedWindowMode: OverlayWindowMode = OverlayWindowMode.NONE
    private var currentCommand: OverlayCommand = OverlayCommand.None
    private var isPanelOverlayActive: Boolean = false

    fun showHighlight(context: Context, screenBounds: RectF): Boolean =
        show(context, OverlayCommand.HighlightRect(screenBounds))

    fun showSwipeUp(context: Context): Boolean =
        show(context, OverlayCommand.SwipeUp)

    fun showScrollDown(context: Context): Boolean =
        show(context, OverlayCommand.ScrollDown)

    fun showScrollUp(context: Context): Boolean =
        show(context, OverlayCommand.ScrollUp)

    fun showSwipeLeft(context: Context): Boolean =
        show(context, OverlayCommand.SwipeLeft)

    fun showSwipeRight(context: Context): Boolean =
        show(context, OverlayCommand.SwipeRight)

    fun showBackGesture(context: Context): Boolean =
        show(context, OverlayCommand.BackGesture)

    fun showBackButtonHint(context: Context): Boolean =
        show(context, OverlayCommand.BackButtonHint)

    fun showNotificationPanelSwipeUp(context: Context): Boolean {
        isPanelOverlayActive = true
        return show(context, OverlayCommand.SwipeUp)
    }

    fun hideHighlight() {
        runOnMain {
            if (OverlayPausePolicy.shouldHideHighlightOnPause(currentCommand, isPanelOverlayActive)) {
                hideInternal()
            }
        }
    }

    fun clearNotificationPanelSwipeUp() {
        runOnMain {
            if (isPanelOverlayActive) {
                isPanelOverlayActive = false
                hideInternal()
            }
        }
    }

    fun show(context: Context, command: OverlayCommand): Boolean {
        if (command is OverlayCommand.None) {
            hide()
            return true
        }

        val appContext = context.applicationContext
        val service = SathiAccessibilityService.instance
        val targetMode = when {
            service != null -> OverlayWindowMode.ACCESSIBILITY_OVERLAY
            Settings.canDrawOverlays(appContext) -> OverlayWindowMode.APPLICATION_OVERLAY
            else -> OverlayWindowMode.NONE
        }

        if (targetMode == OverlayWindowMode.NONE) {
            Log.w(TAG, "Cannot show overlay: required permission is missing")
            return false
        }

        val hostContext: Context = service ?: appContext
        runOnMain {
            attachIfNeeded(hostContext, targetMode)
            currentCommand = command
            overlayView?.setCommand(command)
        }
        return true
    }

    fun hide() {
        runOnMain {
            isPanelOverlayActive = false
            hideInternal()
        }
    }

    private fun hideInternal() {
        currentCommand = OverlayCommand.None
        overlayView?.let { view ->
            view.setCommand(OverlayCommand.None)
            try {
                windowManager?.removeViewImmediate(view)
            } catch (e: IllegalArgumentException) {
                Log.d(TAG, "Overlay view already detached: ${e.message}")
            }
        }
        overlayView = null
        windowManager = null
        attachedWindowMode = OverlayWindowMode.NONE
    }

    private fun attachIfNeeded(hostContext: Context, targetMode: OverlayWindowMode) {
        if (overlayView != null && attachedWindowMode == targetMode) {
            return
        }

        // Detach existing window before switching overlay window type
        if (overlayView != null) {
            try {
                windowManager?.removeViewImmediate(overlayView)
            } catch (_: Exception) {
            }
            overlayView = null
            windowManager = null
            attachedWindowMode = OverlayWindowMode.NONE
        }

        val wm = hostContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val view = GuidanceOverlayView(hostContext)
        val layoutType = when (targetMode) {
            OverlayWindowMode.ACCESSIBILITY_OVERLAY ->
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            OverlayWindowMode.APPLICATION_OVERLAY ->
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            OverlayWindowMode.NONE -> return
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            layoutType,
            // CRITICAL: Keep overlay strictly non-focusable and non-touchable so user taps
            // always pass straight through to the app underneath.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        try {
            wm.addView(view, params)
            windowManager = wm
            overlayView = view
            attachedWindowMode = targetMode
            Log.i(TAG, "Overlay attached using $targetMode")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach overlay window ($targetMode): ${e.message}", e)
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
