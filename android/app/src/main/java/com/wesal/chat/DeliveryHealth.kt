package com.wesal.chat

/**
 * What the delivery layer is really doing — in numbers, on this device.
 *
 * Since v1.105 the app gets a Realtime signal ("something new happened in
 * this room"), and since v1.121 that signal is the ONLY thing that wakes
 * the app: the permanent polling service is gone. That is a good thing,
 * but it is also invisible: the user cannot tell whether the event path
 * is alive or whether they are silently back on the slow safety net.
 * This class records the truth so the app can say it out loud:
 *
 *  * the state of the Realtime socket (connected / connecting / off),
 *  * how many instant pings arrived in the last ten minutes,
 *  * how many instant typing events arrived in the same window,
 *  * how many delivery passes ran in the same window,
 *  * how many times the phone had to be woken up from the outside.
 *
 * Everything is kept in memory only — it is a diagnostic, not a record,
 * and it must never keep anything on disk.
 *
 * The class is deliberately free of Android APIs so it can be exercised by
 * a JVM test in CI.
 */
object DeliveryHealth {

    enum class State { CONNECTED, CONNECTING, OFF }

    /** The window the counters cover. */
    private const val WINDOW_MS = 10 * 60 * 1000L

    data class Snapshot(
        val state: State,
        val sinceMs: Long,
        val pings: Int,
        val syncs: Int,
        val typingEvents: Int,
        val readEvents: Int,
        val lastPingAtMs: Long,
        val lastHeartbeatAtMs: Long,
        /** When the server sent us ANY frame the last time. */
        val lastFrameAtMs: Long = 0L
    )

    private val lock = Any()
    private var state: State = State.CONNECTING
    private var sinceMs: Long = System.currentTimeMillis()
    private var lastPingAtMs: Long = 0L
    private var lastHeartbeatAtMs: Long = 0L
    private var lastFrameAtMs: Long = 0L
    private val pings = ArrayList<Long>()
    private val syncs = ArrayList<Long>()
    private val typingEvents = ArrayList<Long>()
    private val readEvents = ArrayList<Long>()

    /** Records a change of the Realtime socket state. */
    fun onState(next: State) {
        synchronized(lock) {
            if (state == next) return
            state = next
            sinceMs = System.currentTimeMillis()
        }
    }

    /** An instant ping arrived (the fast path worked). */
    fun recordPing() {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            lastPingAtMs = now
            pings.add(now)
            trim(now)
        }
    }

    /**
     * An instant typing event arrived.
     *
     * It is counted on its own: a typing event says nothing about
     * messages, so mixing it into the ping counter would make the
     * numbers lie about how much the fast path saved.
     */
    fun recordTypingEvent() {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            typingEvents.add(now)
            trim(now)
        }
    }

    /** A read receipt arrived (the other side read something). */
    fun recordReadEvent() {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            readEvents.add(now)
            trim(now)
        }
    }

    /**
     * The server answered our Phoenix heartbeat. This is the honest
     * liveness proof: unlike a message ping it happens every 25 seconds
     * whether or not anybody wrote anything, so it proves the fast path
     * is really alive (and not just "connected but delivering nothing").
     */
    fun onHeartbeat() {
        synchronized(lock) {
            lastHeartbeatAtMs = System.currentTimeMillis()
            lastFrameAtMs = lastHeartbeatAtMs
        }
    }

    /**
     * The server sent us ANY frame.
     *
     * The heartbeat is the best proof, but it is not the only one: a
     * join answer, a message ping or a typing event prove the same
     * thing — the socket is open and the server is talking to us.
     *
     * Without this fallback the app threw away a working fast path
     * whenever the heartbeat answer did not arrive in the shape it
     * expected, and the user was told "التوصيل الفوري مش متاح" while
     * the messages were arriving in less than a second.
     */
    fun onFrame() {
        synchronized(lock) { lastFrameAtMs = System.currentTimeMillis() }
    }

    /** A delivery pass ran (the event, the safety net, or the push). */
    fun recordSync() {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            syncs.add(now)
            trim(now)
        }
    }

    fun snapshot(): Snapshot {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            trim(now)
            return Snapshot(
                state, sinceMs, pings.size, syncs.size, typingEvents.size,
                readEvents.size, lastPingAtMs, lastHeartbeatAtMs, lastFrameAtMs
            )
        }
    }

    /**
     * A short, honest line for the settings sheet. It states the truth
     * (including when the fast path is off) instead of claiming that
     * everything is perfect.
     */
    fun summary(nowMs: Long = System.currentTimeMillis()): String {
        val s = snapshot()
        val head = when {
            s.state == State.CONNECTED && !isFastPathAlive(nowMs) ->
                "التوصيل الفوري: متصل بس لسه بيتحقّق من السيرفر ⏳"
            s.state == State.CONNECTED -> "التوصيل الفوري: شغّال ⚡"
            s.state == State.CONNECTING -> "التوصيل الفوري: جاري الاتصال…"
            else -> "التوصيل الفوري: متوقّف ⛔ — بنستعمل المزامنة الاعتيادية"
        }
        val since = minutesSince(s.sinceMs, nowMs)
        val sinceText = if (since <= 0) "" else " (منذ $since د)"
        return "$head$sinceText\nآخر ١٠ دقايق: ${s.pings} إشارة فورية • ${s.typingEvents} إشارة كتابة • ${s.readEvents} إشارة قراءة • ${s.syncs} توصيل"
    }

    /** "منذ ٥ د" style duration, rounded down to whole minutes. */
    fun minutesSince(atMs: Long, nowMs: Long = System.currentTimeMillis()): Int {
        val diff = nowMs - atMs
        if (diff <= 0) return 0
        return (diff / 60_000L).toInt()
    }

    /**
     * True when the fast path is proven alive: the socket is open AND the
     * server answered our heartbeat recently.
     *
     * The heartbeat is the proof that matters — a connected socket that
     * never answers would be a silent failure, and relaxing the polling
     * on that basis would delay messages without any warning.
     */
    fun isFastPathAlive(nowMs: Long = System.currentTimeMillis(), graceMs: Long = 75_000L): Boolean {
        val s = snapshot()
        if (s.state != State.CONNECTED) return false
        // The heartbeat answer is the best proof.
        if (s.lastHeartbeatAtMs > 0L) {
            return (nowMs - s.lastHeartbeatAtMs) < graceMs
        }
        // No heartbeat yet — but ANY frame from the server proves the
        // socket is open and the server is talking to us.
        if (s.lastFrameAtMs > 0L) {
            return (nowMs - s.lastFrameAtMs) < graceMs
        }
        // Right after connecting we have not heard from the server at
        // all yet, so the socket state alone is enough for a short
        // while.
        return (nowMs - s.sinceMs) < 60_000L
    }

    /** True when the fast path has been down for a while (so we warn). */
    fun isDegraded(nowMs: Long = System.currentTimeMillis(), graceMs: Long = 30_000L): Boolean {
        val s = snapshot()
        return s.state != State.CONNECTED && (nowMs - s.sinceMs) >= graceMs
    }

    private fun trim(now: Long) {
        val cutoff = now - WINDOW_MS
        while (pings.isNotEmpty() && pings[0] < cutoff) pings.removeAt(0)
        while (syncs.isNotEmpty() && syncs[0] < cutoff) syncs.removeAt(0)
        while (typingEvents.isNotEmpty() && typingEvents[0] < cutoff) typingEvents.removeAt(0)
        while (readEvents.isNotEmpty() && readEvents[0] < cutoff) readEvents.removeAt(0)
    }
}
