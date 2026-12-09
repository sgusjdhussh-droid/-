package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The budget of a message — and the direction of a block.
 *
 * These are the two numbers that decide whether an upload ends as a
 * delivered message or as a bubble that stays pending for ever:
 *
 *  * the picture travels inside the encrypted payload, and the server
 *    refuses a payload that is too long. The app has to know the
 *    budget BEFORE it sends, so it can refuse a too-big picture with a
 *    clear sentence instead of sending it into the void.
 *
 *  * a block is not one thing but two: "I blocked them" and "they
 *    blocked me" are different situations and the user has to be told
 *    which one it is.
 */
class PayloadBudgetTest {

    @Test
    fun theMediaBudgetIsSmallerThanTheImageLimit() {
        // A picture of MAX_IMAGE_BYTES has to fit: base64 twice makes
        // it about 1.78 times bigger, and the result still has to be
        // inside the limit of the server.
        val imageBytes = AppConfig.MAX_IMAGE_BYTES
        val encryptedLength = (imageBytes * PayloadBudget.TOTAL_GROWTH).toInt()
        assertTrue(
            "a picture of $imageBytes bytes must fit the payload budget " +
                "(it becomes about $encryptedLength characters)",
            PayloadBudget.fits("x".repeat(encryptedLength))
        )
    }

    @Test
    fun theMediaBudgetIsBiggerThanTheImageLimit() {
        // The budget must leave room for the text of the message and
        // for the encryption overhead, so it cannot be smaller than
        // the picture limit itself.
        assertTrue(
            "the media budget (${PayloadBudget.maxMediaBytes()}) must be bigger " +
                "than the picture limit (${AppConfig.MAX_IMAGE_BYTES})",
            PayloadBudget.maxMediaBytes() > AppConfig.MAX_IMAGE_BYTES
        )
    }

    @Test
    fun theMediaBudgetStillFitsTheServer() {
        val media = PayloadBudget.maxMediaBytes()
        val encryptedLength = (media * PayloadBudget.TOTAL_GROWTH).toInt()
        assertTrue(
            "the biggest media must still fit: $media bytes become about " +
                "$encryptedLength characters",
            PayloadBudget.fits("x".repeat(encryptedLength))
        )
    }

    @Test
    fun theServerLimitIsTheOneTheServerReallyHas() {
        // The server refuses a payload longer than 700 000 characters.
        // The app must never send more than that.
        assertEquals(700_000, PayloadBudget.SERVER_LIMIT)
        assertTrue(PayloadBudget.SAFE_LIMIT < PayloadBudget.SERVER_LIMIT)
        assertFalse(
            "a payload of the server limit must not be sent blindly",
            PayloadBudget.fits("x".repeat(PayloadBudget.SERVER_LIMIT + 1))
        )
    }

    @Test
    fun theOverflowSaysHowMuchTooLongItIs() {
        assertEquals(0, PayloadBudget.overflow("x".repeat(100)))
        assertEquals(0, PayloadBudget.overflow("x".repeat(PayloadBudget.SAFE_LIMIT)))
        assertEquals(
            1000,
            PayloadBudget.overflow("x".repeat(PayloadBudget.SAFE_LIMIT + 1000))
        )
    }

    @Test
    fun theTimeoutIsBounded() {
        // An upload must never stay pending for ever.
        assertTrue(
            "the watch dog must be shorter than five minutes",
            PayloadBudget.SEND_TIMEOUT_MS in 1L..300_000L
        )
        assertTrue(PayloadBudget.TIMEOUT_MESSAGE.isNotBlank())
    }

    @Test
    fun theBlockDirectionIsTakenFromTheServerCode() {
        assertEquals(
            PayloadBudget.BlockDirection.BY_THEM,
            PayloadBudget.blockDirectionOf("blocked_by_them")
        )
        assertEquals(
            PayloadBudget.BlockDirection.BY_ME,
            PayloadBudget.blockDirectionOf("blocked_by_me")
        )
        assertEquals(
            PayloadBudget.BlockDirection.NONE,
            PayloadBudget.blockDirectionOf("network")
        )
        assertEquals(
            PayloadBudget.BlockDirection.NONE,
            PayloadBudget.blockDirectionOf("muted")
        )
    }

    @Test
    fun theOldFlatBlockIsTreatedAsTheOtherSide() {
        // An old server answers a flat "blocked". The safe reading is
        // "they blocked me" — the other side is the one who can stop
        // the conversation.
        assertEquals(
            PayloadBudget.BlockDirection.BY_THEM,
            PayloadBudget.blockDirectionOf("blocked")
        )
    }

    @Test
    fun bothBlockSentencesSaySomething() {
        assertTrue(PayloadBudget.BLOCKED_BY_THEM_MESSAGE.contains("حظرك"))
        assertTrue(PayloadBudget.BLOCKED_BY_ME_MESSAGE.contains("انت اللي حظرت"))
        assertTrue(PayloadBudget.BLOCKED_BY_THEM_MESSAGE != PayloadBudget.BLOCKED_BY_ME_MESSAGE)
    }
}
