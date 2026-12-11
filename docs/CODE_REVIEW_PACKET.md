# 📦 حزمة مراجعة الكود — وصال (Code Review Packet)

> دي مش أوصاف. دي الملفات نفسها، منسوخة من الريبو كما هي في commit الحالي.
> ملحوظتان صراحة قبل ما تبدأ:
> ١) **مفيش ملف اسمه `CallEngine.kt`** — العقد المتجمد (`Engine` + `EngineCallback`) عايش جوه `CallManager.kt` نفسه. لو كنت فاكر إنه ملف منفصل، فده من أوصافي أنا.
> ٢) **دالة `turn-token` مكانتش في الريبو أصلًا** — كانت منشورة مباشرة على Supabase. جبت مصدرها من المنشور وحفظته دلوقتي في `supabase/functions/turn-token/index.ts`، وهو القسم الأخير هنا. دي فجوة versioning حقيقية واتقفلت.

## فهرس الحزمة
1. `CallManager.kt` — آلة الحالة كاملة (543 سطر)
2. `CallStats.kt` + `FakeWebRtcEngine.kt` + `WebRtcEngine.kt` — الإحصائيات والمحركان
3. `CallActivity.kt` + `activity_call.xml` — شاشة المكالمة
4. `ChatActivity.kt` — مقتطفان فقط (الملف 5093 سطر): كتلة المكالمات كاملة + كتلة فهرس الخيوط، بحدود أسطر معلنة
5. `MessagesAdapter.kt` — كامل (992 سطر): الفقاعات/الأثر/النبض
6. `bg_bubble_in.xml` + `bg_bubble_out.xml` + `themes.xml` + `colors.xml` — الزاوية والورق والحبر
7. `supabase/functions/turn-token/index.ts` — الأمان
8. `docs/TESTING.md` + `docs/TECH_DEBT.md` — للمراجعة كما طلبت


---

## ١ — CallManager.kt (كامل)

`android/app/src/main/java/com/wesal/chat/CallManager.kt`

```kotlin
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

```

---

## ٢أ — CallStats.kt

`android/app/src/main/java/com/wesal/chat/CallStats.kt`

```kotlin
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

```

---

## ٢ب — FakeWebRtcEngine.kt

`android/app/src/main/java/com/wesal/chat/FakeWebRtcEngine.kt`

```kotlin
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

```

---

## ٢ج — WebRtcEngine.kt (حدود M2a-live)

`android/app/src/main/java/com/wesal/chat/WebRtcEngine.kt`

```kotlin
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

```

---

## ٣أ — CallActivity.kt

`android/app/src/main/java/com/wesal/chat/CallActivity.kt`

```kotlin
package com.wesal.chat

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import com.wesal.chat.databinding.ActivityCallBinding

/**
 * The call screen (incoming / dialing / active in one surface).
 * M1: signalling + state machine only — buttons drive CallManager,
 * media arrives in M2 behind CallManager.engine.
 */
class CallActivity : AppCompatActivity(), CallManager.Listener {

    private lateinit var b: ActivityCallBinding
    private val handler = Handler(Looper.getMainLooper())
    private var timerTick: Runnable? = null
    private var muted = false
    private var speaker = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Show over the lock screen and wake it — a call is a call.
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        b = ActivityCallBinding.inflate(layoutInflater)
        setContentView(b.root)

        b.tvCallName.text = CallManager.peerName.ifBlank { "مكالمة" }
        b.tvCallAvatar.text = CallManager.peerName.trim().firstOrNull()?.toString() ?: "؟"
        UiKit.avatarGradient(b.tvCallAvatar, CallManager.roomHash)

        b.btnCallAccept.setOnClickListener { CallManager.accept() }
        b.btnCallDecline.setOnClickListener {
            when (CallManager.state) {
                CallManager.State.INCOMING -> CallManager.decline()
                CallManager.State.IDLE -> finish()
                else -> CallManager.endByUser()
            }
        }
        b.btnCallMute.setOnClickListener {
            muted = !muted
            b.btnCallMute.text = if (muted) "🔇" else "🎙️"
            b.btnCallMute.alpha = if (muted) 0.55f else 1f
            CallManager.setMuted(muted)
        }
        b.btnCallSpeaker.setOnClickListener {
            speaker = !speaker
            b.btnCallSpeaker.text = if (speaker) "🔊" else "🔈"
            b.btnCallSpeaker.alpha = if (speaker) 1f else 0.75f
            CallManager.setSpeaker(speaker)
        }

        CallManager.listener = this
        onCallState(CallManager.state, "")
    }

    override fun onDestroy() {
        if (CallManager.listener === this) CallManager.listener = null
        timerTick?.let { handler.removeCallbacks(it) }
        CallSoundHelper.stopAll()
        super.onDestroy()
    }

    override fun onCallState(state: CallManager.State, reason: String) {
        runOnUiThread {
            when (state) {
                CallManager.State.INCOMING -> {
                    CallSoundHelper.startIncoming(this)
                    b.tvCallKind.text = "مكالمة صوتية واردة"
                    b.tvCallStatus.text = "عايز يكلمك… اقبل أو ارفض"
                    b.btnCallAccept.visibility = View.VISIBLE
                    b.rowActiveControls.visibility = View.GONE
                    // The accept button breathes quietly (2 s cycle).
                    if (UiKit.animationsEnabled(this)) {
                        b.btnCallAccept.animate().scaleX(1.08f).scaleY(1.08f)
                            .setDuration(1000L)
                            .withEndAction {
                                b.btnCallAccept.animate().scaleX(1f).scaleY(1f)
                                    .setDuration(1000L).start()
                            }.start()
                    }
                    startRingCountdown()
                }
                CallManager.State.DIALING -> {
                    b.tvCallKind.text = "مكالمة صوتية صادرة"
                    b.tvCallStatus.text = "بيجهّز الاتصال…"
                    b.btnCallAccept.visibility = View.GONE
                }
                CallManager.State.RINGING -> {
                    CallSoundHelper.startRingback()
                    b.tvCallKind.text = "مكالمة صوتية صادرة"
                    b.tvCallStatus.text = "بيرن…"
                    b.btnCallAccept.visibility = View.GONE
                    startRingCountdown()
                }
                CallManager.State.ACCEPTING -> {
                    CallSoundHelper.stopAll()
                    b.tvCallStatus.text = "بيجهّز الصوت…"
                    b.btnCallAccept.visibility = View.GONE
                }
                CallManager.State.CONNECTING -> {
                    CallSoundHelper.stopAll()
                    b.tvCallStatus.text = "بيتصل…"
                    b.btnCallAccept.visibility = View.GONE
                    stopRingCountdown()
                }
                CallManager.State.ACTIVE -> {
                    CallSoundHelper.stopAll()
                    b.tvCallKind.text = "مكالمة صوتية"
                    b.btnCallAccept.visibility = View.GONE
                    b.rowActiveControls.visibility = View.VISIBLE
                    // No fake bars: quality is measured from real
                    // PeerConnection stats, which arrive in M2.
                    b.tvCallQuality.text = "جودة الشبكة: قيد القياس…"
                    startActiveTimer()
                }
                CallManager.State.ENDING -> {
                    CallSoundHelper.stopAll()
                    b.tvCallStatus.text = "بيقفل…"
                }
                CallManager.State.IDLE -> {
                    CallSoundHelper.stopAll()
                    stopRingCountdown()
                    val label = when (reason.substringBefore("|")) {
                        "declined" -> "رفض المكالمة"
                        "busy" -> "مشغول دلوقتي"
                        "missed" -> "مفيش رد"
                        "failed" -> "فشل الاتصال"
                        "lost" -> "انقطع الاتصال"
                        else -> "انتهت المكالمة"
                    }
                    b.tvCallStatus.text = label
                    handler.postDelayed({ if (!isFinishing) finish() }, 900L)
                }
            }
        }
    }

    private fun startRingCountdown() {
        stopRingCountdown()
        val deadline = System.currentTimeMillis() + CallManager.RING_TIMEOUT_MS
        val tick = object : Runnable {
            override fun run() {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) return
                if (CallManager.state == CallManager.State.RINGING ||
                    CallManager.state == CallManager.State.INCOMING
                ) {
                    val base = if (CallManager.state == CallManager.State.INCOMING) {
                        "عايز يكلمك"
                    } else {
                        "بيرن"
                    }
                    b.tvCallStatus.text = "$base… ${left / 1000}"
                    handler.postDelayed(this, 500L)
                }
            }
        }
        timerTick = tick
        handler.post(tick)
    }

    private fun startActiveTimer() {
        stopRingCountdown()
        val tick = object : Runnable {
            override fun run() {
                if (CallManager.state != CallManager.State.ACTIVE) return
                val since = CallManager.activeSinceMs
                if (since > 0) {
                    val sec = ((System.currentTimeMillis() - since) / 1000).toInt()
                    b.tvCallStatus.text = "%d:%02d".format(sec / 60, sec % 60)
                }
                // Live quality from engine stats (M2a-live feeds this;
                // until then it stays honestly at "measuring").
                val stats = CallManager.latestStats
                if (stats != null) {
                    val (bars, label, color) = when (stats.quality()) {
                        CallStats.Quality.GOOD -> Triple("▂▄▆", "كويسة", 0xFF8FE388.toInt())
                        CallStats.Quality.FAIR -> Triple("▂▄▁", "متوسطة", 0xFFF2C14E.toInt())
                        CallStats.Quality.POOR -> Triple("▂▁▁", "ضعيفة", 0xFFF2784B.toInt())
                        CallStats.Quality.MEASURING -> Triple("", "قيد القياس…", 0xFFBDB2D9.toInt())
                    }
                    b.tvCallQuality.text = if (bars.isEmpty()) {
                        "جودة الشبكة: $label"
                    } else {
                        "$bars جودة الشبكة: $label"
                    }
                    b.tvCallQuality.setTextColor(color)
                }
                handler.postDelayed(this, 1000L)
            }
        }
        timerTick = tick
        handler.post(tick)
    }

    private fun stopRingCountdown() {
        timerTick?.let { handler.removeCallbacks(it) }
        timerTick = null
    }
}

```

---

## ٣ب — activity_call.xml

`android/app/src/main/res/layout/activity_call.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<!-- Call screen: incoming / dialing / active share one calm surface. -->
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
    android:id="@+id/callRoot"
    android:layout_width="match_parent"
    android:layout_height="match_parent"
    android:background="#171126"
    android:gravity="center_horizontal"
    android:orientation="vertical"
    android:padding="24dp">

    <TextView
        android:id="@+id/tvCallKind"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginTop="36dp"
        android:text="مكالمة صوتية"
        android:textColor="#BDB2D9"
        android:textSize="14sp" />

    <TextView
        android:id="@+id/tvCallName"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginTop="6dp"
        android:text="…"
        android:textColor="#FFFFFF"
        android:textSize="26sp"
        android:textStyle="bold" />

    <TextView
        android:id="@+id/tvCallStatus"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginTop="4dp"
        android:text="…"
        android:textColor="#BDB2D9"
        android:textSize="14.5sp" />

    <TextView
        android:id="@+id/tvCallAvatar"
        android:layout_width="140dp"
        android:layout_height="140dp"
        android:layout_marginTop="44dp"
        android:gravity="center"
        android:text="؟"
        android:textColor="#FFFFFF"
        android:textSize="52sp"
        android:textStyle="bold" />

    <TextView
        android:id="@+id/tvCallQuality"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginTop="14dp"
        android:text=""
        android:textColor="#8FE388"
        android:textSize="13sp" />

    <Space
        android:layout_width="match_parent"
        android:layout_height="0dp"
        android:layout_weight="1" />

    <LinearLayout
        android:id="@+id/rowActiveControls"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginBottom="18dp"
        android:gravity="center"
        android:orientation="horizontal"
        android:visibility="gone">

        <TextView
            android:id="@+id/btnCallMute"
            android:layout_width="58dp"
            android:layout_height="58dp"
            android:background="@drawable/bg_reaction_pill"
            android:gravity="center"
            android:text="🎙️"
            android:textSize="24sp" />

        <TextView
            android:id="@+id/btnCallSpeaker"
            android:layout_width="58dp"
            android:layout_height="58dp"
            android:layout_marginStart="18dp"
            android:background="@drawable/bg_reaction_pill"
            android:gravity="center"
            android:text="🔈"
            android:textSize="24sp" />
    </LinearLayout>

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:gravity="center"
        android:orientation="horizontal"
        android:paddingBottom="26dp">

        <TextView
            android:id="@+id/btnCallDecline"
            android:layout_width="68dp"
            android:layout_height="68dp"
            android:background="@drawable/bg_call_decline"
            android:gravity="center"
            android:text="📵"
            android:textSize="28sp" />

        <TextView
            android:id="@+id/btnCallAccept"
            android:layout_width="68dp"
            android:layout_height="68dp"
            android:layout_marginStart="64dp"
            android:background="@drawable/bg_call_accept"
            android:gravity="center"
            android:text="📞"
            android:textSize="28sp" />
    </LinearLayout>
</LinearLayout>

```

---

## ٤أ — ChatActivity.kt: كتلة المكالمات (من `setupCallTransport` لنهاية `appendCallLog`)

```kotlin

    /** Wires CallManager's transport + end-of-call logging to this room. */
    private fun setupCallTransport() {
        CallManager.transport = { targetRoom, callJson, isPing ->
            if (targetRoom == room.roomHash) {
                val msg = ChatMessage(
                    id = 0L,
                    rev = 0L,
                    clientMsgId = java.util.UUID.randomUUID().toString(),
                    senderDeviceId = deviceId,
                    msgType = if (isPing) "call_ping" else "text",
                    callJson = callJson,
                    createdAtMs = System.currentTimeMillis(),
                    sendState = SendState.SENDING
                )
                uploadMessage(msg)
            }
        }
        CallManager.onCallEnded = { reason, callId, wasCaller, endedRoom, durationMs ->
            if (endedRoom == room.roomHash) {
                runOnUiThread { appendCallLog(reason, callId, wasCaller, durationMs) }
            }
        }
    }

    private fun startOutgoingCall() {
        if (room.isGroup) return
        if (CallManager.isBusy()) {
            Toast.makeText(this, "في مكالمة شغالة بالفعل 📞", Toast.LENGTH_SHORT).show()
            return
        }
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                this, android.Manifest.permission.RECORD_AUDIO
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            androidx.core.app.ActivityCompat.requestPermissions(
                this, arrayOf(android.Manifest.permission.RECORD_AUDIO), 9917
            )
            Toast.makeText(this, "محتاج إذن المايك عشان المكالمة 🎙️", Toast.LENGTH_SHORT).show()
            return
        }
        CallManager.startCall(room.roomHash, room.effectiveTitle())
        store.setCallRole(room.roomHash, CallManager.callId, isCaller = true)
        startActivity(Intent(this, CallActivity::class.java))
    }

    /** Routes an incoming call signal; opens the call screen on offers. */
    private fun routeCallSignal(dm: ChatMessage) {
        val callObj = try {
            org.json.JSONObject(dm.callJson)
        } catch (_: Throwable) {
            null
        }
        val type = callObj?.optString("type", "") ?: ""
        val callId = callObj?.optString("id", "") ?: ""

        // Reconcile: signals for calls this device never saw live (app
        // was closed) still owe the user a truthful log line.
        if (callId.isNotBlank()) {
            val hasLog = messages.any {
                it.clientMsgId == "calllog_${callId}_in" ||
                    it.clientMsgId == "calllog_${callId}_out"
            }
            if (!hasLog) {
                when {
                    type == "offer" &&
                        System.currentTimeMillis() - dm.createdAtMs > 35_000L -> {
                        // Expired offer: it rang, nobody here heard it.
                        appendCallLog("missed", callId, wasCaller = false, durationMs = 0L)
                        return
                    }
                    type == "end" && (callObj?.optLong("duration", 0L) ?: 0L) > 0L &&
                        CallManager.callId != callId -> {
                        // A completed call we never logged (app was away).
                        appendCallLog(
                            "ended", callId,
                            wasCaller = store.getCallRole(room.roomHash, callId) ?: false,
                            durationMs = callObj?.optLong("duration", 0L) ?: 0L
                        )
                        return
                    }
                }
            }
        }

        val fresh = System.currentTimeMillis() - dm.createdAtMs < 90_000L
        if (!fresh) return
        val consumed = CallManager.onSignal(room.roomHash, room.effectiveTitle(), dm.callJson)
        if (consumed && type == "offer" && CallManager.state == CallManager.State.INCOMING) {
            store.setCallRole(room.roomHash, CallManager.callId, isCaller = false)
            startActivity(Intent(this, CallActivity::class.java))
        }
    }

    /** Local-only call-log line (never uploaded — each side logs itself). */
    private fun appendCallLog(reason: String, callId: String, wasCaller: Boolean, durationMs: Long) {
        val key = "calllog_" + callId + if (wasCaller) "_out" else "_in"
        if (messages.any { it.clientMsgId == key }) return
        // One pure derivation on both devices = matching log lines.
        val text = CallManager.deriveLogText(wasCaller, reason, durationMs)
        messages.add(
            ChatMessage(
                id = 0L,
                rev = 0L,
                clientMsgId = key,
                senderDeviceId = deviceId,
                msgType = "text",
                text = text,
                systemEvent = "call_log",
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENT
            )
        )
        sortAndDedupeMessages()
        persistCache()
        renderMessages(scrollToEnd = false)
    }

    /** Sends a reply INSIDE the thread (never in the main timeline). */
    private fun sendThreadReply(rootClientId: String, text: String) {
        val msg = ChatMessage(
            id = 0L,
            rev = 0L,
            clientMsgId = UUID.randomUUID().toString(),
            senderDeviceId = deviceId,
            msgType = "text",
            text = text,
            threadRootId = rootClientId,
            createdAtMs = System.currentTimeMillis(),
            sendState = SendState.SENDING
        )
        dispatchOptimisticMessage(msg)
        refreshOpenThread()
    }

```

---

## ٤ب — ChatActivity.kt: كتلة فهرس الخيوط (حول `threadCountsCache`)

```kotlin

    private fun renderMessages(scrollToEnd: Boolean) {
        val nowMs = System.currentTimeMillis()
        val alive = messages.filter {
            !(it.disappearSec > 0 && it.id > 0L && nowMs - it.createdAtMs > it.disappearSec * 1000L)
        }
        // «الخيط» index: a cheap allocation-free fingerprint of the
        // thread-relevant fields gates the real build — grouping only
        // happens when a thread actually changed, never per render.
        val hiddenRoots = store.getHiddenThreadRoots(room.roomHash)
        var fp = alive.size
        for (m in alive) {
            fp = fp * 31 + m.clientMsgId.hashCode()
            fp = fp * 31 + m.threadRootId.hashCode()
            // An edited thread reply must refresh its root's snippet.
            if (m.threadRootId.isNotBlank()) fp = fp * 31 + m.text.hashCode()
            if (m.isDeleted) fp = fp * 31 + 7
        }
        fp = fp * 31 + hiddenRoots.hashCode()
        if (fp != threadIndexFingerprint) {
            threadIndexFingerprint = fp
            val threadReplies = alive.filter {
                it.threadRootId.isNotBlank() && !it.isDeleted &&
                    it.threadRootId !in hiddenRoots
            }
            threadCountsCache = threadReplies.groupingBy { it.threadRootId }.eachCount()
            // Hidden threads that GREW past their hide-time baseline
            // resurface as «خيط مخفي — رد جديد» (badge only, tap unhides).
            val hiddenNew = HashSet<String>()
            if (hiddenRoots.isNotEmpty()) {
                val hiddenCounts = alive
                    .filter { it.threadRootId in hiddenRoots && !it.isDeleted }
                    .groupingBy { it.threadRootId }
                    .eachCount()
                for ((root, c) in hiddenCounts) {
                    if (c > store.getHiddenThreadBaseline(room.roomHash, root)) {
                        hiddenNew.add(root)
                    }
                }
            }
            threadHiddenNewCache = hiddenNew
            if (hiddenNew.isNotEmpty()) {
                val merged = threadCountsCache.toMutableMap()
                for (root in hiddenNew) {
                    if ((merged[root] ?: 0) == 0) merged[root] = 1
                }
                threadCountsCache = merged
            }
            threadSnippetsCache = if (!room.isGroup) {
                threadReplies.groupBy { it.threadRootId }.mapValues { (_, rs) ->
                    rs.maxByOrNull { it.createdAtMs }?.summaryPreview()?.take(40).orEmpty()
                }
            } else {
                emptyMap()
            }
        }
        if (::adapter.isInitialized) {
            adapter.threadCounts = threadCountsCache
            adapter.threadSnippets = threadSnippetsCache
            adapter.threadHiddenNewRoots = threadHiddenNewCache
            adapter.threadBadgesEnabled = store.isThreadBadgesEnabled()
        }

        val visible = if (searchQuery.isNotBlank()) {
            alive.filter {
                !it.isDeleted && it.threadRootId !in hiddenRoots &&
                    (it.text.contains(searchQuery, ignoreCase = true) ||
                        (it.msgType == "file" && it.fileName.contains(searchQuery, ignoreCase = true)))
            }
        } else {
```

---

## ٥ — MessagesAdapter.kt (كامل)

`android/app/src/main/java/com/wesal/chat/MessagesAdapter.kt`

```kotlin
package com.wesal.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.wesal.chat.databinding.ItemDateHeaderBinding
import com.wesal.chat.databinding.ItemMessageInBinding
import com.wesal.chat.databinding.ItemMessageOutBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class ChatRow {
    /** Local-only AI answer shown inside the chat. Never sent, never persisted. */
    data class AiNote(val noteId: Long, val text: String, val isTyping: Boolean, val createdAtMs: Long) : ChatRow()

    data object E2eHeader : ChatRow()
    data class DateHeader(val dayKey: String, val label: String) : ChatRow()
    data class Msg(
        val message: ChatMessage,
        val isMine: Boolean,
        val isReadByPartner: Boolean,
        val isHighlighted: Boolean,
        val searchQuery: String,
        val isVoicePlaying: Boolean,
        val voiceProgress: Int,
        val voicePositionSec: Int,
        /** Partner device is online / has the message: renders ✓✓ (grey). */
        val isDeliveredToPartner: Boolean = false
    ) : ChatRow()
}

class MessagesAdapter(
    private val scope: CoroutineScope,
    private val onLongPress: (ChatMessage) -> Unit,
    private val onImageClick: (ChatMessage) -> Unit,
    private val onVoiceToggle: (ChatMessage) -> Unit,
    private val onVoiceSpeed: (ChatMessage) -> Unit = {},
    private val onReplyClick: (Long) -> Unit,
    private val onRetryClick: (ChatMessage) -> Unit,
    private val onSwipeReply: (ChatMessage) -> Unit = {},
    private val onPollVote: (ChatMessage, String) -> Unit = { _, _ -> },
    private val onDoubleTapReact: (ChatMessage) -> Unit = {},
    private val onAiNoteClick: (ChatRow.AiNote) -> Unit = {},
    private val onFileClick: (ChatMessage) -> Unit = {}
) : ListAdapter<ChatRow, RecyclerView.ViewHolder>(RowDiff) {

    /** AiNote ids whose entrance/typewriter animation already played. */
    private val animatedAiNotes = HashSet<Long>()

    /** Draws a fading horizontal ink stroke along the bubble's lower edge. */
    private fun traceInkStroke(bubble: View, ctx: android.content.Context) {
        bubble.post {
            val h = bubble.height
            val w = bubble.width
            if (h <= 0 || w <= 0) return@post
            val d = ctx.resources.displayMetrics.density
            val ink = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    ContextCompat.getColor(ctx, R.color.ink_blue),
                    android.graphics.Color.TRANSPARENT
                )
            )
            val layer = android.graphics.drawable.LayerDrawable(arrayOf(ink))
            val insetX = (10 * d).toInt()
            layer.setLayerInset(0, insetX, h - (6 * d).toInt(), insetX, (2 * d).toInt())
            bubble.foreground = layer
            val traceAnim = android.animation.ValueAnimator.ofInt(225, 0).apply {
                duration = 2_000L
                addUpdateListener { ink.alpha = it.animatedValue as Int }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        if (bubble.foreground === layer) bubble.foreground = null
                        if (bubble.getTag(R.id.wesal_trace_animator) === animation) {
                            bubble.setTag(R.id.wesal_trace_animator, null)
                        }
                    }
                })
            }
            bubble.setTag(R.id.wesal_trace_animator, traceAnim)
            traceAnim.start()
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        // A recycled row must take no running animator with it.
        holder.itemView.animate().cancel()
        super.onViewRecycled(holder)
    }

    /** Message at an adapter position (for swipe gestures), or null for headers. */
    fun messageAt(position: Int): ChatMessage? =
        (getItem(position) as? ChatRow.Msg)?.message

    fun requestSwipeReply(position: Int) {
        messageAt(position)?.let { onSwipeReply(it) }
    }

    /** accountId -> display name, used to label senders inside group chats. */
    var groupSenderNames: Map<String, String> = emptyMap()

    // ---- «الخيط» (threads) ----
    /** Root clientMsgId -> visible reply count. */
    var threadCounts: Map<String, Int> = emptyMap()

    /** Root clientMsgId -> last-reply snippet (1-1 chats only). */
    var threadSnippets: Map<String, String> = emptyMap()

    /** Settings gate for thread badges (default on). */
    var threadBadgesEnabled: Boolean = true

    /** Hidden roots with NEW replies — they resurface with a special badge. */
    var threadHiddenNewRoots: Set<String> = emptySet()

    /** Badge tap: open the thread for this message (root or reply). */
    var onThreadOpen: ((ChatMessage) -> Unit)? = null

    /** Optional per-chat bubble gradient for outgoing messages (start,end colors). */
    var outBubbleColors: Pair<Int, Int>? = null

    /** Starred message ids in this chat (a star is shown next to the time). */
    var starredIds: Set<String> = emptySet()

    /** Voice-note transcripts (message key -> text), filled from ChatActivity. */
    var voiceTranscripts: Map<String, String> = emptyMap()

    /** My own device/account id, used to highlight my poll vote. */
    var myDeviceId: String = ""

    /** Current voice playback-speed label shown on voice bubbles (1× / 1.5× / 2×). */
    var voiceSpeedLabel: String = "1×"

    /** Live voice-playback state, updated by the player tick so only the
     *  playing row rebinds instead of the whole list every 220ms. */
    var livePlayingKey: String? = null
    var liveProgress: Int = 0
    var livePosSec: Int = 0
    private val shakenKeys = HashSet<String>()

    /** Keys of long text messages the user expanded with «المزيد». */
    private val expandedTextKeys = HashSet<String>()

    /** Last ink-drop time for my messages (rapid-burst animation throttle). */
    private var lastMineAnimMs: Long = 0L

    /**
     * Per-message (total reaction count, my emoji) — the «الأثر» ink
     * trace fires only when the count GROWS, and inside groups only for
     * my own reactions or reactions on my own messages.
     */
    private val reactionSigs = HashMap<String, Pair<Int, String>>()

    /** Set to true by the host after the first render: only messages arriving afterwards animate in. */
    var animateNewMessages: Boolean = false
    private val seenMsgKeys = HashSet<String>()

    private val bitmapCache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    override fun getItemViewType(position: Int): Int = when (val item = getItem(position)) {
        is ChatRow.AiNote -> TYPE_AI_NOTE
        is ChatRow.E2eHeader -> TYPE_E2E
        is ChatRow.DateHeader -> TYPE_DATE
        is ChatRow.Msg -> if (item.isMine) TYPE_OUT else TYPE_IN
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_AI_NOTE -> AiNoteVH(inflater.inflate(R.layout.item_ai_note, parent, false))
            TYPE_E2E -> SimpleVH(inflater.inflate(R.layout.item_e2e_header, parent, false))
            TYPE_DATE -> DateVH(ItemDateHeaderBinding.inflate(inflater, parent, false))
            TYPE_OUT -> OutVH(ItemMessageOutBinding.inflate(inflater, parent, false))
            else -> InVH(ItemMessageInBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is ChatRow.AiNote -> (holder as AiNoteVH).bind(row)
            is ChatRow.E2eHeader -> Unit
            is ChatRow.DateHeader -> (holder as DateVH).b.tvDate.text = row.label
            is ChatRow.Msg -> {
                if (holder is OutVH) holder.bind(row)
                else if (holder is InVH) holder.bind(row)
                val detector = android.view.GestureDetector(
                    holder.itemView.context,
                    object : android.view.GestureDetector.SimpleOnGestureListener() {
                        override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                            onDoubleTapReact(row.message)
                            return true
                        }
                    }
                )
                holder.itemView.setOnTouchListener { _, ev ->
                    detector.onTouchEvent(ev)
                    false
                }
                val key = row.message.clientMsgId.ifBlank { "id:${row.message.id}" }
                val isNew = seenMsgKeys.add(key)
                if (isNew && animateNewMessages) {
                    if (seenMsgKeys.size > 3000) seenMsgKeys.clear()
                    // Motion tokens: mine lands like an ink drop, theirs
                    // fades/slides in quietly. Rapid-fire sends (<600 ms
                    // apart) skip the swell so bursts don't look jittery.
                    if (row.isMine) {
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastMineAnimMs >= 600L) {
                            lastMineAnimMs = nowMs
                            Motion.inkDrop(holder.itemView)
                        }
                    } else {
                        Motion.slideIn(holder.itemView)
                    }
                }
            }
        }
    }

    fun clearBitmapCache() {
        bitmapCache.evictAll()
    }

    private class SimpleVH(view: View) : RecyclerView.ViewHolder(view)
    private class DateVH(val b: ItemDateHeaderBinding) : RecyclerView.ViewHolder(b.root)

    inner class OutVH(val b: ItemMessageOutBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: ChatRow.Msg) {
            val m = row.message
            val ctx = b.root.context
            bindCommon(
                row = row,
                rowContainer = b.rowContainer,
                bubble = b.bubble,
                replyBox = b.replyBox,
                tvReplyAuthor = b.tvReplyAuthor,
                tvReplyText = b.tvReplyText,
                ivPhoto = b.ivPhoto,
                voiceBox = b.voiceBox,
                btnPlayVoice = b.btnPlayVoice,
                pbVoice = b.pbVoice,
                tvVoiceDuration = b.tvVoiceDuration,
                tvVoiceSpeed = b.tvVoiceSpeed,
                tvVoiceTranscript = b.tvVoiceTranscript,
                fileBox = b.fileBox,
                tvFileIcon = b.tvFileIcon,
                tvFileName = b.tvFileName,
                tvFileMeta = b.tvFileMeta,
                tvFileAction = b.tvFileAction,
                tvBody = b.tvBody,
                tvExpand = b.tvExpand,
                tvTime = b.tvTime,
                tvReactions = b.tvReactions,
                tvThread = b.tvThread,
                pollBox = b.pollBox,
                tvSenderName = null,
                bubbleBgRes = R.drawable.bg_bubble_out,
                senderName = "",
                normalTextColor = ContextCompat.getColor(ctx, R.color.text_on_bubble_out),
                metaTextColor = ContextCompat.getColor(ctx, R.color.text_on_bubble_out_meta)
            )

            // per-chat bubble gradient + favorite star
            val oc = outBubbleColors
            if (oc != null && m.msgType != "sticker") {
                b.bubble.background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(oc.first, oc.second)
                ).apply {
                    val d = ctx.resources.displayMetrics.density
                    // Paper corner, physical: message rows pin
                    // layoutDirection="rtl", so my bubbles always sit on
                    // the physical right — the sharp crease is always the
                    // bottom-right corner, in RTL and LTR locales alike.
                    cornerRadii = floatArrayOf(18*d, 18*d, 18*d, 18*d, 3*d, 3*d, 18*d, 18*d)
                }
            }
            if (starredIds.contains(m.clientMsgId)) {
                b.tvTime.text = b.tvTime.text.toString() + " ⭐"
            }

            // Delivery & Read receipt indicator
            when {
                m.isDeleted -> b.tvStatus.visibility = View.GONE
                m.sendState == SendState.SENDING -> {
                    b.tvStatus.visibility = View.VISIBLE
                    b.tvStatus.text = "⏱"
                    b.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.text_on_bubble_out_meta))
                }
                m.sendState == SendState.FAILED -> {
                    b.tvStatus.visibility = View.VISIBLE
                    b.tvStatus.text = "!"
                    b.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_danger))
                }
                row.isReadByPartner -> {
                    // ✓✓ blue: the partner actually saw it.
                    b.tvStatus.visibility = View.VISIBLE
                    b.tvStatus.text = "✓✓"
                    b.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_read))
                }
                row.isDeliveredToPartner -> {
                    // ✓✓ grey: it reached the partner's device (they're online).
                    b.tvStatus.visibility = View.VISIBLE
                    b.tvStatus.text = "✓✓"
                    b.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.text_on_bubble_out_meta))
                }
                else -> {
                    // ✓ single: on the server, partner offline — not yet delivered.
                    b.tvStatus.visibility = View.VISIBLE
                    b.tvStatus.text = "✓"
                    b.tvStatus.setTextColor(ContextCompat.getColor(ctx, R.color.text_on_bubble_out_meta))
                }
            }

            if (m.sendState == SendState.FAILED) {
                b.tvRetry.visibility = View.VISIBLE
                b.tvRetry.setOnClickListener { onRetryClick(m) }
                if (shakenKeys.add(m.clientMsgId.ifBlank { "id:${m.id}" })) Motion.shake(b.bubble)
                if (shakenKeys.size > 500) shakenKeys.clear()
            } else {
                b.tvRetry.visibility = View.GONE
                b.tvRetry.setOnClickListener(null)
            }
        }
    }

    inner class InVH(val b: ItemMessageInBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(row: ChatRow.Msg) {
            val m = row.message
            val ctx = b.root.context
            bindCommon(
                row = row,
                rowContainer = b.rowContainer,
                bubble = b.bubble,
                replyBox = b.replyBox,
                tvReplyAuthor = b.tvReplyAuthor,
                tvReplyText = b.tvReplyText,
                ivPhoto = b.ivPhoto,
                voiceBox = b.voiceBox,
                btnPlayVoice = b.btnPlayVoice,
                pbVoice = b.pbVoice,
                tvVoiceDuration = b.tvVoiceDuration,
                tvVoiceSpeed = b.tvVoiceSpeed,
                tvVoiceTranscript = b.tvVoiceTranscript,
                fileBox = b.fileBox,
                tvFileIcon = b.tvFileIcon,
                tvFileName = b.tvFileName,
                tvFileMeta = b.tvFileMeta,
                tvFileAction = b.tvFileAction,
                tvBody = b.tvBody,
                tvExpand = b.tvExpand,
                tvTime = b.tvTime,
                tvReactions = b.tvReactions,
                tvThread = b.tvThread,
                pollBox = b.pollBox,
                tvSenderName = b.tvSenderName,
                bubbleBgRes = R.drawable.bg_bubble_in,
                senderName = if (m.isAi) "🤖 وصال AI — طرف ثالث" else groupSenderNames[m.senderDeviceId].orEmpty(),
                normalTextColor = ContextCompat.getColor(ctx, R.color.text_on_bubble_in),
                metaTextColor = ContextCompat.getColor(ctx, R.color.text_on_bubble_in_meta)
            )
            if (starredIds.contains(m.clientMsgId)) {
                b.tvTime.text = b.tvTime.text.toString() + " ⭐"
            }
        }
    }

    private fun bindCommon(
        row: ChatRow.Msg,
        rowContainer: LinearLayout,
        bubble: LinearLayout,
        replyBox: LinearLayout,
        tvReplyAuthor: TextView,
        tvReplyText: TextView,
        ivPhoto: ImageView,
        voiceBox: LinearLayout,
        btnPlayVoice: ImageButton,
        pbVoice: WaveformView,
        tvVoiceDuration: TextView,
        tvVoiceSpeed: TextView,
        tvVoiceTranscript: TextView,
        fileBox: LinearLayout,
        tvFileIcon: TextView,
        tvFileName: TextView,
        tvFileMeta: TextView,
        tvFileAction: TextView,
        tvBody: TextView,
        tvExpand: TextView,
        tvTime: TextView,
        tvReactions: TextView,
        tvThread: TextView,
        pollBox: LinearLayout,
        tvSenderName: TextView?,
        bubbleBgRes: Int,
        senderName: String,
        normalTextColor: Int,
        metaTextColor: Int
    ) {
        val m = row.message
        val ctx = rowContainer.context
        val density = ctx.resources.displayMetrics.density
        // Recycled-holder hygiene: location bubbles own the click, and the
        // read-more toggle must never leak into the next message.
        bubble.setOnClickListener(null)
        (bubble.getTag(R.id.wesal_trace_animator) as? android.animation.ValueAnimator)?.cancel()
        bubble.setTag(R.id.wesal_trace_animator, null)
        bubble.foreground = null
        tvExpand.visibility = View.GONE
        tvExpand.setOnClickListener(null)
        bubble.setBackgroundResource(bubbleBgRes)
        bubble.minimumWidth = (84 * density).toInt()
        bubble.setPadding((11 * density).toInt(), (7 * density).toInt(), (11 * density).toInt(), (6 * density).toInt())
        if (tvSenderName != null) {
            if (senderName.isNotBlank() && m.senderDeviceId.isNotBlank()) {
                tvSenderName.visibility = View.VISIBLE
                tvSenderName.text = senderName
            } else {
                tvSenderName.visibility = View.GONE
            }
        }

        rowContainer.setBackgroundColor(
            if (row.isHighlighted) ContextCompat.getColor(ctx, R.color.bubble_highlight)
            else Color.TRANSPARENT
        )

        tvTime.text = TimeFormatter.formatTime(m.createdAtMs) +
            (if (m.forwarded) " • ↪️ مُعادة توجيهها" else "") +
            (if (m.edited) " • معدّلة" else "") + if (m.disappearSec > 0) " ⏳" else ""

        if (m.systemEvent.isNotBlank()) {
            replyBox.visibility = View.GONE
            tvSenderName?.visibility = View.GONE
            ivPhoto.visibility = View.GONE
            voiceBox.visibility = View.GONE
            fileBox.visibility = View.GONE
            tvReactions.visibility = View.GONE
            pollBox.visibility = View.GONE
            tvBody.visibility = View.VISIBLE
            tvBody.textSize = 13.5f
            tvBody.setTypeface(null, Typeface.ITALIC)
            tvBody.setTextColor(metaTextColor)
            bubble.setBackgroundResource(R.drawable.bg_date_pill)
            tvBody.text = when (m.systemEvent) {
                "call_log" -> m.text.ifBlank { "📞 مكالمة صوتية" }
                "screenshot" -> if (m.senderDeviceId == myDeviceId) {
                    "📸 أخذت لقطة شاشة — ووصل تنبيه للطرف الآخر"
                } else {
                    "📸 الطرف الآخر أخذ لقطة شاشة من المحادثة"
                }
                else -> "🔔 تنبيه"
            }
            return
        }

        if (m.isDeleted) {
            replyBox.visibility = View.GONE
            tvSenderName?.visibility = View.GONE
            ivPhoto.visibility = View.GONE
            voiceBox.visibility = View.GONE
            fileBox.visibility = View.GONE
            tvReactions.visibility = View.GONE
            tvBody.visibility = View.VISIBLE
            tvBody.textSize = 14f
            tvBody.setTypeface(null, Typeface.ITALIC)
            tvBody.setTextColor(metaTextColor)
            tvBody.text = "🚫 تم حذف هذه الرسالة"
            bubble.setOnLongClickListener(null)
            return
        }

        if (m.decryptFailed) {
            replyBox.visibility = View.GONE
            tvSenderName?.visibility = View.GONE
            ivPhoto.visibility = View.GONE
            voiceBox.visibility = View.GONE
            fileBox.visibility = View.GONE
            tvReactions.visibility = View.GONE
            tvBody.visibility = View.VISIBLE
            tvBody.textSize = 13.5f
            tvBody.setTypeface(null, Typeface.ITALIC)
            tvBody.setTextColor(metaTextColor)
            tvBody.text = "🔒 تعذر فك تشفير هذه الرسالة"
            bubble.setOnLongClickListener(null)
            return
        }

        // Reply quote
        val rep = m.reply
        if (rep != null) {
            replyBox.visibility = View.VISIBLE
            tvReplyAuthor.text = rep.senderName.ifBlank { "رسالة" }
            tvReplyText.text = rep.preview
            replyBox.setOnClickListener {
                if (rep.msgId > 0L) onReplyClick(rep.msgId)
            }
        } else {
            replyBox.visibility = View.GONE
            replyBox.setOnClickListener(null)
        }

        // Image / photo sticker
        if ((m.msgType == "image" || m.msgType == "sticker") && m.mediaBase64.isNotEmpty()) {
            ivPhoto.visibility = View.VISIBLE
            val isStickerImg = m.msgType == "sticker"
            ivPhoto.layoutParams = ivPhoto.layoutParams.apply {
                width = ((if (isStickerImg) 188 else 230) * density).toInt()
                height = if (isStickerImg) (188 * density).toInt() else ViewGroup.LayoutParams.WRAP_CONTENT
            }
            if (isStickerImg) {
                bubble.background = null
                bubble.minimumWidth = 0
                bubble.setPadding(0, 0, 0, 0)
            }
            val key = m.clientMsgId.ifEmpty { "id_${m.id}" }
            ivPhoto.tag = key
            if (m.mediaMime.equals("image/gif", ignoreCase = true)) {
                ivPhoto.setImageDrawable(null)
                scope.launch {
                    val drawable = withContext(Dispatchers.Default) {
                        try {
                            val bytes = android.util.Base64.decode(m.mediaBase64, android.util.Base64.DEFAULT)
                            if (android.os.Build.VERSION.SDK_INT >= 28) {
                                val src = android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                                android.graphics.ImageDecoder.decodeDrawable(src)
                            } else {
                                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                if (bmp != null) android.graphics.drawable.BitmapDrawable(ctx.resources, bmp) else null
                            }
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    if (ivPhoto.tag == key && drawable != null) {
                        ivPhoto.setImageDrawable(drawable)
                        (drawable as? android.graphics.drawable.AnimatedImageDrawable)?.start()
                    }
                }
                ivPhoto.setOnClickListener { onImageClick(m) }
                ivPhoto.setOnLongClickListener {
                    onLongPress(m)
                    true
                }
            } else if (true) {
            val cached = bitmapCache.get(key)
            if (cached != null) {
                ivPhoto.setImageBitmap(cached)
            } else {
                ivPhoto.setImageDrawable(null)
                scope.launch {
                    val bmp = withContext(Dispatchers.Default) {
                        MediaHelper.decodeBase64Bitmap(m.mediaBase64, 720)
                    }
                    if (bmp != null) {
                        bitmapCache.put(key, bmp)
                        if (ivPhoto.tag == key) {
                            ivPhoto.setImageBitmap(bmp)
                        }
                    }
                }
            }
            ivPhoto.setOnClickListener { onImageClick(m) }
            ivPhoto.setOnLongClickListener {
                onLongPress(m)
                true
            }
            }
        } else {
            ivPhoto.visibility = View.GONE
            ivPhoto.setImageDrawable(null)
            ivPhoto.setOnClickListener(null)
        }

        // Voice note
        if (m.msgType == "voice" && m.mediaBase64.isNotEmpty()) {
            voiceBox.visibility = View.VISIBLE
            val isLive = livePlayingKey != null && m.clientMsgId == livePlayingKey
            val effPlaying = row.isVoicePlaying || isLive
            btnPlayVoice.setImageResource(if (effPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            pbVoice.seed = m.clientMsgId.ifBlank { "id:${m.id}" }
            pbVoice.progressPercent = when {
                isLive -> liveProgress
                row.isVoicePlaying -> row.voiceProgress
                else -> 0
            }
            val durText = if (effPlaying) {
                val posSec = if (isLive) livePosSec else row.voicePositionSec
                "🎤 ${TimeFormatter.formatDuration(posSec)} / ${TimeFormatter.formatDuration(m.durationSec)}"
            } else {
                "🎤 ${TimeFormatter.formatDuration(m.durationSec)}"
            }
            tvVoiceDuration.text = durText
            btnPlayVoice.setOnClickListener { onVoiceToggle(m) }
            tvVoiceSpeed.text = voiceSpeedLabel
            tvVoiceSpeed.setOnClickListener { onVoiceSpeed(m) }
            val transcriptKey = m.clientMsgId.ifEmpty { "id_${m.id}" }
            val transcript = voiceTranscripts[transcriptKey].orEmpty()
            if (transcript.isNotBlank()) {
                tvVoiceTranscript.visibility = View.VISIBLE
                tvVoiceTranscript.text = "📝 $transcript"
            } else {
                tvVoiceTranscript.visibility = View.GONE
            }
        } else {
            voiceBox.visibility = View.GONE
            tvVoiceTranscript.visibility = View.GONE
            btnPlayVoice.setOnClickListener(null)
            tvVoiceSpeed.setOnClickListener(null)
        }

        // Generic file card (any type: audio, video, documents, archives…)
        if (m.msgType == "file") {
            fileBox.visibility = View.VISIBLE
            val mime = m.mediaMime.lowercase()
            tvFileIcon.text = when {
                mime.startsWith("video/") -> "🎬"
                mime.startsWith("audio/") -> "🎵"
                mime.startsWith("image/") -> "🖼️"
                mime.contains("pdf") -> "📕"
                mime.contains("zip") || mime.contains("compressed") || mime.contains("rar") || mime.contains("7z") -> "🗜️"
                mime.startsWith("text/") -> "📄"
                else -> "📎"
            }
            tvFileName.text = m.fileName.ifBlank { "ملف مرفق" }
            val stateText = when (m.sendState) {
                SendState.SENDING -> "جاري الرفع والتشفير…"
                SendState.FAILED -> "فشل الإرسال — اضغط لإعادة المحاولة"
                SendState.SENT -> "اضغط للتنزيل والفتح"
            }
            tvFileMeta.text = "${FileStorage.formatSize(m.fileSize)} • ${m.mediaMime.ifBlank { "نوع غير معروف" }}\n$stateText"
            tvFileAction.text = if (m.sendState == SendState.FAILED) "إعادة" else "فتح"
            fileBox.setOnClickListener { onFileClick(m) }
            fileBox.setOnLongClickListener {
                Motion.breathe(bubble)
                onLongPress(m)
                true
            }
        } else {
            fileBox.visibility = View.GONE
            fileBox.setOnClickListener(null)
            fileBox.setOnLongClickListener(null)
        }

        // Text body
        if (m.text.isNotEmpty() && m.pollQuestion.isBlank()) {
            tvBody.visibility = View.VISIBLE
            tvBody.setTypeface(null, Typeface.NORMAL)
            tvBody.setTextColor(normalTextColor)
            val isPhraseSticker = m.msgType == "sticker" && m.mediaBase64.isEmpty() && m.text.trim().length > 2
            tvBody.textSize = when {
                isPhraseSticker -> 20f
                m.msgType == "sticker" && m.mediaBase64.isEmpty() -> 58f
                m.msgType == "text" && m.reply == null && isShortEmojiOnly(m.text) -> 32f
                else -> 15.5f
            }
            if (isPhraseSticker) {
                bubble.setBackgroundResource(R.drawable.bg_sticker_phrase)
                bubble.setPadding((18 * density).toInt(), (12 * density).toInt(), (18 * density).toInt(), (10 * density).toInt())
                tvBody.setTypeface(null, Typeface.BOLD)
                tvBody.setTextColor(0xFFFFFFFF.toInt())
                tvTime.setTextColor(0xFFE9E2FF.toInt())
            } else {
                tvTime.setTextColor(metaTextColor)
            }
            if (m.msgType == "sticker" && m.mediaBase64.isEmpty() && !isPhraseSticker) {
                bubble.background = null
                bubble.minimumWidth = 0
                bubble.setPadding(0, 0, 0, 0)
            }
            if (row.searchQuery.isNotBlank()) {
                tvBody.text = highlightQuery(m.text, row.searchQuery)
            } else {
                tvBody.text = m.text
            }

            // One-time location share: the whole bubble opens Maps.
            if (m.msgType == "location" && (m.locLat != 0.0 || m.locLng != 0.0)) {
                tvBody.text = "📍 موقعي الحالي\n🗺️ اضغط للفتح في الخرائط"
                bubble.setOnClickListener {
                    val uri = android.net.Uri.parse("geo:${m.locLat},${m.locLng}?q=${m.locLat},${m.locLng}")
                    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                    try {
                        ctx.startActivity(intent)
                    } catch (_: Throwable) {
                        try {
                            ctx.startActivity(
                                android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://maps.google.com/?q=${m.locLat},${m.locLng}")
                                )
                            )
                        } catch (_: Throwable) {
                        }
                    }
                }
            }

            // «المزيد»: long texts start folded (10 lines) with a toggle.
            val expandKey = m.clientMsgId.ifBlank { "id:${m.id}" }
            val isLongText = m.msgType == "text" && m.text.length > 600 && row.searchQuery.isBlank()
            if (isLongText) {
                val expanded = expandedTextKeys.contains(expandKey)
                tvBody.maxLines = if (expanded) Int.MAX_VALUE else 10
                tvExpand.visibility = View.VISIBLE
                tvExpand.text = if (expanded) "طي ▲" else "المزيد ▼"
                tvExpand.setOnClickListener {
                    if (expandedTextKeys.contains(expandKey)) {
                        expandedTextKeys.remove(expandKey)
                        tvBody.maxLines = 10
                        tvExpand.text = "المزيد ▼"
                    } else {
                        expandedTextKeys.add(expandKey)
                        tvBody.maxLines = Int.MAX_VALUE
                        tvExpand.text = "طي ▲"
                    }
                }
            } else {
                tvBody.maxLines = Int.MAX_VALUE
                tvExpand.visibility = View.GONE
                tvExpand.setOnClickListener(null)
            }
        } else {
            tvBody.visibility = View.GONE
            tvExpand.visibility = View.GONE
            tvExpand.setOnClickListener(null)
        }

        // Poll card (votes ride on the reactions map: one option-emoji per voter)
        if (m.pollQuestion.isNotBlank() && m.pollOptions.isNotEmpty()) {
            pollBox.visibility = View.VISIBLE
            pollBox.removeAllViews()
            pollBox.minimumWidth = (264 * density).toInt()
            val voterCount = m.reactions.values.count { v -> POLL_EMOJIS.any { v.contains(it) } }
            val totalVotes = m.reactions.values.sumOf { v -> POLL_EMOJIS.count { v.contains(it) } }
            val questionView = TextView(ctx).apply {
                text = "📊 ${m.pollQuestion}"
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                setTextColor(normalTextColor)
                setPadding(0, (4 * density).toInt(), 0, (6 * density).toInt())
            }
            pollBox.addView(questionView)
            for ((idx, option) in m.pollOptions.withIndex()) {
                val emoji = POLL_EMOJIS.getOrElse(idx) { "" }
                val votes = m.reactions.values.count { it.contains(emoji) }
                val pct = if (totalVotes > 0) (votes * 100 / totalVotes) else 0
                val mine = m.reactions[myDeviceId]?.contains(emoji) == true
                val rowView = TextView(ctx).apply {
                    text = "${if (mine) "✅" else "▫️"} $option   •   $votes صوت ($pct٪)"
                    textSize = 15f
                    if (mine) setTypeface(null, Typeface.BOLD)
                    setTextColor(normalTextColor)
                    setBackgroundResource(R.drawable.bg_reply_quote)
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    minHeight = (56 * density).toInt()
                    setPadding(
                        (14 * density).toInt(), (12 * density).toInt(),
                        (14 * density).toInt(), (12 * density).toInt()
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = (8 * density).toInt() }
                    setOnClickListener { onPollVote(m, emoji) }
                }
                pollBox.addView(rowView)
            }
            val footer = TextView(ctx).apply {
                text = when {
                    voterCount == 0 && m.pollMulti -> "اختيار متعدد — دوس على أي اختيارات تعجبك 👆"
                    voterCount == 0 -> "كن أول واحد يصوّت 👆 دوس على اختيارك"
                    m.pollMulti -> "عدد المصوّتين: $voterCount • اختيار متعدد ✌️"
                    else -> "عدد المصوّتين: $voterCount"
                }
                textSize = 12f
                setTextColor(metaTextColor)
                setPadding(0, (8 * density).toInt(), 0, (2 * density).toInt())
            }
            pollBox.addView(footer)
        } else {
            pollBox.visibility = View.GONE
            pollBox.removeAllViews()
        }

        // Reactions pill
        if (m.reactions.isNotEmpty() && m.pollQuestion.isBlank()) {
            val counts = linkedMapOf<String, Int>()
            m.reactions.values.filter { it.isNotBlank() }.forEach { emoji ->
                counts[emoji] = (counts[emoji] ?: 0) + 1
            }
            if (counts.isNotEmpty()) {
                tvReactions.visibility = View.VISIBLE
                val label = counts.entries.joinToString(" ") { (e, c) ->
                    if (c > 1) "$e $c" else e
                }
                if (tvReactions.tag != label) {
                    tvReactions.tag = label
                    UiKit.pop(tvReactions)
                }
                // «الأثر»: a thin ink stroke blooms under the bubble and
                // dries over ~2 s — but ONLY when reactions actually grow
                // (an un-react or a swap never re-traces), and in groups
                // only around my own activity. First sight never traces.
                val traceKey = m.clientMsgId.ifBlank { "id:${m.id}" }
                val total = m.reactions.values.count { it.isNotBlank() }
                val myEmoji = m.reactions[myDeviceId].orEmpty()
                val prevSig = reactionSigs.put(traceKey, total to myEmoji)
                if (reactionSigs.size > 600) reactionSigs.clear()
                if (prevSig != null && total > prevSig.first &&
                    UiKit.animationsEnabled(ctx)
                ) {
                    val inGroup = groupSenderNames.isNotEmpty()
                    val mineInvolved = row.isMine || myEmoji != prevSig.second
                    if (!inGroup || mineInvolved) {
                        traceInkStroke(bubble, ctx)
                    }
                }
                tvReactions.text = label
                tvReactions.setOnClickListener { onLongPress(m) }
            } else {
                tvReactions.visibility = View.GONE
            }
        } else {
            tvReactions.visibility = View.GONE
        }

        // «الخيط» badge: roots show their reply count (tap opens the
        // thread); a thread reply surfacing in search identifies itself.
        when {
            m.threadRootId.isBlank() && m.clientMsgId in threadHiddenNewRoots -> {
                tvThread.visibility = View.VISIBLE
                tvThread.text = "🧵 خيط مخفي — رد جديد، اضغط للعرض"
                tvThread.setOnClickListener { onThreadOpen?.invoke(m) }
            }
            m.threadRootId.isNotBlank() && row.searchQuery.isNotBlank() -> {
                tvThread.visibility = View.VISIBLE
                tvThread.text = "🧵 نتيجة داخل خيط — اضغط للفتح"
                tvThread.setOnClickListener { onThreadOpen?.invoke(m) }
            }
            m.threadRootId.isBlank() && threadBadgesEnabled &&
                (threadCounts[m.clientMsgId] ?: 0) > 0 -> {
                val count = threadCounts.getValue(m.clientMsgId)
                val label = when (count) {
                    1 -> "🧵 رد واحد"
                    2 -> "🧵 ردان"
                    else -> "🧵 $count ردود"
                }
                val snippet = threadSnippets[m.clientMsgId].orEmpty()
                tvThread.visibility = View.VISIBLE
                tvThread.text = if (snippet.isNotBlank()) {
                    "$label\nآخر رد: $snippet"
                } else {
                    label
                }
                tvThread.setOnClickListener { onThreadOpen?.invoke(m) }
            }
            else -> {
                tvThread.visibility = View.GONE
                tvThread.setOnClickListener(null)
            }
        }

        bubble.setOnLongClickListener {
            Motion.breathe(bubble)
            onLongPress(m)
            true
        }
        tvBody.setOnLongClickListener {
            Motion.breathe(bubble)
            onLongPress(m)
            true
        }
    }

    private fun highlightQuery(text: String, query: String): CharSequence {
        val lowerText = text.lowercase()
        val lowerQ = query.lowercase()
        val idx = lowerText.indexOf(lowerQ)
        if (idx < 0) return text
        val sp = SpannableString(text)
        var start = idx
        while (start >= 0) {
            sp.setSpan(
                BackgroundColorSpan(0x99FACC15.toInt()),
                start,
                start + lowerQ.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            start = lowerText.indexOf(lowerQ, start + lowerQ.length)
        }
        return sp
    }

    private fun isShortEmojiOnly(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.length > 10) return false
        var cpCount = 0
        var i = 0
        while (i < trimmed.length) {
            val cp = trimmed.codePointAt(i)
            i += Character.charCount(cp)
            if (Character.isWhitespace(cp) || cp == 0xFE0F || cp == 0x200D) continue
            if (Character.isLetterOrDigit(cp) || cp < 0x2000) return false
            cpCount++
            if (cpCount > 3) return false
        }
        return cpCount in 1..3
    }

    private object RowDiff : DiffUtil.ItemCallback<ChatRow>() {
        override fun areItemsTheSame(oldItem: ChatRow, newItem: ChatRow): Boolean = when {
            oldItem is ChatRow.E2eHeader && newItem is ChatRow.E2eHeader -> true
            oldItem is ChatRow.DateHeader && newItem is ChatRow.DateHeader -> oldItem.dayKey == newItem.dayKey
            oldItem is ChatRow.AiNote && newItem is ChatRow.AiNote -> oldItem.noteId == newItem.noteId
            oldItem is ChatRow.Msg && newItem is ChatRow.Msg -> {
                if (oldItem.message.id > 0L && newItem.message.id > 0L) {
                    oldItem.message.id == newItem.message.id
                } else {
                    oldItem.message.clientMsgId == newItem.message.clientMsgId
                }
            }
            else -> false
        }

        override fun areContentsTheSame(oldItem: ChatRow, newItem: ChatRow): Boolean =
            oldItem == newItem
    }

    inner class AiNoteVH(view: View) : RecyclerView.ViewHolder(view) {
        private val card: LinearLayout = view.findViewById(R.id.aiNoteCard)
        private val tv: TextView = view.findViewById(R.id.tvAiNoteText)

        fun bind(row: ChatRow.AiNote) {
            itemView.setOnClickListener { onAiNoteClick(row) }
            if (row.isTyping) {
                tv.text = "بيفكّر في رد... ✨"
                UiKit.pop(card)
                return
            }
            if (animatedAiNotes.add(row.noteId)) {
                // entrance: pop + gentle typewriter reveal (short, cheap, once)
                UiKit.pop(card)
                val full = row.text
                val steps = 14
                val chunk = maxOf(1, full.length / steps)
                tv.text = ""
                var shown = 0
                val handler = android.os.Handler(android.os.Looper.getMainLooper())
                val tick = object : Runnable {
                    override fun run() {
                        shown = minOf(full.length, shown + chunk)
                        tv.text = full.substring(0, shown)
                        if (shown < full.length) handler.postDelayed(this, 28L)
                    }
                }
                handler.post(tick)
            } else {
                tv.text = row.text
            }
        }
    }

    companion object {
        val POLL_EMOJIS: List<String> = listOf("1️⃣", "2️⃣", "3️⃣", "4️⃣")

        private const val TYPE_E2E = 0
        private const val TYPE_DATE = 1
        private const val TYPE_OUT = 2
        private const val TYPE_IN = 3
        private const val TYPE_AI_NOTE = 4
    }
}

```

---

## ٦أ — bg_bubble_out.xml

`android/app/src/main/res/drawable/bg_bubble_out.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient
        android:angle="135"
        android:startColor="@color/bubble_out_start"
        android:endColor="@color/bubble_out_end"
        android:type="linear" />
    <!-- Paper corner: three soft folds, one sharp crease (outer-bottom). -->
    <corners
        android:topLeftRadius="18dp"
        android:topRightRadius="18dp"
        android:bottomLeftRadius="18dp"
        android:bottomRightRadius="3dp" />
</shape>

```

---

## ٦ب — bg_bubble_in.xml

`android/app/src/main/res/drawable/bg_bubble_in.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="@color/bubble_in" />
    <!-- Paper corner: three soft folds, one sharp crease (outer-bottom). -->
    <corners
        android:topLeftRadius="18dp"
        android:topRightRadius="18dp"
        android:bottomLeftRadius="3dp"
        android:bottomRightRadius="18dp" />
    <stroke android:width="1dp" android:color="@color/divider" />
</shape>

```

---

## ٦ج — themes.xml

`android/app/src/main/res/values/themes.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <style name="Theme.Wesal" parent="Theme.Material3.DayNight.NoActionBar">
        <item name="colorPrimary">@color/brand_primary</item>
        <item name="colorOnPrimary">@color/brand_on_primary</item>
        <item name="colorSecondary">@color/brand_primary</item>
        <item name="colorSurface">@color/bg_surface</item>
        <item name="colorOnSurface">@color/text_primary</item>
        <item name="colorError">@color/status_danger</item>
        <item name="android:windowBackground">@color/bg_app</item>
        <item name="android:statusBarColor">@color/system_bar_bg</item>
        <item name="android:navigationBarColor">@color/bg_app</item>
        <item name="android:fontFamily">@font/ibm_plex_sans_arabic</item>
        <item name="fontFamily">@font/ibm_plex_sans_arabic</item>
        <item name="android:textColorPrimary">@color/text_primary</item>
        <item name="android:textColorSecondary">@color/text_secondary</item>
        <item name="bottomSheetDialogTheme">@style/Theme.Wesal.BottomSheet</item>
        <item name="android:windowActivityTransitions">true</item>
        <item name="materialAlertDialogTheme">@style/Theme.Wesal.Dialog</item>
    </style>

    <!-- User accent variants (Settings -> app colour). Violet = base theme. -->
    <style name="Theme.Wesal.Teal" parent="Theme.Wesal">
        <item name="colorPrimary">#0FA37F</item>
        <item name="colorSecondary">#0FA37F</item>
    </style>

    <style name="Theme.Wesal.Blue" parent="Theme.Wesal">
        <item name="colorPrimary">#2563EB</item>
        <item name="colorSecondary">#2563EB</item>
    </style>

    <style name="Theme.Wesal.Pink" parent="Theme.Wesal">
        <item name="colorPrimary">#DB2777</item>
        <item name="colorSecondary">#DB2777</item>
    </style>

    <style name="Theme.Wesal.Orange" parent="Theme.Wesal">
        <item name="colorPrimary">#EA580C</item>
        <item name="colorSecondary">#EA580C</item>
    </style>

    <style name="Theme.Wesal.Green" parent="Theme.Wesal">
        <item name="colorPrimary">#16A34A</item>
        <item name="colorSecondary">#16A34A</item>
    </style>

    <style name="Theme.Wesal.Fullscreen" parent="Theme.Material3.Dark.NoActionBar">
        <item name="android:windowBackground">#000000</item>
        <item name="android:statusBarColor">#000000</item>
        <item name="android:navigationBarColor">#000000</item>
    </style>

    <style name="Theme.Wesal.BottomSheet" parent="ThemeOverlay.Material3.BottomSheetDialog">
        <item name="bottomSheetStyle">@style/Widget.Wesal.BottomSheet</item>
    </style>

    <style name="Widget.Wesal.BottomSheet" parent="Widget.Material3.BottomSheet.Modal">
        <item name="backgroundTint">@color/bg_surface</item>
        <item name="shapeAppearanceOverlay">@style/Shape.Wesal.TopRounded</item>
    </style>

    <style name="Shape.Wesal.TopRounded" parent="">
        <item name="cornerFamily">rounded</item>
        <item name="cornerSizeTopLeft">28dp</item>
        <item name="cornerSizeTopRight">28dp</item>
        <item name="cornerSizeBottomLeft">0dp</item>
        <item name="cornerSizeBottomRight">0dp</item>
    </style>

    <style name="Shape.Wesal.CircleImage" parent="">
        <item name="cornerFamily">rounded</item>
        <item name="cornerSize">50%</item>
    </style>

    <style name="Shape.Wesal.ChatImage" parent="">
        <item name="cornerFamily">rounded</item>
        <item name="cornerSize">12dp</item>
    </style>

    <style name="Theme.Wesal.Dialog" parent="ThemeOverlay.Material3.MaterialAlertDialog">
        <item name="android:backgroundTint">@color/bg_surface</item>
        <item name="colorSurface">@color/bg_surface</item>
        <item name="colorOnSurface">@color/text_primary</item>
        <item name="colorPrimary">@color/brand_primary</item>
    </style>
<!-- Shared premium component styles -->
    <style name="Widget.Wesal.Button.Primary" parent="Widget.Material3.Button">
        <item name="backgroundTint">@color/brand_primary</item>
        <item name="cornerRadius">16dp</item>
        <item name="android:textColor">@color/brand_on_primary</item>
        <item name="android:textSize">15sp</item>
        <item name="android:textStyle">bold</item>
    </style>

    <style name="Widget.Wesal.Button.Secondary" parent="Widget.Material3.Button.OutlinedButton">
        <item name="cornerRadius">16dp</item>
        <item name="strokeColor">@color/brand_primary</item>
        <item name="strokeWidth">1.5dp</item>
        <item name="android:textColor">@color/brand_primary</item>
        <item name="android:textSize">14sp</item>
        <item name="android:textStyle">bold</item>
    </style>

    <style name="Widget.Wesal.Button.Quiet" parent="Widget.Material3.Button.TextButton">
        <item name="cornerRadius">12dp</item>
        <item name="android:textColor">@color/brand_primary</item>
        <item name="android:textSize">13sp</item>
        <item name="android:textStyle">bold</item>
    </style>

    <style name="Widget.Wesal.Button.DangerQuiet" parent="Widget.Material3.Button.TextButton">
        <item name="cornerRadius">12dp</item>
        <item name="android:textColor">@color/status_danger</item>
        <item name="android:textSize">13sp</item>
        <item name="android:textStyle">bold</item>
    </style>

    <!-- One touch-target rule everywhere: icon actions are never below 48dp. -->
    <style name="Widget.Wesal.IconButton" parent="">
        <item name="android:layout_width">48dp</item>
        <item name="android:layout_height">48dp</item>
        <item name="android:background">?attr/selectableItemBackgroundBorderless</item>
        <item name="android:padding">11dp</item>
    </style>

    <style name="Widget.Wesal.IconButton.Circle" parent="Widget.Wesal.IconButton">
        <item name="android:background">@drawable/bg_icon_circle</item>
        <item name="android:elevation">1dp</item>
    </style>

    <style name="Widget.Wesal.SectionTitle" parent="">
        <item name="android:layout_width">wrap_content</item>
        <item name="android:layout_height">wrap_content</item>
        <item name="android:textColor">@color/brand_primary</item>
        <item name="android:textSize">14sp</item>
        <item name="android:textStyle">bold</item>
    </style>

    <style name="Widget.Wesal.BottomNavItem" parent="">
        <item name="android:layout_width">0dp</item>
        <item name="android:layout_height">match_parent</item>
        <item name="android:background">?attr/selectableItemBackgroundBorderless</item>
        <item name="android:gravity">center</item>
        <item name="android:orientation">vertical</item>
    </style>

    <style name="Widget.Wesal.BottomNavLabel" parent="">
        <item name="android:layout_width">wrap_content</item>
        <item name="android:layout_height">wrap_content</item>
        <item name="android:layout_marginTop">3dp</item>
        <item name="android:textColor">@color/text_secondary</item>
        <item name="android:textSize">11sp</item>
    </style>

    <style name="Widget.Wesal.SheetAction" parent="">
        <item name="android:layout_width">match_parent</item>
        <item name="android:layout_height">52dp</item>
        <item name="android:background">?attr/selectableItemBackground</item>
        <item name="android:gravity">start|center_vertical</item>
        <item name="android:paddingHorizontal">12dp</item>
        <item name="android:textColor">@color/text_primary</item>
        <item name="android:textSize">15.5sp</item>
    </style>

    <style name="Widget.Wesal.TextInput" parent="Widget.Material3.TextInputLayout.OutlinedBox">
        <item name="boxCornerRadiusTopStart">16dp</item>
        <item name="boxCornerRadiusTopEnd">16dp</item>
        <item name="boxCornerRadiusBottomStart">16dp</item>
        <item name="boxCornerRadiusBottomEnd">16dp</item>
        <item name="boxStrokeColor">@color/brand_primary</item>
        <item name="hintTextColor">@color/text_secondary</item>
    </style>
</resources>

```

---

## ٦د — colors.xml

`android/app/src/main/res/values/colors.xml`

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <!-- Premium violet identity — light -->
    <color name="brand_primary">#6D28D9</color>
    <color name="brand_primary_dark">#4C1D95</color>
    <color name="brand_accent">#A855F7</color>
    <color name="brand_gradient_start">#7C3AED</color>
    <color name="brand_gradient_end">#C026D3</color>
    <color name="brand_primary_soft">#EDE9FE</color>
    <color name="brand_on_primary">#FFFFFF</color>
    <color name="accent_pink">#EC4899</color>
    <color name="accent_pink_end">#D946EF</color>

    <color name="bg_app">#F6F4FB</color>
    <color name="bg_chat">#F2EFF9</color>
    <color name="bg_chat_start">#F7F4FC</color>
    <color name="bg_chat_end">#EEE9F8</color>
    <color name="bg_surface">#FFFFFF</color>
    <color name="bg_surface_elevated">#F1EDF9</color>
    <color name="bg_input">#FFFFFF</color>
    <color name="bg_pill">#EAE4F6</color>
    <color name="bg_banner">#F0EAFB</color>

    <color name="divider">#E4DEF2</color>

    <color name="bubble_out_start">#7C3AED</color>
    <color name="bubble_out_end">#9333EA</color>
    <color name="bubble_out">#7C3AED</color>
    <color name="bubble_in">#FFFFFF</color>
    <color name="bubble_reply_bg">#1A000000</color>
    <color name="bubble_reaction_bg">#FFFFFF</color>
    <color name="bubble_highlight">#407C3AED</color>

    <color name="text_primary">#1D1830</color>
    <color name="text_secondary">#6F6884</color>
    <color name="text_on_bubble_out">#FFFFFF</color>
    <color name="text_on_bubble_out_meta">#E4DBFB</color>
    <color name="text_on_bubble_in">#1D1830</color>
    <color name="text_on_bubble_in_meta">#6F6884</color>

    <color name="status_online">#22B573</color>
    <color name="status_typing">#7C3AED</color>
    <!-- Paper & Ink presence: typing pulse is burnt orange, never ink. -->
    <color name="pulse_typing">#CC6B1E</color>
    <color name="pulse_away">#9A93A8</color>
    <!-- The ink blot itself: deep ink blue. -->
    <color name="ink_blue">#26324B</color>
    <color name="status_read">#53BDEB</color>
    <color name="status_warn">#D97706</color>
    <color name="bg_warn">#FEF3C7</color>
    <color name="status_danger">#DC2626</color>
    <color name="status_recording">#EF4444</color>

    <color name="system_bar_bg">#FFFFFF</color>
</resources>

```

---

## ٧ — turn-token/index.ts (المصدر المنشور فعليًا)

`supabase/functions/turn-token/index.ts`

```ts
// Wesal TURN token minter: short-lived Cloudflare TURN credentials.
// Auth = the app's own phone_hash + auth_token_hash (validated by the
// wesal_turn_allow RPC, which also enforces rate limits: 10/hour per
// user, 150/hour per IP). Cloudflare secrets live ONLY here.
import { createClient } from "jsr:@supabase/supabase-js@2";

Deno.serve(async (req) => {
  if (req.method !== "POST") {
    return new Response(JSON.stringify({ ok: false, error: "method" }), { status: 405 });
  }
  let body: Record<string, string> = {};
  try { body = await req.json(); } catch { /* handled below */ }
  const phoneHash = body.phone_hash ?? "";
  const tokenHash = body.auth_token_hash ?? "";
  if (!phoneHash || !tokenHash) {
    return new Response(JSON.stringify({ ok: false, error: "bad_request" }), { status: 400 });
  }
  const ip = (req.headers.get("x-forwarded-for") ?? "").split(",")[0].trim();

  const supabase = createClient(
    Deno.env.get("SUPABASE_URL") ?? "",
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "",
  );
  const { data: allow, error: rpcErr } = await supabase.rpc("wesal_turn_allow", {
    p_phone_hash: phoneHash,
    p_auth_token_hash: tokenHash,
    p_ip: ip,
  });
  if (rpcErr || !allow?.ok) {
    const code = allow?.error === "unauthorized" ? 401 : 429;
    return new Response(JSON.stringify({ ok: false, error: allow?.error ?? "denied" }), { status: code });
  }

  const keyId = Deno.env.get("CLOUDFLARE_TURN_KEY_ID") ?? "";
  const apiToken = Deno.env.get("CLOUDFLARE_TURN_API_TOKEN") ?? "";
  if (!keyId || !apiToken) {
    return new Response(JSON.stringify({ ok: false, error: "turn_not_configured" }), { status: 501 });
  }

  const cf = await fetch(
    `https://rtc.live.cloudflare.com/v1/turn/keys/${keyId}/credentials/generate`,
    {
      method: "POST",
      headers: {
        "Authorization": `Bearer ${apiToken}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ ttl: 12 * 3600 }),
    },
  );
  if (!cf.ok) {
    return new Response(JSON.stringify({ ok: false, error: "cloudflare_failed" }), { status: 502 });
  }
  const creds = await cf.json();
  return new Response(JSON.stringify({ ok: true, iceServers: creds.iceServers, ttl: 12 * 3600 }), {
    headers: { "Content-Type": "application/json" },
  });
});

```

---

## ٨أ — docs/TESTING.md

`docs/TESTING.md`

```markdown
# 📋 بروتوكول اختبار وصال على جهاز حقيقي

> القاعدة: CI الأخضر يعني «الكود بيترجم» بس. أي سطر هنا مش متعلّم ✅ من جهاز حقيقي = **غير مُختبَر** مهما كان شكله حلو في الكود.
> املأ العمود ده: النسخة (من الإعدادات → حول) + الجهاز + أندرويد + شبكة (WiFi/4G).

---

## ① فحص الدخان — قبل أي حاجة (٥ دقائق)

| # | الخطوة | متوقع | النتيجة |
|---|---|---|---|
| 1 | تثبيت APK فوق النسخة القديمة | بيكمل من غير ما يطلب إلغاء تثبيت (نفس التوقيع) | ☐ |
| 2 | فتح التطبيق | بيفتح على محادثاتك (مش شاشة سودا/كراش) | ☐ |
| 3 | رقم النسخة في الإعدادات | نفس رقم الإصدار اللي بتختبره | ☐ |
| 4 | القائمة الرئيسية | محادثاتك موجودة بآخر رسائلها | ☐ |
| 5 | افتح أي شات | الرسائل بتظهر، والتمرير سلس | ☐ |
| 6 | ابعت رسالة نصية | توصل وتظهر ✓ وبعدين ✓✓ | ☐ |
| 7 | اقفل التطبيق وافتحه | كل حاجة زي ما هي (كاش سليم) | ☐ |

**لو أي خطوة فشلت: وقّف. ابعت صورة الشاشة + النسخة + الجهاز. متكملش.**

---

## ② الورق والحبر (v1.71–v1.72)

| # | الاختبار | متوقع |
|---|---|---|
| 1 | خلفية الشات في أوقات مختلفة (أو الإعدادات ← «إيقاع الورق» ← نهار دائم) | ورق دافئ (كريمي/دافئ) — مش رمادي بارد |
| 2 | ابعت «تم» بس | فقاعة صغيرة مش شريط رفيع، والزاوية الحادة لتحت برّه |
| 3 | رسالة طويلة ٥ سطور | الزاوية الحادة على الفقاعة الطويلة شكلها مظبوط |
| 4 | الوضع الليلي (إعدادات الجهاز) | فقاعات ونقط حضور باينة، خلفية فحم دافئة مش زرقا |
| 5 | هيدر الشات — الطرف متاح | نقطة خضرا بتتنفس + «متاح 🌿» |
| 6 | الطرف بيكتب | النقطة برتقالي + حبر بيكبر ويسيح تحت (مش ٣ نقط) |
| 7 | الطرف قافل من شوية | حلقة مجوفة ساكنة + «مش متاح دلوقتي 💤» |
| 8 | دوس على النقطة نفسها | آخر ظهور الدقيق بيظهر ٣ ثواني ويختفي |
| 9 | دوس مطوّلًا على اسم الشات | نافذة بآخر ظهور بالتفصيل |
| 10 | افتح معلومات جهة الاتصال (دوسة على الاسم) | سطر «آخر ظهور» موجود دايمًا |
| 11 | فعّل «أصوات الورق» وابعت/استقبل | «توك» خفيف إرسال، حفيف استقبال — مش مزعجة؟ سجّل رأيك |
| 12 | التليفون على الصامت | مفيش أي صوت |
| 13 | خلّي حد يعمل ريأكت على رسالتك | خط حبر بيسيح تحت الفقاعة وبيجف (~ثانيتين) |
| 14 | أرشف محادثة من القائمة | الصف بيطوى (يميل ويختفي) وبعده شريط «تراجع» |
| 15 | أرشف ٣ ورا بعض بسرعة | مفيش رعشة (اللي بعد الأول بيختفي فورًا) |

---

## ③ الخيط (v1.74) + النبض الجماعي (v1.75) + رد مطوّل (v1.76)

| # | الاختبار | متوقع |
|---|---|---|
| 1 | ضغط مطوّل على رسالة ← «رد في خيط» | شيت بيفتح ٨٥٪ والرسالة مثبّتة فوق |
| 2 | اكتب ردين في الخيط | بيظهروا في الخيط بس — الشات الرئيسي نضيف |
| 3 | الشات الرئيسي تحت الرسالة الأصلية | شارة «🧵 ردان» (وفي الخاص: «آخر رد: …») |
| 4 | ابحث عن كلمة من رد خيط | النتيجة مكتوب عليها «داخل خيط» وبتفتحه |
| 5 | امسح الرسالة الأصلية (ليها خيط) | التأكيد بيقول الخيط هيختفي **من عندك بس** |
| 6 | بعد الإخفاء، خلي الطرف يرد في الخيط | شارة «خيط مخفي — رد جديد» على الرسالة |
| 7 | جروب ٥–١٠ أعضاء، ناس أونلاين | الهيدر: «🌿 ٣ متاح» (ولو اللي أونلاين أكتر من النص: من غير رقم) |
| 8 | الإعدادات ← النبض الجماعي ← «لا أحد» | الإحصائية بتختفي من جروباتك |
| 9 | ⋮ ← «رد مطوّل» واكتب كتير | المحرر بيكبر لحد نص الشاشة، وشريط «بترد على إيه» ثابت وانت بتكتب |
| 10 | افتح الكيبورد في رد مطوّل | الشريط بيبقى سطر واحد فوق الكيبورد — مش بيختفي |

---

## ④ المزاج (v1.78)

| # | الاختبار | متوقع |
|---|---|---|
| 1 | الإعدادات ← فعّل «مزاج المحادثة» | مفتاح بيشتغل |
| 2 | معلومات جهة اتصال في شات نشط | سطر «جو المحادثة — آخر … رسالة …: دافئ/هادي/…» |
| 3 | شات قديم (آخر رسالة من شهر+) | «آخر جو للمحادثة: … (من …)» |
| 4 | اقفل الميزة | السطر بيختفي، والتاريخ المحلي بيتمسح |

---

## ⑤ المكالمات (v1.79–v1.80) — ⚠️ تجريبي، مقدمة فقط

> الصوت الحقيقي لسه جاي (M2a-live). دي اختبارات الـ flow والإشارة بس.

| # | الاختبار | متوقع |
|---|---|---|
| 1 | زرار الاتصال في هيدر شات ١:١ (مش جروب) | موجود في الـ ١:١ بس |
| 2 | اتصل والطرف فاتح نفس الشات | شاشة واردة عنده (فوق القفل) + نغمة واهتزاز |
| 3 | الطرف يقبل | الطرفين «مكالمة نشطة» بمؤقت ماشي |
| 4 | إنهاء من أي طرف | سطر «📞 مكالمة صوتية …» بيظهر في الشاتين بنفس المدة تقريبًا |
| 5 | رفض | عندك «مرفوضة» في السجلين |
| 6 | محدش يرد ٣٠ ثانية | «فائتة» عند الطرفين |
| 7 | وانت في مكالمة، اتصال تاني | «مشغول» تلقائي |
| 8 | اقفل التطبيق وافتحه بعد مكالمة فائتة | الفائتة متسجلة صح |

### مصفوفة M2a-live (لما الصوت يوصل — ٩/١٠ على الأقل لازم يعدّوا)

| # | الاختبار | المعيار |
|---|---|---|
| 1 | WiFi ↔ WiFi | صوت واضح رايح جاي |
| 2 | WiFi ↔ 4G | صوت واضح رايح جاي |
| 3 | 4G ↔ 4G | صوت واضح رايح جاي |
| 4 | NAT صعب (بيانات موبايل) | TURN بيربط والمكالمة بتقوم |
| 5 | رفض إذن المايك | رسالة واضحة، مفيش كراش |
| 6 | كتم المايك | الطرف التاني ميسمعش |
| 7 | زرار السماعة | الصوت بيتحول فعليًا |
| 8 | دوّر التليفون في المكالمة | المكالمة ما تقعش |
| 9 | اقتل التطبيق في مكالمة | الطرف التاني تنتهي عنده «انقطعت» ≤ ٢٥ ثانية |
| 10 | مكالمة ٥ دقائق | مفيش تأخير بيتراكم |

---

## 📝 قالب البلاغ (انسخه زي ما هو)

```
النسخة: 1.xx.x | الجهاز: … | أندرويد: … | الشبكة: …
القسم: (دخان/ورق/خيط/نبض/مزاج/مكالمات)
الخطوة رقم: …
المتوقع: …
اللي حصل: …
[صورة شاشة]
```

## 📸 اللقطات الأربع اللي هتقفل ملف التصميم من v1.71

1. «تم» في فقاعة (فاتح)
2. هيدر شات بعد الدوس على النقطة (آخر ظهور ظاهر)
3. صف محادثة وهو بيتأرشف (نص الطي لو لحقته)
4. الوضع الليلي: فقاعة + نقطة حضور + شريط الكتابة

```

---

## ٨ب — docs/TECH_DEBT.md

`docs/TECH_DEBT.md`

```markdown
# 🧾 الديون التقنية المسجّلة (بصراحة، بتاريخها)

> دين مكتوب هنا = دين مش هيتفاجأ بيه حد بعدين. الترتيب بالأثر.

## 🔴 D1 — توكن المصادقة بلا انتهاء ولا تدوير (منذ التسجيل الأول)

- `auth_token` بيتولّد مرة واحدة على الجهاز (`getOrCreateAuthToken`) وبيعيش للأبد؛ السيرفر بيخزّن هاشّه في `wesal_users.auth_token_hash` وبيقارنه في كل RPC.
- توكن مسروق = وصول دائم (من ضمنه ١٠ توكنات TURN/ساعة — سقف الضرر محدود بسقف Cloudflare المجاني تقريبًا، بس حقيقي).
- `phone_hash` مشتق حتميًا من رقم التليفون: تسريب قاعدة البيانات = هاشات أرقام قابلة لهجوم قاموسي (فضاء الأرقام صغير). الرسائل نفسها مشفّرة E2E فالمحتوى سليم؛ المكشوف ميتاداتا.
- **الإصلاح المقترح (v2)**: انتهاء ٣٠ يوم + تدوير صامت عند كل تسجيل دخول ناجح بـ PIN، وإبطال فوري عند «تسجيل الخروج من كل الأجهزة».

## 🟡 D2 — نبض المكالمات (ping) صفوف في جدول الرسائل

- ~٦ صفوف/دقيقة/طرف أثناء المكالمة، من نوع `call_ping`، و`pg_cron` بيمسح أقدم من ساعة. تحت السيطرة حاليًا.
- **الإصلاح**: نقل الـ heartbeat لـ Supabase Realtime broadcast مع شغل M3 (Foreground Service) — وبعدها النوع ده يتلغي من الجدول.

## 🟡 D3 — إشعارات خيط/مكالمة من جهاز تاني

- الخيوط: مشاركتي معروفة محليًا بس (reinstall = مفيش إشعار خيط). اتفقنا v1 best-effort.
- المكالمات: الوارد محتاج شات مفتوح لحد M3 (FGS + full-screen intent).

## 🟡 D4 — تجميد التحقق البصري

- من v1.71 لحد v1.80: كل الإصدارات متحققة بـ CI (ترجمة + اختبارات وحدة) فقط. التحقق على جهاز حقيقي معلّق عند صاحب الجهاز — البروتوكول في `docs/TESTING.md`.

## 🟢 D5 — أشياء معروفة ومقبولة

- مؤشر جودة المكالمة بيقرأ من stats حقيقية بس في M2a-live (حاليًا «قيد القياس»).
- «الأثر» والتسخين البصري العام ما اتقاسش FPS على جهاز ضعيف لسه (بند في بروتوكول الاختبار).

```