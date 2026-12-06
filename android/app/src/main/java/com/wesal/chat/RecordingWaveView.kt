package com.wesal.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.sin

/**
 * Live "you are recording" waveform: bars dance while the mic is open.
 * Cheap (one Handler tick at ~70ms, recycled paints) and reduced-motion aware.
 */
class RecordingWaveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.status_recording)
        style = Paint.Style.FILL
    }
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var tick = 0

    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            tick++
            invalidate()
            handler.postDelayed(this, 70L)
        }
    }

    fun start() {
        if (running) return
        running = true
        if (UiKit.animationsEnabled(context)) {
            handler.post(ticker)
        } else {
            invalidate()
        }
    }

    fun stop() {
        running = false
        handler.removeCallbacks(ticker)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bars = 22
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val barW = w / (bars * 2f)
        val animated = UiKit.animationsEnabled(context)
        for (i in 0 until bars) {
            val phase = if (animated) {
                // two overlapping waves = organic mic feel
                0.45 + 0.35 * sin((tick * 0.55) + i * 0.75) + 0.2 * sin((tick * 0.23) + i * 1.7)
            } else {
                0.55
            }
            val frac = phase.coerceIn(0.12, 1.0).toFloat()
            val barH = h * frac
            val x = i * barW * 2f + barW * 0.5f
            val top = (h - barH) / 2f
            paint.alpha = (120 + 135 * frac).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(x, top, x + barW, top + barH, barW / 2f, barW / 2f, paint)
        }
    }
}
