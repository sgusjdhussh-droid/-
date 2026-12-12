package app.ishara

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Camera coordinates are upright, mirrored, and in pixels (not stretched to a square). */
data class Point(val x: Double, val y: Double) {
    fun distance(q: Point): Double {
        val dx = x - q.x
        val dy = y - q.y
        return sqrt(dx * dx + dy * dy)
    }
}

enum class Action {
    LOUDER, QUIETER, APP, HOME, LOCK, BACK, RECENTS, OFF,
    TAP, SCROLL_UP, SCROLL_DOWN, STOP;

    val adjustable get() = when (this) {
        TAP, SCROLL_UP, SCROLL_DOWN, STOP -> false
        else -> true
    }
}

enum class Pose(val default: Action = Action.OFF) {
    UP(Action.LOUDER), DOWN(Action.QUIETER), V(Action.APP), FIST(Action.LOCK),
    PALM(Action.HOME), CALL(Action.BACK),
    POINT, PINCH(Action.TAP), SWIPE_UP(Action.SCROLL_UP), SWIPE_DOWN(Action.SCROLL_DOWN),
    BOTH(Action.STOP), NONE;

    val adjustable get() = default != Action.OFF && default.adjustable
}

/** Bit 0 = thumb, bits 1..4 = index through little finger, regardless of handedness. */
class Hand(val points: List<Point>, val right: Boolean) {
    init { require(points.size == 21) }

    private fun d(i: Int, j: Int) = points[i].distance(points[j])
    private fun straight(a: Int, b: Int, c: Int): Boolean {
        val u = points[a]
        val v = points[b]
        val w = points[c]
        val dot = (v.x - u.x) * (w.x - v.x) + (v.y - u.y) * (w.y - v.y)
        return dot > 0.55 * d(a, b) * d(b, c)
    }

    val size = max(d(0, 9), d(5, 17))
    val gap = d(4, 8) / size
    val fingers: Int
    val pose: Pose

    init {
        var mask = 0
        for (i in 1..4) {
            val knuckle = 1 + i * 4
            val tip = knuckle + 3
            if (straight(knuckle, knuckle + 1, tip) &&
                d(0, tip) > d(0, knuckle + 1) * 1.10 && d(knuckle, tip) > size * .43
            ) mask = mask or (1 shl i)
        }
        // A folded thumb can also point up. Check abduction across the palm first.
        val thumb = straight(2, 3, 4) && d(4, 17) > size * 1.10 &&
            d(4, 9) > size * .62 && d(2, 4) > size * .35
        fingers = if (thumb) mask or 1 else mask
        val dy = points[4].y - points[2].y
        val dx = points[4].x - points[2].x
        val vertical = abs(dy) > max(abs(dx), size * .34)
        pose = when {
            size < 1.0 || !size.isFinite() -> Pose.NONE
            mask == 30 -> Pose.PALM
            mask == 6 -> Pose.V
            mask == 2 && gap > .36 -> Pose.POINT
            mask == 16 && thumb -> Pose.CALL
            mask != 0 -> Pose.NONE
            // A closing pinch can point the thumb vertically too, but isn't a volume command.
            thumb && vertical && gap > .50 && d(0, 8) < size * 1.20 -> if (dy < 0) Pose.UP else Pose.DOWN
            !thumb && d(4, 9) < size * .65 && d(4, 17) < size * 1.06 &&
                (1..4).all { d(0, it * 4 + 4) < size * 1.18 } -> Pose.FIST
            else -> Pose.NONE
        }
    }
}

data class Options(
    val bindings: Map<Pose, Action> = emptyMap(),
    val dwell: Int = 750,
    val pointer: Boolean = true,
    val scroll: Boolean = true
) {
    fun action(pose: Pose) = bindings[pose] ?: pose.default
}

/** An action is a one-frame event. Cursor coordinates are fractions of the display. */
data class Signal(
    val pose: Pose = Pose.NONE,
    val action: Action? = null,
    val progress: Double = 0.0,
    val cursor: Point? = null
)

/** No platform APIs: the APK, unit tests and the browser trainer share the same state machine. */
class GestureEngine(private val options: Options = Options()) {
    private var previousFrame = -1L
    private var previousPalm: Point? = null
    private var candidate = Pose.NONE
    private var since = 0L
    private var origin = Point(0.0, 0.0)
    private var fired: Pose? = null
    private var nextAllowed = 0L
    private var lastPoint = -1L
    private var pointer: Point? = null
    private var pinchStart = -1L
    private var tapped = false

    private fun dropPointer() {
        pointer = null
        lastPoint = -1L
        pinchStart = -1L
        tapped = false
    }

    private fun reset() {
        candidate = Pose.NONE
        previousPalm = null
        fired = null
        dropPointer()
    }

    fun step(hands: List<Hand>, width: Int, height: Int, now: Long): Signal {
        if (now - previousFrame !in 0..350) reset()
        previousFrame = now
        if (width <= 0 || height <= 0 || hands.isEmpty() ||
            hands.any { it.size < minOf(width, height) * .045 }
        ) {
            reset()
            return Signal()
        }
        // Competing hands never race to issue commands. Two open palms are a hands-free stop.
        val single = hands.singleOrNull()
        if (single == null) {
            dropPointer()
            previousPalm = null
            if (hands.size != 2 || hands.any { it.pose != Pose.PALM }) {
                reset()
                return Signal()
            }
            return hold(Pose.BOTH, origin, now)
        }
        val palm = single.points[9].let { Point(it.x / width, it.y / height) }
        if (previousPalm?.let { palm.distance(it) > .32 } == true) reset()
        previousPalm = palm
        if (options.pointer) {
            val motion = pointOrPinch(single, width, height, now)
            if (motion != null) return motion
        }
        return hold(single.pose, palm, now)
    }

    private fun pointOrPinch(hand: Hand, w: Int, h: Int, now: Long): Signal? {
        // Arm only after pointing; a fist/OK sign alone is never a click. Freeze the
        // location as the index bends, and require reopening before another tap.
        val armed = pointer != null && lastPoint >= 0 && now - lastPoint <= 420
        if (armed && hand.gap < (if (pinchStart >= 0) .43 else .26) &&
            hand.points[4].distance(hand.points[0]) > hand.size * .94
        ) {
            if (pinchStart < 0) pinchStart = now
            lastPoint = now
            val progress = ((now - pinchStart) / 100.0).coerceAtMost(1.0)
            val click = !tapped && progress >= 1 && now >= nextAllowed
            if (click) {
                tapped = true
                nextAllowed = now + 550
            }
            return Signal(Pose.PINCH, if (click) Action.TAP else null, progress, pointer)
        }
        if (hand.pose != Pose.POINT) {
            if (armed && (hand.pose == Pose.FIST || hand.pose == Pose.NONE)) {
                return Signal(Pose.POINT, cursor = pointer)
            }
            dropPointer()
            return null
        }
        if (candidate != Pose.POINT) {
            candidate = Pose.POINT
            since = now
        }
        if (hand.gap >= .46) {
            tapped = false
            pinchStart = -1L
        }
        val ready = ((now - since) / 220.0).coerceAtMost(1.0)
        if (ready >= 1) {
            val tip = hand.points[8]
            val x = (.5 + (tip.x / w - .5) * 1.52).coerceIn(0.0, 1.0)
            val y = (.5 + (tip.y / h - .38) * 1.76).coerceIn(0.0, 1.0)
            val old = pointer
            pointer = if (old == null) Point(x, y) else Point(old.x * .48 + x * .52, old.y * .48 + y * .52)
            lastPoint = now
        }
        return Signal(Pose.POINT, progress = ready, cursor = pointer)
    }

    private fun hold(pose: Pose, palm: Point, now: Long): Signal {
        if (pose == Pose.NONE || pose == Pose.POINT) {
            candidate = Pose.NONE
            return Signal(pose)
        }
        if (candidate != pose) {
            candidate = pose
            origin = palm
            since = now
            fired = null
        }
        val elapsed = now - since
        // A swipe consumes this open palm, even if it is mapped to a repeating volume action.
        val latched = fired
        if (latched != null && latched != pose) return Signal(latched, progress = 1.0)
        if (pose == Pose.PALM && options.scroll && latched == null && elapsed in 100..700) {
            val dy = palm.y - origin.y
            if (abs(dy) >= .135 && abs(dy) > abs(palm.x - origin.x) * 1.35) {
                val swipe = if (dy < 0) Pose.SWIPE_UP else Pose.SWIPE_DOWN
                fired = swipe
                if (now < nextAllowed) return Signal(swipe)
                nextAllowed = now + 600
                return Signal(swipe, swipe.default, 1.0)
            }
        }
        val action = options.action(pose)
        val volume = action == Action.LOUDER || action == Action.QUIETER
        val duration = when {
            action == Action.LOCK -> 2000
            action == Action.STOP -> 1600
            pose == Pose.PALM && options.scroll -> max(850, options.dwell)
            volume -> options.dwell * 2 / 3
            else -> options.dwell
        }
        val progress = (elapsed.toDouble() / duration).coerceIn(0.0, 1.0)
        if (progress >= 1 && now >= nextAllowed && (fired == null || volume) && action != Action.OFF) {
            fired = pose
            nextAllowed = now + if (volume) 450 else 650
            return Signal(pose, action, progress)
        }
        return Signal(pose, progress = progress)
    }
}
