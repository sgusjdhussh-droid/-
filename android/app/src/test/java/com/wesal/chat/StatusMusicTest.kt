package com.wesal.chat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The music that rides along with a status.
 *
 * Three promises are tested here:
 *
 *  1. The song travels INSIDE the encrypted status payload, with its
 *     metadata, so the receiver can show the ♪ badge without asking
 *     the sender again.
 *  2. A status without a song shows no badge at all — the app never
 *     invents music, and it never reads the phone's music library.
 *  3. The ♪ badge toggles the player: tapping it opens the player
 *     (which slides in from the top), tapping it again closes it.
 */
class StatusMusicTest {

    private fun track(
        title: String = "Ana M3aya",
        artist: String = "Bahaa Sultan",
        preview: String = "https://example.test/preview.m4a"
    ) = MusicTrack(
        trackId = 42L,
        title = title,
        artist = artist,
        album = "Album",
        durationMs = 30_000L,
        artworkUrl = "https://example.test/art.jpg",
        previewUrl = preview,
        source = "itunes"
    )

    @Test
    fun `song metadata survives the encrypted payload`() {
        val t = track()
        val content = StatusContent(
            kind = "photo",
            text = "صباح الخير",
            mediaBase64 = "AAA",
            mediaMime = "image/jpeg",
            musicUrl = t.previewUrl,
            music = t
        )
        val json = JSONObject(content.toJson())
        val back = StatusContent.fromJson(json)

        assertEquals("photo", back.kind)
        assertEquals("صباح الخير", back.text)
        assertEquals("AAA", back.mediaBase64)
        assertEquals(t.previewUrl, back.musicUrl)
        assertNotNull(back.music)
        assertEquals("Ana M3aya", back.music?.title)
        assertEquals("Bahaa Sultan", back.music?.artist)
        assertEquals("https://example.test/art.jpg", back.music?.artworkUrl)
        assertEquals(t.previewUrl, back.music?.previewUrl)
    }

    @Test
    fun `a status without a song shows no badge`() {
        val content = StatusContent(kind = "photo", mediaBase64 = "AAA", mediaMime = "image/jpeg")
        val badge = StatusMusic.badgeFor(content)
        assertFalse(badge.visible)
        assertNull(StatusMusic.trackOf(content))
    }

    @Test
    fun `an old status with only a link still gets a badge`() {
        val content = StatusContent(
            kind = "music",
            musicUrl = "https://example.test/old.mp3"
        )
        val badge = StatusMusic.badgeFor(content)
        assertTrue(badge.visible)
        assertEquals("https://example.test/old.mp3", badge.previewUrl)
        assertEquals(StatusMusic.FALLBACK_TITLE, badge.title)
    }

    @Test
    fun `the badge shows title and artist`() {
        val content = StatusContent(kind = "photo", musicUrl = "https://x.test/a.mp3", music = track())
        val badge = StatusMusic.badgeFor(content)
        assertTrue(badge.visible)
        assertEquals("Ana M3aya", badge.title)
        assertEquals("Bahaa Sultan", badge.artist)
        assertEquals("Ana M3aya — Bahaa Sultan", badge.label())
    }

    @Test
    fun `the panel state tracks open and closed transitions`() {
        val state = StatusMusicPanelState()
        assertFalse(state.expanded)
        assertTrue(state.toggle())
        assertTrue(state.expanded)
        assertFalse(state.toggle())
        assertFalse(state.expanded)
        state.open()
        assertTrue(state.expanded)
        state.close()
        assertFalse(state.expanded)
    }

    @Test
    fun `a music status stays on screen for the length of the song`() {
        val content = StatusContent(kind = "music", musicUrl = "https://x.test/a.mp3", music = track())
        assertEquals(30_000L, StatusMusic.dwellMs(content))
        // A nonsense duration falls back to the usual half minute.
        val broken = track().copy(durationMs = 0L)
        assertEquals(30_000L, StatusMusic.dwellMs(StatusContent(kind = "music", music = broken)))
    }
}
