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

    @Test fun `invalid dimensions safely use the original size`() {
        assertEquals(1, AvatarImageEncoder.sampleSize(0, 800, 512))
        assertEquals(1, AvatarImageEncoder.sampleSize(1200, 600, 0))
    }
}
