package com.wesal.chat

import org.json.JSONObject

/**
 * One snapshot of call quality, parsed from an RTCStatsReport-shaped
 * JSON. Pure data + pure mapping: fully unit-testable without WebRTC.
 *
 * Quality priority (voice): jitter > packet loss > RTT.
 *  - jitter > 60 ms or loss > 10% or rtt > 400 ms  -> POOR (red)
 *  - jitter > 30 ms or loss > 5%  or rtt > 200 ms  -> FAIR (yellow)
 *  - otherwise                                     -> GOOD (green)
 */
data class CallStats(
    val rttMs: Long = 0,
    val packetLossPct: Float = 0f,
    val jitterMs: Long = 0,
    val audioLevelMic: Float = 0f,
    val audioLevelRemote: Float = 0f,
    val bytesSent: Long = 0,
    val bytesReceived: Long = 0,
    val availableOutgoingBitrateKbps: Long = 0
) {
    enum class Quality { MEASURING, GOOD, FAIR, POOR }

    fun quality(): Quality {
        if (rttMs == 0L && bytesSent == 0L && bytesReceived == 0L) {
            return Quality.MEASURING
        }
        return when {
            jitterMs > 60 || packetLossPct > 10f || rttMs > 400 -> Quality.POOR
            jitterMs > 30 || packetLossPct > 5f || rttMs > 200 -> Quality.FAIR
            else -> Quality.GOOD
        }
    }

    /** "Low remote audio" is a quality hint, never a "you're muted" claim. */
    fun remoteAudioLow(): Boolean = bytesReceived > 20_000 && audioLevelRemote < 0.02f

    companion object {
        /**
         * Parses the flat key set a stats collector extracts from
         * RTCStatsReport (candidate-pair + remote-inbound-rtp + media
         * source). Unknown/missing keys simply stay zero.
         */
        fun fromJson(o: JSONObject): CallStats = CallStats(
            rttMs = o.optDouble("rttMs", 0.0).toLong(),
            packetLossPct = o.optDouble("packetLossPct", 0.0).toFloat(),
            jitterMs = o.optDouble("jitterMs", 0.0).toLong(),
            audioLevelMic = o.optDouble("audioLevelMic", 0.0).toFloat(),
            audioLevelRemote = o.optDouble("audioLevelRemote", 0.0).toFloat(),
            bytesSent = o.optLong("bytesSent", 0L),
            bytesReceived = o.optLong("bytesReceived", 0L),
            availableOutgoingBitrateKbps = o.optLong("availableOutgoingBitrateKbps", 0L)
        )

        /** Deterministic stand-in for UI tests before live stats exist. */
        fun mock(): CallStats = CallStats(
            rttMs = 84, packetLossPct = 0.6f, jitterMs = 9,
            audioLevelMic = 0.4f, audioLevelRemote = 0.5f,
            bytesSent = 182_000, bytesReceived = 176_000,
            availableOutgoingBitrateKbps = 512
        )
    }
}

/** SDP sanity: reject empty/garbled descriptions before they reach ICE. */
object SdpValidator {
    fun isValid(sdp: String): Boolean {
        if (sdp.length < 40) return false
        if (!sdp.startsWith("v=0")) return false
        if (!sdp.contains("m=audio")) return false
        if (!sdp.contains("a=ice-ufrag")) return false
        if (!sdp.contains("a=fingerprint")) return false
        return true
    }
}
