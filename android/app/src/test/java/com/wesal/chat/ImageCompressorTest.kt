package com.wesal.chat

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The compressor that packs a picture into the budget of a message.
 *
 * The bug it fixes: the edited picture (up to 2048 px, quality 90) was
 * sent as it was. The phone froze while it was compressed on the main
 * thread, and the payload was bigger than the server accepts — so the
 * message never left and the bubble stayed pending for ever.
 *
 * The walk itself is pure, so it is tested here exactly as the app
 * runs it: a picture that is too big has to come out smaller.
 */
class ImageCompressorTest {

    /**
     * A picture whose weight follows the size and the quality — the
     * same way a real JPEG behaves (more pixels, more bytes; less
     * quality, fewer bytes).
     */
    private fun fakePacker(pixels: Long): ImageCompressor.Packer =
        ImageCompressor.Packer { dim, quality ->
            val scaled = (pixels * (dim.toLong() * dim) / (2048L * 2048)).coerceAtLeast(1L)
            val size = ((scaled / 12.0) * (0.15 + (quality.coerceIn(1, 100) / 100.0) * 0.85))
                .toInt().coerceAtLeast(1)
            ByteArray(size) { 0 }
        }

    @Test
    fun aBigPictureEndsUpInsideTheBudget() {
        // 2048 x 2048 — exactly what the editor hands over.
        val bytes = ImageCompressor.packWithinBudget(
            fakePacker(2048L * 2048L),
            ImageBudget.byteLimit()
        )
        assertNotNull("the compressor must always come back with something", bytes)
        assertTrue(
            "the picture must fit the budget: ${bytes?.size} bytes",
            (bytes?.size ?: Int.MAX_VALUE) <= ImageBudget.byteLimit()
        )
    }

    @Test
    fun theBudgetIsTheOneTheServerAccepts() {
        val bytes = ImageCompressor.packWithinBudget(
            fakePacker(2048L * 2048L),
            ImageBudget.byteLimit()
        )
        val encryptedLength = ((bytes?.size ?: 0) * PayloadBudget.TOTAL_GROWTH).toInt()
        assertTrue(
            "the encrypted payload must fit the server: about $encryptedLength characters",
            PayloadBudget.fits("x".repeat(encryptedLength))
        )
    }

    @Test
    fun aSmallPictureIsNotMadeBigger() {
        val bytes = ImageCompressor.packWithinBudget(
            fakePacker(320L * 240L),
            ImageBudget.byteLimit()
        )
        assertNotNull(bytes)
        assertTrue(
            "the picture must stay small: ${bytes?.size} bytes",
            (bytes?.size ?: Int.MAX_VALUE) <= ImageBudget.byteLimit()
        )
    }

    @Test
    fun aVeryTinyBudgetIsStillReachedByShrinkingThePicture() {
        // Even a tiny budget must produce something that fits: the
        // ladder shrinks the picture until it does.
        val bytes = ImageCompressor.packWithinBudget(
            fakePacker(2048L * 2048L),
            byteLimit = 20_000
        )
        assertNotNull(bytes)
        assertTrue(
            "the picture must fit even the tiny budget: ${bytes?.size} bytes",
            (bytes?.size ?: Int.MAX_VALUE) <= 20_000
        )
    }

    @Test
    fun aPictureThatCannotBePackedGivesNothing() {
        val bytes = ImageCompressor.packWithinBudget(
            { _, _ -> null },
            ImageBudget.byteLimit()
        )
        assertNull("a picture that cannot be packed must give nothing", bytes)
    }

    @Test
    fun theFirstSizeAndQualityAreTriedFirst() {
        // The picture must keep as much of its quality as it can: the
        // walk starts at the biggest size and the best quality.
        var firstDim = -1
        var firstQuality = -1
        ImageCompressor.packWithinBudget(
            { dim, quality ->
                if (firstDim < 0) {
                    firstDim = dim
                    firstQuality = quality
                }
                ByteArray(10)
            },
            ImageBudget.byteLimit()
        )
        assertTrue("the biggest size must be tried first: $firstDim",
            firstDim == ImageBudget.DEFAULT_MAX_DIMENSION)
        assertTrue("the best quality must be tried first: $firstQuality",
            firstQuality == ImageBudget.QUALITY_START)
    }

    @Test
    fun theWalkGoesDownUntilItFits() {
        // Nothing fits at the big sizes: the walk must keep going and
        // find the small ones.
        val seen = ArrayList<Int>()
        val bytes = ImageCompressor.packWithinBudget(
            { dim, quality ->
                if (seen.isEmpty() || seen.last() != dim) seen.add(dim)
                // Only the smallest size fits.
                if (dim <= ImageBudget.MIN_DIMENSION) ByteArray(100) else ByteArray(900_000)
            },
            byteLimit = 1_000
        )
        assertNotNull(bytes)
        assertTrue("the walk must have gone down: $seen", seen.size > 1)
        assertTrue("the walk must end at the smallest size: $seen",
            seen.last() <= ImageBudget.MIN_DIMENSION)
    }
}
