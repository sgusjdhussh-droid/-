package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The instant typing indicator: ordering, duplicate rejection and
 * expiry.
 *
 * These are the rules that make the indicator trustworthy:
 *
 *  * a duplicated event (Realtime may deliver the same frame twice)
 *    must not restart the clock,
 *  * an event that arrives out of order (an old one after a new one)
 *    must be dropped, not applied,
 *  * the state must die by itself after five seconds, so a lost
 *    "stopped typing" cannot leave a ghost on the screen.
 */
class TypingSignalTest {

    private val room = "3488783b9b8df11a7f5484f0ad86265384b667f732b842ed65df4aa15f3be582"
    private val otherRoom = "aa11bb22cc33dd44ee55ff6600778899aabbccddeeff00112233445566778899"

    private fun event(
        roomHash: String = room,
        typing: Boolean = true,
        seq: Long = 1L
    ) = TypingEvent(
        roomHash = roomHash,
        typing = typing,
        seq = seq,
        expiresAtMs = 0L,
        serverNowMs = 0L
    )

    @Test
    fun aFreshEventTurnsTheIndicatorOn() {
        val tracker = TypingTracker()
        assertFalse(tracker.isTyping(room, nowMs = 1_000L))
        assertTrue(tracker.apply(event(seq = 1L), nowMs = 1_000L))
        assertTrue(tracker.isTyping(room, nowMs = 1_000L))
    }

    @Test
    fun aDuplicateEventIsRejected() {
        val tracker = TypingTracker()
        assertTrue(tracker.apply(event(seq = 7L), nowMs = 1_000L))
        // The same event again (Realtime may deliver a frame twice).
        assertFalse(tracker.apply(event(seq = 7L), nowMs = 1_100L))
        assertTrue(tracker.isTyping(room, nowMs = 1_100L))
    }

    @Test
    fun anOlderEventThatArrivesLateIsRejected() {
        val tracker = TypingTracker()
        assertTrue(tracker.apply(event(seq = 12L), nowMs = 1_000L))
        // An event with an older sequence number must not win.
        assertFalse(tracker.apply(event(seq = 11L), nowMs = 1_100L))
        assertTrue(tracker.isTyping(room, nowMs = 1_100L))
    }

    @Test
    fun aNewerEventIsAccepted() {
        val tracker = TypingTracker()
        assertTrue(tracker.apply(event(seq = 12L), nowMs = 1_000L))
        assertTrue(tracker.apply(event(seq = 13L), nowMs = 1_100L))
    }

    @Test
    fun aRejectedEventChangesNothing() {
        val tracker = TypingTracker()
        tracker.apply(event(seq = 5L), nowMs = 1_000L)
        // An old "stopped typing" must not switch the indicator off.
        assertFalse(tracker.apply(event(typing = false, seq = 4L), nowMs = 1_100L))
        assertTrue(tracker.isTyping(room, nowMs = 1_100L))
    }

    @Test
    fun theIndicatorDiesAfterFiveSeconds() {
        val tracker = TypingTracker()
        tracker.apply(event(seq = 1L), nowMs = 1_000L)
        assertTrue(tracker.isTyping(room, nowMs = 5_999L))
        // Exactly five seconds later it is gone — the same window the
        // server holds the state for.
        assertFalse(tracker.isTyping(room, nowMs = 6_000L))
        assertFalse(tracker.isTyping(room, nowMs = 60_000L))
    }

    @Test
    fun theExpiryTimeIsKnown() {
        val tracker = TypingTracker()
        tracker.apply(event(seq = 1L), nowMs = 1_000L)
        assertEquals(6_000L, tracker.expiresAtMs(room))
    }

    @Test
    fun aStopEventSwitchesTheIndicatorOffAtOnce() {
        val tracker = TypingTracker()
        tracker.apply(event(seq = 1L), nowMs = 1_000L)
        assertTrue(tracker.apply(event(typing = false, seq = 2L), nowMs = 1_200L))
        assertFalse(tracker.isTyping(room, nowMs = 1_200L))
    }

    @Test
    fun roomsAreIndependent() {
        val tracker = TypingTracker()
        tracker.apply(event(roomHash = room, seq = 1L), nowMs = 1_000L)
        assertTrue(tracker.isTyping(room, nowMs = 1_000L))
        assertFalse(tracker.isTyping(otherRoom, nowMs = 1_000L))
    }

    @Test
    fun clearingKeepsTheOrderingWatermark() {
        val tracker = TypingTracker()
        tracker.apply(event(seq = 30L), nowMs = 1_000L)
        tracker.clearTyping(room)
        assertFalse(tracker.isTyping(room, nowMs = 1_100L))
        // An event from before the clear is still too old to apply.
        assertFalse(tracker.apply(event(seq = 30L), nowMs = 1_200L))
        assertFalse(tracker.isTyping(room, nowMs = 1_200L))
    }
}
