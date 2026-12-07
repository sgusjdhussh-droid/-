package com.wesal.chat

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/**
 * 1:1 voice-call state machine (spec v1). Signalling rides the normal
 * E2E-encrypted message channel: every signal is an encrypted payload
 * with a "call" object — the server cannot tell it apart from a chat
 * message. Media (M2) plugs in via [engine] without touching states.
 *
 * States: IDLE → (caller) DIALING → RINGING → CONNECTING → ACTIVE →
 * ENDING → IDLE; (callee) IDLE → INCOMING → ACCEPTING → CONNECTING →
 * ACTIVE → ENDING → IDLE. One call at a time, globally.
 */
object CallManager {

    enum class State { IDLE, DIALING, RINGING, INCOMING, ACCEPTING, CONNECTING, ACTIVE, ENDING }

    interface Listener {
        fun onCallState(state: State, reason: String)
    }

    /** Callbacks the media engine uses to drive this state machine. */
    interface EngineCallback {
        fun onLocalOffer(callId: String, sdp: String)
        fun onLocalAnswer(callId: String, sdp: String)
        fun onLocalIce(callId: String, candidates: JSONArray)
        fun onConnected(callId: String)
        fun onIceFailed(callId: String)
        fun onStats(callId: String, stats: CallStats)
    }

    /**
     * The frozen media-engine contract (M2a). CallManager never changes
     * for an engine again; implementations fill this in behind it.
     */
    interface Engine {
        var callback: EngineCallback?
        fun createOffer(callId: String)
        fun handleOffer(callId: String, sdp: String)
        fun handleAnswer(callId: String, sdp: String)
        fun addIce(callId: String, candidates: JSONArray)
        fun setMuted(muted: Boolean)
        fun setSpeaker(on: Boolean)
        fun stats(): CallStats
        fun dispose(callId: String)
    }

    @Volatile
    var state: State = State.IDLE
        private set

    var callId: String = ""
        private set
    var roomHash: String = ""
        private set
    var peerName: String = ""
        private set
    var isCaller: Boolean = false
        private set
    var activeSinceMs: Long = 0L
        private set

    /** Set by the hosting ChatActivity: encrypts + uploads one signal. */
    var transport: ((roomHash: String, callJson: String, isPing: Boolean) -> Unit)? = null

    /** Set by CallActivity while it is on screen. */
    var listener: Listener? = null

    /** Set by ChatActivity: writes the local call-log message at end. */
    var onCallEnded: ((reason: String, callId: String, isCaller: Boolean, roomHash: String, durationMs: Long) -> Unit)? =
        null

    private var endedDurationMs: Long = 0L

    var engine: Engine? = null
        set(value) {
            field = value
            value?.callback = engineBridge
        }

    /** Latest quality snapshot from the engine (UI reads this). */
    @Volatile
    var latestStats: CallStats? = null
        private set

    private var remoteOfferSdp: String = ""

    private val engineBridge = object : EngineCallback {
        override fun onLocalOffer(cid: String, sdp: String) {
            if (cid != callId) return
            if (!SdpValidator.isValid(sdp)) {
                finishLocal("failed")
                return
            }
            signal("offer") { it.put("sdp", sdp) }
            setState(State.RINGING)
            armRingTimeout()
        }

        override fun onLocalAnswer(cid: String, sdp: String) {
            if (cid != callId) return
            signal("answer") { it.put("sdp", sdp) }
            setState(State.CONNECTING)
        }

        override fun onLocalIce(cid: String, candidates: JSONArray) {
            if (cid != callId) return
            signal("ice") { it.put("candidates", candidates) }
        }

        override fun onConnected(cid: String) {
            if (cid == callId) onEngineConnected()
        }

        override fun onIceFailed(cid: String) {
            if (cid == callId) onIceFailed()
        }

        override fun onStats(cid: String, stats: CallStats) {
            if (cid == callId) latestStats = stats
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var ringTimeout: Runnable? = null
    private var reconnectAttempted = false

    /** My outgoing offer timestamp (GLARE resolution: earlier wins). */
    private var myOfferTs: Long = 0L

    /** Canonical duration from the peer's "end" payload, when present. */
    private var remoteDurationMs: Long = 0L

    /** Received-signal dedupe keys (id|type|ts) — duplicates are no-ops. */
    private val seenSignals = LinkedHashSet<String>()

    /** True while yielding a GLARE collision: the abandoned outgoing
     *  call must produce no log line on this side. */
    private var suppressNextLog = false

    private var lastRemotePingMs: Long = 0L
    private var heartbeat: Runnable? = null

    const val RING_TIMEOUT_MS = 30_000L

    fun isBusy(): Boolean = state != State.IDLE && state != State.ENDING

    private fun setState(next: State, reason: String = "") {
        state = next
        listener?.onCallState(next, reason)
    }

    private fun signal(type: String, extra: (JSONObject) -> Unit = {}) {
        val t = transport ?: return
        val call = JSONObject().apply {
            put("id", callId)
            put("type", type)
            put("media", "audio")
            put("ts", System.currentTimeMillis())
            extra(this)
        }
        // Pings ride msg_type='call_ping' server-side (hourly cron
        // deletes them); everything else is a normal text row.
        t(roomHash, call.toString(), type == "ping")
    }

    private fun armRingTimeout() {
        disarmRingTimeout()
        ringTimeout = Runnable {
            if (state == State.RINGING || state == State.INCOMING) {
                if (state == State.RINGING) {
                    signal("end") { it.put("reason", "timeout"); it.put("duration", 0) }
                }
                finishLocal("missed")
            }
        }
        main.postDelayed(ringTimeout!!, RING_TIMEOUT_MS)
    }

    private fun disarmRingTimeout() {
        ringTimeout?.let { main.removeCallbacks(it) }
        ringTimeout = null
    }

    // ---------------- caller ----------------

    fun startCall(room: String, peer: String) {
        if (isBusy()) return
        roomHash = room
        peerName = peer
        isCaller = true
        reconnectAttempted = false
        remoteDurationMs = 0L
        myOfferTs = System.currentTimeMillis()
        callId = "call_" + java.util.UUID.randomUUID().toString()
        setState(State.DIALING)
        val eng = engine
        if (eng != null) {
            // The offer signal leaves when the engine produces the SDP
            // (onLocalOffer -> RINGING + ring timeout).
            eng.createOffer(callId)
        } else {
            // Signalling-only mode (no engine attached): empty SDP, the
            // flow still exercises every state.
            signal("offer") { it.put("sdp", "") }
            setState(State.RINGING)
            armRingTimeout()
        }
    }

    // ---------------- callee ----------------

    /** Returns true when the signal was consumed by the call machine. */
    fun onSignal(room: String, fromPeerName: String, callJson: String): Boolean {
        val call = try {
            JSONObject(callJson)
        } catch (_: Throwable) {
            return false
        }
        val type = call.optString("type", "")
        val id = call.optString("id", "")
        if (type.isBlank() || id.isBlank()) return false

        // Idempotency: the same signal delivered twice changes nothing.
        val dedupeKey = id + "|" + type + "|" + call.optLong("ts", 0L)
        if (!seenSignals.add(dedupeKey)) return true
        if (seenSignals.size > 300) seenSignals.clear()

        when (type) {
            "offer" -> {
                // Stale offers never ring: over 35 s old = expired.
                if (System.currentTimeMillis() - call.optLong("ts", 0L) > 35_000L) {
                    return true
                }
                // GLARE: we are both calling each other right now. The
                // earlier offer wins; the loser abandons its own call
                // (silently, no log) and takes the incoming one.
                if (state == State.RINGING && room == roomHash && id != callId) {
                    val incomingTs = call.optLong("ts", 0L)
                    if (incomingTs < myOfferTs) {
                        signal("decline") { it.put("reason", "glare") }
                        suppressNextLog = true
                        engine?.dispose(callId)
                        disarmRingTimeout()
                        state = State.IDLE
                    } else {
                        // Mine is earlier: mine wins, ignore theirs.
                        return true
                    }
                }
                if (isBusy()) {
                    // One call at a time: auto-busy, unless this is a
                    // redial of the same conversation within the window.
                    if (!(room == roomHash && id != callId &&
                            (state == State.RINGING || state == State.INCOMING))
                    ) {
                        val t = transport ?: return true
                        val busy = JSONObject().apply {
                            put("id", id)
                            put("type", "busy")
                            put("media", "audio")
                            put("ts", System.currentTimeMillis())
                            put("reason", "busy")
                        }
                        // Busy replies go to the OFFER's room.
                        val prevRoom = roomHash
                        roomHash = room
                        t(room, busy.toString(), false)
                        roomHash = prevRoom
                        return true
                    }
                    engine?.dispose(callId)
                }
                roomHash = room
                peerName = fromPeerName
                isCaller = false
                reconnectAttempted = false
                remoteDurationMs = 0L
                callId = id
                remoteOfferSdp = call.optString("sdp", "")
                setState(State.INCOMING)
                armRingTimeout()
                return true
            }
            "answer" -> {
                if (id != callId) return true
                disarmRingTimeout()
                val answerSdp = call.optString("sdp", "")
                if (engine != null && !SdpValidator.isValid(answerSdp)) {
                    finishLocal("failed")
                    return true
                }
                // State first: a fast engine may fire onConnected
                // synchronously inside handleAnswer.
                setState(State.CONNECTING)
                engine?.handleAnswer(id, answerSdp)
                // M1 has no ICE: treat the answer as connected shortly.
                // M2 replaces this with the ICE-connected callback.
                if (engine == null) {
                    main.postDelayed({
                        if (state == State.CONNECTING && callId == id) {
                            activeSinceMs = System.currentTimeMillis()
                            setState(State.ACTIVE)
                            startHeartbeat()
                        }
                    }, 900L)
                }
                return true
            }
            "ice" -> {
                if (id == callId) {
                    engine?.addIce(id, call.optJSONArray("candidates") ?: JSONArray())
                }
                return true
            }
            "decline" -> {
                if (id == callId) finishLocal("declined")
                return true
            }
            "busy" -> {
                if (id == callId) finishLocal("busy")
                return true
            }
            "end" -> {
                if (id == callId) {
                    // The sender's duration is canonical for both logs.
                    remoteDurationMs = call.optLong("duration", 0L)
                    if (call.optString("reason", "") == "timeout" && activeSinceMs == 0L) {
                        finishLocal("missed")
                    } else {
                        finishLocal("ended")
                    }
                }
                return true
            }
            "ping" -> {
                if (id == callId && state == State.ACTIVE) {
                    lastRemotePingMs = System.currentTimeMillis()
                }
                return true
            }
            "failed" -> {
                if (id == callId) finishLocal("failed")
                return true
            }
        }
        return false
    }

    fun accept() {
        if (state != State.INCOMING) return
        disarmRingTimeout()
        setState(State.ACCEPTING)
        val eng = engine
        if (eng != null) {
            if (!SdpValidator.isValid(remoteOfferSdp)) {
                signal("failed") { it.put("reason", "sdp_invalid") }
                finishLocal("failed")
                return
            }
            // The answer signal leaves via onLocalAnswer.
            eng.handleOffer(callId, remoteOfferSdp)
            return
        }
        signal("answer") { it.put("sdp", "") }
        setState(State.CONNECTING)
        if (engine == null) {
            main.postDelayed({
                if (state == State.CONNECTING) {
                    activeSinceMs = System.currentTimeMillis()
                    setState(State.ACTIVE)
                    startHeartbeat()
                }
            }, 900L)
        }
    }

    fun decline(reason: String = "user") {
        if (state != State.INCOMING) return
        signal("decline") { it.put("reason", reason) }
        finishLocal("declined")
    }

    fun endByUser() {
        if (state == State.IDLE) return
        val duration = if (activeSinceMs > 0) {
            System.currentTimeMillis() - activeSinceMs
        } else {
            0L
        }
        setState(State.ENDING)
        signal("end") {
            it.put("reason", "user")
            it.put("duration", duration)
        }
        finishLocal("ended")
    }

    fun setMuted(muted: Boolean) {
        engine?.setMuted(muted)
    }

    fun setSpeaker(on: Boolean) {
        engine?.setSpeaker(on)
    }

    /** ICE failed: one automatic reconnect attempt, then failed. */
    fun onIceFailed() {
        if (state != State.CONNECTING && state != State.ACTIVE) return
        if (!reconnectAttempted && isCaller) {
            reconnectAttempted = true
            val eng = engine
            if (eng != null) {
                eng.createOffer(callId)
            } else {
                signal("offer") { it.put("sdp", "") }
            }
            setState(State.CONNECTING)
            return
        }
        signal("failed") { it.put("reason", "ice_failed") }
        finishLocal("failed")
    }

    fun onEngineConnected() {
        if (state == State.CONNECTING) {
            disarmRingTimeout()
            activeSinceMs = System.currentTimeMillis()
            setState(State.ACTIVE)
            startHeartbeat()
        }
    }

    /**
     * ACTIVE heartbeat: a ping every 10 s; 20 s of silence from the peer
     * means their app died or the network did — end as "lost" instead of
     * sitting in a zombie call forever. Mandatory from M1 on.
     */
    private fun startHeartbeat() {
        stopHeartbeat()
        lastRemotePingMs = System.currentTimeMillis()
        val mine = callId
        val tick = object : Runnable {
            override fun run() {
                if (state != State.ACTIVE || callId != mine) return
                signal("ping")
                if (System.currentTimeMillis() - lastRemotePingMs > 20_000L) {
                    finishLocal("lost")
                    return
                }
                main.postDelayed(this, 5_000L)
            }
        }
        heartbeat = tick
        main.postDelayed(tick, 5_000L)
    }

    private fun stopHeartbeat() {
        heartbeat?.let { main.removeCallbacks(it) }
        heartbeat = null
    }

    private fun finishLocal(reason: String) {
        disarmRingTimeout()
        stopHeartbeat()
        engine?.dispose(callId)
        val endedCallId = callId
        val wasCaller = isCaller
        // Canonical duration: the "end" payload's number when we have
        // it, so both devices write the same log line.
        val dur = if (remoteDurationMs > 0) {
            remoteDurationMs
        } else if (activeSinceMs > 0) {
            System.currentTimeMillis() - activeSinceMs
        } else {
            0L
        }
        endedDurationMs = dur
        remoteDurationMs = 0L
        if (!suppressNextLog) {
            onCallEnded?.invoke(reason, endedCallId, wasCaller, roomHash, dur)
        }
        suppressNextLog = false
        setState(State.IDLE, reason + "|" + endedCallId + "|" + wasCaller)
        activeSinceMs = 0L
    }

    /**
     * The one pure log-text function both devices run — same inputs
     * (role, terminal reason, canonical duration) = same line.
     */
    fun deriveLogText(isCaller: Boolean, reason: String, durationMs: Long): String {
        val dur = durationText(durationMs)
        return when {
            durationMs > 0 && isCaller -> "📞 مكالمة صوتية صادرة • $dur"
            durationMs > 0 -> "📞 مكالمة صوتية واردة • $dur"
            reason == "missed" && isCaller -> "📞 مكالمة صادرة • فائتة"
            reason == "missed" -> "📞 مكالمة فائتة"
            reason == "declined" && isCaller -> "📞 مكالمة صادرة • مرفوضة"
            reason == "declined" -> "📞 مكالمة واردة • مرفوضة"
            reason == "busy" -> "📞 مكالمة صادرة • مشغول"
            reason == "lost" && durationMs > 0 -> "📞 مكالمة صوتية • انقطعت"
            reason == "lost" -> "📞 مكالمة صوتية • انقطعت"
            reason == "failed" -> "⚠️ فشل الاتصال — الشبكة غير مستقرة"
            isCaller -> "📞 مكالمة صوتية صادرة"
            else -> "📞 مكالمة صوتية واردة"
        }
    }

    /** Test-only: returns the machine to a pristine IDLE between cases. */
    fun resetForTesting() {
        disarmRingTimeout()
        stopHeartbeat()
        state = State.IDLE
        callId = ""
        roomHash = ""
        peerName = ""
        isCaller = false
        activeSinceMs = 0L
        remoteDurationMs = 0L
        remoteOfferSdp = ""
        myOfferTs = 0L
        suppressNextLog = false
        latestStats = null
        seenSignals.clear()
        engine = null
        transport = null
        listener = null
        onCallEnded = null
    }

    /** Duration of the just-ended call for the log line, if it was active. */
    fun durationText(durationMs: Long): String {
        val totalSec = (durationMs / 1000).toInt()
        val m = totalSec / 60
        val s = totalSec % 60
        return if (m > 0) "$m:${"%02d".format(s)}" else "٠:${"%02d".format(s)}"
    }
}
