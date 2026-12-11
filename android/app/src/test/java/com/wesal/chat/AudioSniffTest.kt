package com.wesal.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSniffTest {

    @Test
    fun acceptsMp3WithId3() {
        assertTrue(isPlausibleAudio("ID3\u0003\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test
    fun acceptsMp3FrameSync() {
        assertTrue(isPlausibleAudio(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0)))
    }

    @Test
    fun acceptsM4aFtyp() {
        val h = byteArrayOf(0, 0, 0, 24) + "ftypM4A ".toByteArray(Charsets.US_ASCII)
        assertTrue(isPlausibleAudio(h))
    }

    @Test
    fun acceptsWavAndOgg() {
        assertTrue(isPlausibleAudio("RIFF\u0000\u0000\u0000\u0000WAVE".toByteArray(Charsets.ISO_8859_1)))
        assertTrue(isPlausibleAudio("OggS\u0000\u0002\u0000\u0000".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test
    fun rejectsHtmlErrorPagesAndTruncatedFiles() {
        assertFalse(isPlausibleAudio("<!DOCTYPE html><html>".toByteArray(Charsets.US_ASCII)))
        assertFalse(isPlausibleAudio(byteArrayOf(0xFF.toByte())))
        assertFalse(isPlausibleAudio(ByteArray(0)))
    }

    @Test
    fun musicTrackJsonRoundTrips() {
        val track = MusicTrack(
            trackId = 42L, title = "Ana", artist = "Amr Diab", album = "Amarain",
            durationMs = 297_000L, artworkUrl = "https://x/y.jpg",
            previewUrl = "https://x/p.m4a", source = "deezer"
        )
        val back = MusicTrack.parse(track.toJson().toString())
        assertTrue(back != null)
        assertTrue(back!!.trackId == 42L && back.title == "Ana" && back.source == "deezer")
    }
}
