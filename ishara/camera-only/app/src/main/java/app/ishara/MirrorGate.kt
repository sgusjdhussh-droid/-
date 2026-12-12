package app.ishara

import kotlin.math.abs

/** What a continuous (mirror) session should do with this frame. */
internal data class MirrorOut(
    /** Absolute level the open palm points at (0..1), or null when the palm is not steering. */
    val volume: Double?,
    /** Where the grabbed timeline should jump to while a fist drags, or null. */
    val seekMs: Long?,
    /** True on the frame the fist is released, so playback resumes by itself. */
    val playOnRelease: Boolean,
    /** 0..1 timeline position while a fist is grabbing, so the phone can draw the same bar as the hand. */
    val bar: Double? = null
)

/** Which axis of the hand drives the timeline. */
internal enum class SeekAxis { VERTICAL, HORIZONTAL }

/**
 * Continuous control, like holding the phone's own progress bar:
 * an open palm puts the volume where the hand is, a fist puts the timeline exactly where the
 * hand is (right = later, up = later), the bar keeps following the hand while the fist moves,
 * and letting go resumes playback. Pure Kotlin so the feel can be unit tested.
 */
internal class MirrorGate(
    private val level: Int = 3,
    /** Hand positions (0 = top, 1 = bottom) that map to 100% and 0% volume. */
    private val volumeHigh: Double = 0.30,
    private val volumeLow: Double = 0.70,
    /** Frame positions that map to the timeline start and end. */
    private val seekMin: Double = 0.15,
    private val seekMax: Double = 0.85,
    var axis: SeekAxis = SeekAxis.VERTICAL
) {
    var enabled = false
        private set
    private val tuning = Tuning.of(level)
    private var lastFrame = -1L
    private var lastVolume = -1.0
    private var wasGrabbing = false
    private var grabbingAt = -1L
    private var lastSeekAt = -1L
    var grabbing = false
        private set
    var volume: Double? = null
        private set
    var bar: Double? = null
        private set

    fun enable(value: Boolean) {
        enabled = value
        clear()
    }

    fun clear() {
        lastFrame = -1L; lastVolume = -1.0; wasGrabbing = false; grabbingAt = -1L
        lastSeekAt = -1L; grabbing = false; volume = null; bar = null
    }

    /** Where a hand at [y] (0 at the top of the frame) points on the volume scale. */
    fun volumeFor(y: Double): Double {
        val span = volumeLow - volumeHigh
        if (abs(span) < 0.01) return 0.5
        return ((volumeLow - y) / span).coerceIn(0.0, 1.0)
    }

    /** Where a hand position along the seek axis points on the timeline (0 = start). */
    fun fractionFor(v: Double): Double {
        val span = seekMax - seekMin
        if (abs(span) < 0.01) return 0.5
        val f = (v - seekMin) / span
        // Forward is up on the vertical axis and right on the horizontal one.
        return if (axis == SeekAxis.VERTICAL) (1.0 - f).coerceIn(0.0, 1.0) else f.coerceIn(0.0, 1.0)
    }

    fun update(
        hands: List<Hand>,
        width: Int,
        height: Int,
        frameAt: Long,
        deliveredAt: Long,
        durationMs: Long
    ): MirrorOut {
        if (!enabled) return MirrorOut(null, null, false)
        if (deliveredAt - frameAt !in 0..500 || width <= 0 || height <= 0 ||
            (lastFrame >= 0 && frameAt - lastFrame !in 0..700)) { clear(); return MirrorOut(null, null, false) }
        lastFrame = frameAt
        val single = hands.singleOrNull()
        val minSize = minOf(width, height) * .04
        if (single == null || single.size < minSize || !single.size.isFinite()) { clear(); return MirrorOut(null, null, false) }
        val x = (single.points[0].x + single.points[9].x) / (2.0 * width)
        val y = (single.points[0].y + single.points[9].y) / (2.0 * height)
        if (!x.isFinite() || !y.isFinite() || x !in 0.0..1.0 || y !in 0.0..1.0) { clear(); return MirrorOut(null, null, false) }
        val along = if (axis == SeekAxis.VERTICAL) y else x
        val open = single.fingers and 30 == 30
        val fist = single.fingers and 30 == 0
        if (fist) {
            volume = null
            grabbing = true
            if (grabbingAt < 0) grabbingAt = frameAt
            // A very short grab must not move the bar; after that the bar is exactly under the hand.
            if (durationMs > 0 && frameAt - grabbingAt >= 120 && frameAt - lastSeekAt >= 70) {
                lastSeekAt = frameAt
                val target = (fractionFor(along) * durationMs).toLong().coerceIn(0L, durationMs)
                bar = (target / durationMs.toDouble()).coerceIn(0.0, 1.0)
                wasGrabbing = true
                return MirrorOut(null, target, false, bar)
            }
            wasGrabbing = true
            bar = if (durationMs > 0) fractionFor(along) else null
            return MirrorOut(null, null, false, bar)
        }
        val released = wasGrabbing
        wasGrabbing = false
        grabbing = false
        grabbingAt = -1
        bar = null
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
