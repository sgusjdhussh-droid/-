package com.wesal.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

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
    val previewUrl: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("trackId", trackId)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("durationMs", durationMs)
        put("artworkUrl", artworkUrl)
        put("previewUrl", previewUrl)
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
                previewUrl = o.optString("previewUrl")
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

/**
 * Music search over the iTunes Search API: no key, no account, Arabic
 * and English terms both work, and every result carries the official
 * 30 s preview URL + artwork. Previews are streamed, never stored.
 */
object MusicApi {

    suspend fun search(term: String, limit: Int = 25): List<MusicTrack> {
        val first = searchStore(term, limit, "EG")
        return if (first.isNotEmpty()) first else searchStore(term, limit, null)
    }

    private suspend fun searchStore(term: String, limit: Int, country: String?): List<MusicTrack> =
        withContext(Dispatchers.IO) {
            val q = URLEncoder.encode(term.trim(), "UTF-8")
            if (q.isBlank()) return@withContext emptyList()
            val url = "https://itunes.apple.com/search?term=$q&media=music&entity=song" +
                "&limit=$limit" + if (country != null) "&country=$country" else ""
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("User-Agent", "WesalMusic/1.0")
            }
            try {
                if (conn.responseCode != 200) return@withContext emptyList()
                val body = conn.inputStream.bufferedReader().readText()
                val results = JSONObject(body).optJSONArray("results")
                    ?: return@withContext emptyList()
                val out = ArrayList<MusicTrack>()
                for (i in 0 until results.length()) {
                    val r = results.optJSONObject(i) ?: continue
                    val preview = r.optString("previewUrl")
                    if (preview.isBlank()) continue
                    out.add(
                        MusicTrack(
                            trackId = r.optLong("trackId", 0L),
                            title = r.optString("trackName"),
                            artist = r.optString("artistName"),
                            album = r.optString("collectionName"),
                            durationMs = r.optLong("trackTimeMillis", 30_000L),
                            artworkUrl = r.optString("artworkUrl100")
                                .replace("100x100bb", "300x300bb"),
                            previewUrl = preview
                        )
                    )
                }
                out
            } catch (_: Throwable) {
                emptyList()
            } finally {
                conn.disconnect()
            }
        }
}
