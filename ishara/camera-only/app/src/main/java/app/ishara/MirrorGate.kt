package app.ishara

import kotlin.math.abs

/** What a continuous (mirror) session should do with this frame. */
internal data class MirrorOut(
    /** Absolute level the open palm points at (0..1), or null when the palm is not steering. */
    val volume: Double?,
    /** Where the grabbed timeline should jump to while a fist drags, or null. */
    val seekMs: Long?,
    /** True on the frame the fist is released, so playback resumes by itself. */
    val playOnRelease: Boolean
)

/**
 * Continuous control, like dragging a slider with the hand: an open palm puts the volume where
 * the hand is (it follows the hand, no swipe), a fist grabs the timeline and drags it, and
 * letting go of the fist resumes playback. Pure Kotlin with frame timestamps, so the feel
 * can be unit tested.
 */
internal class MirrorGate(
    private val level: Int = 3,
    /** Hand positions (0 = top, 1 = bottom) that map to 100% and 0% volume. */
    private val volumeHigh: Double = 0.30,
    private val volumeLow: Double = 0.70
) {
    var enabled = false
        private set
    private val tuning = Tuning.of(level)
    private var lastFrame = -1L
    private var anchorY = 0.0
    private var lastVolume = -1.0
    private var fistSince = -1L
    private var wasGrabbing = false
    private var dragging = false
    private var lastSeekAt = -1L
    var grabbing = false
        private set
    var volume: Double? = null
        private set
    var scrubFraction: Double? = null
        private set

    fun enable(value: Boolean) {
        enabled = value
        clear()
    }

    fun clear() {
        lastFrame = -1L; anchorY = 0.0; lastVolume = -1.0; fistSince = -1L
        wasGrabbing = false; dragging = false; lastSeekAt = -1L
        grabbing = false; volume = null; scrubFraction = null
    }

    /** Where a hand at [y] (0 at the top of the frame) points on the volume scale. */
    fun volumeFor(y: Double): Double {
        val span = volumeLow - volumeHigh
        if (abs(span) < 0.01) return 0.5
        return ((volumeLow - y) / span).coerceIn(0.0, 1.0)
    }

    /**
     * @param positionMs player position now, -1 when unknown.
     * @param durationMs player duration, 0 when unknown.
     */
    fun update(
        hands: List<Hand>,
        width: Int,
        height: Int,
        frameAt: Long,
        deliveredAt: Long,
        positionMs: Long,
        durationMs: Long
    ): MirrorOut {
        if (!enabled) return MirrorOut(null, null, false)
        if (deliveredAt - frameAt !in 0..500 || width <= 0 || height <= 0 ||
            (lastFrame >= 0 && frameAt - lastFrame !in 0..700)) { clear(); return MirrorOut(null, null, false) }
        lastFrame = frameAt
        val single = hands.singleOrNull()
        val minSize = minOf(width, height) * .04
        if (single == null || single.size < minSize || !single.size.isFinite()) { clear(); return MirrorOut(null, null, false) }
        val y = (single.points[0].y + single.points[9].y) / (2.0 * height)
        if (!y.isFinite() || y !in 0.0..1.0) { clear(); return MirrorOut(null, null, false) }
        val open = single.fingers and 30 == 30
        val fist = single.fingers and 30 == 0
        if (fist) {
            volume = null
            grabbing = true
            if (fistSince < 0) { fistSince = frameAt; anchorY = y }
            if (!dragging && abs(y - anchorY) > .012) {
                // Deliberate movement inside the fist starts the drag; tiny jitter does not.
                if (frameAt - fistSince >= 120) dragging = true
            }
            if (dragging && durationMs > 0 && frameAt - lastSeekAt >= 90) {
                lastSeekAt = frameAt
                val base = if (positionMs >= 0) positionMs else 0L
                val jump = -((y - anchorY) * tuning.seekScreenMsPerHeight)
                val target = (base + jump).toLong().coerceIn(0L, durationMs)
                scrubFraction = (target / durationMs.toDouble()).coerceIn(0.0, 1.0)
                wasGrabbing = true
                return MirrorOut(null, target, false)
            }
            wasGrabbing = true
            return MirrorOut(null, null, false)
        }
        val released = wasGrabbing
        wasGrabbing = false
        grabbing = false
        fistSince = -1
        dragging = false
        scrubFraction = null
        if (open) {
            val target = volumeFor(y)
            volume = target
            // One volume step only when the palm has really moved: no hunting, no jumps.
            if (lastVolume >= 0 && abs(target - lastVolume) < .015) return MirrorOut(null, null, released)
            lastVolume = target
            return MirrorOut(target, null, released)
        }
        volume = null
        return MirrorOut(null, null, released)
    }
}
