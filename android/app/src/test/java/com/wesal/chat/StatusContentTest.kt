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
    fun musicStartOffsetSurvivesStatusPayloadRoundTrip() {
        val original = StatusContent(kind = "video", musicStartMs = 12_500L)
        val back = StatusContent.fromJson(JSONObject(original.toJson()))
        assertEquals(12_500L, back.musicStartMs)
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
    fun videoTextOverlaysRoundTripWithNormalizedPositionsAndStyle() {
        val original = StatusContent(
            kind = "video",
            overlays = listOf(StatusTextOverlay("مرحبا", 0.27f, 0.74f, 0xFF43A047.toInt(), 36f)),
            muteVideoAudio = true
        )
        val back = StatusContent.fromJson(JSONObject(original.toJson()))
        assertEquals(original.overlays, back.overlays)
        assertEquals(original.muteVideoAudio, back.muteVideoAudio)
    }

    @Test
    fun overlayCoordinatesAndSizeAreClampedBeforeRendering() {
        val overlay = StatusTextOverlay("نص", 1.5f, -0.2f, -1, 120f)
        val back = StatusTextOverlay.fromJson(overlay.toJson())
        assertEquals(1f, back.x, 0.0001f)
        assertEquals(0f, back.y, 0.0001f)
        assertEquals(72f, back.sizeSp, 0.0001f)
    }

    @Test
    fun videoOverlayPayloadIsLimitedToThirtyItems() {
        val overlays = (1..40).map { StatusTextOverlay("نص $it", 0.5f, 0.5f, -1, 22f) }
        val back = StatusContent.fromJson(JSONObject(StatusContent(kind = "video", overlays = overlays).toJson()))
        assertEquals(30, back.overlays.size)
    }

    @Test
    fun legacyStatusesWithoutOverlayMetadataStillOpen() {
        val back = StatusContent.fromJson(JSONObject().put("kind", "video").put("m", "AAA"))
        assertTrue(back.overlays.isEmpty())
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
