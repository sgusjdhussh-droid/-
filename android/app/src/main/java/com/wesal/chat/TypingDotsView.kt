package com.wesal.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import kotlin.math.sin

/**
 * «الحبر المنتشر» — Wesal's typing indicator: instead of three bouncing
 * dots, a small ink blot swells, throws thin tendrils, and settles, like
 * ink dropped on paper. Lightweight (single ValueAnimator, invalidates
 * only itself) and static when reduced-motion is on.
 */
class TypingDotsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        // Deep ink blue — deliberately NOT the presence-pulse palette.
        color = ContextCompat.getColor(context, R.color.ink_blue)
        style = Paint.Style.FILL
    }

    private var animator: ValueAnimator? = null
    private var phase: Float = 0f

    fun start() {
        // Re-wet: a blot that was mid-dry comes straight back to wet.
        animate().cancel()
        alpha = 1f
        if (animator?.isRunning == true) return
        if (!UiKit.animationsEnabled(context)) {
            phase = 0f
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
            duration = 1_700L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stop() {
        animator?.cancel()
        animator = null
        // The ink dries over ~300 ms instead of vanishing — if typing
        // resumes inside that window, start() re-wets it seamlessly.
        if (UiKit.animationsEnabled(context)) {
            animate().alpha(0f).setDuration(300L).withEndAction {
                phase = 0f
                invalidate()
            }.start()
        } else {
            phase = 0f
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        // Hard stop: no animator (infinite or fade) survives the window.
        animator?.cancel()
        animator = null
        animate().cancel()
        alpha = 1f
        phase = 0f
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        // When an ancestor hides us (strip collapsed, activity paused),
        // pause the loop instead of drawing into the void.
        if (visibility != VISIBLE) {
            animator?.pause()
        } else if (animator?.isPaused == true) {
            animator?.resume()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val density = resources.displayMetrics.density
        val cx = width / 2f
        val cy = height / 2f
        val swell = 1f + 0.32f * sin(phase).toFloat()
        val baseR = 3.6f * density

        // Wet halo: the ink spreading into the paper fibres.
        paint.alpha = 36
        canvas.drawCircle(cx, cy, baseR * 2.35f * swell, paint)
        paint.alpha = 70
        canvas.drawCircle(cx, cy, baseR * 1.6f * swell, paint)

        // Thin tendrils reaching out, slowly turning.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.1f * density
        paint.strokeCap = Paint.Cap.ROUND
        paint.alpha = 130
        for (i in 0..2) {
            val ang = phase * 0.55 + i * (Math.PI * 2.0 / 3.0)
            val len = baseR * (1.9f + 0.55f * sin(phase * 1.3 + i * 2.1).toFloat()) * swell
            val x2 = cx + (Math.cos(ang) * len).toFloat()
            val y2 = cy + (Math.sin(ang) * len * 0.72f).toFloat()
            canvas.drawLine(cx, cy, x2, y2, paint)
        }

        // The blot itself.
        paint.style = Paint.Style.FILL
        paint.alpha = 235
        canvas.drawCircle(cx, cy, baseR * swell, paint)
    }
}
