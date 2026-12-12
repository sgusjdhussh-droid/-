package app.ishara

import kotlin.math.abs

internal enum class MediaCommand { VOLUME_UP, VOLUME_DOWN, PLAY, PAUSE, FAST_FORWARD, REWIND, STOP }

/**
 * Explicitly enabled, fresh whole-hand commands. Points are already selfie-mirrored.
 * Tuned for very short reactions: a flick of the whole hand fires immediately,
 * holds for play/pause are short, and cooldowns only block accidental repeats.
 */
internal class MediaGate(level: Int = 3, private var commands: CommandMap = CommandMap.default()) {
    var enabled = false
        private set
    var tuning = Tuning.of(level)
        private set
    private var lastFrame = -1L
    private var kind = Kind.NONE
    private var kindSince = 0L
    private var fired = false
    private var palmBlocked = false
    private var anchor = Point(0.0, 0.0)
    private var anchorAt = 0L
    private var previous = Point(0.0, 0.0)
    private var previousAt = 0L
    private var still = Point(0.0, 0.0)
    private var stillSince = 0L
    private var cooldownUntil = 0L
    private var lastSwipeAt = -1L
    private var lastSwipe: Gesture = Gesture.PALM_UP
    private var volumeArmed = true
    private var volumeDir = MediaCommand.VOLUME_UP
    private var volumeAnchorY = 0.0
    private var volumeFiredAt = 0L
    private enum class Kind { NONE, OPEN, CLOSED, BOTH }

    fun commandsFor(gesture: Gesture): MediaCommand = commands.command(gesture)
    /** New gesture-to-command assignments; timers reset so nothing half-done fires with the new map. */
    fun map(map: CommandMap) {
        commands = map
        reset()
    }
    /** Applies a new sensitivity level. Any change resets the timers so no half gesture fires. */
    fun tune(level: Int) {
        val next = Tuning.of(level)
        if (next == tuning) return
        tuning = next
        reset()
    }
    fun enable(value: Boolean) { enabled = value; reset() }
    private fun reset() {
        lastFrame = -1L; kind = Kind.NONE; kindSince = 0; fired = false; palmBlocked = false
        anchor = Point(0.0, 0.0); anchorAt = 0; previous = anchor; previousAt = 0
        still = anchor; stillSince = 0; cooldownUntil = 0; lastSwipeAt = -1
        volumeArmed = true; volumeAnchorY = 0.0; volumeFiredAt = 0
    }
    fun read(hands: List<Hand>, width: Int, height: Int, frameAt: Long, deliveredAt: Long): Gesture? {
        if (!enabled) return null
        if (deliveredAt - frameAt !in 0..500 || width <= 0 || height <= 0 ||
            (lastFrame >= 0 && frameAt - lastFrame !in 0..600)) { reset(); return null }
        lastFrame = frameAt
        val minSize = minOf(width, height) * .04
        if (hands.isEmpty() || hands.any { it.size < minSize || !it.size.isFinite() }) { reset(); return null }
        val bothOpen = hands.size == 2 && hands.all { it.fingers and 30 == 30 }
        if (bothOpen) {
            if (kind != Kind.BOTH) { kind = Kind.BOTH; kindSince = frameAt; fired = false }
            if (!fired && frameAt - kindSince >= tuning.bothHoldMs) { fired = true; return Gesture.TWO_PALMS }
            return null
        }
        if (hands.size != 1) { reset(); return null }
        val hand = hands.single()
        val open = hand.fingers and 30 == 30
        val closed = hand.fingers and 30 == 0
        val center = Point((hand.points[0].x + hand.points[9].x) / (2.0 * width),
                           (hand.points[0].y + hand.points[9].y) / (2.0 * height))
        if (!center.x.isFinite() || !center.y.isFinite() || center.x !in 0.0..1.0 || center.y !in 0.0..1.0) { reset(); return null }
        if (closed) {
            previous = center; previousAt = frameAt
            if (kind != Kind.CLOSED) { kind = Kind.CLOSED; kindSince = frameAt; fired = false; palmBlocked = false }
            if (!fired && frameAt - kindSince >= tuning.holdPauseMs && frameAt >= cooldownUntil) {
                fired = true; cooldownUntil = frameAt + tuning.cooldownMs; return Gesture.FIST
            }
            return null
        }
        if (!open) { kind = Kind.NONE; fired = false; palmBlocked = false; previous = anchor; previousAt = 0; return null }
        if (kind != Kind.OPEN) {
            kind = Kind.OPEN; kindSince = frameAt; fired = false; palmBlocked = false
            anchor = center; anchorAt = frameAt; still = center; stillSince = frameAt
            previous = center; previousAt = frameAt
            return null
        }
        if (!volumeArmed) {
            // Volume streaming only makes sense while the palm swipe is still bound to volume.
            val streams = volumeDir == commands.command(Gesture.PALM_UP) || volumeDir == commands.command(Gesture.PALM_DOWN)
            val up = volumeDir == commands.command(Gesture.PALM_UP)
            val beyond = if (up) center.y <= volumeAnchorY - tuning.swipe * .5
                         else center.y >= volumeAnchorY + tuning.swipe * .5
            if (!beyond || !streams) {
                // Pulling the hand back is not a swipe: re-arm quietly and wait for a fresh move.
                volumeArmed = true
                anchor = center; anchorAt = frameAt; previous = center; previousAt = frameAt
                still = center; stillSince = frameAt
                return null
            } else if (frameAt - volumeFiredAt >= tuning.repeatMs && streams) {
                volumeFiredAt = frameAt
                previous = center; previousAt = frameAt
                anchor = center; anchorAt = frameAt
                palmBlocked = true
                return if (up) Gesture.PALM_UP else Gesture.PALM_DOWN
            } else {
                previous = center; previousAt = frameAt
                return null
            }
        }
        if (frameAt < cooldownUntil) {
            previous = center; previousAt = frameAt
            anchor = center; anchorAt = frameAt
            return null
        }
        val dx = center.x - anchor.x
        val dy = center.y - anchor.y
        // Fast pass first: a quick flick between two close frames fires without waiting for the anchor.
        val flickAt = if (previousAt < frameAt) frameAt - previousAt else 0L
        val flickX = center.x - previous.x
        val flickY = center.y - previous.y
        if (flickAt in 40..180 && maxOf(abs(flickX), abs(flickY)) >= tuning.flick) {
            val flick = direction(flickX, flickY)
            if (flick != null && !(flick == lastSwipe && lastSwipeAt >= 0 && frameAt - lastSwipeAt < tuning.cooldownMs)) {
                return swipe(flick, center, frameAt, anchor.y)
            }
        }
        if (center.distance(still) > .03) { still = center; stillSince = frameAt }
        if (frameAt - anchorAt > 700) { anchor = center; anchorAt = frameAt }
        if (frameAt - anchorAt >= tuning.minGapMs && maxOf(abs(dx), abs(dy)) >= tuning.swipe) {
            val through = direction(dx, dy)
            if (through != null) return swipe(through, center, frameAt, anchor.y)
        }
        // After a swipe, don't accidentally play while the hand settles. Reopen after a fist/release.
        if (!palmBlocked && frameAt - stillSince >= tuning.holdPlayMs) {
            palmBlocked = true; cooldownUntil = frameAt + tuning.cooldownMs; return Gesture.PALM_HOLD
        }
        previous = center; previousAt = frameAt
        return null
    }
    private fun direction(dx: Double, dy: Double): Gesture? = when {
        abs(dx) > abs(dy) * 1.15 -> if (dx > 0) Gesture.PALM_RIGHT else Gesture.PALM_LEFT
        abs(dy) > abs(dx) * 1.15 -> if (dy < 0) Gesture.PALM_UP else Gesture.PALM_DOWN
        else -> null
    }
    private fun swipe(gesture: Gesture, center: Point, frameAt: Long, neutralY: Double): Gesture {
        anchor = center; anchorAt = frameAt; previous = center; previousAt = frameAt
        palmBlocked = true; lastSwipe = gesture; lastSwipeAt = frameAt
        cooldownUntil = frameAt + tuning.cooldownMs
        val command = commands.command(gesture)
        if (command == MediaCommand.VOLUME_UP || command == MediaCommand.VOLUME_DOWN) {
            volumeArmed = false; volumeDir = command; volumeAnchorY = neutralY; volumeFiredAt = frameAt
            cooldownUntil = frameAt + tuning.repeatMs
        }
        return gesture
    }
}
