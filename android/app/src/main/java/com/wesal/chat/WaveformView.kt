package com.wesal.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.sin

/**
 * Decorative voice-note waveform: deterministic bars from a seed,
 * filled with the brand color up to the playback progress.
 */
class WaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var seed: String = ""
        set(value) {
            field = value
            invalidate()
        }

    var progressPercent: Int = 0
        set(value) {
            field = value.coerceIn(0, 100)
            invalidate()
        }

    private val playedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.brand_primary)
        style = Paint.Style.FILL
    }
    private val idlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.text_secondary)
        alpha = 110
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val bars = 26
        val density = resources.displayMetrics.density
        val barWidth = 3f * density
        val gap = (width - bars * barWidth) / (bars - 1).coerceAtLeast(1)
        val centerY = height / 2f
        val hash = seed.hashCode()
        val playedX = width * (progressPercent / 100f)
        for (i in 0 until bars) {
            val wave = abs(sin(i * 1.7 + hash % 13)).toFloat()
            val wave2 = abs(sin(i * 0.53 + (hash shr 4) % 7)).toFloat()
            val h = (0.25f + 0.75f * (wave * 0.65f + wave2 * 0.35f)) * height * 0.92f
            val x = i * (barWidth + gap)
            val paint = if (x <= playedX) playedPaint else idlePaint
            val r = barWidth / 2f
            canvas.drawRoundRect(x, centerY - h / 2f, x + barWidth, centerY + h / 2f, r, r, paint)
        }
    }
}
