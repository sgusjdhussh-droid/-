package com.wesal.chat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The checks of this cycle:
 *  - the home shows the private chats only (the groups have their own
 *    screen),
 *  - the launcher badge counts the messages that are waiting,
 *  - a legacy sticker message is an ordinary picture now,
 *  - the upload progress never leaves the phone.
 */
class OverhaulTest {

    private fun room(
        hash: String,
        group: Boolean = false,
        unread: Int = 0
    ) = SavedRoom(
        roomHash = hash,
        displayCode = "1234",
        normalizedSecret = "sec",
        isGroup = group,
        unreadCount = unread
    )

    @Test
    fun homeListHoldsThePrivateChatsOnly() {
        val rooms = listOf(
            room("a"),
            room("g1", group = true),
            room("b"),
            room("g2", group = true)
        )
        val private = HomeRooms.privateChats(rooms)
        assertEquals(listOf("a", "b"), private.map { it.roomHash })
        assertEquals(listOf("g1", "g2"), HomeRooms.groupChats(rooms).map { it.roomHash })
    }

    @Test
    fun badgeCountsEveryWaitingMessage() {
        val rooms = listOf(
            room("a", unread = 3),
            room("b", unread = 0),
            room("c", unread = 2)
        )
        assertEquals(5, HomeRooms.unreadBadgeCount(rooms))
    }

    @Test
    fun badgeNeverGoesNegative() {
        val rooms = listOf(room("a", unread = -4), room("b", unread = 1))
        assertEquals(1, HomeRooms.unreadBadgeCount(rooms))
    }

    @Test
    fun legacyStickerMessageIsAPictureNow() {
        val json = JSONObject().apply {
            put("id", 7L)
            put("rev", 1L)
            put("clientMsgId", "c1")
            put("senderDeviceId", "d1")
            put("msgType", "sticker")
            put("mediaBase64", "AAA")
            put("mediaMime", "image/png")
        }
        val msg = ChatMessage.fromCacheJson(json)
        assertEquals("image", msg.msgType)
        // ... and the preview never says "sticker" any more.
        assertFalse(msg.summaryPreview().contains("استيكر"))
    }

    @Test
    fun uploadProgressStaysOnThePhone() {
        val msg = ChatMessage(
            id = 0L,
            rev = 0L,
            clientMsgId = "c2",
            senderDeviceId = "d1",
            msgType = "image",
            mediaBase64 = "AAA",
            sendState = SendState.SENDING,
            sendProgress = 42
        )
        val payload = JSONObject(msg.toPayloadJson())
        assertFalse(payload.has("sendProgress"))
        assertFalse(payload.has("sp"))
        val cache = msg.toCacheJson()
        assertFalse(cache.has("sendProgress"))
        // The progress itself is still on the message (the UI reads it).
        assertEquals(42, msg.sendProgress)
    }

    @Test
    fun pictureMessagesSurviveTheRoundTrip() {
        val msg = ChatMessage(
            id = 0L,
            rev = 0L,
            clientMsgId = "c3",
            senderDeviceId = "d1",
            msgType = "image",
            text = "تعليق",
            mediaBase64 = "QUJD",
            mediaMime = "image/jpeg"
        )
        val back = ChatMessage.fromCacheJson(msg.toCacheJson())
        assertEquals("image", back.msgType)
        assertEquals("تعليق", back.text)
        assertEquals("QUJD", back.mediaBase64)
    }

    @Test
    fun videoMessageCarriesItsFrameAndItsFile() {
        val msg = ChatMessage(
            id = 0L,
            rev = 0L,
            clientMsgId = "v1",
            senderDeviceId = "d1",
            // The server only knows these types: a video is a file whose
            // first frame travels inside the message.
            msgType = "file",
            mediaBase64 = "QUJD",
            mediaMime = "video/mp4",
            fileName = "clip.mp4",
            fileSize = 1234L,
            filePath = "rooms/x/v1.bin",
            localFileUri = "content://media/1"
        )
        val payload = JSONObject(msg.toPayloadJson())
        // The frame travels with the message, the video itself is a file.
        assertEquals("QUJD", payload.optString("m"))
        assertEquals("video/mp4", payload.optString("mm"))
        assertEquals("rooms/x/v1.bin", payload.optString("fp"))
        assertEquals(1234L, payload.optLong("fs"))
        assertEquals("file", payload.optString("k"))
        assertTrue(msg.summaryPreview().contains("فيديو"))
    }

    @Test
    fun aVideoIsAFileWithItsFirstFrame() {
        val video = ChatMessage(
            id = 1L,
            rev = 1L,
            clientMsgId = "v2",
            senderDeviceId = "d1",
            msgType = "file",
            mediaBase64 = "QUJD",
            mediaMime = "video/mp4"
        )
        val picture = ChatMessage(
            id = 2L,
            rev = 1L,
            clientMsgId = "p2",
            senderDeviceId = "d1",
            msgType = "image",
            mediaBase64 = "QUJD",
            mediaMime = "image/jpeg"
        )
        val document = ChatMessage(
            id = 3L,
            rev = 1L,
            clientMsgId = "f2",
            senderDeviceId = "d1",
            msgType = "file",
            mediaBase64 = "QUJD",
            mediaMime = "application/pdf"
        )
        assertTrue(MediaRules.isVideo(video))
        assertTrue(MediaRules.hasPicture(video))
        // A picture and a document are not videos.
        assertFalse(MediaRules.isVideo(picture))
        assertFalse(MediaRules.isVideo(document))
        // A file without its frame shows no picture at all.
        val noFrame = video.copy(mediaBase64 = "")
        assertFalse(MediaRules.hasPicture(noFrame))
    }

    @Test
    fun thePublishedVersionHasToBeNewerThanTheOneOnThePhone() {
        assertTrue(UpdateChecker.isNewer("1.119.0", "1.118.0"))
        assertTrue(UpdateChecker.isNewer("1.119.0", "1.9.0"))
        assertFalse(UpdateChecker.isNewer("1.119.0", "1.119.0"))
        assertFalse(UpdateChecker.isNewer("1.118.0", "1.119.0"))
    }

    @Test
    fun theFullScreenMediaKeepsItsEdgesAndOnlyTheControlsMove() {
        // The picture stays edge to edge: the media itself is never
        // padded, so no black frame appears around it.
        assertEquals(0, MediaInsets.controlMargin(0, 0))
        // A control above the gesture bar keeps its own margin and
        // adds the distance from the bar.
        assertEquals(86 + 24, MediaInsets.controlMargin(86, 24))
        // The cutout counts as well: a notched screen pushes the top
        // controls further down, never less.
        assertEquals(64, MediaInsets.topOffset(statusBar = 64, cutout = 0))
        assertEquals(64, MediaInsets.topOffset(statusBar = 24, cutout = 64))
        assertEquals(48, MediaInsets.topOffset(statusBar = 24, cutout = 48))
        // The same for the gesture bar at the bottom.
        assertEquals(24, MediaInsets.bottomOffset(navigationBar = 24, cutout = 0))
        assertEquals(40, MediaInsets.bottomOffset(navigationBar = 24, cutout = 40))
        // In landscape the notch sits on a side: the controls that
        // span the width step aside from it.
        assertEquals(0, MediaInsets.sideOffset(cutoutLeft = 0, cutoutRight = 0))
        assertEquals(48, MediaInsets.sideOffset(cutoutLeft = 48, cutoutRight = 0))
        assertEquals(48, MediaInsets.sideOffset(cutoutLeft = 0, cutoutRight = 48))
    }

    @Test
    fun theBottomControlsRideOnTheKeyboardWhileItIsOpen() {
        // Keyboard closed: the gesture bar is the reference.
        assertEquals(24, MediaInsets.bottomLift(keyboard = 0, navigationBar = 24))
        // Keyboard open: the keyboard is the reference, and it is
        // always the taller of the two.
        assertEquals(420, MediaInsets.bottomLift(keyboard = 420, navigationBar = 24))
        // A keyboard that has not reported yet never hides the bar.
        assertEquals(24, MediaInsets.bottomLift(keyboard = 0, navigationBar = 24))
    }

    @Test
    fun musicTrackSurvivesTheRoundTrip() {
        val track = MusicTrack(
            trackId = 5L,
            title = "-song ",
            artist = "artist",
            album = "album",
            durationMs = 120_000L,
            artworkUrl = "https://example.com/a.jpg",
            previewUrl = "https://example.com/p.mp3"
        )
        val back = MusicTrack.parse(track.toJson().toString())
        assertTrue(back != null)
        assertEquals(track, back)
    }
}
