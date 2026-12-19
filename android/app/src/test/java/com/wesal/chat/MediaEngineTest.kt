package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The media engine checks that still make sense after the stickers were
 * removed: the music track model and its JSON round trip.
 */
class MediaEngineTest {

    @Test
    fun musicTrackRoundTrip() {
        val track = MusicTrack(
            trackId = 1L,
            title = "Test Song",
            artist = "Tester",
            album = "Album",
            durationMs = 200_000L,
            artworkUrl = "https://example.com/c.jpg",
            previewUrl = "https://example.com/p.mp3",
            source = "deezer"
        )
        val back = MusicTrack.parse(track.toJson().toString())
        assertTrue(back != null)
        assertEquals(1L, back!!.trackId)
        assertEquals("Test Song", back.title)
        assertEquals("Tester", back.artist)
        assertEquals(200_000L, back.durationMs)
        assertEquals("https://example.com/p.mp3", back.previewUrl)
        assertEquals("deezer", back.source)
    }

    @Test
    fun musicTrackParseIgnoresGarbage() {
        assertEquals(null, MusicTrack.parse("not json"))
        assertEquals(null, MusicTrack.parse(""))
    }
}
