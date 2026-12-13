package com.wesal.chat

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The status payload has to stay readable for every version of the
 * app: a status published today must open on an old phone, and a
 * status published months ago must open on a new one.
 */
class StatusContentTest {

    @Test
    fun theVoiceDurationSurvivesTheEncryptedPayload() {
        val original = StatusContent(
            kind = "voice",
            mediaBase64 = "AAAABBBB",
            mediaMime = "audio/mp4",
            durationSec = 17
        )
        val json = JSONObject(original.toJson())
        val back = StatusContent.fromJson(json)
        assertEquals("voice", back.kind)
        assertEquals("AAAABBBB", back.mediaBase64)
        assertEquals("audio/mp4", back.mediaMime)
        assertEquals(17, back.durationSec)
    }

    @Test
    fun anOldPayloadWithoutADurationStillOpens() {
        // exactly what an older version of the app wrote
        val old = JSONObject()
            .put("kind", "voice")
            .put("m", "AAAABBBB")
            .put("mm", "audio/mp4")
        val back = StatusContent.fromJson(old)
        assertEquals("voice", back.kind)
        assertEquals(0, back.durationSec)
    }

    @Test
    fun aStatusWithoutASongKeepsItsOldShape() {
        val original = StatusContent(kind = "photo", text = "صباح الخير", mediaBase64 = "AAA")
        val json = JSONObject(original.toJson())
        assertTrue("a status without a song must not carry song keys", !json.has("music"))
        assertTrue(!json.has("mt"))
        assertTrue(!json.has("ds"))
        val back = StatusContent.fromJson(json)
        assertEquals("photo", back.kind)
        assertEquals("صباح الخير", back.text)
        assertEquals("AAA", back.mediaBase64)
    }
}
