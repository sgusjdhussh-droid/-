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
internal class UploadProgressTracker(
    private val totalBytes: Long,
    private val onProgress: ((Float) -> Unit)?
) {
    private var completedBytes = 0L

    @Synchronized
    fun addCompleted(bytes: Long) {
        completedBytes = (completedBytes + bytes).coerceAtMost(totalBytes)
        onProgress?.invoke((completedBytes.toFloat() / totalBytes).coerceIn(0f, 1f))
    }
}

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

    /**
     * Sends the file in chunks.
     *
     * @param onProgress how much of the file really went out (0..1).
     * @param isCancelled checked between the chunks: when it says yes
     *        the upload stops instead of running to the end.
     */
    fun uploadEncryptedFile(
        path: String,
        encryptedFile: File,
        onProgress: ((Float) -> Unit)? = null,
        isCancelled: (() -> Boolean)? = null
    ): Boolean {
        val (roomHash, msgId) = parsePath(path) ?: return false
        // v1.60: batches are POSTed up to 3-at-a-time (the upsert is
        // idempotent per chunk idx, so parallel batches cannot corrupt
        // each other) — big files upload noticeably faster.
        val executor = java.util.concurrent.Executors.newFixedThreadPool(3)
        return try {
            val total = encryptedFile.length()
            if (total <= 0L) return false
            val futures = mutableListOf<Pair<java.util.concurrent.Future<Boolean>, Long>>()
            val progress = UploadProgressTracker(total, onProgress)
            var idx = 0
            var batch = JSONArray()
            var batchBytes = 0L
            fun flush() {
                if (batch.length() == 0) return
                val payload = batch.toString()
                val requestBytes = batchBytes
                batch = JSONArray()
                batchBytes = 0L
                futures.add(executor.submit<Boolean> { postChunksJson(payload) } to requestBytes)
            }
            FileInputStream(encryptedFile).use { input ->
                val buf = ByteArray(CHUNK_BYTES)
                while (true) {
                    if (isCancelled?.invoke() == true) return false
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
                    batchBytes += read
                    if (batch.length() >= CHUNKS_PER_REQUEST) flush()
                    if (read < buf.size) break
                }
            }
            flush()
            // Every chunk is waited for with a WATCHDOG: a request that
            // never answers must not keep the upload waiting for ever.
            // The first failure ends the wait — the rest of the chunks
            // are stopped by the shutdown below.
            idx > 0 && futures.all { (future, requestBytes) ->
                val uploaded = try {
                    future.get(CHUNK_WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
                } catch (_: Throwable) {
                    false
                }
                if (uploaded) progress.addCompleted(requestBytes)
                uploaded
            }
        } catch (_: Throwable) {
            false
        } finally {
            executor.shutdownNow()
        }
    }

    private fun postChunksJson(payload: String): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = restConnection("${AppConfig.SUPABASE_URL}/rest/v1/wesal_file_chunks", "POST").apply {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Prefer", "resolution=merge-duplicates")
            }
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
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

    /**
     * @param cancelled v1.68: polled between chunk batches — when it returns
     * true the download stops promptly (parts stay on disk for resume).
     */
    fun downloadEncryptedFile(
        path: String,
        encryptedFile: File,
        onProgress: ((Int) -> Unit)? = null,
        cancelled: (() -> Boolean)? = null
    ): Boolean {
        // New chunked method first; legacy bucket only when no chunk rows
        // exist (pre-v1.53 files). Never hide a corrupt/new-format upload by
        // falling back to a potentially stale legacy object at the same path.
        return when (downloadChunks(path, encryptedFile, onProgress, cancelled)) {
            ChunkDownloadResult.DOWNLOADED -> true
            ChunkDownloadResult.FAILED -> false
            ChunkDownloadResult.NOT_FOUND -> {
                if (cancelled?.invoke() == true) false
                else downloadFromBucket(path, encryptedFile)
            }
        }
    }

    internal enum class ChunkDownloadResult(val mayFallbackToLegacy: Boolean) {
        DOWNLOADED(false), NOT_FOUND(true), FAILED(false)
    }

    private fun downloadChunks(
        path: String,
        encryptedFile: File,
        onProgress: ((Int) -> Unit)? = null,
        cancelled: (() -> Boolean)? = null
    ): ChunkDownloadResult {
        val (roomHash, msgId) = parsePath(path) ?: return ChunkDownloadResult.FAILED
        return try {
            encryptedFile.parentFile?.mkdirs()
            val idxs = fetchChunkIdxs(roomHash, msgId) ?: return ChunkDownloadResult.FAILED
            if (idxs.isEmpty()) return ChunkDownloadResult.NOT_FOUND
            // v1.68: the chunk set must be exactly 0..max — a missing middle
            // row used to assemble a silently-corrupt file that only failed
            // later at decryption with a misleading error message.
            val orderedIdxs = idxs.sorted()
            if (orderedIdxs.size != orderedIdxs.toSet().size ||
                orderedIdxs.first() != 0 || orderedIdxs.last() != orderedIdxs.size - 1
            ) {
                // Corrupt/partial upload; do NOT fall back to the legacy
                // bucket for something the new method owns.
                return ChunkDownloadResult.FAILED
            }
            // v1.68: resume-friendly parallel download. Chunks are stored
            // as part files next to the target; on failure the parts stay
            // on disk so the next attempt resumes instead of starting over.
            val partsDir = File(encryptedFile.parentFile, encryptedFile.name + ".parts")
                .apply { mkdirs() }
            val totalChunks = orderedIdxs.size
            val doneCounter = java.util.concurrent.atomic.AtomicInteger(0)
            val failed = java.util.concurrent.atomic.AtomicBoolean(false)
            val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
            try {
                val futures = orderedIdxs.map { idx ->
                    pool.submit<Boolean> {
                        if (failed.get() || cancelled?.invoke() == true) {
                            failed.set(true)
                            return@submit false
                        }
                        val part = File(partsDir, "c_$idx.bin")
                        if (!part.isFile || part.length() == 0L) {
                            val b64 = fetchChunkData(roomHash, msgId, idx)
                            if (b64.isNullOrBlank()) {
                                failed.set(true)
                                return@submit false
                            }
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            if (bytes.isEmpty()) {
                                failed.set(true)
                                return@submit false
                            }
                            val tmpPart = File(partsDir, "c_$idx.tmp")
                            tmpPart.writeBytes(bytes)
                            if (!tmpPart.renameTo(part)) {
                                tmpPart.copyTo(part, overwrite = true)
                                tmpPart.delete()
                            }
                        }
                        onProgress?.invoke((doneCounter.incrementAndGet() * 100) / totalChunks)
                        true
                    }
                }
                val allOk = futures.all {
                    try {
                        it.get(CHUNK_WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)
                    } catch (_: Throwable) {
                        false
                    }
                }
                if (!allOk || failed.get()) return ChunkDownloadResult.FAILED
            } finally {
                pool.shutdownNow()
            }
            // v1.68: verify part sizes before assembly — every part except
            // the last (which may be shorter) must be one full chunk.
            for (idx in orderedIdxs) {
                val partLen = File(partsDir, "c_$idx.bin").length()
                if (partLen <= 0L) return ChunkDownloadResult.FAILED
                if (idx < orderedIdxs.last() && partLen != CHUNK_BYTES.toLong()) return ChunkDownloadResult.FAILED
            }
            val tmpOut = File(encryptedFile.parentFile, encryptedFile.name + ".tmp")
            FileOutputStream(tmpOut).use { out ->
                for (idx in orderedIdxs) {
                    FileInputStream(File(partsDir, "c_$idx.bin")).use { it.copyTo(out) }
                }
            }
            if (tmpOut.length() <= 28L) {
                tmpOut.delete()
                return ChunkDownloadResult.FAILED
            }
            if (encryptedFile.exists()) encryptedFile.delete()
            if (!tmpOut.renameTo(encryptedFile)) {
                tmpOut.copyTo(encryptedFile, overwrite = true)
                tmpOut.delete()
            }
            partsDir.deleteRecursively()
            if (encryptedFile.length() > 28L) ChunkDownloadResult.DOWNLOADED else ChunkDownloadResult.FAILED
        } catch (_: Throwable) {
            // Keep .parts for resume; only a half-assembled target is dropped.
            ChunkDownloadResult.FAILED
        }
    }

    private fun fetchChunkIdxs(roomHash: String, msgId: String): List<Int>? {
        var conn: HttpURLConnection? = null
        return try {
            val url = "${AppConfig.SUPABASE_URL}/rest/v1/wesal_file_chunks" +
                "?room_hash=eq.$roomHash&msg_id=eq.$msgId&select=idx&order=idx.asc"
            conn = restConnection(url, "GET")
            val code = conn.responseCode
            if (code !in 200..299) {
                drainQuietly(conn, code)
                return null
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val rows = JSONArray(text)
            val out = ArrayList<Int>(rows.length())
            for (i in 0 until rows.length()) out.add(rows.getJSONObject(i).optInt("idx", -1))
            out.filter { it >= 0 }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun fetchChunkData(roomHash: String, msgId: String, idx: Int): String? {
        var conn: HttpURLConnection? = null
        return try {
            val url = "${AppConfig.SUPABASE_URL}/rest/v1/wesal_file_chunks" +
                "?room_hash=eq.$roomHash&msg_id=eq.$msgId&idx=eq.$idx&select=data"
            conn = restConnection(url, "GET")
            val code = conn.responseCode
            if (code !in 200..299) {
                drainQuietly(conn, code)
                return null
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val rows = JSONArray(text)
            if (rows.length() == 0) return null
            rows.getJSONObject(0).optString("data", "").ifBlank { null }
        } catch (_: Throwable) {
            null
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

    /** How long one chunk request may take before it is given up. */
    const val CHUNK_WAIT_SECONDS = 90L

    /**
     * How long the WHOLE file upload may take.
     *
     * A file is up to 50 MB and goes up in chunks, so it needs its
     * own clock: without it a broken network would leave the bubble
     * pending for ever.
     */
    const val UPLOAD_TIMEOUT_MS = 15 * 60_000L

    private fun drainQuietly(conn: HttpURLConnection, code: Int) {
        try {
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            stream?.use { it.readBytes() }
        } catch (_: Throwable) {
        }
    }
}
