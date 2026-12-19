package com.wesal.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The professional crop surface.
 *
 * The picture can be moved and zoomed under a frame that is dragged
 * and resized by its handles — the way every real photo app does it.
 * The frame can be locked to a shape (square, portrait, story, wide)
 * or left free, and the whole thing can be turned into a circle with
 * transparent corners (for a profile picture or a status ring).
 *
 * Nothing is re-encoded while the user works: the export happens once,
 * when the picture is saved.
 */
class CropImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** The picture being cropped. */
    var bitmap: Bitmap? = null
        set(value) {
            field = value
            resetView()
        }

    /** width / height of the frame. 0 = free (the user decides). */
    var aspectRatio: Float = 0f
        set(value) {
            field = value
            if (value > 0f) applyAspect()
            invalidate()
        }

    /** A circular crop: the corners outside the circle become clear. */
    var circular: Boolean = false
        set(value) {
            field = value
            if (value) aspectRatio = 1f
            invalidate()
        }

    /** Told whenever the frame or the picture changed. */
    var onCropChanged: (() -> Unit)? = null

    // Where the picture sits on the screen.
    private val imageMatrix = Matrix()
    private var scale = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    private var baseScale = 1f

    // The frame, in view coordinates.
    private val frame = RectF()
    private var frameInitialized = false

    private val density = resources.displayMetrics.density
    private fun dp(v: Int) = v * density

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2)
        color = Color.WHITE
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1)
        color = 0x66FFFFFF
    }
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x99000000.toInt()
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }

    // ── the touch ──────────────────────────────────────────────────

    private enum class Grip { NONE, MOVE, TL, TR, BL, BR, T, B, L, R }

    private var grip = Grip.NONE
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val bmp = bitmap ?: return false
                val factor = detector.scaleFactor
                val next = (scale * factor).coerceIn(baseScale, baseScale * 8f)
                if (next == scale) return true
                // Keep the point under the fingers where it is.
                val imgX = (detector.focusX - offsetX) / scale
                val imgY = (detector.focusY - offsetY) / scale
                scale = next
                offsetX = detector.focusX - imgX * scale
                offsetY = detector.focusY - imgY * scale
                clampImage()
                applyMatrix()
                onCropChanged?.invoke()
                return true
            }
        }
    )

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!frameInitialized) initFrame()
        else {
            // The frame keeps its shape, but follows the new size.
            val cx = frame.centerX() * w / max(1, oldw)
            val cy = frame.centerY() * h / max(1, oldh)
            val fw = frame.width() * w / max(1, oldw)
            val fh = frame.height() * h / max(1, oldh)
            frame.set(cx - fw / 2f, cy - fh / 2f, cx + fw / 2f, cy + fh / 2f)
        }
        clampImage()
        applyMatrix()
    }

    /** The picture fills the screen and the frame sits in the middle. */
    fun resetView() {
        val bmp = bitmap ?: return
        if (width == 0 || height == 0) return
        baseScale = min(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        scale = baseScale
        offsetX = (width - bmp.width * scale) / 2f
        offsetY = (height - bmp.height * scale) / 2f
        applyMatrix()
        initFrame()
        onCropChanged?.invoke()
    }

    private fun initFrame() {
        if (width == 0 || height == 0) return
        val margin = dp(24)
        var w = width - margin * 2
        var h = height - margin * 2
        if (aspectRatio > 0f) {
            // The frame follows the shape, and stays inside the screen.
            if (w / h > aspectRatio) w = h * aspectRatio else h = w / aspectRatio
        }
        val left = (width - w) / 2f
        val top = (height - h) / 2f
        frame.set(left, top, left + w, top + h)
        frameInitialized = true
        invalidate()
    }

    /** The frame keeps its shape when the ratio is locked. */
    private fun applyAspect() {
        if (frame.width() <= 0f || frame.height() <= 0f) return
        val cx = frame.centerX()
        val cy = frame.centerY()
        var w = frame.width()
        var h = w / aspectRatio
        if (h > frame.height()) {
            h = frame.height()
            w = h * aspectRatio
        }
        frame.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    }

    private fun applyMatrix() {
        imageMatrix.reset()
        imageMatrix.postScale(scale, scale)
        imageMatrix.postTranslate(offsetX, offsetY)
        invalidate()
    }

    /** The picture never leaves the screen. */
    private fun clampImage() {
        val bmp = bitmap ?: return
        val drawW = bmp.width * scale
        val drawH = bmp.height * scale
        if (drawW <= width) offsetX = (width - drawW) / 2f
        else offsetX = offsetX.coerceIn(width - drawW, 0f)
        if (drawH <= height) offsetY = (height - drawH) / 2f
        else offsetY = offsetY.coerceIn(height - drawH, 0f)
    }

    // ── the drawing ────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        canvas.drawBitmap(bmp, imageMatrix, imagePaint)

        // Everything outside the frame is darkened.
        val shade = Path().apply {
            addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            addRect(frame, Path.Direction.CCW)
        }
        canvas.drawPath(shade, shadePaint)

        // The grid: the rule of thirds, like every real editor.
        canvas.drawLine(
            frame.left + frame.width() / 3f, frame.top,
            frame.left + frame.width() / 3f, frame.bottom, gridPaint
        )
        canvas.drawLine(
            frame.left + frame.width() * 2f / 3f, frame.top,
            frame.left + frame.width() * 2f / 3f, frame.bottom, gridPaint
        )
        canvas.drawLine(
            frame.left, frame.top + frame.height() / 3f,
            frame.right, frame.top + frame.height() / 3f, gridPaint
        )
        canvas.drawLine(
            frame.left, frame.top + frame.height() * 2f / 3f,
            frame.right, frame.top + frame.height() * 2f / 3f, gridPaint
        )

        if (circular) {
            // A circle instead of a square frame.
            val radius = min(frame.width(), frame.height()) / 2f
            canvas.drawCircle(frame.centerX(), frame.centerY(), radius, framePaint)
        } else {
            canvas.drawRect(frame, framePaint)
        }

        // The handles.
        drawHandle(canvas, frame.left, frame.top)
        drawHandle(canvas, frame.right, frame.top)
        drawHandle(canvas, frame.left, frame.bottom)
        drawHandle(canvas, frame.right, frame.bottom)
    }

    private fun drawHandle(canvas: Canvas, x: Float, y: Float) {
        canvas.drawCircle(x, y, dp(7), handlePaint)
        canvas.drawCircle(x, y, dp(7), framePaint.apply { style = Paint.Style.STROKE })
    }

    // ── the fingers ────────────────────────────────────────────────

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                moved = false
                grip = gripAt(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (grip == Grip.NONE && !scaleDetector.isInProgress) return true
                val dx = event.x - lastX
                val dy = event.y - lastY
                if (abs(dx) > 1f || abs(dy) > 1f) moved = true
                when (grip) {
                    Grip.MOVE -> {
                        // The picture moves under the frame.
                        offsetX += dx
                        offsetY += dy
                        clampImage()
                        applyMatrix()
                    }
                    Grip.NONE -> {
                        // Two fingers: the picture is zoomed.
                        offsetX += dx
                        offsetY += dy
                        clampImage()
                        applyMatrix()
                    }
                    else -> resizeFrame(dx, dy)
                }
                lastX = event.x
                lastY = event.y
                onCropChanged?.invoke()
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

    private fun gripAt(x: Float, y: Float): Grip {
        val r = dp(28)
        val nearL = abs(x - frame.left) < r
        val nearR = abs(x - frame.right) < r
        val nearT = abs(y - frame.top) < r
        val nearB = abs(y - frame.bottom) < r
        return when {
            nearL && nearT -> Grip.TL
            nearR && nearT -> Grip.TR
            nearL && nearB -> Grip.BL
            nearR && nearB -> Grip.BR
            nearL -> Grip.L
            nearR -> Grip.R
            nearT -> Grip.T
            nearB -> Grip.B
            frame.contains(x, y) -> Grip.MOVE
            else -> Grip.NONE
        }
    }

    private fun resizeFrame(dx: Float, dy: Float) {
        val minSize = dp(64)
        var left = frame.left
        var top = frame.top
        var right = frame.right
        var bottom = frame.bottom
        when (grip) {
            Grip.TL -> { left += dx; top += dy }
            Grip.TR -> { right += dx; top += dy }
            Grip.BL -> { left += dx; bottom += dy }
            Grip.BR -> { right += dx; bottom += dy }
            Grip.L -> left += dx
            Grip.R -> right += dx
            Grip.T -> top += dy
            Grip.B -> bottom += dy
            else -> return
        }
        if (right - left < minSize) {
            if (grip == Grip.TL || grip == Grip.L || grip == Grip.BL) left = right - minSize
            else right = left + minSize
        }
        if (bottom - top < minSize) {
            if (grip == Grip.TL || grip == Grip.T || grip == Grip.TR) top = bottom - minSize
            else bottom = top + minSize
        }
        frame.set(left, top, right, bottom)
        if (aspectRatio > 0f) applyAspect()
    }

    // ── the export ─────────────────────────────────────────────────

    /**
     * The cropped picture.
     *
     * A circular crop keeps the circle and makes the rest clear, so the
     * picture can be dropped straight into a round frame.
     */
    fun exportBitmap(outsideColor: Int? = null): Bitmap? {
        val bmp = bitmap ?: return null
        val inverse = Matrix().apply { imageMatrix.invert(this) }
        val src = RectF()
        inverse.mapRect(src, frame)
        val left = src.left.toInt().coerceIn(0, max(0, bmp.width - 1))
        val top = src.top.toInt().coerceIn(0, max(0, bmp.height - 1))
        val right = src.right.toInt().coerceIn(left + 1, bmp.width)
        val bottom = src.bottom.toInt().coerceIn(top + 1, bmp.height)
        val w = right - left
        val h = bottom - top
        if (w <= 0 || h <= 0) return null
        val cropped = try {
            Bitmap.createBitmap(bmp, left, top, w, h)
        } catch (_: Throwable) {
            return null
        }
        if (!circular) return cropped
        // The circle: only what is inside it is the picture. The rest
        // becomes clear — or takes the colour of the app, so the file
        // stays small enough to travel with a status.
        val out = Bitmap.createBitmap(cropped.width, cropped.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        if (outsideColor != null) canvas.drawColor(outsideColor)
        val path = Path().apply {
            addOval(
                RectF(
                    0f, 0f,
                    cropped.width.toFloat(),
                    cropped.height.toFloat()
                ),
                Path.Direction.CW
            )
        }
        canvas.save()
        canvas.clipPath(path)
        canvas.drawBitmap(cropped, 0f, 0f, null)
        canvas.restore()
        if (cropped !== out) cropped.recycle()
        return out
    }
}
