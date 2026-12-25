package com.example.sahayogi_sathi.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import kotlin.math.min

sealed interface OverlayCommand {
    data object None : OverlayCommand

    /**
     * Highlights a target rectangle given in absolute screen pixel coordinates.
     */
    data class HighlightRect(
        val screenBounds: RectF,
        val cornerRadiusPx: Float = 28f,
    ) : OverlayCommand

    /**
     * Shows an animated upward swipe gesture hint anchored near the bottom center.
     */
    data object SwipeUp : OverlayCommand

    /**
     * Shows the finger motion that scrolls a vertical list downward.
     */
    data object ScrollDown : OverlayCommand

    data object ScrollUp : OverlayCommand
    data object SwipeLeft : OverlayCommand
    data object SwipeRight : OverlayCommand
    data object BackGesture : OverlayCommand
    data object BackButtonHint : OverlayCommand
}

/**
 * Transparent, non-interactive Canvas overlay view that renders high-contrast
 * blinking highlight rings and directional gesture arrows over other apps.
 */
class GuidanceOverlayView(context: Context) : View(context) {

    private var command: OverlayCommand = OverlayCommand.None
    private var pulseProgress: Float = 0f
    private var gestureProgress: Float = 0f

    private var pulseAnimator: ValueAnimator? = null
    private var gestureAnimator: ValueAnimator? = null

    private val density = resources.displayMetrics.density
    private val viewLocationOnScreen = IntArray(2)
    private val localRect = RectF()
    private val rippleRect = RectF()
    private val arrowPath = Path()

    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = COLOR_HIGHLIGHT_GLOW
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = COLOR_HIGHLIGHT_CORE
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = COLOR_HIGHLIGHT_FILL
    }

    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = COLOR_HIGHLIGHT_CORE
    }

    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 10f * density
    }

    private val touchDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = COLOR_GESTURE_ACCENT
    }

    private val touchDotBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
        color = Color.WHITE
    }

    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 9f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = COLOR_GESTURE_ACCENT
    }

    private val arrowOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 15f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = COLOR_DARK_OUTLINE
    }

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setCommand(newCommand: OverlayCommand) {
        if (command == newCommand) return
        command = newCommand
        updateAnimators()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimators()
    }

    override fun onDetachedFromWindow() {
        stopAnimators()
        super.onDetachedFromWindow()
    }

    private fun updateAnimators() {
        stopAnimators()
        when (command) {
            is OverlayCommand.None -> Unit
            is OverlayCommand.HighlightRect -> {
                pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 1050L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    interpolator = AccelerateDecelerateInterpolator()
                    addUpdateListener {
                        pulseProgress = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
            is OverlayCommand.SwipeUp,
            is OverlayCommand.ScrollDown,
            is OverlayCommand.ScrollUp,
            is OverlayCommand.SwipeLeft,
            is OverlayCommand.SwipeRight,
            is OverlayCommand.BackGesture,
            is OverlayCommand.BackButtonHint -> {
                gestureAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 1450L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.RESTART
                    interpolator = LinearInterpolator()
                    addUpdateListener {
                        gestureProgress = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }
    }

    private fun stopAnimators() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        gestureAnimator?.cancel()
        gestureAnimator = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return

        when (val cmd = command) {
            is OverlayCommand.None -> Unit
            is OverlayCommand.HighlightRect -> drawHighlightRect(canvas, cmd)
            is OverlayCommand.SwipeUp,
            is OverlayCommand.ScrollDown -> drawVerticalGesture(canvas, upward = true)
            is OverlayCommand.ScrollUp -> drawVerticalGesture(canvas, upward = false)
            is OverlayCommand.SwipeLeft -> drawHorizontalGesture(canvas, leftward = true)
            is OverlayCommand.SwipeRight -> drawHorizontalGesture(canvas, leftward = false)
            is OverlayCommand.BackGesture -> drawGesture(
                canvas = canvas,
                startX = width * 0.02f,
                startY = height * 0.5f,
                endX = width * 0.48f,
                endY = height * 0.5f,
                directionX = 1f,
                directionY = 0f,
            )
            is OverlayCommand.BackButtonHint -> {
                val navigationInset = rootWindowInsets
                    ?.getInsets(android.view.WindowInsets.Type.navigationBars())
                    ?.bottom
                    ?.toFloat()
                    ?: 0f
                drawGesture(
                    canvas = canvas,
                    startX = width / 2f,
                    startY = (height - navigationInset - 64f * density).coerceAtLeast(height * 0.72f),
                    endX = width / 2f,
                    endY = (height - navigationInset - 8f * density).coerceAtLeast(height * 0.84f),
                    directionX = 0f,
                    directionY = 1f,
                )
            }
        }
    }

    private fun drawHighlightRect(canvas: Canvas, cmd: OverlayCommand.HighlightRect) {
        getLocationOnScreen(viewLocationOnScreen)
        val offsetX = viewLocationOnScreen[0].toFloat()
        val offsetY = viewLocationOnScreen[1].toFloat()

        val padding = 6f * density
        localRect.set(
            cmd.screenBounds.left - offsetX - padding,
            cmd.screenBounds.top - offsetY - padding,
            cmd.screenBounds.right - offsetX + padding,
            cmd.screenBounds.bottom - offsetY + padding,
        )

        val cornerRadius = cmd.cornerRadiusPx.coerceAtLeast(16f * density)

        // Subtle tinted inner fill to make the highlighted element unmistakable
        val blinkWave = 0.5f + 0.5f * kotlin.math.sin(pulseProgress * Math.PI * 2.0).toFloat()
        fillPaint.alpha = (28 + (38 * blinkWave)).toInt()
        canvas.drawRoundRect(localRect, cornerRadius, cornerRadius, fillPaint)

        // Expanding outer ripple ring
        val rippleSpread = (24f * density) * pulseProgress
        rippleRect.set(
            localRect.left - rippleSpread,
            localRect.top - rippleSpread,
            localRect.right + rippleSpread,
            localRect.bottom + rippleSpread,
        )
        ripplePaint.strokeWidth = (5f * density) * (1f - 0.5f * pulseProgress)
        ripplePaint.alpha = (210 * (1f - pulseProgress)).toInt()
        canvas.drawRoundRect(
            rippleRect,
            cornerRadius + rippleSpread * 0.6f,
            cornerRadius + rippleSpread * 0.6f,
            ripplePaint,
        )

        // High-contrast outer dark halo for visibility on white/bright screens
        haloPaint.strokeWidth = 10f * density
        haloPaint.alpha = (180 + (75 * blinkWave)).toInt()
        canvas.drawRoundRect(localRect, cornerRadius, cornerRadius, haloPaint)

        // Main blinking core ring
        ringPaint.strokeWidth = (5.5f + 2f * blinkWave) * density
        ringPaint.alpha = (200 + (55 * blinkWave)).toInt()
        canvas.drawRoundRect(localRect, cornerRadius, cornerRadius, ringPaint)
    }

    private fun drawVerticalGesture(canvas: Canvas, upward: Boolean) {
        val startY = if (upward) height * 0.84f else height * 0.36f
        val endY = if (upward) height * 0.44f else height * 0.68f
        drawGesture(
            canvas = canvas,
            startX = width / 2f,
            startY = startY,
            endX = width / 2f,
            endY = endY,
            directionX = 0f,
            directionY = if (upward) -1f else 1f,
        )
    }

    private fun drawHorizontalGesture(canvas: Canvas, leftward: Boolean) {
        drawGesture(
            canvas = canvas,
            startX = width * if (leftward) 0.84f else 0.16f,
            startY = height / 2f,
            endX = width * if (leftward) 0.16f else 0.84f,
            endY = height / 2f,
            directionX = if (leftward) -1f else 1f,
            directionY = 0f,
        )
    }

    private fun drawGesture(
        canvas: Canvas,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        directionX: Float,
        directionY: Float,
    ) {
        val moveX: Float
        val moveY: Float
        // Map linear 0..1 to smooth movement with a brief fade out at the end
        val moveFraction = (gestureProgress / 0.78f).coerceIn(0f, 1f)
        val eased = AccelerateDecelerateInterpolator().getInterpolation(moveFraction)
        val fadeAlpha = when {
            gestureProgress < 0.1f -> (gestureProgress / 0.1f)
            gestureProgress > 0.78f -> (1f - (gestureProgress - 0.78f) / 0.22f).coerceIn(0f, 1f)
            else -> 1f
        }
        val alphaInt = (fadeAlpha * 255).toInt().coerceIn(0, 255)

        moveX = startX + (endX - startX) * eased
        moveY = startY + (endY - startY) * eased

        // Glowing motion trail
        trailPaint.shader = LinearGradient(
            startX, startY,
            moveX, moveY,
            Color.argb(0, 255, 193, 7),
            Color.argb(alphaInt, 255, 109, 0),
            Shader.TileMode.CLAMP,
        )
        canvas.drawLine(startX, startY, moveX, moveY, trailPaint)

        val chevronSize = min(min(width, height) * 0.085f, 34f * density)
        val baseX = moveX - directionX * chevronSize
        val baseY = moveY - directionY * chevronSize
        val perpendicularX = -directionY
        val perpendicularY = directionX

        arrowPath.reset()
        arrowPath.moveTo(
            baseX + perpendicularX * chevronSize * 0.7f,
            baseY + perpendicularY * chevronSize * 0.7f,
        )
        arrowPath.lineTo(moveX, moveY)
        arrowPath.lineTo(
            baseX - perpendicularX * chevronSize * 0.7f,
            baseY - perpendicularY * chevronSize * 0.7f,
        )

        arrowOutlinePaint.alpha = (alphaInt * 0.75f).toInt()
        arrowPaint.alpha = alphaInt
        canvas.drawPath(arrowPath, arrowOutlinePaint)
        canvas.drawPath(arrowPath, arrowPaint)

        // Animated touch indicator circle at current position
        val dotRadius = 20f * density + (6f * density * kotlin.math.sin(moveFraction * Math.PI).toFloat())
        touchDotPaint.alpha = (alphaInt * 0.9f).toInt()
        touchDotBorderPaint.alpha = alphaInt
        canvas.drawCircle(moveX, moveY, dotRadius, touchDotPaint)
        canvas.drawCircle(moveX, moveY, dotRadius, touchDotBorderPaint)
    }

    companion object {
        private val COLOR_HIGHLIGHT_CORE = Color.parseColor("#FF5722")
        private val COLOR_HIGHLIGHT_GLOW = Color.parseColor("#FFF8E1")
        private val COLOR_HIGHLIGHT_FILL = Color.parseColor("#FFFFB300")
        private val COLOR_GESTURE_ACCENT = Color.parseColor("#FF6D00")
        private val COLOR_DARK_OUTLINE = Color.parseColor("#212121")
    }
}
