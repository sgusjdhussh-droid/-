package com.wesal.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileStorageFallbackTest {
    @Test
    fun legacyBucketIsUsedOnlyWhenNoChunkRowsExist() {
        assertTrue(FileStorage.ChunkDownloadResult.NOT_FOUND.mayFallbackToLegacy)
        assertFalse(FileStorage.ChunkDownloadResult.FAILED.mayFallbackToLegacy)
        assertFalse(FileStorage.ChunkDownloadResult.DOWNLOADED.mayFallbackToLegacy)
    }
}
