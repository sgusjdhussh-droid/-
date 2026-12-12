package app.ishara

import org.junit.Assert.*
import org.junit.Test

class SeekStepTest {
    @Test fun repeatedSwipesInOneBurstGrowAndResetAfterGap() {
        val s = SeekStep()
        assertEquals(10_000, s.next(true, 0))
        assertEquals(20_000, s.next(true, 400))
        assertEquals(30_000, s.next(true, 800))
        assertEquals(10_000, s.next(true, 10_000))
    }
    @Test fun changingDirectionStartsFromTheSmallestJump() {
        val s = SeekStep()
        assertEquals(10_000, s.next(true, 0))
        assertEquals(20_000, s.next(true, 300))
        assertEquals(-10_000, s.next(false, 600))
        assertEquals(-20_000, s.next(false, 900))
    }
    @Test fun jumpsAreCappedAndResetClearsBurst() {
        val s = SeekStep(startMs = 10_000, stepMs = 10_000, maxMs = 30_000)
        assertEquals(10_000, s.next(true, 0))
        assertEquals(20_000, s.next(true, 100))
        assertEquals(30_000, s.next(true, 200))
        assertEquals(30_000, s.next(true, 300))
        assertTrue(s.inBurst(400))
        s.reset()
        assertFalse(s.inBurst(500))
        assertEquals(10_000, s.next(true, 600))
    }
}
