package com.wesal.chat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallStatsTest {

    @Test
    fun qualityPriorityJitterThenLossThenRtt() {
        // Jitter alone can drag an otherwise-perfect call to POOR.
        assertEquals(
            CallStats.Quality.POOR,
            CallStats(rttMs = 40, jitterMs = 90).quality()
        )
        assertEquals(
            CallStats.Quality.FAIR,
            CallStats(rttMs = 40, jitterMs = 45).quality()
        )
        assertEquals(
            CallStats.Quality.FAIR,
            CallStats(rttMs = 40, packetLossPct = 7f).quality()
        )
        assertEquals(
            CallStats.Quality.POOR,
            CallStats(rttMs = 500).quality()
        )
        assertEquals(
            CallStats.Quality.GOOD,
            CallStats(rttMs = 90, jitterMs = 8, packetLossPct = 0.5f, bytesSent = 1000).quality()
        )
    }

    @Test
    fun measuringUntilBytesFlow() {
        assertEquals(CallStats.Quality.MEASURING, CallStats().quality())
    }

    @Test
    fun fromJsonParsesAllFields() {
        val s = CallStats.fromJson(
            JSONObject()
                .put("rttMs", 123).put("packetLossPct", 2.5).put("jitterMs", 17)
                .put("audioLevelMic", 0.3).put("audioLevelRemote", 0.6)
                .put("bytesSent", 111).put("bytesReceived", 222)
                .put("availableOutgoingBitrateKbps", 333)
        )
        assertEquals(123L, s.rttMs)
        assertEquals(2.5f, s.packetLossPct)
        assertEquals(17L, s.jitterMs)
        assertEquals(111L, s.bytesSent)
        assertEquals(222L, s.bytesReceived)
        assertEquals(333L, s.availableOutgoingBitrateKbps)
    }

    @Test
    fun sdpValidatorRejectsBrokenDescriptions() {
        assertTrue(SdpValidator.isValid(FakeWebRtcEngine.FAKE_SDP))
        assertFalse(SdpValidator.isValid(""))
        assertFalse(SdpValidator.isValid("v=0\r\n"))
        assertFalse(SdpValidator.isValid(FakeWebRtcEngine.FAKE_SDP.replace("m=audio", "m=video")))
    }
}
