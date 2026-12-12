package app.ishara

import org.junit.Assert.*
import org.junit.Test

class MotionTest {
    private fun hand(dx: Double = 0.0, dy: Double = 0.0, scale: Double = 1.0): Hand {
        val p = MutableList(21) { Point(200.0, 300.0) }
        p[1] = Point(160.0, 270.0); p[2] = Point(128.0, 232.0); p[3] = Point(120.0, 190.0); p[4] = Point(110.0, 150.0)
        for (i in 1..4) {
            val b = i * 4 + 1; val x = 200.0 + (i - 2) * 23
            p[b] = Point(x, 200.0); p[b + 1] = Point(x, 154.0); p[b + 2] = Point(x, 126.0); p[b + 3] = Point(x, 96.0)
        }
        val pivot = p[9]
        return Hand(p.map { Point(pivot.x + (it.x - pivot.x) * scale + dx, pivot.y + (it.y - pivot.y) * scale + dy) }, true)
    }
    private fun shapes(dy: Double, steps: Int = 12) = (0 until steps).map { Motion.normalize(hand(dy = dy * it / (steps - 1)))!! }

    @Test fun normalizeIgnoresScaleButKeepsPosition() {
        val a = Motion.normalize(hand())!!
        // Same hand seen from further away: shape must match after normalisation.
        val base = hand()
        val near = Hand(base.points.map { Point(base.points[9].x + (it.x - base.points[9].x) * 0.5, base.points[9].y + (it.y - base.points[9].y) * 0.5) }, true)
        val b = Motion.normalize(near)!!
        assertTrue(Motion.distance(listOf(a), listOf(b)) < 0.06)
        // Position in the frame does not matter: only the path does.
        val moved = Motion.normalize(hand(dx = 300.0))!!
        assertTrue(Motion.distance(listOf(a), listOf(moved)) < 0.06)
    }

    @Test fun sameMovementIsCloserThanADifferentOne() {
        val up = shapes(-300.0)
        val sameUp = shapes(-280.0)
        val sideways = (0 until 12).map { Motion.normalize(hand(dx = 400.0 * it / 11))!! }
        assertTrue(Motion.bestDistance(up, sameUp) < 0.16)
        assertTrue(Motion.bestDistance(up, sideways) > Motion.bestDistance(up, sameUp))
    }

    @Test fun mirroredMovementStillMatches() {
        val right = (0 until 12).map { Motion.normalize(hand(dx = 300.0 * it / 11))!! }
        val left = Motion.mirror(right)
        assertTrue(Motion.bestDistance(right, left) < 0.06)
    }

    @Test fun recorderRejectsStillHandAndKeepsRealMovement() {
        val still = MotionRecorder(MediaCommand.VOLUME_UP, 0)
        var t = 0L
        while (!still.done && t < 4000) { still.offer(hand(), t); t += 50 }
        still.timeout(t)
        assertNull(still.result())
        assertNotNull(still.error())

        val moving = MotionRecorder(MediaCommand.VOLUME_UP, 0)
        t = 0
        while (!moving.done && t < 4000) { moving.offer(hand(dy = -25.0 * (t / 50)), t); t += 50 }
        moving.timeout(t)
        val template = moving.result()
        assertNotNull(template)
        assertEquals(MediaCommand.VOLUME_UP, template!!.command)
        assertEquals(Motion.SAMPLES, template.shapes.size)
    }

    @Test fun templateSurvivesSerialization() {
        val recorder = MotionRecorder(MediaCommand.REWIND, 0)
        var t = 0L
        while (!recorder.done && t < 4000) { recorder.offer(hand(dx = 20.0 * (t / 50)), t); t += 50 }
        val template = recorder.result()!!
        val copy = Motion.parse(Motion.format(template))!!
        assertEquals(template.command, copy.command)
        assertEquals(template.shapes.size, copy.shapes.size)
        assertTrue(Motion.distance(template.shapes, copy.shapes) < 1e-6)
        assertNull(Motion.parse("broken"))
    }

    @Test fun gateFiresOnlyAfterTheWholeMovementAndThenCoolsDown() {
        val recorded = mutableListOf<Pair<Long, Shape>>()
        var t = 0L
        while (t <= 600L) {
            recorded.add(t to Motion.normalize(hand(dx = 40.0 * (t / 100)))!!)
            t += 100
        }
        val template = Template(MediaCommand.VOLUME_UP, 600, Motion.resample(recorded, 600), Motion.span(Motion.resample(recorded, 600)))
        val gate = MotionGate()
        gate.load(listOf(template))
        gate.enable(true)
        val events = mutableListOf<Long>()
        var now = 10_000L
        while (now < 13_000L) {
            val step = ((now - 10_000) / 100).coerceAtMost(6)
            if (gate.read(hand(dx = 40.0 * step), now, now) != null) events.add(now)
            now += 100
        }
        assertEquals(1, events.size)
    }

    @Test fun gateIgnoresStaleFramesAndEmptyTemplates() {
        val gate = MotionGate()
        gate.enable(true)
        assertNull(gate.read(hand(), 0, 900))
        val still = MotionRecorder(MediaCommand.PLAY, 0)
        still.offer(hand(dy = -200.0), 0); still.offer(hand(dy = -100.0), 600); still.offer(hand(), 1200)
        still.timeout(1200)
        gate.load(listOfNotNull(still.result()))
        assertNull(gate.read(hand(), 5000, 5000))
    }
}
