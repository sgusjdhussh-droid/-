package com.wesal.chat

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import kotlin.math.min

/**
 * The ring around a status owner.
 *
 * The ring of somebody who has something new is BRIGHT and it glows:
 * a soft halo fades into the picture behind it, so the eye finds the
 * status without reading a word. The ring of a status that was already
 * watched is quiet and grey.
 */
class StatusRingDrawable(private val bright: Boolean) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val radius = min(b.width(), b.height()) / 2f

        if (!bright) {
            // Watched: a quiet grey ring.
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = radius * 0.14f
            paint.color = 0xFFB7C2BC.toInt()
            canvas.drawCircle(cx, cy, radius - paint.strokeWidth / 2f, paint)
            return
        }

        // The glow: a halo that fades towards the middle.
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                0x667D3CFF,
                0xCC9A5CFF.toInt(),
                0xFFB98BFF.toInt()
            ),
            floatArrayOf(0f, 0.72f, 0.86f, 0.95f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, paint)

        // The bright ring itself: the brand colours turn around it.
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = radius * 0.16f
        paint.shader = SweepGradient(
            cx, cy,
            intArrayOf(
                0xFF7D3CFF.toInt(),
                0xFFE91E63.toInt(),
                0xFFFF9800.toInt(),
                0xFF4CAF50.toInt(),
                0xFF2196F3.toInt(),
                0xFF7D3CFF.toInt()
            ),
            null
        )
        canvas.drawCircle(cx, cy, radius - paint.strokeWidth / 2f, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Drawable is drawn on the main thread only")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
