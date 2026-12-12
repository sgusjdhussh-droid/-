package app.ishara

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup

/**
 * The air pointer. It draws a ring where the hand points and, when accessibility is on, injects
 * the touch right there so any app receives a normal tap. Not focusable and it never blocks
 * touches that are not its own.
 */
@SuppressLint("ViewConstructor")
internal class CursorView(
    context: Context,
    private val onClick: (Float, Float) -> Unit,
    private val onLongPress: (Float, Float) -> Unit,
    private val onDrag: (Float, Float, Boolean) -> Unit
) : View(context) {
    private var x = -1f
    private var y = -1f
    private var pressed = false
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 5f; color = Color.rgb(105, 70, 232)
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(174, 154, 255) }
    private var dragging = false

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
    }

    fun move(screenX: Float, screenY: Float, down: Boolean) {
        x = screenX; y = screenY; pressed = down
        invalidate()
    }

    fun hide() {
        x = -1f; y = -1f; invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (x < 0f) return
        val radius = if (pressed) 34f else 44f
        canvas.drawCircle(x, y, radius, ring)
        canvas.drawCircle(x, y, if (pressed) 8f else 5f, dot)
    }

    // The pointer itself never swallows user touches: everything is injected by the service.
    override fun onTouchEvent(event: MotionEvent): Boolean = false

    companion object {
        fun layoutParams(): ViewGroup.LayoutParams =
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }
}
