package com.wesal.chat

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * The count of your statuses, drawn as little clouds rising out of
 * your picture.
 *
 * A plain number under the name says nothing. The bubbles say the
 * same thing and look like the thing they count: little status clouds
 * floating up from the photo, one for every status you posted.
 *
 * The colour is the user's: it is saved on the device and used
 * everywhere the bubbles appear.
 */
class StatusBubbleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)

    /** How many bubbles there are. */
    private var count: Int = 0

    /** The colour of the bubbles. */
    private var bubbleColor: Int = DEFAULT_COLOR

    /** The running animation (0..1). */
    private var phase: Float = 0f
    private var animator: ValueAnimator? = null

    private val density: Float = resources.displayMetrics.density

    private fun dp(v: Float): Int = (v * density).toInt()

    init {
        // The bubbles need a little room above the photo.
        minimumHeight = dp(26f)
    }

    companion object {
        /** The green the app uses everywhere else. */
        const val DEFAULT_COLOR: Int = 0xFF25D366.toInt()

        /** The colours the user can pick from. */
        val PALETTE: IntArray = intArrayOf(
            0xFF25D366.toInt(), // green
            0xFF7C4DFF.toInt(), // violet
            0xFFFF6B6B.toInt(), // red
            0xFF4FC3F7.toInt(), // sky
            0xFFFFB300.toInt(), // amber
            0xFFEC407A.toInt()  // pink
        )
    }

    /** How many bubbles to draw. */
    fun setCount(value: Int) {
        val next = value.coerceIn(0, 8)
        if (next == count) return
        count = next
        invalidate()
    }

    /** The colour of the bubbles. */
    fun setBubbleColor(color: Int) {
        if (color == bubbleColor) return
        bubbleColor = color
        invalidate()
    }

    /** Starts the gentle rising. */
    fun startRising() {
        if (animator != null || count <= 0) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /** Stops the rising (the screen is gone). */
    fun stopRising() {
        animator?.cancel()
        animator = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startRising()
    }

    override fun onDetachedFromWindow() {
        stopRising()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (count <= 0) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val r = h * 0.26f
        val gap = r * 2.6f
        // The bubbles start at the photo (the right side in Arabic) and
        // travel towards the name.
        val startX = w - r
        val step = if (count > 1) minOf(gap, (w - r * 2f) / (count - 1)) else 0f

        for (i in 0 until count) {
            // Every bubble has its own moment: they rise one after the
            // other, not all at once.
            val own = (phase + i / count.toFloat()) % 1f
            val lift = own * h * 0.9f
            val cx = startX - i * step
            val cy = h - r - lift

            // The cloud: a bright core inside a soft halo.
            val alpha = (1f - own).coerceIn(0.15f, 1f)
            glow.shader = RadialGradient(
                cx, cy, r * 2.1f,
                intArrayOf(
                    withAlpha(bubbleColor, (90 * alpha).toInt()),
                    withAlpha(bubbleColor, 0)
                ),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r * 2.1f, glow)

            paint.color = withAlpha(bubbleColor, (235 * alpha).toInt())
            canvas.drawCircle(cx, cy, r, paint)
            paint.color = withAlpha(0xFFFFFFFF.toInt(), (150 * alpha).toInt())
            canvas.drawCircle(cx - r * 0.28f, cy - r * 0.3f, r * 0.34f, paint)
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        val a = alpha.coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }
}
