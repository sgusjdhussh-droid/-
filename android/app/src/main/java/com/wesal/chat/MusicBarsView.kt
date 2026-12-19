package com.wesal.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.sin

/**
 * The little equalizer that dances while a status song plays.
 *
 * Purely decorative: it mirrors the playback state (running / stopped)
 * so the status music panel looks alive while the preview streams.
 */
class MusicBarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rect = RectF()
    private val levels = FloatArray(BARS) { 0.22f }
    private var animator: ValueAnimator? = null
    private var phase = 0f

    var barColor: Int = 0xFFFFFFFF.toInt()
        set(value) {
            field = value
            paint.color = value
            invalidate()
        }

    /** True while the song is playing — the bars then dance. */
    var animating: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) start() else stop()
        }

    init {
        paint.color = barColor
    }

    private fun start() {
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, 6.28318f).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                for (i in 0 until BARS) {
                    val wave = abs(sin(phase + i * 0.9f))
                    levels[i] = 0.22f + 0.78f * wave
                }
                invalidate()
            }
            start()
        }
    }

    private fun stop() {
        animator?.cancel()
        animator = null
        for (i in 0 until BARS) levels[i] = 0.22f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val gap = width * 0.16f
        val barW = (width - gap * (BARS - 1)) / BARS
        if (barW <= 0f) return
        val radius = barW / 2f
        for (i in 0 until BARS) {
            val h = (height * levels[i]).coerceAtLeast(barW)
            val left = i * (barW + gap)
            rect.set(left, (height - h) / 2f, left + barW, (height + h) / 2f)
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
    }

    companion object {
        private const val BARS = 4
    }
}
