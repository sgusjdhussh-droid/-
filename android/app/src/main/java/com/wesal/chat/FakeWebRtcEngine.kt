package com.wesal.chat

import org.json.JSONArray
import org.json.JSONObject

/**
 * A complete fake media engine for state-machine tests: it implements
 * the frozen [CallManager.Engine] contract and simulates ICE progress,
 * evolving stats, mute/speaker effects, and injectable failures — so
 * the whole call flow can be tested on the JVM with no device and no
 * WebRTC. The real WebRtcEngine must pass the SAME tests later; any
 * divergence is a bug in the real engine, not in CallManager.
 *
 * Not referenced by production code paths (CallManager.engine stays
 * null there); tests install it explicitly.
 */
class FakeWebRtcEngine : CallManager.Engine {

    override var callback: CallManager.EngineCallback? = null

    /** Next connect attempt fails with onIceFailed when true. */
    var failNextConnect: Boolean = false

    var iceReceived: Int = 0
        private set
    var disposed: Boolean = false
        private set

    private var muted = false
    private var speaker = false
    private var connectedAtMs: Long = 0L

    companion object {
        const val FAKE_SDP =
            "v=0\r\no=- 4611733050430602914 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n" +
                "a=group:BUNDLE 0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n" +
                "c=IN IP4 0.0.0.0\r\na=ice-ufrag:fakeUfrag\r\na=ice-pwd:fakePwdFakePwdFakePwd12\r\n" +
                "a=fingerprint:sha-256 AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99\r\n" +
                "a=setup:actpass\r\na=mid:0\r\na=rtpmap:111 opus/48000/2\r\n"
    }

    override fun createOffer(callId: String) {
        callback?.onLocalOffer(callId, FAKE_SDP)
        emitFakeIce(callId)
    }

    override fun handleOffer(callId: String, sdp: String) {
        if (!SdpValidator.isValid(sdp)) {
            callback?.onIceFailed(callId)
            return
        }
        callback?.onLocalAnswer(callId, FAKE_SDP)
        connect(callId)
    }

    override fun handleAnswer(callId: String, sdp: String) {
        if (!SdpValidator.isValid(sdp)) {
            callback?.onIceFailed(callId)
            return
        }
        connect(callId)
    }

    private fun connect(callId: String) {
        if (failNextConnect) {
            failNextConnect = false
            callback?.onIceFailed(callId)
            return
        }
        connectedAtMs = System.currentTimeMillis()
        callback?.onConnected(callId)
        callback?.onStats(callId, stats())
    }

    private fun emitFakeIce(callId: String) {
        val arr = JSONArray().put(
            JSONObject().apply {
                put("candidate", "candidate:1 1 udp 2113937151 192.0.2.1 53406 typ host")
                put("sdpMid", "0")
                put("sdpMLineIndex", 0)
            }
        )
        callback?.onLocalIce(callId, arr)
    }

    override fun addIce(callId: String, candidates: JSONArray) {
        iceReceived += candidates.length()
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
    }

    override fun setSpeaker(on: Boolean) {
        this.speaker = on
    }

    override fun stats(): CallStats {
        val elapsedSec = if (connectedAtMs > 0) {
            (System.currentTimeMillis() - connectedAtMs) / 1000
        } else {
            0L
        }
        // Gentle deterministic wobble so quality mapping gets exercised.
        val rtt = 70 + (elapsedSec % 5) * 12
        return CallStats(
            rttMs = rtt,
            packetLossPct = 0.4f,
            jitterMs = 8,
            audioLevelMic = if (muted) 0f else 0.45f,
            audioLevelRemote = 0.5f,
            bytesSent = 24_000 + elapsedSec * 4_000,
            bytesReceived = 23_000 + elapsedSec * 4_000,
            availableOutgoingBitrateKbps = 480
        )
    }

    override fun dispose(callId: String) {
        disposed = true
        connectedAtMs = 0L
    }
}
