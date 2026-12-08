package com.wesal.chat

import org.json.JSONObject

/**
 * Decrypted status content. kind: "text" | "photo" | "video" | "music".
 *
 * A photo/video status may carry a song: [music] holds the full track
 * metadata (title, artist, artwork) and [musicUrl] the rights-holder
 * preview that actually plays. The song always comes from Wesal's own
 * search — never from the phone's music library.
 */
data class StatusContent(
    val kind: String,
    val text: String = "",
    val mediaBase64: String = "",
    val mediaMime: String = "",
    val musicUrl: String = "",
    val music: MusicTrack? = null
) {
    fun toJson(): String = JSONObject().apply {
        put("kind", kind)
        if (text.isNotEmpty()) put("t", text)
        if (mediaBase64.isNotEmpty()) put("m", mediaBase64)
        if (mediaMime.isNotEmpty()) put("mm", mediaMime)
        if (musicUrl.isNotEmpty()) put("music", musicUrl)
        music?.let { put("mt", it.toJson()) }
    }.toString()

    companion object {
        fun fromJson(o: JSONObject): StatusContent = StatusContent(
            kind = o.optString("kind", "text"),
            text = o.optString("t", ""),
            mediaBase64 = o.optString("m", ""),
            mediaMime = o.optString("mm", ""),
            musicUrl = o.optString("music", ""),
            music = o.optJSONObject("mt")?.let { MusicTrack.fromJson(it) }
        )
    }
}
