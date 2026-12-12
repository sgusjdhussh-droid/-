package app.ishara

/**
 * Turns a relative seek request into a concrete jump, remembering how many jumps
 * already happened in one burst so repeated swipes get bigger (10s, 20s, 30s...).
 * No Android API here; the service does the actual player call.
 */
internal class SeekStep(
    private val startMs: Long = 10_000,
    private val stepMs: Long = 10_000,
    private val maxMs: Long = 120_000
) {
    private var direction = 0
    private var jumps = 0
    private var lastAt = -1L
    val burstMs: Long = 2500

    /** Reset when the hand changes direction, the burst ends, or arming changes. */
    fun reset() {
        direction = 0; jumps = 0; lastAt = -1L
    }

    fun inBurst(now: Long): Boolean = lastAt >= 0 && now - lastAt <= burstMs

    /** How far to jump for a swipe now: negative means backwards. [forward] is the swipe direction. */
    fun next(forward: Boolean, now: Long): Long {
        if (lastAt < 0 || now - lastAt > burstMs || (forward && direction < 0) || (!forward && direction > 0)) jumps = 0
        direction = if (forward) 1 else -1
        lastAt = now
        jumps += 1
        val amount = (startMs + stepMs * (jumps - 1)).coerceAtMost(maxMs)
        return if (forward) amount else -amount
    }
}
