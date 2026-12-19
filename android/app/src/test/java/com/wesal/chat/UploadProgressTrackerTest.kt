package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class UploadProgressTrackerTest {
    @Test
    fun progressCountsOnlyCompletedBytesAndCapsAtFileSize() {
        val updates = mutableListOf<Float>()
        val tracker = UploadProgressTracker(100L) { updates += it }

        // A batch contributes only when the caller confirms its request succeeded.
        tracker.addCompleted(40L)
        tracker.addCompleted(35L)
        tracker.addCompleted(50L)

        assertEquals(listOf(0.4f, 0.75f, 1.0f), updates)
    }

    @Test
    fun missingCallbackIsAllowed() {
        UploadProgressTracker(100L, null).addCompleted(25L)
    }
}
