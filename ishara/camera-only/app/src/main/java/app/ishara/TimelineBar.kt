package app.ishara

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/** Mirrors the phone's progress bar while a fist holds it, so the hand always has feedback. */
internal class TimelineBar(context: Context) : View(context) {
    private var fraction: Double? = null
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(214, 209, 240) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(105, 70, 232) }
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(51, 44, 120) }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 255, 255) }

    fun update(value: Double?) {
        fraction = value
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val mid = height / 2f
        val radius = height / 2f
        canvas.drawRoundRect(0f, mid - 5f, width.toFloat(), mid + 5f, 5f, 5f, track)
        val f = fraction ?: return
        val x = (f.toFloat() * width).coerceIn(0f, width.toFloat())
        canvas.drawRoundRect(0f, mid - 5f, x, mid + 5f, 5f, 5f, fill)
        canvas.drawCircle(x, mid, radius - 2f, knob)
        canvas.drawCircle(x, mid, (radius - 2f) * 0.45f, tick)
    }
}
