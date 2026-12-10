package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Verifies the documented public API response used by the in-app chooser. */
class DiceBearAvatarLiveTest {
    @Test
    fun cc0StyleReturnsAValidPngWithoutAccountData() {
        val url = URL(DiceBearAvatarSource.imageUrl("notionists", "ci-${UUID.randomUUID()}")!!)
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 12_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("Accept", "image/png")
            assertEquals("HTTP response from DiceBear API", 200, connection.responseCode)
            assertTrue(connection.contentType.orEmpty().contains("image/png"))
            val prefix = connection.inputStream.use { input -> ByteArray(8).also { check(input.read(it) == it.size) } }
            assertTrue("response has PNG signature", prefix.contentEquals(byteArrayOf(
                0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
            )))
        } finally {
            connection.disconnect()
        }
    }
}
