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
 *
 * The colours of the bright ring are the USER'S: they are picked once,
 * remembered on the device and used everywhere the ring appears. The
 * halo is always derived from the first colour of the palette, so the
 * glow and the ring always belong to the same choice.
 */
class StatusRingDrawable(
    private val bright: Boolean,
    /** The colours that turn around the ring (at least one). */
    private val palette: IntArray = DEFAULT_PALETTE
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** The colours actually used: never empty, so the ring is never black. */
    private val colors: IntArray = if (palette.isEmpty()) DEFAULT_PALETTE else palette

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

        // The glow: a halo that fades towards the middle. It is built
        // from the FIRST colour of the palette, so the glow always
        // belongs to the ring around it.
        val glowColor = colors[0]
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                withAlpha(glowColor, 0x66),
                withAlpha(glowColor, 0xCC),
                withAlpha(lighten(glowColor), 0xFF)
            ),
            floatArrayOf(0f, 0.72f, 0.86f, 0.95f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, paint)

        // The bright ring itself: the palette turns around it.
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = radius * 0.16f
        paint.shader = SweepGradient(cx, cy, sweepColors(), null)
        canvas.drawCircle(cx, cy, radius - paint.strokeWidth / 2f, paint)
    }

    /** The palette around the ring: the colours in order, then the
     *  first one again so the turn closes without a seam. */
    private fun sweepColors(): IntArray {
        val out = IntArray(colors.size + 1)
        for (i in colors.indices) out[i] = colors[i]
        out[colors.size] = colors[0]
        return out
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    /** A lighter version of a colour, for the bright core of the glow. */
    private fun lighten(color: Int): Int {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        val nr = (r + (255 - r) * 0.45f).toInt().coerceIn(0, 255)
        val ng = (g + (255 - g) * 0.45f).toInt().coerceIn(0, 255)
        val nb = (b + (255 - b) * 0.45f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Drawable is drawn on the main thread only")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        /** The colours the ring had before the user could pick: purple,
         *  pink, orange, green, blue — the brand colours. */
        val DEFAULT_PALETTE: IntArray = intArrayOf(
            0xFF7D3CFF.toInt(),
            0xFFE91E63.toInt(),
            0xFFFF9800.toInt(),
            0xFF4CAF50.toInt(),
            0xFF2196F3.toInt()
        )

        /** The colours the user can pick from for the ring. */
        val PALETTE: IntArray = intArrayOf(
            0xFF7D3CFF.toInt(), // violet
            0xFFE91E63.toInt(), // pink
            0xFFFF9800.toInt(), // amber
            0xFF4CAF50.toInt(), // green
            0xFF2196F3.toInt(), // sky
            0xFF00BCD4.toInt()  // teal
        )
    }
}
