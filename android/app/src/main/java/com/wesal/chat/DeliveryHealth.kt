package com.wesal.chat

/**
 * What the delivery layer is really doing — in numbers, on this device.
 *
 * Since v1.105 the app gets a Realtime push ("something new happened in
 * this room") and still keeps the old polling loop as a safety net. That
 * is a good thing, but it is also invisible: the user cannot tell whether
 * the fast path is alive or whether they are silently back on the slow
 * one. This class records the truth so the app can say it out loud:
 *
 *  * the state of the Realtime socket (connected / connecting / off),
 *  * how many instant pings arrived in the last ten minutes,
 *  * how many polling sync cycles ran in the same window.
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
        val lastPingAtMs: Long
    )

    private val lock = Any()
    private var state: State = State.CONNECTING
    private var sinceMs: Long = System.currentTimeMillis()
    private var lastPingAtMs: Long = 0L
    private val pings = ArrayDeque<Long>()
    private val syncs = ArrayDeque<Long>()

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
            pings.addLast(now)
            trim(now)
        }
    }

    /** A polling sync cycle ran (the safety net worked). */
    fun recordSync() {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            syncs.addLast(now)
            trim(now)
        }
    }

    fun snapshot(): Snapshot {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            trim(now)
            return Snapshot(state, sinceMs, pings.size, syncs.size, lastPingAtMs)
        }
    }

    /**
     * A short, honest line for the settings sheet. It states the truth
     * (including when the fast path is off) instead of claiming that
     * everything is perfect.
     */
    fun summary(nowMs: Long = System.currentTimeMillis()): String {
        val s = snapshot()
        val head = when (s.state) {
            State.CONNECTED -> "التوصيل الفوري: شغّال ⚡"
            State.CONNECTING -> "التوصيل الفوري: جاري الاتصال…"
            State.OFF -> "التوصيل الفوري: متوقّف ⛔ — بنستعمل المزامنة الاعتيادية"
        }
        val since = minutesSince(s.sinceMs, nowMs)
        val sinceText = if (since <= 0) "" else " (منذ $since د)"
        return "$head$sinceText\nآخر ١٠ دقايق: ${s.pings} إشارة فورية • ${s.syncs} دورة مزامنة"
    }

    /** "منذ ٥ د" style duration, rounded down to whole minutes. */
    fun minutesSince(atMs: Long, nowMs: Long = System.currentTimeMillis()): Int {
        val diff = nowMs - atMs
        if (diff <= 0) return 0
        return (diff / 60_000L).toInt()
    }

    /** True when the fast path has been down for a while (so we warn). */
    fun isDegraded(nowMs: Long = System.currentTimeMillis(), graceMs: Long = 30_000L): Boolean {
        val s = snapshot()
        return s.state != State.CONNECTED && (nowMs - s.sinceMs) >= graceMs
    }

    private fun trim(now: Long) {
        val cutoff = now - WINDOW_MS
        while (pings.isNotEmpty() && pings.first() < cutoff) pings.removeFirst()
        while (syncs.isNotEmpty() && syncs.first() < cutoff) syncs.removeFirst()
    }
}
