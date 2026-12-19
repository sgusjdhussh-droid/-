package com.wesal.chat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * A 3×3 pattern pad.
 *
 * The user draws a line over the dots and the pattern is the list of
 * the dots it went through. It is the second way to open a locked
 * chat — the first one is the number code. Both belong to the CHAT
 * lock, not to the app lock: they are two different keys for two
 * different doors.
 */
class PatternLockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /** Told when the user lifted the finger. */
    var onPatternComplete: ((String) -> Unit)? = null

    /** The dots that were used, in order ("0-1-4"). */
    var pattern: String = ""
        private set

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3A3A55.toInt() }
    private val dotActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF7C4DFF.toInt() }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF7C4DFF.toInt()
        strokeWidth = 9f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val errorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF6B6B.toInt()
        strokeWidth = 9f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val nodes = ArrayList<Int>()
    private val path = Path()
    private var lastX = 0f
    private var lastY = 0f
    private var failed = false

    private val density = resources.displayMetrics.density

    companion object {
        /** The smallest pattern that is accepted. */
        const val MIN_NODES = 4
    }

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
    }

    /** Forgets the drawn pattern so the user can start again. */
    fun reset() {
        nodes.clear()
        pattern = ""
        failed = false
        invalidate()
    }

    /** Marks the last pattern as wrong (the caller shows the error). */
    fun showError() {
        failed = true
        invalidate()
    }

    private fun nodeX(index: Int): Float {
        val col = index % 3
        val pad = width * 0.16f
        val span = (width - pad * 2f) / 2f
        return pad + col * span
    }

    private fun nodeY(index: Int): Float {
        val row = index / 3
        val pad = height * 0.16f
        val span = (height - pad * 2f) / 2f
        return pad + row * span
    }

    private fun radius(): Float = minOf(width, height) * 0.085f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val r = radius()

        // The lines between the dots that were used.
        if (nodes.size > 1) {
            path.reset()
            path.moveTo(nodeX(nodes[0]), nodeY(nodes[0]))
            for (i in 1 until nodes.size) {
                path.lineTo(nodeX(nodes[i]), nodeY(nodes[i]))
            }
            canvas.drawPath(path, if (failed) errorPaint else linePaint)
        }
        // The line that follows the finger.
        if (nodes.isNotEmpty() && lastX != 0f) {
            canvas.drawLine(nodeX(nodes.last()), nodeY(nodes.last()), lastX, lastY,
                if (failed) errorPaint else linePaint)
        }

        for (i in 0 until 9) {
            val used = nodes.contains(i)
            canvas.drawCircle(nodeX(i), nodeY(i), if (used) r * 1.05f else r, dotPaint)
            if (used) {
                dotActivePaint.color = if (failed) 0xFFFF6B6B.toInt() else 0xFF7C4DFF.toInt()
                canvas.drawCircle(nodeX(i), nodeY(i), r * 0.62f, dotActivePaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                failed = false
                nodes.clear()
                pattern = ""
                lastX = event.x
                lastY = event.y
                addNodeAt(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                lastX = event.x
                lastY = event.y
                addNodeAt(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                lastX = 0f
                lastY = 0f
                if (nodes.size >= MIN_NODES) {
                    pattern = nodes.joinToString("-")
                    onPatternComplete?.invoke(pattern)
                } else {
                    pattern = ""
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** Adds the dot under the finger (only once per dot). */
    private fun addNodeAt(x: Float, y: Float) {
        val r = radius() * 1.6f
        for (i in 0 until 9) {
            if (nodes.contains(i)) continue
            val dx = x - nodeX(i)
            val dy = y - nodeY(i)
            if (dx * dx + dy * dy <= r * r) {
                nodes.add(i)
                return
            }
        }
    }
}
