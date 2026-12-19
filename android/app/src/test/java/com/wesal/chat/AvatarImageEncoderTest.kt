package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class AvatarImageEncoderTest {
    @Test fun `samples very large images while preserving enough detail`() {
        assertEquals(8, AvatarImageEncoder.sampleSize(4096, 3072, 512))
    }

    @Test fun `does not sample small images`() {
        assertEquals(1, AvatarImageEncoder.sampleSize(640, 480, 512))
    }

    @Test fun `avatar JPEG attempts step down in size and quality under a fixed cap`() {
        val plan = AvatarImageEncoder.compressionPlan()
        assertEquals(512 to 82, plan.first())
        assertEquals(320 to 45, plan.last())
        assertEquals(92_000, AvatarImageEncoder.MAX_AVATAR_JPEG_BYTES)
    }

    @Test fun `invalid dimensions safely use the original size`() {
        assertEquals(1, AvatarImageEncoder.sampleSize(0, 800, 512))
        assertEquals(1, AvatarImageEncoder.sampleSize(1200, 600, 0))
    }
}
