package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ladder a picture walks down until it fits the budget.
 *
 * This is the plan behind the fix of the "upload that never finishes":
 * the edited picture (up to 2048 px, quality 90) was sent as it was,
 * and the payload was bigger than the server accepts — so the message
 * never left and the bubble stayed pending for ever.
 */
class ImageBudgetTest {

    @Test
    fun theLadderStartsAtTheBiggestSideAndGoesDown() {
        val ladder = ImageBudget.ladder()
        assertEquals(ImageBudget.DEFAULT_MAX_DIMENSION, ladder[0])
        for (i in 1 until ladder.size) {
            assertTrue(
                "the ladder must go down: ${ladder.toList()}",
                ladder[i] < ladder[i - 1]
            )
        }
    }

    @Test
    fun theLadderNeverGoesBelowTheSmallestSide() {
        val ladder = ImageBudget.ladder(2048)
        for (dim in ladder) {
            assertTrue(
                "the ladder must not go below ${ImageBudget.MIN_DIMENSION}: $dim",
                dim >= ImageBudget.MIN_DIMENSION
            )
        }
    }

    @Test
    fun theLadderAlwaysHasRoomForEveryRound() {
        assertTrue(ImageBudget.ladder().size <= ImageBudget.MAX_ROUNDS)
        assertTrue(ImageBudget.ladder(2048).size <= ImageBudget.MAX_ROUNDS)
    }

    @Test
    fun theLadderAlwaysEndsAtTheSmallestSide() {
        // The smallest side is the last chance of a picture that is
        // too big — it has to be in the ladder, always.
        assertEquals(ImageBudget.MIN_DIMENSION, ImageBudget.ladder().last())
        assertEquals(ImageBudget.MIN_DIMENSION, ImageBudget.ladder(2048).last())
        assertEquals(ImageBudget.MIN_DIMENSION, ImageBudget.ladder(100).last())
    }

    @Test
    fun aVerySmallPictureStillGetsAWholeLadder() {
        // The ladder must never be empty, not even for a tiny picture.
        assertTrue(ImageBudget.ladder(100).isNotEmpty())
        assertEquals(ImageBudget.MIN_DIMENSION, ImageBudget.ladder(100)[0])
    }

    @Test
    fun theQualitiesGoDownInSteps() {
        val qualities = ImageBudget.qualities()
        assertEquals(ImageBudget.QUALITY_START, qualities[0])
        for (i in 1 until qualities.size) {
            assertEquals(
                "the quality must drop by ${ImageBudget.QUALITY_STEP}",
                ImageBudget.QUALITY_STEP,
                qualities[i - 1] - qualities[i]
            )
        }
        assertTrue(
            "the last quality must not be below the floor: ${qualities.toList()}",
            qualities.last() >= ImageBudget.QUALITY_FLOOR
        )
        assertTrue(
            "there must be more than one quality to try",
            qualities.size > 1
        )
    }

    @Test
    fun theByteLimitIsThePictureLimitOfTheApp() {
        assertEquals(AppConfig.MAX_IMAGE_BYTES, ImageBudget.byteLimit())
        assertTrue(ImageBudget.byteLimit() > 0)
    }

    @Test
    fun theLimitFitsThePayloadOfTheServer() {
        // The picture becomes base64 and the payload is base64'ed
        // again: the result still has to be inside the limit.
        val encrypted = (ImageBudget.byteLimit() * PayloadBudget.TOTAL_GROWTH).toInt()
        assertTrue(
            "a picture of ${ImageBudget.byteLimit()} bytes becomes about " +
                "$encrypted characters, which must fit",
            PayloadBudget.fits("x".repeat(encrypted))
        )
    }
}
