package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The checks of the chat-audio forwarding:
 *  - only a voice note that still has its clip can be forwarded,
 *  - the clip is found in the memory OR in the cached media file,
 *  - the forwarded message is a voice note, marked as forwarded.
 */
class ChatAudioForwardTest {

    private fun voice(
        mediaBase64: String = "",
        mediaFile: String = "",
        durationSec: Int = 7,
        isDeleted: Boolean = false,
        decryptFailed: Boolean = false
    ) = ChatMessage(
        id = 1L,
        rev = 1L,
        clientMsgId = "c1",
        senderDeviceId = "dev",
        msgType = "voice",
        mediaBase64 = mediaBase64,
        mediaMime = "audio/mp4",
        durationSec = durationSec,
        isDeleted = isDeleted,
        decryptFailed = decryptFailed,
        mediaFile = mediaFile
    )

    @Test
    fun aVoiceNoteWithItsClipCanBeForwarded() {
        assertTrue(ChatAudioForward.isForwardable(voice(mediaBase64 = "AAA")))
        assertTrue(ChatAudioForward.isForwardable(voice(mediaFile = "clip_1")))
    }

    @Test
    fun aMessageWithoutAClipCannotBeForwarded() {
        assertFalse(ChatAudioForward.isForwardable(voice()))
        assertFalse(ChatAudioForward.isForwardable(voice(mediaBase64 = "AAA", isDeleted = true)))
        assertFalse(ChatAudioForward.isForwardable(voice(mediaBase64 = "AAA", decryptFailed = true)))
    }

    @Test
    fun aTextMessageIsNotAudio() {
        val text = voice(mediaBase64 = "AAA").copy(msgType = "text")
        assertFalse(ChatAudioForward.isForwardable(text))
    }

    @Test
    fun theClipComesFromTheMemoryWhenItIsThere() {
        assertEquals("AAA", ChatAudioForward.base64Of(voice(mediaBase64 = "AAA"), byteArrayOf(1, 2, 3)))
    }

    @Test
    fun theClipComesFromTheCachedFileWhenTheMemoryIsEmpty() {
        val b64 = ChatAudioForward.base64Of(voice(mediaFile = "clip_1"), byteArrayOf(1, 2, 3))
        assertTrue(b64.isNotEmpty())
        // The same bytes come back out.
        assertEquals(
            listOf<Byte>(1, 2, 3).toByteArray().toList(),
            CryptoManager.decodeBase64(b64).toList()
        )
    }

    @Test
    fun aMissingClipIsAnEmptyString() {
        assertEquals("", ChatAudioForward.base64Of(voice(), null))
        assertEquals("", ChatAudioForward.base64Of(voice(), byteArrayOf()))
    }

    @Test
    fun theForwardedMessageIsAVoiceNote() {
        val msg = ChatAudioForward.forwardedMessage(
            clientMsgId = "new-1",
            senderDeviceId = "dev",
            source = voice(durationSec = 12),
            mediaBase64 = "BBB"
        )
        assertEquals("voice", msg.msgType)
        assertEquals("BBB", msg.mediaBase64)
        assertEquals("audio/mp4", msg.mediaMime)
        assertEquals(12, msg.durationSec)
        assertTrue(msg.forwarded)
    }

    @Test
    fun aForwardedMessageWithNoTypeGetsTheDefaultOne() {
        val source = voice(durationSec = 3).copy(mediaMime = "")
        val msg = ChatAudioForward.forwardedMessage("n2", "dev", source, "CCC")
        assertEquals("audio/mp4", msg.mediaMime)
        assertEquals("CCC", msg.mediaBase64)
    }
}
