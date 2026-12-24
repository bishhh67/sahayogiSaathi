package com.sahayogisathi.app.ui.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import com.sahayogisathi.app.core.AppLog
import com.sahayogisathi.app.screen.AccessibilityBridge
import com.sahayogisathi.app.screen.ScreenBounds
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Abstraction over the visual teaching overlay so [TeachingOrchestrator] is unit-testable. */
interface OverlayPort {
    fun showHighlight(bounds: ScreenBounds, instruction: String, onCancel: (() -> Unit)? = null)
    fun hideHighlight()
}

/**
 * Manages attaching/updating/removing [HighlightOverlayView] and a small touchable Cancel button.
 *
 * Uses `TYPE_ACCESSIBILITY_OVERLAY` (via the active [SahayogiAccessibilityService] WindowManager)
 * when available so it works cleanly above third-party apps; falls back to `TYPE_APPLICATION_OVERLAY`
 * when `SYSTEM_ALERT_WINDOW` is granted.
 */
@Singleton
class OverlayController @Inject constructor(
    @ApplicationContext private val appContext: Context,
) : OverlayPort {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var attachedWindowManager: WindowManager? = null
    private var highlightView: HighlightOverlayView? = null
    private var cancelButton: Button? = null

    override fun showHighlight(bounds: ScreenBounds, instruction: String, onCancel: (() -> Unit)?) {
        runOnMain {
            val (wm, windowType, viewContext) = resolveOverlayHost() ?: run {
                AppLog.w(TAG, "Cannot show highlight: neither accessibility service nor overlay permission available")
                return@runOnMain
            }

            if (highlightView == null || attachedWindowManager !== wm) {
                removeViewsInternal()
                attachedWindowManager = wm
                val view = HighlightOverlayView(viewContext)
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    windowType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                )
                runCatching { wm.addView(view, params) }
                    .onSuccess { highlightView = view }
                    .onFailure { AppLog.e(TAG, "Failed to attach HighlightOverlayView", it) }

                if (onCancel != null) {
                    attachCancelPill(wm, windowType, viewContext, onCancel)
                }
            } else if (onCancel != null) {
                cancelButton?.setOnClickListener {
                    hideHighlight()
                    onCancel()
                }
            }

            highlightView?.showTarget(bounds, instruction)
        }
    }

    override fun hideHighlight() {
        runOnMain {
            highlightView?.clearTarget()
            removeViewsInternal()
        }
    }

    private fun attachCancelPill(
        wm: WindowManager,
        windowType: Int,
        ctx: Context,
        onCancel: () -> Unit,
    ) {
        val density = ctx.resources.displayMetrics.density
        val btn = Button(ctx).apply {
            text = "✕ रोक्नुहोस्"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            isAllCaps = false
            setPadding((18 * density).toInt(), (10 * density).toInt(), (18 * density).toInt(), (10 * density).toInt())
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#FFC4122F"))
                cornerRadius = 28f * density
                setStroke((2 * density).toInt(), Color.WHITE)
            }
            setOnClickListener {
                hideHighlight()
                onCancel()
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = (16 * density).toInt()
            y = (44 * density).toInt()
        }
        runCatching { wm.addView(btn, params) }
            .onSuccess { cancelButton = btn }
            .onFailure { AppLog.w(TAG, "Failed to attach cancel pill", it) }
    }

    private fun removeViewsInternal() {
        val wm = attachedWindowManager
        highlightView?.let { v -> runCatching { wm?.removeView(v) } }
        cancelButton?.let { b -> runCatching { wm?.removeView(b) } }
        highlightView = null
        cancelButton = null
        attachedWindowManager = null
    }

    private fun resolveOverlayHost(): Triple<WindowManager, Int, Context>? {
        val a11yService = AccessibilityBridge.getService()
        if (a11yService != null) {
            val wm = a11yService.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            return Triple(wm, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, a11yService)
        }
        if (Settings.canDrawOverlays(appContext)) {
            val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            return Triple(wm, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, appContext)
        }
        return null
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    companion object {
        private const val TAG = "OverlayCtrl"
    }
}
