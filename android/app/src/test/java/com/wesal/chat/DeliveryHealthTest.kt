package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The honest delivery readout: it must say the truth about the event
 * path (Realtime) and about the safety net, including when the event
 * path is down.
 */
class DeliveryHealthTest {

    @Test
    fun countsPingsAndSyncsSeparately() {
        val before = DeliveryHealth.snapshot()
        DeliveryHealth.recordPing()
        DeliveryHealth.recordPing()
        DeliveryHealth.recordSync()
        val after = DeliveryHealth.snapshot()
        assertEquals(before.pings + 2, after.pings)
        assertEquals(before.syncs + 1, after.syncs)
    }

    @Test
    fun countsTheTypingAndTheReadSignalsOnTheirOwn() {
        val before = DeliveryHealth.snapshot()
        DeliveryHealth.recordTypingEvent()
        DeliveryHealth.recordReadEvent()
        val after = DeliveryHealth.snapshot()
        assertEquals(before.typingEvents + 1, after.typingEvents)
        assertEquals(before.readEvents + 1, after.readEvents)
        // A typing or a read signal is not a message: it must never be
        // counted as one.
        assertEquals(before.pings, after.pings)
    }

    @Test
    fun stateChangesAreReported() {
        DeliveryHealth.onState(DeliveryHealth.State.CONNECTED)
        assertEquals(DeliveryHealth.State.CONNECTED, DeliveryHealth.snapshot().state)
        assertFalse(DeliveryHealth.isDegraded())

        DeliveryHealth.onState(DeliveryHealth.State.OFF)
        assertEquals(DeliveryHealth.State.OFF, DeliveryHealth.snapshot().state)
    }

    @Test
    fun summaryNeverClaimsMoreThanItKnows() {
        DeliveryHealth.onState(DeliveryHealth.State.CONNECTED)
        val text = DeliveryHealth.summary()
        assertTrue("summary must name the fast path: $text", text.contains("التوصيل الفوري"))
        assertTrue("summary must show the counters: $text", text.contains("توصيل"))

        DeliveryHealth.onState(DeliveryHealth.State.OFF)
        val off = DeliveryHealth.summary()
        assertTrue("an off fast path must be said out loud: $off", off.contains("متوقّف"))
    }

    @Test
    fun degradedOnlyAfterAGracePeriod() {
        DeliveryHealth.onState(DeliveryHealth.State.OFF)
        val now = System.currentTimeMillis()
        // Right after the change it is not degraded yet (the socket may be
        // reconnecting), but a minute later it clearly is.
        assertFalse(DeliveryHealth.isDegraded(now, graceMs = 30_000L))
        assertTrue(DeliveryHealth.isDegraded(now + 60_000L, graceMs = 30_000L))
    }

    @Test
    fun theFastPathIsOnlyTrustedAfterAHeartbeat() {
        val now = System.currentTimeMillis()
        DeliveryHealth.onState(DeliveryHealth.State.CONNECTED)
        // Connected, but nothing proved it yet: not trusted after the
        // first minute (we do not slow the polling on a maybe).
        assertTrue(DeliveryHealth.isFastPathAlive(now + 10_000L))
        assertFalse(DeliveryHealth.isFastPathAlive(now + 120_000L))

        // A heartbeat reply is the proof.
        DeliveryHealth.onHeartbeat()
        assertTrue(DeliveryHealth.isFastPathAlive(now + 10_000L))
        assertTrue(DeliveryHealth.isFastPathAlive(now + 60_000L))
        // …but it goes stale: a socket that stopped answering is not
        // trusted any more, so the polling goes back to full speed.
        assertFalse(DeliveryHealth.isFastPathAlive(now + 5 * 60_000L))
    }

    @Test
    fun aDisconnectedSocketIsNeverFast() {
        val now = System.currentTimeMillis()
        DeliveryHealth.onHeartbeat()
        DeliveryHealth.onState(DeliveryHealth.State.OFF)
        assertFalse(DeliveryHealth.isFastPathAlive(now))
    }

    @Test
    fun minutesSinceIsRoundedDown() {
        val now = 1_700_000_000_000L
        assertEquals(0, DeliveryHealth.minutesSince(now, now))
        assertEquals(0, DeliveryHealth.minutesSince(now - 30_000L, now))
        assertEquals(5, DeliveryHealth.minutesSince(now - 5 * 60_000L, now))
    }

    @Test
    fun anyFrameFromTheServerProvesTheFastPathIsAlive() {
        // The heartbeat is the best proof, but it is not the only one.
        // Without this fallback the app threw away a WORKING fast path
        // whenever the heartbeat answer did not arrive in the shape it
        // expected — and told the user "التوصيل الفوري مش متاح".
        DeliveryHealth.onState(DeliveryHealth.State.CONNECTED)
        DeliveryHealth.onFrame()
        val now = System.currentTimeMillis()
        assertTrue(
            "a frame from the server must prove the fast path is alive",
            DeliveryHealth.isFastPathAlive(now)
        )
    }

    @Test
    fun theFastPathIsDeadWhenTheSocketIsOff() {
        DeliveryHealth.onState(DeliveryHealth.State.CONNECTED)
        DeliveryHealth.onFrame()
        DeliveryHealth.onState(DeliveryHealth.State.OFF)
        assertFalse(
            DeliveryHealth.isFastPathAlive(System.currentTimeMillis())
        )
    }
}
