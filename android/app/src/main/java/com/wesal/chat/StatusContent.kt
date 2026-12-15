package com.wesal.chat

import org.json.JSONObject

/**
 * Decrypted status content. kind: "text" | "photo" | "video" | "music"
 * | "voice".
 *
 * A photo/video status may carry a song: [music] holds the full track
 * metadata (title, artist, artwork) and [musicUrl] the rights-holder
 * preview that actually plays. The song always comes from Wesal's own
 * search — never from the phone's music library.
 *
 * [durationSec] is the length of a voice status (0 = unknown). Old
 * payloads simply do not carry it, so they keep working unchanged.
 */
data class StatusTextOverlay(
    val text: String,
    /** Center position as a 0..1 fraction of the media viewport. */
    val x: Float,
    val y: Float,
    val color: Int,
    val sizeSp: Float
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("t", text.take(500))
        put("x", x.coerceIn(0f, 1f).toDouble())
        put("y", y.coerceIn(0f, 1f).toDouble())
        put("c", color)
        put("s", sizeSp.coerceIn(10f, 72f).toDouble())
    }

    companion object {
        fun fromJson(o: JSONObject): StatusTextOverlay = StatusTextOverlay(
            text = o.optString("t", "").take(500),
            x = o.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
            y = o.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f),
            color = o.optInt("c", android.graphics.Color.WHITE),
            sizeSp = o.optDouble("s", 22.0).toFloat().coerceIn(10f, 72f)
        )
    }
}

data class StatusContent(
    val kind: String,
    val text: String = "",
    val mediaBase64: String = "",
    val mediaMime: String = "",
    val musicUrl: String = "",
    val music: MusicTrack? = null,
    /** Offset, in the selected preview track, where status playback begins. */
    val musicStartMs: Long = 0L,
    val durationSec: Int = 0,
    /** Position/style-preserving text overlays for video (photos are rendered into their pixels). */
    val overlays: List<StatusTextOverlay> = emptyList(),
    /** Whether embedded video audio is muted; separate soundtrack playback is unaffected. */
    val muteVideoAudio: Boolean = false
) {
    fun toJson(): String = JSONObject().apply {
        put("kind", kind)
        if (text.isNotEmpty()) put("t", text)
        if (mediaBase64.isNotEmpty()) put("m", mediaBase64)
        if (mediaMime.isNotEmpty()) put("mm", mediaMime)
        if (musicUrl.isNotEmpty()) put("music", musicUrl)
        if (durationSec > 0) put("ds", durationSec)
        music?.let { put("mt", it.toJson()) }
        if (musicStartMs > 0L) put("ms", musicStartMs.coerceAtMost(120_000L))
        if (overlays.isNotEmpty()) {
            put("ov", org.json.JSONArray().apply { overlays.take(30).forEach { put(it.toJson()) } })
        }
        if (muteVideoAudio) put("vm", true)
    }.toString()

    companion object {
        fun fromJson(o: JSONObject): StatusContent = StatusContent(
            kind = o.optString("kind", "text"),
            text = o.optString("t", ""),
            mediaBase64 = o.optString("m", ""),
            mediaMime = o.optString("mm", ""),
            musicUrl = o.optString("music", ""),
            music = o.optJSONObject("mt")?.let { MusicTrack.fromJson(it) },
            musicStartMs = o.optLong("ms", 0L).coerceIn(0L, 120_000L),
            durationSec = o.optInt("ds", 0),
            overlays = o.optJSONArray("ov")?.let { arr ->
                (0 until minOf(arr.length(), 30)).mapNotNull { i ->
                    arr.optJSONObject(i)?.let(StatusTextOverlay::fromJson)
                        ?.takeIf { it.text.isNotBlank() }
                }
            }.orEmpty(),
            muteVideoAudio = o.optBoolean("vm", false)
        )
    }
}
