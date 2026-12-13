package com.wesal.chat

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

/**
 * Packs a picture into the byte budget of a message.
 *
 * The picture that comes back from the editor (draw, text, crop) is
 * BIG — up to 2048 px, saved at quality 90 — and it used to be sent as
 * it was. Two things went wrong:
 *
 *  * the phone froze, because the JPEG was compressed on the main
 *    thread;
 *
 *  * the message never left: the encrypted payload was bigger than
 *    the server accepts, and the bubble just sat there.
 *
 * So the picture is scaled down and compressed until it fits — the
 * very same budget the gallery path uses. The plan (which size, which
 * quality) is in [ImageBudget], and the caller must run this OFF the
 * main thread.
 *
 * The walk itself ([packWithinBudget]) knows nothing about Android, so
 * the exact same code can be exercised by a JVM test.
 */
object ImageCompressor {

    /**
     * Turns a picture into bytes — at a given size and quality.
     */
    fun interface Packer {
        /** The bytes of the picture, or null when it cannot be packed. */
        fun pack(dim: Int, quality: Int): ByteArray?
    }

    /**
     * Walks the plan until the bytes fit the budget.
     *
     * The order is the plan of [ImageBudget]: the biggest size first
     * (with the best quality), and every step down when it does not
     * fit. The FIRST pair that fits wins, so the picture keeps as much
     * of its quality as it can.
     *
     * @return the bytes, or null when nothing fits.
     */
    fun packWithinBudget(
        packer: Packer,
        byteLimit: Int,
        maxDim: Int = ImageBudget.DEFAULT_MAX_DIMENSION
    ): ByteArray? {
        for (dim in ImageBudget.ladder(maxDim)) {
            for (quality in ImageBudget.qualities()) {
                val bytes = packer.pack(dim, quality)
                    ?: continue
                if (bytes.size <= byteLimit) return bytes
            }
        }
        return null
    }

    /**
     * Compresses [bitmap] until it fits into [byteLimit].
     *
     * @param maxDim the biggest side that is tried first.
     * @param byteLimit the budget in bytes.
     * @return the JPEG bytes, or null when the picture is unusable.
     */
    fun compressToBudget(
        bitmap: Bitmap,
        maxDim: Int = ImageBudget.DEFAULT_MAX_DIMENSION,
        byteLimit: Int = ImageBudget.byteLimit()
    ): ByteArray? {
        if (bitmap.isRecycled) return null
        // The copies of the picture, one per size — so a size is not
        // built again for every quality.
        val copies = HashMap<Int, Bitmap>()
        return try {
            val result = packWithinBudget(
                { dim, quality ->
                    val working = copies.getOrPut(dim) { scaleDown(bitmap, dim) }
                    val baos = ByteArrayOutputStream()
                    working.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                    baos.toByteArray()
                },
                byteLimit,
                maxDim
            )
            result
        } catch (_: Throwable) {
            null
        } finally {
            // Only the COPIES are recycled — the original belongs to
            // the caller, who may still show it in the preview.
            for (copy in copies.values) {
                if (copy !== bitmap) {
                    try {
                        copy.recycle()
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    /** Scales the picture down so its longest side is at most [maxDim]. */
    private fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        val longest = maxOf(w, h)
        if (longest <= maxDim) return src
        val ratio = maxDim.toFloat() / longest.toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (w * ratio).toInt().coerceAtLeast(1),
            (h * ratio).toInt().coerceAtLeast(1),
            true
        )
    }
}
