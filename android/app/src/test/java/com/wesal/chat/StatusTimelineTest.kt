package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class StatusTimelineTest {
    @Test
    fun playerPositionMapsToSeekBarAndBack() {
        assertEquals(0, StatusTimeline.toProgress(0L, 18_000L))
        assertEquals(500, StatusTimeline.toProgress(9_000L, 18_000L))
        assertEquals(1_000, StatusTimeline.toProgress(20_000L, 18_000L))
        assertEquals(9_000L, StatusTimeline.toPosition(500, 18_000L))
        assertEquals(0L, StatusTimeline.toPosition(-10, 18_000L))
        assertEquals(18_000L, StatusTimeline.toPosition(1_200, 18_000L))
    }

    @Test
    fun musicStartRangeFitsTheSelectedVideoWithoutLooping() {
        assertEquals(12_000L, StatusTimeline.maxMusicStart(30_000L, 18_000L))
        assertEquals(0L, StatusTimeline.maxMusicStart(10_000L, 18_000L))
    }

    @Test
    fun timeLabelsUseActualElapsedSeconds() {
        assertEquals("00:00", StatusTimeline.format(999L))
        assertEquals("00:18", StatusTimeline.format(18_999L))
        assertEquals("02:05", StatusTimeline.format(125_000L))
    }
}
