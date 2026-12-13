package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The checks of the background call routing:
 *  - an offer only rings while it is alive (half a minute),
 *  - the offer, the answer and the end of ONE call are three different
 *    signals (the id alone is not enough),
 *  - a broken payload never rings the phone.
 */
class CallSignalLogicTest {

    private val now = 1_700_000_000_000L

    private fun offer(ts: Long = now, id: String = "c1") =
        """{"id":"$id","type":"offer","media":"audio","ts":$ts}"""

    private fun answer(ts: Long = now, id: String = "c1") =
        """{"id":"$id","type":"answer","media":"audio","ts":$ts}"""

    private fun end(ts: Long = now, id: String = "c1") =
        """{"id":"$id","type":"end","media":"audio","ts":$ts}"""

    @Test
    fun aFreshOfferIsAlive() {
        assertTrue(CallSignalLogic.isLiveOffer(offer(), now))
    }

    @Test
    fun anOldOfferDoesNotRing() {
        // Half a minute is the life of an offer.
        assertTrue(CallSignalLogic.isLiveOffer(offer(now - 34_000L), now))
        assertFalse(CallSignalLogic.isLiveOffer(offer(now - 36_000L), now))
        assertFalse(CallSignalLogic.isLiveOffer(offer(now - 120_000L), now))
    }

    @Test
    fun onlyAnOfferCountsAsALiveOffer() {
        assertFalse(CallSignalLogic.isLiveOffer(answer(), now))
        assertFalse(CallSignalLogic.isLiveOffer(end(), now))
    }

    @Test
    fun aBrokenPayloadNeverRings() {
        assertFalse(CallSignalLogic.isLiveOffer("not json at all", now))
        assertFalse(CallSignalLogic.isLiveOffer("", now))
        assertFalse(CallSignalLogic.isLiveOffer("""{"type":"offer"}""", now))
        assertFalse(CallSignalLogic.isLiveOffer("""{"id":"c1"}""", now))
    }

    @Test
    fun theOfferTheAnswerAndTheEndAreDifferentSignals() {
        // The same call id, three different moments — they must NOT be
        // swallowed as "the same signal".
        val k1 = CallSignalLogic.signalKey(offer())
        val k2 = CallSignalLogic.signalKey(answer())
        val k3 = CallSignalLogic.signalKey(end())
        assertTrue(k1.isNotBlank() && k2.isNotBlank() && k3.isNotBlank())
        assertTrue(k1 != k2)
        assertTrue(k2 != k3)
        assertTrue(k1 != k3)
    }

    @Test
    fun theSameSignalTwiceHasTheSameKey() {
        assertEquals(CallSignalLogic.signalKey(offer()), CallSignalLogic.signalKey(offer()))
    }

    @Test
    fun theTypeAndTheIdComeOutOfThePayload() {
        assertEquals("offer", CallSignalLogic.signalType(offer()))
        assertEquals("c1", CallSignalLogic.signalCallId(offer()))
        assertEquals("end", CallSignalLogic.signalType(end()))
        assertEquals("", CallSignalLogic.signalType("broken"))
        assertEquals("", CallSignalLogic.signalCallId("broken"))
    }
}
