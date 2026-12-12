package app.ishara

import org.junit.Assert.*
import org.junit.Test

class VolumeGateTest {
    private fun sample(pose: Pose): Hand {
        val p = MutableList(21) { Point(200.0, 300.0) }
        p[1] = Point(160.0, 270.0); p[2] = Point(128.0, 232.0)
        p[3] = Point(144.0, 212.0); p[4] = Point(181.0, 213.0)
        for (i in 1..4) {
            val base = i*4+1; val x = 200.0+(i-2)*23
            p[base] = Point(x,200.0); p[base+1] = Point(x,154.0)
            val extended = pose == Pose.PALM || (pose == Pose.V && i <= 2)
            p[base+2] = Point(x,if (extended) 126.0 else 180.0)
            p[base+3] = Point(x,if (extended) 96.0 else 221.0)
        }
        if (pose == Pose.UP || pose == Pose.DOWN || pose == Pose.PALM) {
            p[3] = Point(120.0,190.0); p[4] = Point(110.0,150.0)
        }
        return Hand(p.map { Point(it.x,if (pose == Pose.DOWN) 400-it.y else it.y) },true).also { assertEquals(pose,it.pose) }
    }
    private fun VolumeGate.frame(t: Int, h: List<Hand>, delivered: Int = t) = read(h,400,400,t.toLong(),delivered.toLong())
    private fun VolumeGate.hold(pose: Pose, start: Int, end: Int) = (start..end step 100).mapNotNull { frame(it,listOf(sample(pose))) }

    @Test fun disabledByDefaultAndArmingResetsPose() {
        val gate = VolumeGate()
        assertTrue(gate.hold(Pose.UP,0,1500).isEmpty())
        gate.enable(true)
        assertTrue(gate.hold(Pose.UP,1600,2000).isEmpty())
        assertEquals(Action.LOUDER,gate.frame(2100,listOf(sample(Pose.UP))))
    }
    @Test fun stableThumbsExecuteWithRateLimit() {
        val gate = VolumeGate(); gate.enable(true)
        assertEquals(listOf(Action.LOUDER,Action.LOUDER,Action.LOUDER),gate.hold(Pose.UP,0,1500))
        assertEquals(listOf(Action.QUIETER),gate.hold(Pose.DOWN,1600,2100))
    }
    @Test fun twoHandsOtherGesturesAndDisabledProduceNoVolume() {
        val gate = VolumeGate(); gate.enable(true)
        assertTrue(gate.hold(Pose.V,0,2000).isEmpty())
        assertTrue(gate.hold(Pose.PALM,2100,4000).isEmpty())
        assertTrue((4100..6000 step 100).all { gate.frame(it,listOf(sample(Pose.UP),sample(Pose.DOWN))) == null })
        gate.enable(false)
        assertTrue(gate.hold(Pose.DOWN,6100,8000).isEmpty())
    }
    @Test fun staleAndFutureFramesCancelPendingGesture() {
        val gate = VolumeGate(); gate.enable(true)
        assertTrue(gate.hold(Pose.UP,0,400).isEmpty())
        assertNull(gate.frame(500,listOf(sample(Pose.UP)),1100))
        assertTrue(gate.hold(Pose.UP,600,1000).isEmpty())
        assertNull(gate.frame(1100,listOf(sample(Pose.UP)),1099))
        assertTrue(gate.hold(Pose.UP,1200,1600).isEmpty())
        assertEquals(Action.LOUDER,gate.frame(1700,listOf(sample(Pose.UP))))
    }
    @Test fun disablingAndReenablingAlwaysRequiresNewHold() {
        val gate = VolumeGate(); gate.enable(true)
        assertTrue(gate.hold(Pose.UP,0,400).isEmpty())
        gate.enable(false); gate.enable(true)
        assertTrue(gate.hold(Pose.UP,500,900).isEmpty())
        assertEquals(Action.LOUDER,gate.frame(1000,listOf(sample(Pose.UP))))
    }
}
