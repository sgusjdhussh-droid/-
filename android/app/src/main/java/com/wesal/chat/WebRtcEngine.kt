package com.wesal.chat

import org.json.JSONArray

/**
 * M2a-live boundary. Everything in this class touches real audio
 * hardware, real networks, or vendor-specific AudioManager behaviour —
 * it is deliberately NOT implemented until a physical test device is
 * available, because WebRTC written blind gets written twice.
 *
 * Until then CallManager runs with `engine == null` (signalling-only
 * mode) and nothing references this class. When a device arrives, fill
 * the TODO()s one by one against the 10-point test matrix:
 *   1 WiFi<->WiFi clear audio      6 mute actually mutes
 *   2 WiFi<->4G                    7 speaker toggle routes
 *   3 4G<->4G                      8 rotate keeps the call
 *   4 symmetric NAT via TURN       9 app-kill -> heartbeat "lost"
 *   5 mic denied handled          10 5-minute call, no drift
 *
 * Implementation notes for that day:
 *  - PeerConnectionFactory with the platform audio device module;
 *    Opus first (32 kbps, mono), DTLS-SRTP is WebRTC-default.
 *  - ICE servers: STUN (stun.l.google.com:19302) + TURN from
 *    [TurnTokenProvider] (12 h cache; null -> STUN-only + tell UI).
 *  - First local candidate is delivered immediately; the rest batch
 *    every 250 ms before [CallManager.EngineCallback.onLocalIce].
 *  - Stats every 2 s -> CallStats -> callback.onStats; CallActivity
 *    already renders quality from CallManager.latestStats.
 */
class WebRtcEngine : CallManager.Engine {

    override var callback: CallManager.EngineCallback? = null

    override fun createOffer(callId: String) {
        TODO("M2a-live: PeerConnection + SDP offer — requires a test device")
    }

    override fun handleOffer(callId: String, sdp: String) {
        TODO("M2a-live: set remote offer, create answer — requires a test device")
    }

    override fun handleAnswer(callId: String, sdp: String) {
        TODO("M2a-live: set remote answer — requires a test device")
    }

    override fun addIce(callId: String, candidates: JSONArray) {
        TODO("M2a-live: addIceCandidate x N — requires a test device")
    }

    override fun setMuted(muted: Boolean) {
        TODO("M2a-live: local audio track enabled flag — requires a test device")
    }

    override fun setSpeaker(on: Boolean) {
        TODO("M2a-live: AudioManager routing — requires a test device")
    }

    override fun stats(): CallStats = CallStats.mock()

    override fun dispose(callId: String) {
        TODO("M2a-live: close PeerConnection, release tracks — requires a test device")
    }
}
