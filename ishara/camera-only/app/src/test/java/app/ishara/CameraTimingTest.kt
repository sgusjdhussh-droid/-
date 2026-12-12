package app.ishara

import org.junit.Assert.*
import org.junit.Test

class CameraTimingTest {
    @Test fun preferThirtyWhenAvailableAndAllowLowLight() {
        val ranges = listOf(15 to 15, 30 to 30, 15 to 30, 30 to 60)
        assertEquals(2, chooseFpsRange(ranges, 30))
        assertEquals(0, chooseFpsRange(ranges, 15))
    }
    @Test fun fallBackOnlyToAdvertisedAndIgnoreInvalidRanges() {
        assertEquals(1, chooseFpsRange(listOf(10 to 15, 24 to 24), 30))
        assertEquals(1, chooseFpsRange(listOf(0 to 30, 20 to 30, 40 to 30), 30))
        assertNull(chooseFpsRange(emptyList(),30))
        assertNull(chooseFpsRange(listOf(1 to 10),30))
    }
}
