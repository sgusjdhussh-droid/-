package app.ishara

import org.junit.Assert.*
import org.junit.Test

class AirGateTest {
    private fun hand(x: Double, y: Double, pinch: Boolean): Hand {
        val p = MutableList(21) { Point(x, y) }
        // Landmarks spread over a realistic hand size so `size` passes the minimum.
        p[1] = Point(x - 40, y - 30.0); p[2] = Point(x - 70, y - 60.0)
        p[3] = Point(x - 80, y - 100.0); p[4] = Point(x - 90, y - 140.0)
        for (i in 1..4) {
            val b = i * 4 + 1; val kx = x + (i - 2) * 25
            p[b] = Point(kx, y - 100.0); p[b + 1] = Point(kx, y - 150.0)
            p[b + 2] = Point(kx, y - 180.0); p[b + 3] = Point(kx, y - 210.0)
        }
        p[9] = Point(x, y - 100.0)
        // Thumb tip (4) and index tip (8) close together means a pinch.
        p[4] = if (pinch) Point(x - 20, y - 210.0) else Point(x - 120, y - 140.0)
        p[8] = Point(x - 20, y - 218.0)
        return Hand(p, true)
    }

    @Test fun cursorFollowsTheHandAndCoversTheWholeScreen() {
        val g = AirGate(3)
        g.enable(true)
        val left = g.update(hand(100.0, 200.0, pinch = false), 400, 400, 0, 0)!!
        val right = g.update(hand(320.0, 200.0, pinch = false), 400, 400, 60, 60)!!
        assertTrue(right.x > left.x)
        assertEquals(0.0, g.toScreen(0.1), 0.001)
        assertEquals(1.0, g.toScreen(0.95), 0.001)
    }

    @Test fun pinchAndReleaseClicksOnce() {
        val g = AirGate(3)
        g.enable(true)
        g.update(hand(200.0, 200.0, pinch = false), 400, 400, 0, 0)
        assertEquals(AirEvent.NONE, g.update(hand(200.0, 200.0, pinch = true), 400, 400, 60, 60)!!.event)
        assertEquals(AirEvent.NONE, g.update(hand(200.0, 200.0, pinch = true), 400, 400, 120, 120)!!.event)
        assertEquals(AirEvent.CLICK, g.update(hand(200.0, 200.0, pinch = false), 400, 400, 180, 180)!!.event)
        assertEquals(AirEvent.NONE, g.update(hand(200.0, 200.0, pinch = false), 400, 400, 240, 240)!!.event)
    }

    @Test fun holdingThePinchLongPressesInsteadOfClicking() {
        val g = AirGate(3)
        g.enable(true)
        g.update(hand(200.0, 200.0, pinch = false), 400, 400, 0, 0)
        g.update(hand(200.0, 200.0, pinch = true), 400, 400, 60, 60)
        assertEquals(AirEvent.NONE, g.update(hand(200.0, 200.0, pinch = true), 400, 400, 400, 400)!!.event)
        assertEquals(AirEvent.LONG_PRESS, g.update(hand(200.0, 200.0, pinch = true), 400, 400, 800, 800)!!.event)
        assertEquals(AirEvent.NONE, g.update(hand(200.0, 200.0, pinch = true), 400, 400, 900, 900)!!.event)
        assertEquals(AirEvent.NONE, g.update(hand(200.0, 200.0, pinch = false), 400, 400, 1000, 1000)!!.event)
    }

    @Test fun movingWhilePinchedDragsAndNeverClicks() {
        val g = AirGate(3)
        g.enable(true)
        g.update(hand(150.0, 200.0, pinch = false), 400, 400, 0, 0)
        g.update(hand(150.0, 200.0, pinch = true), 400, 400, 60, 60)
        var dragged = false
        var clicked = false
        for (t in 120..900 step 60) {
            val out = g.update(hand(150.0 + t * 0.3, 200.0, pinch = true), 400, 400, t.toLong(), t.toLong())!!
            if (out.event == AirEvent.DRAG) dragged = true
            if (out.event == AirEvent.CLICK) clicked = true
        }
        val release = g.update(hand(420.0, 200.0, pinch = false), 400, 400, 1000, 1000)!!
        assertTrue(dragged)
        assertFalse(clicked)
        assertFalse(release.event == AirEvent.CLICK)
    }

    @Test fun noHandKeepsTheLastPositionAndStaleFramesReset() {
        val g = AirGate(3)
        g.enable(true)
        val moved = g.update(hand(250.0, 150.0, pinch = false), 400, 400, 0, 0)!!
        val idle = g.update(null, 400, 400, 100, 100)!!
        assertEquals(moved.x, idle.x, 1e-9)
        assertEquals(AirEvent.NONE, idle.event)
        // A very old frame restarts the cursor instead of jumping.
        assertNull(g.update(hand(100.0, 300.0, pinch = false), 400, 400, 1500, 9000))
        val restarted = g.update(hand(100.0, 300.0, pinch = false), 400, 400, 1600, 1600)!!
        assertEquals(AirEvent.NONE, restarted.event)
        assertTrue(restarted.x < moved.x)
    }
}
