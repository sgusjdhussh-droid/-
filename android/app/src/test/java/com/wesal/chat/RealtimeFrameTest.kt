package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decoding of the Realtime wire frames.
 *
 * The binary layout used here is not guesswork: these exact bytes were
 * captured from the live Supabase Realtime server while probing the
 * instant-delivery chain (see `scripts/realtime_handshake_matrix.py` and
 * the CI live test).
 */
class RealtimeFrameTest {

    private val room = "3488783b9b8df11a7f5484f0ad86265384b667f732b842ed65df4aa15f3be582"
    private val topic = "realtime:nt:97fcc0e06f584e9da95d1d393fce668b"
    private val metadata = """{"id":"ccd5a4f6-7cfd-4f9f-9008-98680a276a57"}"""

    /** Builds a user-broadcast frame exactly like the server sends it. */
    private fun userBroadcastFrame(
        topic: String,
        event: String,
        metadata: String,
        payload: String,
        encoding: Int = 1
    ): ByteArray {
        val t = topic.toByteArray(Charsets.UTF_8)
        val e = event.toByteArray(Charsets.UTF_8)
        val m = metadata.toByteArray(Charsets.UTF_8)
        val p = payload.toByteArray(Charsets.UTF_8)
        val out = java.io.ByteArrayOutputStream()
        out.write(4)
        out.write(t.size)
        out.write(e.size)
        out.write(m.size)
        out.write(encoding)
        out.write(t)
        out.write(e)
        out.write(m)
        out.write(p)
        return out.toByteArray()
    }

    @Test
    fun decodesUserBroadcastBinaryFrame() {
        val payload = """{"id": "ccd5a4f6-7cfd-4f9f-9008-98680a276a57", "rev": 4432, "room": "$room"}"""
        val bytes = userBroadcastFrame(topic, "msg", metadata, payload)

        val decoded = RealtimeFrame.decode(0x2, bytes)
        assertNotNull("binary frame was not decoded", decoded)
        assertEquals(topic, decoded!!.topic)
        assertEquals("msg", decoded.event)
        assertEquals(room, RealtimeFrame.roomOf(decoded))
        // The metadata carries the broadcast id, not any content.
        assertEquals("ccd5a4f6-7cfd-4f9f-9008-98680a276a57", decoded.metadata?.optString("id"))
    }

    @Test
    fun decodedPingCarriesNoMessageContent() {
        val payload = """{"id": "ccd5a4f6-7cfd-4f9f-9008-98680a276a57", "rev": 4432, "room": "$room"}"""
        val bytes = userBroadcastFrame(topic, "msg", metadata, payload)
        val decoded = RealtimeFrame.decode(0x2, bytes)!!
        val json = decoded.payload!!.toString()
        assertTrue("ping must not carry a message body", !json.contains("payload_enc"))
        assertTrue("ping must not carry the sender", !json.contains("sender_device_id"))
        assertEquals(room, decoded.payload!!.optString("room"))
    }

    @Test
    fun decodesTextBroadcastFrame() {
        val text = """[null,null,"realtime:nt:abc","msg",{"room":"$room","rev":7}]"""
        val decoded = RealtimeFrame.decode(0x1, text.toByteArray(Charsets.UTF_8))
        assertNotNull(decoded)
        assertEquals("msg", decoded!!.event)
        assertEquals(room, RealtimeFrame.roomOf(decoded))
    }

    @Test
    fun decodesJoinReply() {
        val text = """["1","1","realtime:nt:abc","phx_reply",{"status":"ok","response":{"postgres_changes":[]}}]"""
        val decoded = RealtimeFrame.decode(0x1, text.toByteArray(Charsets.UTF_8))
        assertNotNull(decoded)
        assertEquals("phx_reply", decoded!!.event)
        assertEquals("ok", decoded.payload?.optString("status"))
        // A reply is not a ping.
        assertNull(RealtimeFrame.roomOf(decoded))
    }

    @Test
    fun ignoresGarbage() {
        assertNull(RealtimeFrame.decode(0x1, "not json".toByteArray(Charsets.UTF_8)))
        assertNull(RealtimeFrame.decode(0x2, byteArrayOf(9, 9, 9)))
        assertNull(RealtimeFrame.decode(0x1, ByteArray(0)))
    }

    // --- the instant typing signal ---

    private val typingPayload =
        """{"id":"ccd5a4f6-7cfd-4f9f-9008-98680a276a57","room":"$room",""" +
            """"typing":true,"seq":42,"until":"2026-12-08T12:00:05.000Z",""" +
            """"server_now":"2026-12-08T12:00:00.000Z"}"""

    @Test
    fun decodesTheTypingEvent() {
        val bytes = userBroadcastFrame(topic, "typing", metadata, typingPayload)
        val decoded = RealtimeFrame.decode(0x2, bytes)
        assertNotNull("typing frame was not decoded", decoded)
        val typing = RealtimeFrame.typingOf(decoded!!)
        assertNotNull("typing payload was not read", typing)
        val t = typing!!
        assertEquals(room, t.roomHash)
        assertTrue(t.typing)
        assertEquals(42L, t.seq)
    }

    @Test
    fun theTypingEventCarriesNoContent() {
        val bytes = userBroadcastFrame(topic, "typing", metadata, typingPayload)
        val decoded = RealtimeFrame.decode(0x2, bytes)!!
        val json = decoded.payload!!.toString()
        assertTrue("typing event must not carry a message body", !json.contains("payload_enc"))
        assertTrue("typing event must not carry the sender", !json.contains("sender_device_id"))
        assertTrue("typing event must not carry a name", !json.contains("display_name"))
        assertTrue("typing event must not carry a key", !json.contains("secret"))
    }

    @Test
    fun aTypingEventIsNotAMessagePing() {
        val bytes = userBroadcastFrame(topic, "typing", metadata, typingPayload)
        val decoded = RealtimeFrame.decode(0x2, bytes)!!
        // The two signals travel on the same topic, so the event name is
        // what tells them apart — a typing event must never trigger a
        // full sync of the room.
        assertFalse(RealtimeFrame.isMessagePing(decoded))
        assertTrue(RealtimeFrame.EVENT_TYPING != RealtimeFrame.EVENT_MESSAGE)
    }

    @Test
    fun aMessagePingIsNotATypingEvent() {
        val payload = """{"id": "ccd5a4f6", "rev": 4432, "room": "$room"}"""
        val bytes = userBroadcastFrame(topic, "msg", metadata, payload)
        val decoded = RealtimeFrame.decode(0x2, bytes)!!
        assertTrue(RealtimeFrame.isMessagePing(decoded))
        assertNull(RealtimeFrame.typingOf(decoded))
    }

    @Test
    fun aTypingEventWithoutARoomIsIgnored() {
        val payload = """{"typing":true,"seq":1}"""
        val bytes = userBroadcastFrame(topic, "typing", metadata, payload)
        val decoded = RealtimeFrame.decode(0x2, bytes)!!
        assertNull(RealtimeFrame.typingOf(decoded))
    }
}
