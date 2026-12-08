package com.wesal.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The trimming strip.
 *
 * The frames of the video lie in a row; two handles mark the part
 * that stays. The handles are dragged with the finger, and the middle
 * of the strip can be dragged as a whole — so a long video is cut in
 * two seconds, without guessing the seconds.
 */
class TrimBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** The pictures of the strip. */
    var frames: List<Bitmap> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    /** Where the clip starts, as a part of the whole (0..1). */
    var startFraction: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    /** Where the clip ends, as a part of the whole (0..1). */
    var endFraction: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    /** Told whenever the selection changed. */
    var onRangeChanged: ((startFraction: Float, endFraction: Float) -> Unit)? = null

    /** The longest clip the user may keep, as a part of the whole. */
    var maxFraction: Float = 1f

    private val density = resources.displayMetrics.density
    private fun dp(v: Int) = v * density

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xB3000000.toInt()
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2)
        color = Color.WHITE
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private val dest = Rect()
    private val src = Rect()

    private enum class Grip { NONE, START, END, WHOLE }
    private var grip = Grip.NONE
    private var lastX = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val h = height.toFloat()
        val w = width.toFloat()
        if (w <= 0f || h <= 0f) return

        // The frames.
        if (frames.isEmpty()) {
            canvas.drawRect(0f, 0f, w, h, Paint().apply { color = 0xFF1A1A1A.toInt() })
        } else {
            val each = w / frames.size
            for ((index, bmp) in frames.withIndex()) {
                dest.set(
                    (index * each).toInt(),
                    0,
                    ((index + 1) * each).toInt() + 1,
                    h.toInt()
                )
                src.set(0, 0, bmp.width, bmp.height)
                canvas.drawBitmap(bmp, src, dest, framePaint)
            }
        }

        // The parts outside the selection are darkened.
        val startX = w * startFraction
        val endX = w * endFraction
        canvas.drawRect(0f, 0f, startX, h, shadePaint)
        canvas.drawRect(endX, 0f, w, h, shadePaint)

        // The selection.
        canvas.drawRect(startX, 0f, endX, h, borderPaint)

        // The two handles.
        canvas.drawRect(
            startX - dp(3), 0f, startX + dp(3), h,
            handlePaint
        )
        canvas.drawRect(
            endX - dp(3), 0f, endX + dp(3), h,
            handlePaint
        )
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                val w = width.toFloat().coerceAtLeast(1f)
                val startX = w * startFraction
                val endX = w * endFraction
                val touch = dp(28)
                grip = when {
                    abs(event.x - startX) < touch -> Grip.START
                    abs(event.x - endX) < touch -> Grip.END
                    event.x > startX && event.x < endX -> Grip.WHOLE
                    else -> Grip.NONE
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val w = width.toFloat().coerceAtLeast(1f)
                val dx = event.x - lastX
                lastX = event.x
                when (grip) {
                    Grip.START -> {
                        val next = (startFraction + dx / w).coerceIn(0f, endFraction - 0.02f)
                        startFraction = next
                    }
                    Grip.END -> {
                        var next = (endFraction + dx / w).coerceIn(startFraction + 0.02f, 1f)
                        if (maxFraction < 1f && next - startFraction > maxFraction) {
                            next = startFraction + maxFraction
                        }
                        endFraction = next
                    }
                    Grip.WHOLE -> {
                        val span = endFraction - startFraction
                        var nextStart = (startFraction + dx / w).coerceIn(0f, 1f - span)
                        if (maxFraction < 1f && span > maxFraction) {
                            nextStart = (nextStart).coerceIn(0f, 1f - maxFraction)
                        }
                        startFraction = nextStart
                        endFraction = nextStart + span
                    }
                    Grip.NONE -> return true
                }
                onRangeChanged?.invoke(startFraction, endFraction)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                grip = Grip.NONE
                performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
