package com.wesal.chat

import org.json.JSONObject

/**
 * The pure part of the call signalling.
 *
 * Everything here is a decision that can be made without a phone, a
 * screen or a network — which is exactly what makes it testable: the
 * rules that decide "is this a live call?" and "have I already handled
 * this signal?" live in one place, with no Android in them.
 */
object CallSignalLogic {

    /** How long an offer stays alive. */
    const val OFFER_TTL_MS = 35_000L

    /**
     * Is this signal a call offer that is still alive?
     *
     * An offer only lives for half a minute: after that it is an old
     * echo, and ringing for it would be a ghost call.
     */
    fun isLiveOffer(callJson: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val call = parse(callJson) ?: return false
        if (call.optString("type", "") != "offer") return false
        if (call.optString("id", "").isBlank()) return false
        val age = nowMs - call.optLong("ts", 0L)
        return age in 0..OFFER_TTL_MS
    }

    /**
     * The key that says "this exact signal was already handled".
     *
     * The type is part of it: the offer, the answer and the end of ONE
     * call all share the same call id — and all three have to get
     * through.
     */
    fun signalKey(callJson: String): String {
        val call = parse(callJson) ?: return ""
        val id = call.optString("id", "")
        val type = call.optString("type", "")
        if (id.isBlank() || type.isBlank()) return ""
        return id + "|" + type + "|" + call.optLong("ts", 0L)
    }

    /** The signal type inside the payload ("offer", "answer", "end"...). */
    fun signalType(callJson: String): String = parse(callJson)?.optString("type", "") ?: ""

    /** The call id inside the payload. */
    fun signalCallId(callJson: String): String = parse(callJson)?.optString("id", "") ?: ""

    /** What the local call log says for a signal that is not an offer. */
    fun logReasonFor(type: String): String = when (type) {
        "decline" -> "declined"
        "busy" -> "busy"
        "end" -> "ended"
        "failed" -> "failed"
        else -> "ended"
    }

    private fun parse(callJson: String): JSONObject? = try {
        JSONObject(callJson)
    } catch (_: Throwable) {
        null
    }
}
