package com.wesal.chat

import org.json.JSONObject

/** One music track as shared in chat: metadata + a legal 30-second
 *  preview stream. The full song is never downloaded or redistributed —
 *  only the rights-holder's own preview URL travels in the payload. */
data class MusicTrack(
    val trackId: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String,
    val previewUrl: String,
    /** "itunes" (stable preview links) or "deezer" (links expire —
     *  refreshed at play time). */
    val source: String = "itunes"
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("trackId", trackId)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        put("artworkUrl", artworkUrl)
        put("previewUrl", previewUrl)
        put("source", source)
    }

    fun durationText(): String {
        val s = (durationMs / 1000).toInt()
        return "%d:%02d".format(s / 60, s % 60)
    }

    companion object {
        fun fromJson(o: JSONObject): MusicTrack? = try {
            MusicTrack(
                trackId = o.optLong("trackId", 0L),
                title = o.optString("title"),
                artist = o.optString("artist"),
                album = o.optString("album"),
                durationMs = o.optLong("durationMs", 30_000L),
                artworkUrl = o.optString("artworkUrl"),
                previewUrl = o.optString("previewUrl"),
                source = o.optString("source", "itunes")
            )
        } catch (_: Throwable) {
            null
        }

        fun parse(json: String): MusicTrack? =
            try {
                fromJson(JSONObject(json))
            } catch (_: Throwable) {
                null
            }
    }
}
