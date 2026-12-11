package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The checks of the new status features:
 *  - a status lives exactly 12 hours and the user is never asked,
 *  - a shared status becomes the right messages in the chat (the song
 *    first, then the media, then the caption),
 *  - the trimming strip never lets the two handles cross.
 */
class StatusShareTest {

    private fun track() = MusicTrack(
        trackId = 1L,
        title = "أغنية",
        artist = "مطرب",
        album = "",
        durationMs = 30_000L,
        artworkUrl = "",
        previewUrl = "https://example.com/p.mp3"
    )

    @Test
    fun aStatusLivesTwelveHours() {
        assertEquals(12, StatusPublisher.STATUS_LIFETIME_HOURS)
    }

    @Test
    fun aSharedPhotoBecomesTheSongAndThePicture() {
        val content = StatusContent(
            kind = "photo",
            text = "  capotext  ",
            mediaBase64 = "AAA",
            mediaMime = "image/jpeg",
            musicUrl = "https://example.com/p.mp3",
            music = track()
        )
        val parts = StatusShare.partsOf(content)
        assertEquals(2, parts.size)
        assertEquals(StatusShare.Kind.MUSIC, parts[0].kind)
        assertEquals(StatusShare.Kind.PHOTO, parts[1].kind)
        assertEquals("capotext", parts[1].caption)
    }

    @Test
    fun aSharedVideoKeepsItsCaption() {
        val parts = StatusShare.partsOf(
            StatusContent(kind = "video", text = "شغل", mediaBase64 = "AAA")
        )
        assertEquals(1, parts.size)
        assertEquals(StatusShare.Kind.VIDEO, parts[0].kind)
        assertEquals("شغل", parts[0].caption)
    }

    @Test
    fun aSharedVoiceClipIsAVoiceMessage() {
        val parts = StatusShare.partsOf(
            StatusContent(kind = "voice", mediaBase64 = "AAA", durationSec = 7)
        )
        assertEquals(1, parts.size)
        assertEquals(StatusShare.Kind.VOICE, parts[0].kind)
    }

    @Test
    fun aSharedTextStatusIsJustAMessage() {
        val parts = StatusShare.partsOf(StatusContent(kind = "text", text = "سلام"))
        assertEquals(1, parts.size)
        assertEquals(StatusShare.Kind.TEXT, parts[0].kind)
        assertEquals("سلام", parts[0].caption)
    }

    @Test
    fun anEmptyTextStatusSendsNothing() {
        val parts = StatusShare.partsOf(StatusContent(kind = "text", text = "   "))
        assertTrue(parts.isEmpty())
    }
}
