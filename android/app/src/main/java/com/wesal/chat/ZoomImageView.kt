package com.wesal.chat

import android.content.Context
import android.graphics.Matrix
import android.graphics.PointF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.appcompat.widget.AppCompatImageView

class ZoomImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageView(context, attrs, defStyleAttr) {

    private val matrixState = Matrix()
    private val values = FloatArray(9)
    private var currentScale = 1f
    private val minScale = 1f
    private val maxScale = 4f
    private var baseScale = 1f
    private val lastTouch = PointF()
    private var isDragging = false

    var onSingleTap: (() -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                var factor = detector.scaleFactor
                val target = currentScale * factor
                if (target > maxScale) factor = maxScale / currentScale
                else if (target < minScale) factor = minScale / currentScale
                currentScale *= factor
                matrixState.postScale(factor, factor, detector.focusX, detector.focusY)
                fixTranslation()
                imageMatrix = matrixState
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onSingleTap?.invoke()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (currentScale > 1.2f) {
                    fitToScreen()
                } else {
                    val target = 2.5f
                    val factor = target / currentScale
                    currentScale = target
                    matrixState.postScale(factor, factor, e.x, e.y)
                    fixTranslation()
                    imageMatrix = matrixState
                }
                return true
            }
        }
    )

    init {
        scaleType = ScaleType.MATRIX
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitToScreen()
    }

    fun fitToScreen() {
        val d = drawable ?: return
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) return
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        if (dw <= 0f || dh <= 0f) return

        baseScale = minOf(vw / dw, vh / dh)
        currentScale = 1f
        matrixState.reset()
        matrixState.postScale(baseScale, baseScale)
        val dx = (vw - dw * baseScale) / 2f
        val dy = (vh - dh * baseScale) / 2f
        matrixState.postTranslate(dx, dy)
        imageMatrix = matrixState
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouch.set(event.x, event.y)
                isDragging = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging && !scaleDetector.isInProgress && currentScale > 1.01f) {
                    val dx = event.x - lastTouch.x
                    val dy = event.y - lastTouch.y
                    matrixState.postTranslate(dx, dy)
                    fixTranslation()
                    imageMatrix = matrixState
                    lastTouch.set(event.x, event.y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> isDragging = false
        }
        return true
    }

    private fun fixTranslation() {
        val d = drawable ?: return
        matrixState.getValues(values)
        val transX = values[Matrix.MTRANS_X]
        val transY = values[Matrix.MTRANS_Y]
        val contentW = d.intrinsicWidth * values[Matrix.MSCALE_X]
        val contentH = d.intrinsicHeight * values[Matrix.MSCALE_Y]
        val vw = width.toFloat()
        val vh = height.toFloat()

        val fixX = computeFix(transX, vw, contentW)
        val fixY = computeFix(transY, vh, contentH)
        if (fixX != 0f || fixY != 0f) {
            matrixState.postTranslate(fixX, fixY)
        }
    }

    private fun computeFix(trans: Float, viewSize: Float, contentSize: Float): Float {
        return if (contentSize <= viewSize) {
            (viewSize - contentSize) / 2f - trans
        } else {
            when {
                trans > 0f -> -trans
                trans < viewSize - contentSize -> (viewSize - contentSize) - trans
                else -> 0f
            }
        }
    }
}
