package com.wesal.chat

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted generic-file transport backed by the private Supabase Storage
 * bucket `wesal-files`.
 *
 * Important honesty note: this is the project's existing free Supabase
 * storage, not unlimited storage. Files are AES-256-GCM encrypted on the
 * sender's phone before upload; the bucket only ever receives ciphertext.
 */
object FileStorage {
    const val BUCKET = "wesal-files"
    const val MAX_FILE_BYTES: Long = 50L * 1024L * 1024L

    fun storagePath(roomHash: String, clientMsgId: String): String =
        "$roomHash/$clientMsgId.enc"

    fun uploadEncryptedFile(path: String, encryptedFile: File): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = openStorageConnection(path, "POST").apply {
                doOutput = true
                setRequestProperty("Content-Type", "application/octet-stream")
                setRequestProperty("x-upsert", "false")
                setFixedLengthStreamingMode(encryptedFile.length())
            }
            FileInputStream(encryptedFile).use { input ->
                conn.outputStream.use { output -> input.copyTo(output, 64 * 1024) }
            }
            val code = conn.responseCode
            drainQuietly(conn, code)
            code in 200..299 || code == 409 // deterministic path: an earlier retry may have uploaded it
        } catch (_: Throwable) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    fun downloadEncryptedFile(path: String, encryptedFile: File): Boolean {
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

    fun deleteEncryptedFile(path: String): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = openStorageConnection(path, "DELETE")
            val code = conn.responseCode
            drainQuietly(conn, code)
            code in 200..299 || code == 404
        } catch (_: Throwable) {
            false
        } finally {
            conn?.disconnect()
        }
    }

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
