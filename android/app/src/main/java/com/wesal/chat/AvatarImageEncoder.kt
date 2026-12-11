package com.wesal.chat

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.ByteArrayOutputStream

/** Decodes avatar sources with sampling, then emits a compact square JPEG. */
internal object AvatarImageEncoder {
    internal const val MAX_AVATAR_JPEG_BYTES = 92_000

    /** Compression attempts, from highest fidelity to smaller payload. */
    internal fun compressionPlan(): List<Pair<Int, Int>> = listOf(
        512 to 82, 512 to 70, 512 to 58, 448 to 58, 384 to 52, 320 to 45
    )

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
        maxSide: Int = 512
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
            val firstTarget = minOf(maxSide, 512)
            val plan = compressionPlan().map { minOf(it.first, firstTarget) to it.second }
            for ((targetSide, jpegQuality) in plan) {
                val candidate = if (side > targetSide) {
                    Bitmap.createScaledBitmap(square, targetSide, targetSide, true).also { scaled = it }
                } else square
                val bytes = ByteArrayOutputStream().use { out ->
                    if (candidate.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)) out.toByteArray() else null
                } ?: continue
                if (bytes.size <= MAX_AVATAR_JPEG_BYTES) return bytes
                if (scaled != null && scaled !== square) {
                    scaled?.recycle()
                    scaled = null
                }
            }
            null
        } catch (_: Throwable) {
            null
        } finally {
            if (scaled != null && scaled !== square) scaled?.recycle()
            if (square != null && square !== decoded) square?.recycle()
            decoded.recycle()
        }
    }
}
