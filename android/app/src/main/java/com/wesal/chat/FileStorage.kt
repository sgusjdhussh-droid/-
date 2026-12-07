package com.wesal.chat

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted generic-file transport.
 *
 * v1.53 method (completely different from the old Supabase Storage bucket):
 * the AES-256-GCM encrypted blob is split into 256 KB chunks, each stored
 * base64-encoded as a row in the Postgres table `wesal_file_chunks`
 * (room_hash + msg_id + idx). The recipient reads the rows back in order,
 * concatenates them and decrypts locally — no Storage bucket involved.
 *
 * Downloads still fall back to the legacy private bucket `wesal-files` so
 * files sent by older app versions keep opening.
 */
object FileStorage {
    const val BUCKET = "wesal-files"
    const val MAX_FILE_BYTES: Long = 50L * 1024L * 1024L
    private const val CHUNK_BYTES = 256 * 1024
    private const val CHUNKS_PER_REQUEST = 4

    fun storagePath(roomHash: String, clientMsgId: String): String =
        "$roomHash/$clientMsgId.enc"

    private fun parsePath(path: String): Pair<String, String>? {
        val parts = path.split('/')
        if (parts.size != 2) return null
        val msgId = parts[1].removeSuffix(".enc")
        if (parts[0].length != 64 || msgId.length != 36) return null
        return parts[0] to msgId
    }

    // ---------------------------------------------------------------- upload

    fun uploadEncryptedFile(path: String, encryptedFile: File): Boolean {
        val (roomHash, msgId) = parsePath(path) ?: return false
        return try {
            val total = encryptedFile.length()
            if (total <= 0L) return false
            var idx = 0
            var batch = JSONArray()
            fun flush(): Boolean {
                if (batch.length() == 0) return true
                val ok = postChunks(batch)
                batch = JSONArray()
                return ok
            }
            FileInputStream(encryptedFile).use { input ->
                val buf = ByteArray(CHUNK_BYTES)
                while (true) {
                    var read = 0
                    while (read < buf.size) {
                        val n = input.read(buf, read, buf.size - read)
                        if (n < 0) break
                        read += n
                    }
                    if (read == 0) break
                    val data = if (read == buf.size) buf else buf.copyOf(read)
                    batch.put(
                        JSONObject()
                            .put("room_hash", roomHash)
                            .put("msg_id", msgId)
                            .put("idx", idx)
                            .put("data", Base64.encodeToString(data, Base64.NO_WRAP))
                    )
                    idx++
                    if (batch.length() >= CHUNKS_PER_REQUEST && !flush()) return false
                    if (read < buf.size) break
                }
            }
            idx > 0 && flush()
        } catch (_: Throwable) {
            false
        }
    }

    private fun postChunks(rows: JSONArray): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = restConnection("${AppConfig.SUPABASE_URL}/rest/v1/wesal_file_chunks", "POST").apply {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Prefer", "resolution=merge-duplicates")
            }
            conn.outputStream.use { it.write(rows.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            drainQuietly(conn, code)
            code in 200..299
        } catch (_: Throwable) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    // ---------------------------------------------------------------- download

    fun downloadEncryptedFile(
        path: String,
        encryptedFile: File,
        onProgress: ((Int) -> Unit)? = null
    ): Boolean {
        // New chunked method first; legacy bucket only for pre-v1.53 files.
        if (downloadChunks(path, encryptedFile, onProgress)) return true
        return downloadFromBucket(path, encryptedFile)
    }

    private fun downloadChunks(
        path: String,
        encryptedFile: File,
        onProgress: ((Int) -> Unit)? = null
    ): Boolean {
        val (roomHash, msgId) = parsePath(path) ?: return false
        var conn: HttpURLConnection? = null
        return try {
            encryptedFile.parentFile?.mkdirs()
            val url = "${AppConfig.SUPABASE_URL}/rest/v1/wesal_file_chunks" +
                "?room_hash=eq.$roomHash&msg_id=eq.$msgId&select=data&order=idx.asc"
            conn = restConnection(url, "GET")
            val code = conn.responseCode
            if (code !in 200..299) {
                drainQuietly(conn, code)
                return false
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val rows = JSONArray(text)
            if (rows.length() == 0) return false
            FileOutputStream(encryptedFile).use { out ->
                for (i in 0 until rows.length()) {
                    val b64 = rows.getJSONObject(i).optString("data", "")
                    if (b64.isBlank()) return false
                    out.write(Base64.decode(b64, Base64.DEFAULT))
                    onProgress?.invoke(((i + 1) * 100) / rows.length())
                }
            }
            encryptedFile.length() > 28L
        } catch (_: Throwable) {
            encryptedFile.delete()
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun downloadFromBucket(path: String, encryptedFile: File): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            encryptedFile.parentFile?.mkdirs()
            conn = openStorageConnection(path, "GET")
            val code = conn.responseCode
            if (code !in 200..299) {
                drainQuietly(conn, code)
                return false
            }
            conn.inputStream.use { input ->
                FileOutputStream(encryptedFile).use { output -> input.copyTo(output, 64 * 1024) }
            }
            encryptedFile.length() > 28L
        } catch (_: Throwable) {
            encryptedFile.delete()
            false
        } finally {
            conn?.disconnect()
        }
    }

    // ---------------------------------------------------------------- delete

    fun deleteEncryptedFile(path: String): Boolean {
        val chunksOk = deleteChunks(path)
        var conn: HttpURLConnection? = null
        val bucketOk = try {
            conn = openStorageConnection(path, "DELETE")
            val code = conn.responseCode
            drainQuietly(conn, code)
            code in 200..299 || code == 404
        } catch (_: Throwable) {
            false
        } finally {
            conn?.disconnect()
        }
        return chunksOk || bucketOk
    }

    private fun deleteChunks(path: String): Boolean {
        val (roomHash, msgId) = parsePath(path) ?: return false
        var conn: HttpURLConnection? = null
        return try {
            val url = "${AppConfig.SUPABASE_URL}/rest/v1/wesal_file_chunks" +
                "?room_hash=eq.$roomHash&msg_id=eq.$msgId"
            conn = restConnection(url, "DELETE")
            val code = conn.responseCode
            drainQuietly(conn, code)
            code in 200..299
        } catch (_: Throwable) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    // ---------------------------------------------------------------- crypto + misc

    fun decryptToFile(encryptedFile: File, plainFile: File, key: SecretKeySpec): Boolean {
        return try {
            plainFile.parentFile?.mkdirs()
            val tmp = File(plainFile.parentFile, plainFile.name + ".tmp")
            FileInputStream(encryptedFile).use { input ->
                FileOutputStream(tmp).use { output ->
                    CryptoManager.decryptStream(input, output, key)
                }
            }
            if (plainFile.exists()) plainFile.delete()
            tmp.renameTo(plainFile) || run {
                tmp.copyTo(plainFile, overwrite = true)
                tmp.delete()
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> "حجم غير معروف"
        bytes < 1024L -> "$bytes بايت"
        bytes < 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(java.util.Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    private fun restConnection(url: String, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 120_000
            setRequestProperty("apikey", AppConfig.SUPABASE_ANON_KEY)
            setRequestProperty("Authorization", "Bearer ${AppConfig.SUPABASE_ANON_KEY}")
            setRequestProperty("User-Agent", "Wesal-Android")
        }

    private fun openStorageConnection(path: String, method: String): HttpURLConnection {
        val encodedPath = path.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }
        return (URL("${AppConfig.SUPABASE_URL}/storage/v1/object/$BUCKET/$encodedPath")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 120_000
            setRequestProperty("apikey", AppConfig.SUPABASE_ANON_KEY)
            setRequestProperty("Authorization", "Bearer ${AppConfig.SUPABASE_ANON_KEY}")
            setRequestProperty("User-Agent", "Wesal-Android")
        }
    }

    private fun drainQuietly(conn: HttpURLConnection, code: Int) {
        try {
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            stream?.use { it.readBytes() }
        } catch (_: Throwable) {
        }
    }
}
