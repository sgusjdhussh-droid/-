package app.ishara

import org.junit.Assert.*
import org.junit.Test

class MediaGateTest {
    private fun hand(pose: Pose, dx: Double = 0.0, dy: Double = 0.0, mirror: Boolean = false): Hand {
        val p = MutableList(21) { Point(200.0,300.0) }
        p[1] = Point(160.0,270.0); p[2] = Point(128.0,232.0); p[3] = Point(144.0,212.0); p[4] = Point(181.0,213.0)
        val ext = when (pose) { Pose.PALM -> setOf(1,2,3,4); Pose.V -> setOf(1,2); else -> emptySet() }
        for (i in 1..4) {
            val b=i*4+1; val x=200.0+(i-2)*23
            p[b]=Point(x,200.0); p[b+1]=Point(x,154.0); p[b+2]=Point(x,if(i in ext)126.0 else 180.0); p[b+3]=Point(x,if(i in ext)96.0 else 221.0)
        }
        if (pose == Pose.PALM) { p[3]=Point(120.0,190.0); p[4]=Point(110.0,150.0) }
        return Hand(p.map { Point((if(mirror) 400-it.x else it.x)+dx, it.y+dy) },!mirror).also { assertEquals(pose,it.pose) }
    }
    private fun MediaGate.frame(t: Int, vararg hands: Hand, delivered: Int = t) = read(hands.toList(),400,400,t.toLong(),delivered.toLong())

    @Test fun disabledAndArmingReset() {
        val g=MediaGate()
        for (t in 0..800 step 100) assertNull(g.frame(t,hand(Pose.FIST)))
        g.enable(true)
        assertNull(g.frame(900,hand(Pose.FIST)))
        assertEquals(Gesture.FIST,g.frame(1100,hand(Pose.FIST)))
        g.enable(false); g.enable(true)
        assertNull(g.frame(1300,hand(Pose.FIST)))
        assertEquals(Gesture.FIST,g.frame(1500,hand(Pose.FIST)))
    }
    @Test fun closedThenOpenHoldPausesAndPlaysOnce() {
        val g=MediaGate(); g.enable(true)
        val fist=hand(Pose.FIST); val palm=hand(Pose.PALM)
        assertNull(g.frame(0,fist)); assertEquals(Gesture.FIST,g.frame(200,fist))
        for (t in 300..800 step 100) assertNull(g.frame(t,fist))
        assertNull(g.frame(900,palm)); for(t in 1000..1150 step 100) assertNull(g.frame(t,palm))
        assertEquals(Gesture.PALM_HOLD,g.frame(1200,palm))
        for(t in 1300..2500 step 100) assertNull(g.frame(t,palm))
    }
    @Test fun openHandSwipesFourDirections() {
        val directions=listOf(Triple(0.0,-60.0,Gesture.PALM_UP),Triple(0.0,60.0,Gesture.PALM_DOWN),Triple(60.0,0.0,Gesture.PALM_RIGHT),Triple(-60.0,0.0,Gesture.PALM_LEFT))
        for ((dx,dy,expected) in directions) for(mirrored in listOf(false,true)) {
            val g=MediaGate(); g.enable(true)
            assertNull(g.frame(0,hand(Pose.PALM,mirror=mirrored)))
            assertEquals(expected,g.frame(60,hand(Pose.PALM,dx,dy,mirrored)))
            // Volume swipes keep stepping while the hand stays displaced; seek swipes go quiet.
            val rest=(250..1150 step 100).mapNotNull { g.frame(it,hand(Pose.PALM,dx,dy,mirrored)) }
            if (expected == Gesture.PALM_UP || expected == Gesture.PALM_DOWN)
                assertTrue(rest.size in 1..3 && rest.all { it == expected })
            else assertTrue(rest.isEmpty())
        }
    }
    @Test fun cooldownFiltersReturningHandAndAllowsNextSwipe() {
        val g=MediaGate(); g.enable(true)
        assertNull(g.frame(0,hand(Pose.PALM)))
        assertEquals(Gesture.PALM_UP,g.frame(100,hand(Pose.PALM,dy=-60.0)))
        for(t in 200..400 step 100) assertNull(g.frame(t,hand(Pose.PALM)))
        // Back at the neutral line the gate re-arms, so a fresh lift fires again.
        assertEquals(Gesture.PALM_UP,g.frame(500,hand(Pose.PALM,dy=-60.0)))
    }
    @Test fun stillJitterDoesNotTriggerMovementOrRepeatedPlay() {
        val g=MediaGate(); g.enable(true)
        val events=(0..2000 step 100).mapNotNull { g.frame(it,hand(Pose.PALM,dx=if(it%200==0) 3.0 else -3.0)) }
        assertEquals(listOf(Gesture.PALM_HOLD),events)
    }
    @Test fun twoPalmsStopAndCompetingHandsNeverIssueSingleHandActions() {
        val g=MediaGate(); g.enable(true)
        val palms=arrayOf(hand(Pose.PALM),hand(Pose.PALM,mirror=true))
        assertEquals(listOf(Gesture.TWO_PALMS),(0..1800 step 100).mapNotNull { g.frame(it,*palms) })
        val mixed=arrayOf(hand(Pose.PALM),hand(Pose.FIST,mirror=true))
        assertTrue((1900..4000 step 100).all { g.frame(it,*mixed)==null })
    }
    @Test fun staleFutureGapAndMissingFrameResetBeforeAction() {
        val g=MediaGate(); g.enable(true)
        assertNull(g.frame(0,hand(Pose.FIST)))
        assertNull(g.frame(200,hand(Pose.FIST),delivered=801))
        assertNull(g.frame(300,hand(Pose.FIST))); assertNull(g.frame(500,hand(Pose.FIST),delivered=499))
        assertNull(g.frame(600,hand(Pose.FIST))); assertNull(g.frame(1300,hand(Pose.FIST)))
        assertNull(g.frame(1400,hand(Pose.FIST))); assertNull(g.frame(1500))
        assertNull(g.frame(1600,hand(Pose.FIST)))
        assertEquals(Gesture.FIST,g.frame(1800,hand(Pose.FIST)))
    }
    @Test fun diagonalAndOtherPosesNeverCreateSwipe() {
        val g=MediaGate(); g.enable(true)
        assertNull(g.frame(0,hand(Pose.PALM))); assertNull(g.frame(60,hand(Pose.PALM,60.0,60.0)))
        assertNull(g.frame(120,hand(Pose.V))); assertNull(g.frame(180,hand(Pose.V,70.0,0.0)))
    }
    @Test fun quickFlickFiresOnSecondFrameAndStreamsWhileHeld() {
        val g=MediaGate(); g.enable(true)
        assertNull(g.frame(0,hand(Pose.PALM)))
        assertEquals(Gesture.PALM_DOWN,g.frame(80,hand(Pose.PALM,dy=40.0)))
        val held=(200..1200 step 100).mapNotNull { g.frame(it,hand(Pose.PALM,dy=40.0)) }
        assertTrue(held.isNotEmpty() && held.all { it == Gesture.PALM_DOWN })
        // Returning to the neutral position stops the stream.
        assertNull(g.frame(1300,hand(Pose.PALM)))
        assertEquals(Gesture.PALM_UP,g.frame(1400,hand(Pose.PALM,dy=-40.0)))
    }
    @Test fun holdingHandUpKeepsRaisingVolumeUntilItReturns() {
        val g=MediaGate(); g.enable(true)
        assertNull(g.frame(0,hand(Pose.PALM)))
        assertEquals(Gesture.PALM_UP,g.frame(100,hand(Pose.PALM,dy=-60.0)))
        val held=(200..1600 step 100).mapNotNull { g.frame(it,hand(Pose.PALM,dy=-60.0)) }
        assertTrue(held.size >= 3 && held.all { it == Gesture.PALM_UP })
        assertNull(g.frame(1700,hand(Pose.PALM)))
        assertEquals(Gesture.PALM_UP,g.frame(1800,hand(Pose.PALM,dy=-60.0)))
    }
    @Test fun holdingHandRightDoesNotRepeatSeek() {
        val g=MediaGate(); g.enable(true)
        assertNull(g.frame(0,hand(Pose.PALM)))
        assertEquals(Gesture.PALM_RIGHT,g.frame(100,hand(Pose.PALM,dx=60.0)))
        assertTrue((200..2000 step 100).all { g.frame(it,hand(Pose.PALM,dx=60.0))==null })
    }
    @Test fun sensitivityLevelsOrderThresholdsAndResetTimers() {
        val levels=(Tuning.MIN_LEVEL..Tuning.MAX_LEVEL).map { Tuning.of(it) }
        assertTrue(levels.map { it.swipe }.zipWithNext().all { (a,b) -> a < b })
        assertTrue(levels.map { it.flick }.zipWithNext().all { (a,b) -> a < b })
        assertTrue(levels.map { it.holdPlayMs }.zipWithNext().all { (a,b) -> a < b })
        assertEquals(Tuning.of(5),Tuning.of(9)); assertEquals(Tuning.of(1),Tuning.of(-4))
        val g=MediaGate(1); g.enable(true)
        assertNull(g.frame(0,hand(Pose.PALM)))
        g.tune(5)
        assertNull(g.frame(100,hand(Pose.PALM,dy=-60.0)))
        assertNull(g.frame(2000,hand(Pose.PALM,dy=-60.0)))
    }
    @Test fun mostSensitiveLevelFiresOnSmallFastMove() {
        val g=MediaGate(1); g.enable(true)
        assertNull(g.frame(0,hand(Pose.PALM)))
        assertEquals(Gesture.PALM_UP,g.frame(70,hand(Pose.PALM,dy=-24.0)))
        val h=MediaGate(5); h.enable(true)
        assertNull(h.frame(0,hand(Pose.PALM)))
        assertNull(h.frame(70,hand(Pose.PALM,dy=-24.0)))
    }
    @Test fun slowLargeSwipeStillFires() {
        val g=MediaGate(); g.enable(true)
        assertNull(g.frame(0,hand(Pose.PALM)))
        for (t in 100..300 step 100) assertNull(g.frame(t,hand(Pose.PALM,dx=.04*t)))
        assertEquals(Gesture.PALM_RIGHT,g.frame(400,hand(Pose.PALM,dx=40.0)))
    }
    @Test fun customMapChangesWhichCommandAGestureRuns() {
        val map=CommandMap.default().assign(Gesture.PALM_UP,MediaCommand.VOLUME_DOWN).assign(Gesture.FIST,MediaCommand.PLAY)
        val g=MediaGate(3,map); g.enable(true)
        assertNull(g.frame(0,hand(Pose.PALM)))
        assertEquals(Gesture.PALM_UP,g.frame(60,hand(Pose.PALM,dy=-60.0)))
        assertEquals(MediaCommand.VOLUME_DOWN,g.commandsFor(Gesture.PALM_UP))
        assertEquals(MediaCommand.PLAY,g.commandsFor(Gesture.FIST))
        assertTrue(map.duplicate(MediaCommand.VOLUME_DOWN).containsAll(listOf(Gesture.PALM_UP,Gesture.PALM_DOWN)))
        assertEquals(2,map.duplicate(MediaCommand.PLAY).size)
    }
    @Test fun nonVolumeSwipeNeverStreams() {
        val map=CommandMap.default().assign(Gesture.PALM_UP,MediaCommand.PLAY)
        val g=MediaGate(3,map); g.enable(true)
        assertNull(g.frame(0,hand(Pose.PALM)))
        assertEquals(Gesture.PALM_UP,g.frame(60,hand(Pose.PALM,dy=-60.0)))
        assertTrue((200..2000 step 100).all { g.frame(it,hand(Pose.PALM,dy=-60.0))==null })
    }
}
