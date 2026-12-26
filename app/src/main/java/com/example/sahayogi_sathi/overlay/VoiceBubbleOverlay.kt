package com.example.sahayogi_sathi.overlay

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

enum class VoiceBubbleState {
    /** Soft pulsing teal/green halo waiting for "Babu" / "Sathi". */
    IDLE_LISTENING,

    /** Bright amber/blue expansion with animated waveform dots while capturing speech. */
    ACTIVE_HEARING,

    /** Calm glowing halo while TTS speaks instructions. */
    SPEAKING,

    /** Visible checking state while a short local or LLM resolution runs. */
    CHECKING,

    /** Dimmed gray when paused/muted. */
    MUTED,
}

/**
 * Floating, draggable circular bubble (~60dp) rendered via [WindowManager]
 * using `TYPE_APPLICATION_OVERLAY` + `FLAG_NOT_FOCUSABLE`.
 *
 * Snaps neatly to the left or right screen edge when dragged so it never blocks
 * WhatsApp or YouTube buttons. Tap toggles pause/resume as an emergency fallback.
 */
object VoiceBubbleOverlay {

    private const val TAG = "SathiVoiceService"
    private const val PREFS_NAME = "voice_bubble_overlay"
    private const val KEY_SIDE_RIGHT = "side_right"
    private const val KEY_Y_FRACTION = "y_fraction"
    private const val BUBBLE_SIZE_DP = 60f
    private const val EDGE_MARGIN_DP = 10f
    private const val DEFAULT_Y_FRACTION = 0.28f

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var bubbleView: VoiceBubbleView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null
    private var currentState: VoiceBubbleState = VoiceBubbleState.IDLE_LISTENING
    private var onTapListener: (() -> Unit)? = null

    val isAttached: Boolean
        get() = bubbleView != null

    fun show(
        context: Context,
        initialState: VoiceBubbleState = VoiceBubbleState.IDLE_LISTENING,
        onTap: (() -> Unit)? = null,
    ): Boolean {
        val appContext = context.applicationContext
        if (!Settings.canDrawOverlays(appContext)) {
            Log.w(TAG, "Cannot show voice bubble: SYSTEM_ALERT_WINDOW permission missing")
            return false
        }

        onTapListener = onTap
        currentState = initialState
        runOnMain {
            attachInternal(appContext)
            bubbleView?.setBubbleState(currentState)
        }
        return true
    }

    fun updateState(state: VoiceBubbleState) {
        currentState = state
        runOnMain {
            bubbleView?.setBubbleState(state)
        }
    }

    fun hide() {
        runOnMain {
            snapAnimator?.cancel()
            snapAnimator = null
            bubbleView?.let { view ->
                view.stopAnimations()
                try {
                    windowManager?.removeViewImmediate(view)
                } catch (e: IllegalArgumentException) {
                    Log.d(TAG, "Voice bubble already detached: ${e.message}")
                }
            }
            bubbleView = null
            windowManager = null
            layoutParams = null
            onTapListener = null
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachInternal(context: Context) {
        if (bubbleView != null) return

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val density = context.resources.displayMetrics.density
        val sizePx = (BUBBLE_SIZE_DP * density).toInt()
        val edgeMarginPx = (EDGE_MARGIN_DP * density).toInt()
        val screenBounds = wm.currentWindowMetrics.bounds
        val screenWidth = screenBounds.width().coerceAtLeast(sizePx + edgeMarginPx * 2)
        val screenHeight = screenBounds.height().coerceAtLeast(sizePx + edgeMarginPx * 2)

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sideRight = prefs.getBoolean(KEY_SIDE_RIGHT, true)
        val yFraction = prefs.getFloat(KEY_Y_FRACTION, DEFAULT_Y_FRACTION).coerceIn(0.10f, 0.80f)

        val initialX = if (sideRight) {
            screenWidth - sizePx - edgeMarginPx
        } else {
            edgeMarginPx
        }
        val initialY = ((screenHeight - sizePx) * yFraction).toInt()
            .coerceIn(edgeMarginPx * 3, (screenHeight - sizePx - edgeMarginPx * 4).coerceAtLeast(edgeMarginPx * 3))

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        val view = VoiceBubbleView(context).apply {
            setBubbleState(currentState)
            contentDescription = "Listening for the wake word"
        }

        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var isDragging = false

        view.setOnTouchListener { v, event ->
            val currentParams = layoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = currentParams.x
                    startY = currentParams.y
                    isDragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                    }
                    if (isDragging) {
                        val metricsBounds = wm.currentWindowMetrics.bounds
                        val maxX = (metricsBounds.width() - sizePx).coerceAtLeast(0)
                        val maxY = (metricsBounds.height() - sizePx - edgeMarginPx * 2).coerceAtLeast(0)
                        currentParams.x = (startX + dx.toInt()).coerceIn(0, maxX)
                        currentParams.y = (startY + dy.toInt()).coerceIn(edgeMarginPx * 2, maxY)
                        safeUpdateLayout(wm, v, currentParams)
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!isDragging && event.actionMasked == MotionEvent.ACTION_UP) {
                        v.performClick()
                        onTapListener?.invoke()
                    } else {
                        snapToNearestEdge(context, wm, v, currentParams, sizePx, edgeMarginPx)
                    }
                    true
                }

                else -> false
            }
        }

        try {
            wm.addView(view, params)
            windowManager = wm
            bubbleView = view
            layoutParams = params
            Log.i(TAG, "VoiceBubbleOverlay attached at ($initialX, $initialY)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach VoiceBubbleOverlay: ${e.message}", e)
        }
    }

    private fun snapToNearestEdge(
        context: Context,
        wm: WindowManager,
        view: View,
        params: WindowManager.LayoutParams,
        sizePx: Int,
        edgeMarginPx: Int,
    ) {
        val bounds = wm.currentWindowMetrics.bounds
        val screenWidth = bounds.width().coerceAtLeast(sizePx + edgeMarginPx * 2)
        val screenHeight = bounds.height().coerceAtLeast(sizePx + edgeMarginPx * 2)
        val centerX = params.x + sizePx / 2
        val snapRight = centerX >= screenWidth / 2
        val targetX = if (snapRight) {
            screenWidth - sizePx - edgeMarginPx
        } else {
            edgeMarginPx
        }

        val yFraction = params.y.toFloat() / (screenHeight - sizePx).coerceAtLeast(1)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SIDE_RIGHT, snapRight)
            .putFloat(KEY_Y_FRACTION, yFraction.coerceIn(0.10f, 0.80f))
            .apply()

        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                safeUpdateLayout(wm, view, params)
            }
            start()
        }
    }

    private fun safeUpdateLayout(wm: WindowManager, view: View, params: WindowManager.LayoutParams) {
        try {
            if (view.isAttachedToWindow) {
                wm.updateViewLayout(view, params)
            }
        } catch (e: IllegalArgumentException) {
            Log.d(TAG, "Skipped bubble layout update: ${e.message}")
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

private class VoiceBubbleView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density
    private var state: VoiceBubbleState = VoiceBubbleState.IDLE_LISTENING
    private var running = false
    private val frameTickRunnable: Runnable = object : Runnable {
        override fun run() {
            if (running) {
                invalidate()
                postOnAnimationDelayed(this, FRAME_DELAY_MS)
            }
        }
    }

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
    }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.2f * density
    }
    private val micRect = RectF()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        postInvalidateOnAnimation()
        postOnAnimationDelayed(frameTickRunnable, FRAME_DELAY_MS)
    }

    override fun onDetachedFromWindow() {
        stopAnimations()
        super.onDetachedFromWindow()
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    fun setBubbleState(newState: VoiceBubbleState) {
        if (state == newState) return
        state = newState
        contentDescription = when (newState) {
            VoiceBubbleState.CHECKING -> "Checking your request"
            VoiceBubbleState.ACTIVE_HEARING -> "Listening for your request"
            VoiceBubbleState.SPEAKING -> "Speaking instructions"
            VoiceBubbleState.IDLE_LISTENING -> "Listening for the wake word"
            VoiceBubbleState.MUTED -> "Voice listener paused"
        }
        invalidate()
    }

    fun stopAnimations() {
        running = false
        removeCallbacks(frameTickRunnable)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxRadius = (width.coerceAtMost(height) / 2f) - density
        val coreRadius = maxRadius * 0.68f
        val t = (SystemClock.elapsedRealtime() % 2400L) / 2400f
        val wave = (sin(t * Math.PI * 2.0) * 0.5 + 0.5).toFloat()

        when (state) {
            VoiceBubbleState.IDLE_LISTENING -> {
                val haloRadius = coreRadius + (maxRadius - coreRadius) * (0.35f + 0.55f * wave)
                haloPaint.color = Color.argb((48 + 48 * wave).toInt(), 15, 165, 138)
                canvas.drawCircle(cx, cy, haloRadius, haloPaint)

                bodyPaint.color = Color.rgb(15, 107, 92)
                canvas.drawCircle(cx, cy, coreRadius, bodyPaint)

                ringPaint.color = Color.argb(190, 108, 211, 190)
                canvas.drawCircle(cx, cy, coreRadius, ringPaint)

                drawMinimalMic(canvas, cx, cy, coreRadius * 0.48f, muted = false)
            }

            VoiceBubbleState.ACTIVE_HEARING -> {
                val pulse = (sin(t * Math.PI * 6.0) * 0.5 + 0.5).toFloat()
                val haloRadius = coreRadius + (maxRadius - coreRadius) * (0.55f + 0.45f * pulse)
                haloPaint.color = Color.argb((95 + 75 * pulse).toInt(), 245, 158, 11)
                canvas.drawCircle(cx, cy, haloRadius, haloPaint)

                bodyPaint.color = Color.rgb(216, 78, 0)
                canvas.drawCircle(cx, cy, coreRadius * (1.0f + 0.06f * pulse), bodyPaint)

                ringPaint.color = Color.argb(235, 255, 224, 178)
                canvas.drawCircle(cx, cy, coreRadius * (1.0f + 0.06f * pulse), ringPaint)

                drawWaveformDots(canvas, cx, cy, coreRadius, t)
            }

            VoiceBubbleState.SPEAKING -> {
                val calm = (cos(t * Math.PI * 4.0) * 0.5 + 0.5).toFloat()
                val haloRadius = coreRadius + (maxRadius - coreRadius) * (0.45f + 0.5f * calm)
                haloPaint.color = Color.argb((75 + 65 * calm).toInt(), 33, 150, 243)
                canvas.drawCircle(cx, cy, haloRadius, haloPaint)

                bodyPaint.color = Color.rgb(2, 119, 189)
                canvas.drawCircle(cx, cy, coreRadius, bodyPaint)

                ringPaint.color = Color.argb(220, 179, 229, 252)
                canvas.drawCircle(cx, cy, coreRadius, ringPaint)

                drawSpeakingBars(canvas, cx, cy, coreRadius, t)
            }

            VoiceBubbleState.CHECKING -> {
                val calm = (sin(t * Math.PI * 2.0) * 0.5 + 0.5).toFloat()
                haloPaint.color = Color.argb((75 + 45 * calm).toInt(), 0, 150, 136)
                canvas.drawCircle(cx, cy, coreRadius + (maxRadius - coreRadius) * 0.75f, haloPaint)
                bodyPaint.color = Color.rgb(0, 105, 92)
                canvas.drawCircle(cx, cy, coreRadius, bodyPaint)
                ringPaint.color = Color.argb(220, 178, 223, 219)
                canvas.drawCircle(cx, cy, coreRadius, ringPaint)
                drawWaveformDots(canvas, cx, cy, coreRadius, t)
            }

            VoiceBubbleState.MUTED -> {
                bodyPaint.color = Color.rgb(97, 107, 104)
                canvas.drawCircle(cx, cy, coreRadius * 0.94f, bodyPaint)

                ringPaint.color = Color.argb(140, 189, 198, 195)
                canvas.drawCircle(cx, cy, coreRadius * 0.94f, ringPaint)

                drawMinimalMic(canvas, cx, cy, coreRadius * 0.44f, muted = true)
            }
        }
    }

    private fun drawMinimalMic(canvas: Canvas, cx: Float, cy: Float, size: Float, muted: Boolean) {
        val capsuleW = size * 0.55f
        val capsuleH = size * 0.92f
        micRect.set(cx - capsuleW / 2f, cy - capsuleH * 0.65f, cx + capsuleW / 2f, cy + capsuleH * 0.27f)
        glyphPaint.style = Paint.Style.FILL
        glyphPaint.color = if (muted) Color.rgb(218, 224, 222) else Color.WHITE
        canvas.drawRoundRect(micRect, capsuleW / 2f, capsuleW / 2f, glyphPaint)

        glyphPaint.style = Paint.Style.STROKE
        val arcR = capsuleW * 0.85f
        micRect.set(cx - arcR, cy - arcR * 0.55f, cx + arcR, cy + arcR * 0.95f)
        canvas.drawArc(micRect, 0f, 180f, false, glyphPaint)

        val stemTop = cy + arcR * 0.95f
        val stemBottom = stemTop + size * 0.3f
        canvas.drawLine(cx, stemTop, cx, stemBottom, glyphPaint)
        canvas.drawLine(cx - size * 0.34f, stemBottom, cx + size * 0.34f, stemBottom, glyphPaint)

        if (muted) {
            canvas.drawLine(cx - size * 0.6f, cy - size * 0.6f, cx + size * 0.6f, cy + size * 0.6f, glyphPaint)
        }
    }

    private fun drawWaveformDots(canvas: Canvas, cx: Float, cy: Float, coreR: Float, t: Float) {
        glyphPaint.style = Paint.Style.FILL
        glyphPaint.color = Color.WHITE
        val spacing = coreR * 0.36f
        val dotR = 2.6f * density
        for (i in -1..1) {
            val phase = t * Math.PI * 8.0 + i * 1.1
            val dy = sin(phase).toFloat() * (coreR * 0.22f)
            canvas.drawCircle(cx + i * spacing, cy + dy, dotR, glyphPaint)
        }
    }

    private fun drawSpeakingBars(canvas: Canvas, cx: Float, cy: Float, coreR: Float, t: Float) {
        glyphPaint.style = Paint.Style.STROKE
        glyphPaint.color = Color.WHITE
        val spacing = coreR * 0.30f
        for (i in -1..1) {
            val phase = t * Math.PI * 6.0 + i * 0.9
            val h = coreR * (0.20f + 0.22f * ((sin(phase) * 0.5 + 0.5).toFloat()))
            canvas.drawLine(cx + i * spacing, cy - h, cx + i * spacing, cy + h, glyphPaint)
        }
    }

    companion object {
        private const val FRAME_DELAY_MS = 33L // ~30 fps for calm, low-battery pulse
    }
}
