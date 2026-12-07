package com.wesal.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * Full-screen photo editing surface (draw + text v1). The bitmap is
 * letterboxed (fit-center); all strokes/texts are stored in BITMAP
 * coordinates so export is a 1:1 re-render at full resolution.
 */
class EditorCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class Mode { DRAW, TEXT }

    var mode: Mode = Mode.DRAW
    var brushColor: Int = Color.WHITE
    /** Stroke width as a fraction of bitmap width. */
    var brushSizeFrac: Float = 0.011f
    var textColor: Int = Color.WHITE
    var pendingText: String = ""
    var onTextPlaced: (() -> Unit)? = null

    private var bmp: Bitmap? = null
    private var scaleF = 1f
    private var offX = 0f
    private var offY = 0f

    class Stroke(val path: Path, val color: Int, val width: Float)
    class TextItem(var text: String, var x: Float, var y: Float, val color: Int, val size: Float)

    private val strokes = ArrayList<Stroke>()
    private val texts = ArrayList<TextItem>()
    private val actions = ArrayList<Any>()
    private var currentPath: Path? = null
    private var dragging: TextItem? = null
    private var dragDX = 0f
    private var dragDY = 0f

    fun setBitmap(b: Bitmap) {
        bmp = b
        computeTransform()
        invalidate()
    }

    private fun computeTransform() {
        val b = bmp ?: return
        if (width == 0 || height == 0 || b.width == 0 || b.height == 0) return
        scaleF = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
        offX = (width - b.width * scaleF) / 2f
        offY = (height - b.height * scaleF) / 2f
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeTransform()
    }

    private fun toBitmapCoords(x: Float, y: Float): Pair<Float, Float> =
        (x - offX) / scaleF to (y - offY) / scaleF

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = bmp ?: return
        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scaleF, scaleF)
        canvas.drawBitmap(b, 0f, 0f, null)
        val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (s in strokes) {
            sp.color = s.color
            sp.strokeWidth = s.width
            canvas.drawPath(s.path, sp)
        }
        currentPath?.let {
            sp.color = brushColor
            sp.strokeWidth = b.width * brushSizeFrac
            canvas.drawPath(it, sp)
        }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            isFakeBoldText = true
            setShadowLayer(6f, 0f, 2f, Color.argb(160, 0, 0, 0))
        }
        for (t in texts) {
            tp.color = t.color
            tp.textSize = t.size
            canvas.drawText(t.text, t.x, t.y, tp)
        }
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val b = bmp ?: return false
        val (bx, by) = toBitmapCoords(event.x, event.y)
        when (mode) {
            Mode.DRAW -> when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val p = Path().apply { moveTo(bx, by) }
                    currentPath = p
                    val s = Stroke(p, brushColor, b.width * brushSizeFrac)
                    strokes.add(s)
                    actions.add(s)
                }
                MotionEvent.ACTION_MOVE -> currentPath?.lineTo(bx, by)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> currentPath = null
            }
            Mode.TEXT -> when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val hit = texts.lastOrNull { t ->
                        kotlin.math.abs(bx - t.x) < t.size * (t.text.length * 0.62f + 0.5f) &&
                            by > t.y - t.size && by < t.y + t.size * 0.45f
                    }
                    if (hit != null) {
                        dragging = hit
                        dragDX = bx - hit.x
                        dragDY = by - hit.y
                    } else if (pendingText.isNotBlank()) {
                        val item = TextItem(
                            pendingText.trim(), bx, by, textColor,
                            (b.width * 0.065f).coerceAtLeast(28f)
                        )
                        texts.add(item)
                        actions.add(item)
                        pendingText = ""
                        onTextPlaced?.invoke()
                    }
                }
                MotionEvent.ACTION_MOVE -> dragging?.let {
                    it.x = bx - dragDX
                    it.y = by - dragDY
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = null
            }
        }
        invalidate()
        return true
    }

    fun undo() {
        val last = actions.removeLastOrNull() ?: return
        when (last) {
            is Stroke -> strokes.remove(last)
            is TextItem -> texts.remove(last)
        }
        invalidate()
    }

    fun clearAll() {
        strokes.clear()
        texts.clear()
        actions.clear()
        currentPath = null
        invalidate()
    }

    fun hasEdits(): Boolean = actions.isNotEmpty()

    /** Full-resolution composite of bitmap + strokes + texts. */
    fun exportBitmap(): Bitmap? {
        val src = bmp ?: return null
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (s in strokes) {
            sp.color = s.color
            sp.strokeWidth = s.width
            canvas.drawPath(s.path, sp)
        }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            isFakeBoldText = true
            setShadowLayer(6f, 0f, 2f, Color.argb(160, 0, 0, 0))
        }
        for (t in texts) {
            tp.color = t.color
            tp.textSize = t.size
            canvas.drawText(t.text, t.x, t.y, tp)
        }
        return out
    }
}
