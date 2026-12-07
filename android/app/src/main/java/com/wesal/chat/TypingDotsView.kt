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
 * Classic 3-dot typing indicator: dots bounce in a smooth wave.
 * Lightweight (single ValueAnimator, invalidates only itself) and
 * automatically static when the system reduced-motion setting is on.
 */
class TypingDotsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.brand_primary)
        style = Paint.Style.FILL
    }

    private var animator: ValueAnimator? = null
    private var phase: Float = 0f

    fun start() {
        if (animator?.isRunning == true) return
        if (!UiKit.animationsEnabled(context)) {
            phase = 0f
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(0f, (2 * Math.PI).toFloat()).apply {
            duration = 1_150L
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
        phase = 0f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val density = resources.displayMetrics.density
        val radius = 3.2f * density
        val bounce = 3.4f * density
        val gap = width / 3f
        val centerY = height / 2f
        for (i in 0..2) {
            val wave = sin(phase - i * 0.85).toFloat()
            val lift = if (wave > 0f) wave * bounce else wave * bounce * 0.25f
            val cx = gap * i + gap / 2f
            paint.alpha = (150 + 105 * (0.5f + 0.5f * sin(phase - i * 0.85).toFloat())).toInt().coerceIn(120, 255)
            canvas.drawCircle(cx, centerY - lift, radius, paint)
        }
    }
}
