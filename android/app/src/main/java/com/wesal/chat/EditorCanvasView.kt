package com.wesal.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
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

    enum class Mode { DRAW, TEXT, MOVE }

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

    // What the user does with their fingers: zoom in / out and move the
    // picture around, exactly like the photo viewer.
    private var userScale = 1f
    private var userPanX = 0f
    private var userPanY = 0f
    private var lastPanX = 0f
    private var lastPanY = 0f
    private var multiTouch = false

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

    private fun toBitmapCoords(x: Float, y: Float): Pair<Float, Float> {
        val s = scaleF * userScale
        return (x - offX - userPanX) / s to (y - offY - userPanY) / s
    }

    /** The zoom the user is looking at (1 = as it fits). */
    fun zoom(): Float = userScale

    /** Back to the normal framing. */
    fun resetZoom() {
        userScale = 1f
        userPanX = 0f
        userPanY = 0f
        invalidate()
    }

    /** Keeps the picture inside the screen while it is zoomed. */
    private fun clampPan() {
        val b = bmp ?: return
        val s = scaleF * userScale
        val maxX = maxOf(0f, (b.width * s - width) / 2f) + width * 0.25f
        val maxY = maxOf(0f, (b.height * s - height) / 2f) + height * 0.25f
        userPanX = userPanX.coerceIn(-maxX, maxX)
        userPanY = userPanY.coerceIn(-maxY, maxY)
    }

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val b = bmp ?: return false
                val focusX = detector.focusX
                val focusY = detector.focusY
                val old = userScale
                val next = (userScale * detector.scaleFactor).coerceIn(1f, 8f)
                if (next == old) return true
                // Keep the point under the fingers where it is.
                val s = scaleF
                val imgX = (focusX - offX - userPanX) / (s * old)
                val imgY = (focusY - offY - userPanY) / (s * old)
                userScale = next
                userPanX = focusX - offX - imgX * s * next
                userPanY = focusY - offY - imgY * s * next
                clampPan()
                invalidate()
                return true
            }
        }
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = bmp ?: return
        canvas.save()
        canvas.translate(offX + userPanX, offY + userPanY)
        canvas.scale(scaleF * userScale, scaleF * userScale)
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
        // Two fingers always zoom, whatever the mode is.
        scaleDetector.onTouchEvent(event)
        if (event.pointerCount > 1) {
            multiTouch = true
            if (mode == Mode.MOVE) {
                lastPanX = event.x
                lastPanY = event.y
            }
            invalidate()
            return true
        }
        if (multiTouch) {
            // The finger that was lifted ends the gesture.
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                multiTouch = false
                lastPanX = event.x
                lastPanY = event.y
            }
            return true
        }
        val (bx, by) = toBitmapCoords(event.x, event.y)
        when (mode) {
            Mode.MOVE -> when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastPanX = event.x
                    lastPanY = event.y
                }
                MotionEvent.ACTION_MOVE -> {
                    userPanX += event.x - lastPanX
                    userPanY += event.y - lastPanY
                    lastPanX = event.x
                    lastPanY = event.y
                    clampPan()
                }
            }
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

    /**
     * The frame the user is looking at, in bitmap coordinates. It is
     * the part of the picture that the export keeps.
     */
    fun visibleRect(): RectF? {
        val b = bmp ?: return null
        val s = scaleF * userScale
        if (s <= 0f || width <= 0 || height <= 0) return null
        return RectF(
            (0f - offX - userPanX) / s,
            (0f - offY - userPanY) / s,
            (width - offX - userPanX) / s,
            (height - offY - userPanY) / s
        )
    }

    /**
     * The saved picture: what the user framed, at the resolution of the
     * original. The zoom and the move are baked into the result, so the
     * saved file is exactly the frame that was on the screen — not the
     * whole picture with the frame forgotten.
     */
    fun exportBitmap(): Bitmap? {
        val src = bmp ?: return null
        val frame = visibleRect()
        val crop = frame?.let {
            RectF(
                it.left.coerceIn(0f, src.width.toFloat()),
                it.top.coerceIn(0f, src.height.toFloat()),
                it.right.coerceIn(0f, src.width.toFloat()),
                it.bottom.coerceIn(0f, src.height.toFloat())
            )
        }
        if (crop == null || crop.width() < 1f || crop.height() < 1f) {
            // Nothing to crop: the whole picture.
            return exportFull(src)
        }
        val out = Bitmap.createBitmap(
            crop.width().toInt().coerceAtLeast(1),
            crop.height().toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(out)
        canvas.save()
        // The framed part of the picture lands on the canvas.
        canvas.translate(-crop.left, -crop.top)
        canvas.drawBitmap(src, 0f, 0f, null)
        drawOverlays(canvas)
        canvas.restore()
        return out
    }

    /** The whole picture with the strokes and the texts on it. */
    private fun exportFull(src: Bitmap): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        drawOverlays(Canvas(out))
        return out
    }

    /** The strokes and the texts, in bitmap coordinates. */
    private fun drawOverlays(canvas: Canvas) {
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
    }
}
