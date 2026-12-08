package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The honest delivery readout: it must say the truth about the fast path
 * (Realtime) and about the safety net (polling), including when the fast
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
        assertTrue("summary must show the counters: $text", text.contains("دورة مزامنة"))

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
    fun minutesSinceIsRoundedDown() {
        val now = 1_700_000_000_000L
        assertEquals(0, DeliveryHealth.minutesSince(now, now))
        assertEquals(0, DeliveryHealth.minutesSince(now - 30_000L, now))
        assertEquals(5, DeliveryHealth.minutesSince(now - 5 * 60_000L, now))
    }
}
