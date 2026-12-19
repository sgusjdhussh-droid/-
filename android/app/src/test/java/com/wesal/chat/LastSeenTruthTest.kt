package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The last seen of the other side must be the TRUTH.
 *
 * Two lies were possible before:
 *
 *  * the lenient parser falls back to the local clock, so a partner
 *    who never was seen — or who hid their last seen — showed up as
 *    "آخر ظهور منذ لحظات" (last seen just now);
 *
 *  * the app could not tell "the other side hid it" from "there is
 *    no data yet", so both showed the same unhelpful line.
 *
 * The strict parser and the two extra flags from the server fix both.
 */
class LastSeenTruthTest {

    @Test
    fun anEmptyTimestampIsNoTimestamp() {
        assertNull(TimeFormatter.parseIsoToMillisOrNull(""))
        assertNull(TimeFormatter.parseIsoToMillisOrNull(null))
        assertNull(TimeFormatter.parseIsoToMillisOrNull("   "))
    }

    @Test
    fun theLiteralNullIsNoTimestamp() {
        // Android's `optString` turns a JSON null into the literal
        // string "null". The lenient parser then made a made-up
        // "just now" out of it.
        assertNull(TimeFormatter.parseIsoToMillisOrNull("null"))
        assertNull(TimeFormatter.parseIsoToMillisOrNull("NULL"))
        assertNull(TimeFormatter.parseIsoToMillisOrNull("undefined"))
    }

    @Test
    fun aRealTimestampIsParsed() {
        val ms = TimeFormatter.parseIsoToMillisOrNull("2026-12-09T08:22:44.712070+00:00")
        assertTrue("a real timestamp must be parsed: $ms", ms != null && ms > 0L)
    }

    @Test
    fun theLenientParserStillFallsBackToTheClock() {
        // The lenient parser is used where a missing timestamp means
        // "now" (the server clock). It must not change.
        val before = System.currentTimeMillis()
        val ms = TimeFormatter.parseIsoToMillis(null)
        assertTrue(ms >= before)
        assertTrue(ms <= System.currentTimeMillis())
    }

    @Test
    fun theLastSeenLabelNeverClaimsJustNowForNothing() {
        // The label of a missing timestamp must not be a fake "just
        // now": it is what the app shows when the partner hid it.
        assertEquals("غير متصل", TimeFormatter.formatLastSeen(0L, 1_000_000L))
    }

    @Test
    fun theLastSeenLabelSaysTheRealThing() {
        val now = 1_700_000_000_000L
        val text = TimeFormatter.formatLastSeen(now - 30_000L, now)
        assertTrue("a last seen of half a minute ago must read as such: $text",
            text.contains("لحظات"))
        val old = TimeFormatter.formatLastSeen(now - 3 * 3600_000L, now)
        assertTrue("an old last seen must carry the hour: $old", old.contains(":"))
    }

    @Test
    fun thePresenceModelCanSayThreeDifferentThings() {
        // The three states the user can be in:
        //   1) there is a last seen -> show it
        //   2) the other side hid it  -> say so
        //   3) there is no data at all -> say that (not "hidden")
        val online = PartnerStatus(
            deviceId = "d1", displayNameEnc = "", lastSeenMs = 1L,
            isOnline = true, isTyping = false, lastReadMsgId = 0L
        )
        assertTrue(online.isOnline)

        val hidden = PartnerStatus(
            deviceId = "d1", displayNameEnc = "", lastSeenMs = 0L,
            isOnline = false, isTyping = false, lastReadMsgId = 0L,
            lastSeenHidden = true, hasLastSeen = false
        )
        assertTrue(hidden.lastSeenHidden)
        assertEquals(0L, hidden.lastSeenMs)

        val nothing = PartnerStatus(
            deviceId = "d1", displayNameEnc = "", lastSeenMs = 0L,
            isOnline = false, isTyping = false, lastReadMsgId = 0L,
            lastSeenHidden = false, hasLastSeen = false
        )
        assertTrue(!nothing.lastSeenHidden)
        assertTrue(!nothing.hasLastSeen)
    }
}
