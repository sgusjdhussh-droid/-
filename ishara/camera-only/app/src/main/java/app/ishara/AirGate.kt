package app.ishara

import kotlin.math.abs
import kotlin.math.sqrt

/** What the air cursor should do on this frame. */
internal enum class AirEvent { NONE, CLICK, LONG_PRESS, DRAG }

internal data class AirOut(val x: Double, val y: Double, val event: AirEvent)

/**
 * Maps a hand in front of the camera to a cursor on the phone screen:
 * the wrist position moves the pointer, pinching thumb and index clicks, holding the pinch
 * long-presses, and moving while pinched drags. Pure Kotlin with caller-supplied timestamps.
 */
internal class AirGate(private val level: Int = 3, private val longPressMs: Long = 650) {
    var enabled = false
        private set
    private val tuning = Tuning.of(level)
    private var lastFrame = -1L
    private var smoothX = 0.5
    private var smoothY = 0.5
    private var hasCursor = false
    private var pinchedSince = -1L
    private var wasPinched = false
    private var longFired = false
    private var pinchStartX = 0.0
    private var pinchStartY = 0.0
    private var lastX = 0.5
    private var lastY = 0.5
    /** Deadband so a shaky hand does not make the cursor wander. */
    private val deadband = 0.004
    private val smoothing = 0.42
    private val dragDistance = 0.02
    private val longPressMove = 0.02

    fun enable(value: Boolean) {
        enabled = value
        reset()
    }

    fun reset() {
        lastFrame = -1L; hasCursor = false; pinchedSince = -1L; wasPinched = false
        longFired = false; smoothX = 0.5; smoothY = 0.5; lastX = 0.5; lastY = 0.5
    }

    fun isPinching(hand: Hand): Boolean {
        val span = maxOf(hand.size, 1.0)
        return hand.points[4].distance(hand.points[8]) / span < 0.45
    }

    /** The visible hand area is smaller than the frame; stretch it so the whole screen is reachable. */
    fun toScreen(v: Double): Double = ((v - 0.18) / 0.64).coerceIn(0.0, 1.0)

    fun update(hand: Hand?, width: Int, height: Int, frameAt: Long, deliveredAt: Long): AirOut? {
        if (!enabled) return null
        if (deliveredAt - frameAt !in 0..500 || width <= 0 || height <= 0) { reset(); return null }
        if (lastFrame >= 0 && frameAt - lastFrame !in 0..700) reset()
        lastFrame = frameAt
        if (hand == null || !hand.size.isFinite() || hand.size < minOf(width, height) * .03) {
            if (wasPinched) { wasPinched = false; pinchedSince = -1 }
            return AirOut(lastX, lastY, AirEvent.NONE)
        }
        val rawX = toScreen((hand.points[0].x + hand.points[9].x) / (2.0 * width))
        val rawY = toScreen((hand.points[0].y + hand.points[9].y) / (2.0 * height))
        if (!hasCursor) { smoothX = rawX; smoothY = rawY; hasCursor = true }
        smoothX += (rawX - smoothX) * smoothing
        smoothY += (rawY - smoothY) * smoothing
        if (abs(smoothX - lastX) > deadband) lastX = smoothX
        if (abs(smoothY - lastY) > deadband) lastY = smoothY
        val pinched = isPinching(hand)
        var event = AirEvent.NONE
        if (pinched && !wasPinched) {
            pinchedSince = frameAt
            longFired = false
            pinchStartX = lastX
            pinchStartY = lastY
        } else if (pinched && wasPinched) {
            val moved = sqrt(sq(lastX - pinchStartX) + sq(lastY - pinchStartY))
            if (moved > dragDistance) event = AirEvent.DRAG
            else if (!longFired && pinchedSince >= 0 && frameAt - pinchedSince >= longPressMs) {
                longFired = true
                event = AirEvent.LONG_PRESS
            }
        } else if (!pinched && wasPinched) {
            val moved = sqrt(sq(lastX - pinchStartX) + sq(lastY - pinchStartY))
            if (!longFired && moved <= dragDistance) event = AirEvent.CLICK
            pinchedSince = -1
        }
        wasPinched = pinched
        // A very still hand should not drift the cursor across the screen.
        if (event == AirEvent.NONE && abs(rawX - smoothX) < deadband && abs(rawY - smoothY) < deadband) {
            smoothX = lastX; smoothY = lastY
        }
        return AirOut(lastX, lastY, event)
    }

    private fun sq(v: Double) = v * v
}
