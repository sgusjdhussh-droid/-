package com.wesal.chat

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * CallManager state-machine suite, driven by FakeWebRtcEngine — the
 * same contract the real WebRtcEngine must satisfy on a device.
 * (Android Handler/Looper are stubbed in JVM tests, so timed
 * transitions are asserted through synchronous signal paths only.)
 */
class CallStateMachineTest {

    private val sent = ArrayList<JSONObject>()
    private var endedReason: String? = null
    private lateinit var fake: FakeWebRtcEngine

    @Before
    fun setUp() {
        CallManager.resetForTesting()
        sent.clear()
        endedReason = null
        fake = FakeWebRtcEngine()
        CallManager.engine = fake
        CallManager.transport = { _, callJson, _ ->
            sent.add(JSONObject(callJson))
        }
        CallManager.onCallEnded = { reason, _, _, _, _ -> endedReason = reason }
    }

    @After
    fun tearDown() {
        CallManager.resetForTesting()
    }

    private fun signalJson(type: String, id: String, ts: Long, extra: JSONObject.() -> Unit = {}): String =
        JSONObject().apply {
            put("id", id)
            put("type", type)
            put("media", "audio")
            put("ts", ts)
            extra()
        }.toString()

    @Test
    fun noMediaEngineNeverStartsOrReportsAnOutgoingCall() {
        CallManager.engine = null
        CallManager.startCall("room1", "سارة")
        assertEquals(CallManager.State.IDLE, CallManager.state)
        assertTrue("No empty-SDP offer may be sent", sent.isEmpty())
    }

    @Test
    fun incomingOfferIsRejectedClearlyWhenMediaEngineIsMissing() {
        CallManager.engine = null
        val handled = CallManager.onSignal(
            "room1", "سارة",
            signalJson("offer", "call_no_media", System.currentTimeMillis()) { put("sdp", "") }
        )
        assertTrue(handled)
        assertEquals(CallManager.State.IDLE, CallManager.state)
        assertEquals("media_unavailable", endedReason)
        assertTrue(sent.any {
            it.optString("type") == "failed" &&
                it.optString("reason") == "media_unavailable"
        })
    }

    @Test
    fun outgoingCallReachesRingingWithOffer() {
        CallManager.startCall("room1", "سارة")
        assertEquals(CallManager.State.RINGING, CallManager.state)
        assertTrue(sent.any { it.optString("type") == "offer" })
        assertTrue(sent.any { it.optString("type") == "ice" })
    }

    @Test
    fun answerConnectsTheCall() {
        CallManager.startCall("room1", "سارة")
        val id = CallManager.callId
        CallManager.onSignal(
            "room1", "سارة",
            signalJson("answer", id, System.currentTimeMillis()) {
                put("sdp", FakeWebRtcEngine.FAKE_SDP)
            }
        )
        assertEquals(CallManager.State.ACTIVE, CallManager.state)
    }

    @Test
    fun declineEndsWithDeclinedLog() {
        CallManager.startCall("room1", "سارة")
        val id = CallManager.callId
        CallManager.onSignal(
            "room1", "سارة",
            signalJson("decline", id, System.currentTimeMillis()) { put("reason", "user") }
        )
        assertEquals(CallManager.State.IDLE, CallManager.state)
        assertEquals("declined", endedReason)
    }

    @Test
    fun glareEarlierOfferWins() {
        // I start calling at t=10_000 (myOfferTs is real time; simulate
        // by injecting a remote offer stamped in the past).
        CallManager.startCall("room1", "سارة")
        val myId = CallManager.callId
        assertEquals(CallManager.State.RINGING, CallManager.state)
        val remoteId = "call_remote_earlier"
        CallManager.onSignal(
            "room1", "سارة",
            signalJson("offer", remoteId, System.currentTimeMillis() - 5_000) {
                put("sdp", FakeWebRtcEngine.FAKE_SDP)
            }
        )
        // I yield: my outgoing call is abandoned (decline sent for it)
        // and the earlier incoming offer becomes the live call.
        assertEquals(CallManager.State.INCOMING, CallManager.state)
        assertEquals(remoteId, CallManager.callId)
        assertTrue(sent.any {
            it.optString("type") == "decline" && it.optString("id") == myId
        })
    }

    @Test
    fun glareLaterOfferIgnored() {
        CallManager.startCall("room1", "سارة")
        val myId = CallManager.callId
        CallManager.onSignal(
            "room1", "سارة",
            signalJson("offer", "call_remote_later", System.currentTimeMillis() + 5_000) {
                put("sdp", FakeWebRtcEngine.FAKE_SDP)
            }
        )
        assertEquals(CallManager.State.RINGING, CallManager.state)
        assertEquals(myId, CallManager.callId)
    }

    @Test
    fun duplicateOfferIsIdempotent() {
        val offer = signalJson("offer", "call_dup", System.currentTimeMillis()) {
            put("sdp", FakeWebRtcEngine.FAKE_SDP)
        }
        CallManager.onSignal("room1", "سارة", offer)
        assertEquals(CallManager.State.INCOMING, CallManager.state)
        val sentBefore = sent.size
        CallManager.onSignal("room1", "سارة", offer)
        assertEquals(CallManager.State.INCOMING, CallManager.state)
        assertEquals(sentBefore, sent.size)
    }

    @Test
    fun expiredOfferNeverRings() {
        val stale = signalJson(
            "offer", "call_stale",
            System.currentTimeMillis() - 60_000
        ) {
            put("sdp", FakeWebRtcEngine.FAKE_SDP)
        }
        CallManager.onSignal("room1", "سارة", stale)
        assertEquals(CallManager.State.IDLE, CallManager.state)
    }

    @Test
    fun busyWhenAlreadyInCall() {
        CallManager.startCall("room1", "سارة")
        CallManager.onSignal(
            "room1", "سارة",
            signalJson("answer", CallManager.callId, System.currentTimeMillis()) {
                put("sdp", FakeWebRtcEngine.FAKE_SDP)
            }
        )
        assertEquals(CallManager.State.ACTIVE, CallManager.state)
        sent.clear()
        CallManager.onSignal(
            "room2", "أحمد",
            signalJson("offer", "call_other", System.currentTimeMillis()) {
                put("sdp", FakeWebRtcEngine.FAKE_SDP)
            }
        )
        assertTrue(sent.any { it.optString("type") == "busy" })
        assertEquals(CallManager.State.ACTIVE, CallManager.state)
    }

    @Test
    fun logTextIsDerivedDeterministically() {
        assertEquals(
            "📞 مكالمة صوتية واردة • 2:34",
            CallManager.deriveLogText(isCaller = false, reason = "ended", durationMs = 154_000)
        )
        assertEquals(
            "📞 مكالمة فائتة",
            CallManager.deriveLogText(isCaller = false, reason = "missed", durationMs = 0)
        )
        assertEquals(
            "📞 مكالمة صادرة • فائتة",
            CallManager.deriveLogText(isCaller = true, reason = "missed", durationMs = 0)
        )
    }
}
