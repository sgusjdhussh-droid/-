package app.ishara

import org.junit.Assert.*
import org.junit.Test

class MirrorGateTest {
    private fun hand(fingers: Int, y: Double, x: Double = 200.0): Hand {
        // Wrist at y, middle knuckle at y-100 (the normalised centre is ~y-50).
        val p = MutableList(21) { Point(x, y) }
        p[1] = Point(x - 40, y - 30.0); p[2] = Point(x - 72, y - 68.0); p[3] = Point(x - 80, y - 110.0); p[4] = Point(x - 90, y - 150.0)
        for (i in 1..4) {
            val b = i * 4 + 1; val kx = x + (i - 2) * 23
            p[b] = Point(kx, y - 100.0); p[b + 1] = Point(kx, y - (if (fingers > 0) 146.0 else 90.0))
            p[b + 2] = Point(kx, y - (if (fingers > 0) 174.0 else 60.0)); p[b + 3] = Point(kx, y - (if (fingers > 0) 204.0 else 30.0))
        }
        // Only the finger mask matters here; the full pose classifier is exercised elsewhere.
        assertEquals(if (fingers > 0) 30 else 0, Hand(p, true).fingers and 30)
        return Hand(p, true)
    }

    private fun open(y: Double) = hand(1, y)
    private fun fist(y: Double) = hand(0, y)

    @Test fun volumeMapFollowsHandHeight() {
        val g = MirrorGate(3)
        assertEquals(1.0, g.volumeFor(0.30), 0.001)
        assertEquals(0.5, g.volumeFor(0.51), 0.05)
        assertEquals(0.0, g.volumeFor(0.72), 0.001)
        assertEquals(0.0, g.volumeFor(0.95), 0.001)
    }

    @Test fun openPalmSetsVolumeWhereTheHandIs() {
        val gate = MirrorGate(3)
        gate.enable(true)
        val high = gate.update(listOf(open(70.0)), 400, 400, 0, 0, -1, 0)
        assertNotNull(high.volume)
        assertTrue("high=" + high.volume, high.volume!! > 0.85)
        val middle = gate.update(listOf(open(285.0)), 400, 400, 60, 60, -1, 0)
        assertNotNull(middle.volume)
        // Moving down the frame lowers the level; the exact curve is covered by volumeMapFollowsHandHeight.
        assertTrue("middle=" + middle.volume, middle.volume!! < high.volume!!)
        val low = gate.update(listOf(open(340.0)), 400, 400, 120, 120, -1, 0)
        assertTrue(low.volume!! < 0.15)
    }

    @Test fun tinyHandJitterDoesNotKeepChangingVolume() {
        val gate = MirrorGate(3)
        gate.enable(true)
        assertNotNull(gate.update(listOf(open(200.0)), 400, 400, 0, 0, -1, 0).volume)
        assertNull(gate.update(listOf(open(201.0)), 400, 400, 60, 60, -1, 0).volume)
        assertNull(gate.update(listOf(open(199.0)), 400, 400, 120, 120, -1, 0).volume)
    }

    @Test fun fistGrabsTimelineMovesItAndReleasePlays() {
        val gate = MirrorGate(3)
        gate.enable(true)
        // Grab without moving: no jumps.
        assertNull(gate.update(listOf(fist(200.0)), 400, 400, 0, 0, 60_000, 600_000).seekMs)
        assertNull(gate.update(listOf(fist(201.0)), 400, 400, 100, 100, 60_000, 600_000).seekMs)
        // Move the fist up: the timeline goes forward.
        val forward = gate.update(listOf(fist(150.0)), 400, 400, 200, 200, 60_000, 600_000)
        assertNotNull(forward.seekMs)
        assertTrue(forward.seekMs!! > 60_000)
        // Move it back down: the timeline goes back.
        val back = gate.update(listOf(fist(205.0)), 400, 400, 350, 350, forward.seekMs!!, 600_000)
        assertNotNull(back.seekMs)
        assertTrue(back.seekMs!! < forward.seekMs!!)
        // Letting go resumes playback, exactly once.
        val release = gate.update(listOf(open(200.0)), 400, 400, 450, 450, -1, 600_000)
        assertTrue(release.playOnRelease)
        // The grab is over: the palm now steers the volume and never re-sends "play".
        val after = gate.update(listOf(open(200.0)), 400, 400, 520, 520, -1, 600_000)
        assertFalse(gate.grabbing)
        assertFalse(after.playOnRelease)
    }

    @Test fun seekWithoutDurationIsIgnoredAndStaleFramesClear() {
        val gate = MirrorGate(3)
        gate.enable(true)
        gate.update(listOf(fist(200.0)), 400, 400, 1000, 1000, 0, 0)
        assertNull(gate.update(listOf(fist(120.0)), 400, 400, 1200, 1200, 0, 0).seekMs)
        gate.clear()
        assertNull(gate.update(listOf(open(120.0)), 400, 400, 2100, 9000, -1, 600_000).volume)
        assertNotNull(gate.update(listOf(open(200.0)), 400, 400, 3000, 3000, -1, 600_000).volume)
        assertNull(gate.update(listOf(open(199.8)), 400, 400, 3100, 3100, -1, 600_000).volume)
    }

    @Test fun twoHandsOrTinyHandAreIgnored() {
        val gate = MirrorGate(3)
        gate.enable(true)
        assertNull(gate.update(listOf(open(150.0), open(250.0)), 400, 400, 0, 0, -1, 0).volume)
        val tiny = Hand(open(200.0).points.map { Point(200 + (it.x - 200) * 0.02, 200 + (it.y - 200) * 0.02) }, true)
        assertNull(gate.update(listOf(tiny), 400, 400, 100, 100, -1, 0).volume)
    }
}
