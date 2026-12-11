package com.wesal.chat

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream

/** Decodes avatar sources with sampling, then emits a compact square JPEG. */
internal object AvatarImageEncoder {
    /** Largest power-of-two sample that keeps the decoded long edge >= target. */
    internal fun sampleSize(width: Int, height: Int, target: Int): Int {
        if (width <= 0 || height <= 0 || target <= 0) return 1
        var sample = 1
        while (maxOf(width, height) / (sample * 2) >= target) sample *= 2
        return sample
    }

    fun encode(
        resolver: ContentResolver,
        uri: Uri,
        maxSide: Int = 512,
        quality: Int = 82
    ): ByteArray? {
        if (maxSide <= 0) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val sample = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: return null
        var square: Bitmap? = null
        var scaled: Bitmap? = null
        return try {
            val side = minOf(decoded.width, decoded.height)
            square = Bitmap.createBitmap(
                decoded,
                (decoded.width - side) / 2,
                (decoded.height - side) / 2,
                side,
                side
            )
            val finalBitmap = if (side > maxSide) {
                Bitmap.createScaledBitmap(square, maxSide, maxSide, true).also { scaled = it }
            } else square
            ByteArrayOutputStream().use { out ->
                if (!finalBitmap.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(40, 95), out)) null
                else out.toByteArray()
            }
        } catch (_: Throwable) {
            null
        } finally {
            if (scaled != null && scaled !== square) scaled?.recycle()
            if (square != null && square !== decoded) square?.recycle()
            decoded.recycle()
        }
    }
}
