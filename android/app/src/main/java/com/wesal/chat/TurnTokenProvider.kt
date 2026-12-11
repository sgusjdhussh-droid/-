package com.wesal.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches short-lived Cloudflare TURN credentials from our `turn-token`
 * Edge Function (auth + rate limits live server-side) and caches them
 * for 12 h — a call never waits on a mint unless the cache is cold.
 * Returns the iceServers array as a JSON string, or null (caller then
 * falls back to STUN-only and says so in the UI if ICE fails).
 */
object TurnTokenProvider {

    private const val CACHE_MS = 12L * 60 * 60 * 1000

    suspend fun iceServersJson(store: LocalStore): String? {
        val (cached, fetchedAt) = store.getTurnCache()
        if (cached.isNotBlank() &&
            System.currentTimeMillis() - fetchedAt < CACHE_MS
        ) {
            return cached
        }
        val fresh = fetch(store) ?: return cached.ifBlank { null }
        store.setTurnCache(fresh, System.currentTimeMillis())
        return fresh
    }

    private suspend fun fetch(store: LocalStore): String? = withContext(Dispatchers.IO) {
        try {
            val url = URL("${AppConfig.SUPABASE_URL}/functions/v1/turn-token")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 8_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("apikey", AppConfig.SUPABASE_ANON_KEY)
                setRequestProperty("Authorization", "Bearer ${AppConfig.SUPABASE_ANON_KEY}")
            }
            val body = JSONObject().apply {
                put("phone_hash", store.getMyPhoneHash())
                put("auth_token_hash", store.getAuthTokenHash())
            }.toString()
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return@withContext null
            val raw = conn.inputStream.bufferedReader().use { it.readText() }
            val o = JSONObject(raw)
            if (!o.optBoolean("ok", false)) return@withContext null
            val servers = o.optJSONArray("iceServers") ?: return@withContext null
            servers.toString()
        } catch (_: Throwable) {
            null
        }
    }
}
