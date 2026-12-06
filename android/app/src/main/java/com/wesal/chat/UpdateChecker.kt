package com.wesal.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks GitHub Releases for a newer Wesal build so every user gets told
 * about updates the moment they open the app, with a one-tap download.
 */
object UpdateChecker {

    data class UpdateInfo(val version: String, val downloadUrl: String, val notes: String)

    private const val LATEST_URL = "https://api.github.com/repos/sgusjdhussh-droid/-/releases/latest"

    suspend fun check(currentVersion: String): UpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(LATEST_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "WesalApp")
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if (code !in 200..299 || text.isBlank()) return@runCatching null
            val obj = JSONObject(text)
            val tag = obj.optString("tag_name", "")
            val latest = tag.removePrefix("wesal-v").removePrefix("v").trim()
            if (latest.isBlank() || !isNewer(latest, currentVersion)) return@runCatching null
            var apkUrl = ""
            val assets = obj.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    if (a.optString("name").endsWith(".apk")) {
                        apkUrl = a.optString("browser_download_url")
                        break
                    }
                }
            }
            if (apkUrl.isBlank()) apkUrl = obj.optString("html_url")
            if (apkUrl.isBlank()) return@runCatching null
            UpdateInfo(latest, apkUrl, obj.optString("body", "").take(500))
        }.getOrNull()
    }

    private fun isNewer(latest: String, current: String): Boolean {
        val l = latest.split(".").map { it.toIntOrNull() ?: 0 }
        val c = current.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(l.size, c.size)) {
            val lv = l.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (lv != cv) return lv > cv
        }
        return false
    }
}
