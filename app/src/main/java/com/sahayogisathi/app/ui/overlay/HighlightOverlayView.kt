package com.sahayogisathi.app.ui.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import com.sahayogisathi.app.screen.ScreenBounds
import kotlin.math.max
import kotlin.math.min

/**
 * Custom full-screen non-touchable overlay that visually teaches elderly users where to tap:
 * - Soft dimmed scrim with a bright spotlight cutout over the actual target bounds.
 * - Large, pulsing orange/yellow ring around the target.
 * - Animated high-contrast arrow pointing directly at the target (auto-flips above/below).
 * - Large, readable Nepali instruction card placed away from the target.
 *
 * Coordinate accuracy: subtracts [getLocationOnScreen] from screen-space [ScreenBounds] so
 * status bars, display cutouts, and navigation bars never shift the highlight off target.
 */
class HighlightOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val locOnScreen = IntArray(2)

    private var targetScreenBounds: ScreenBounds? = null
    private var instructionText: String = ""
    private var pulseFraction: Float = 0f

    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(135, 10, 18, 36)
        style = Paint.Style.FILL
    }

    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }

    private val outerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFD400")
        style = Paint.Style.STROKE
        strokeWidth = 10f * density
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFF6D00")
        style = Paint.Style.STROKE
        strokeWidth = 6f * density
    }

    private val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFD400")
        style = Paint.Style.FILL
    }

    private val arrowStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF111111")
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeJoin = Paint.Join.ROUND
    }

    private val bannerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF0B3D91")
        style = Paint.Style.FILL
    }

    private val bannerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFD400")
        style = Paint.Style.STROKE
        strokeWidth = 3.5f * density
    }

    private val bannerTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 22f, resources.displayMetrics)
        isFakeBoldText = true
    }

    private val pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 900L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            pulseFraction = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun showTarget(bounds: ScreenBounds, instruction: String) {
        targetScreenBounds = bounds
        instructionText = instruction
        visibility = VISIBLE
        if (!pulseAnimator.isRunning) {
            pulseAnimator.start()
        }
        invalidate()
    }

    fun clearTarget() {
        targetScreenBounds = null
        instructionText = ""
        if (pulseAnimator.isRunning) {
            pulseAnimator.cancel()
        }
        visibility = GONE
        invalidate()
    }

    override fun onDetachedFromWindow() {
        if (pulseAnimator.isRunning) pulseAnimator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val screenBounds = targetScreenBounds ?: return
        if (screenBounds.isEmpty || width <= 0 || height <= 0) return

        // Convert screen coordinates -> local view coordinates to compensate for status bar / cutouts.
        getLocationOnScreen(locOnScreen)
        val offsetX = locOnScreen[0].toFloat()
        val offsetY = locOnScreen[1].toFloat()

        val pad = 12f * density
        val targetRect = RectF(
            (screenBounds.left - offsetX - pad).coerceIn(0f, width.toFloat()),
            (screenBounds.top - offsetY - pad).coerceIn(0f, height.toFloat()),
            (screenBounds.right - offsetX + pad).coerceIn(0f, width.toFloat()),
            (screenBounds.bottom - offsetY + pad).coerceIn(0f, height.toFloat()),
        )

        val cx = targetRect.centerX()
        val cy = targetRect.centerY()
        val baseRadius = (max(targetRect.width(), targetRect.height()) / 2f)
            .coerceIn(36f * density, min(width, height) * 0.36f)
        val pulseExpand = 12f * density * pulseFraction

        // 1. Dimmed scrim with clear spotlight cutout around the target
        val save = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        canvas.drawRoundRect(targetRect, 20f * density, 20f * density, clearPaint)
        canvas.restoreToCount(save)

        // 2. Pulsing outer yellow glow + crisp orange circle
        outerGlowPaint.alpha = (180 + (75 * pulseFraction)).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, baseRadius + pulseExpand, outerGlowPaint)
        canvas.drawCircle(cx, cy, baseRadius, ringPaint)

        // 3. Animated arrow pointing at the target (above if enough space, else below)
        val arrowBounce = 10f * density * pulseFraction
        val placeAbove = targetRect.top > 150f * density
        drawPointerArrow(canvas, cx, targetRect, placeAbove, arrowBounce)

        // 4. High-contrast Nepali instruction banner placed in the opposite half of the screen
        if (instructionText.isNotBlank()) {
            val bannerTop = if (cy > height * 0.45f) {
                72f * density
            } else {
                height - 175f * density
            }
            drawInstructionBanner(canvas, instructionText, bannerTop)
        }
    }

    private fun drawPointerArrow(
        canvas: Canvas,
        cx: Float,
        targetRect: RectF,
        above: Boolean,
        bounce: Float,
    ) {
        val arrowHeight = 46f * density
        val headWidth = 22f * density
        val shaftWidth = 9f * density
        val gap = 14f * density + bounce
        val tipX = cx.coerceIn(32f * density, width - 32f * density)

        val path = Path()
        if (above) {
            val tipY = (targetRect.top - gap).coerceAtLeast(arrowHeight + 16f * density)
            val headBaseY = tipY - 22f * density
            val topY = tipY - arrowHeight
            path.moveTo(tipX, tipY)
            path.lineTo(tipX - headWidth, headBaseY)
            path.lineTo(tipX - shaftWidth, headBaseY)
            path.lineTo(tipX - shaftWidth, topY)
            path.lineTo(tipX + shaftWidth, topY)
            path.lineTo(tipX + shaftWidth, headBaseY)
            path.lineTo(tipX + headWidth, headBaseY)
            path.close()
        } else {
            val tipY = (targetRect.bottom + gap).coerceAtMost(height - arrowHeight - 16f * density)
            val headBaseY = tipY + 22f * density
            val bottomY = tipY + arrowHeight
            path.moveTo(tipX, tipY)
            path.lineTo(tipX - headWidth, headBaseY)
            path.lineTo(tipX - shaftWidth, headBaseY)
            path.lineTo(tipX - shaftWidth, bottomY)
            path.lineTo(tipX + shaftWidth, bottomY)
            path.lineTo(tipX + shaftWidth, headBaseY)
            path.lineTo(tipX + headWidth, headBaseY)
            path.close()
        }
        canvas.drawPath(path, arrowFillPaint)
        canvas.drawPath(path, arrowStrokePaint)
    }

    private fun drawInstructionBanner(canvas: Canvas, text: String, preferredTop: Float) {
        val marginH = 20f * density
        val paddingH = 18f * density
        val paddingV = 14f * density
        val maxTextWidth = (width - 2 * marginH - 2 * paddingH).toInt().coerceAtLeast(100)

        val layout = StaticLayout.Builder.obtain(text, 0, text.length, bannerTextPaint, maxTextWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(true)
            .build()

        val boxHeight = layout.height + 2 * paddingV
        val top = preferredTop.coerceIn(48f * density, (height - boxHeight - 48f * density).coerceAtLeast(48f * density))
        val rect = RectF(marginH, top, width - marginH, top + boxHeight)

        canvas.drawRoundRect(rect, 18f * density, 18f * density, bannerBgPaint)
        canvas.drawRoundRect(rect, 18f * density, 18f * density, bannerBorderPaint)

        canvas.save()
        canvas.translate(rect.left + paddingH, rect.top + paddingV)
        layout.draw(canvas)
        canvas.restore()
    }
}
