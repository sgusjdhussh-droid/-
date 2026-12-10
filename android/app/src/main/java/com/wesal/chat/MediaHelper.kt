package com.wesal.chat

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Matrix
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object MediaHelper {

    data class CompressedImage(val base64: String, val mime: String, val byteSize: Int)

    /**
     * Puts a captured photo the way the camera showed it.
     *
     * The camera hands the picture over in the sensor's own direction
     * and writes "how do I turn this" into the EXIF data. Plenty of
     * readers ignore that data — so the picture comes out sideways,
     * which is exactly what the camera screen looked broken. The file
     * is therefore turned HERE, once, and saved straight: everybody
     * who opens it later (the editor, the chat, the status) sees the
     * picture the user actually took.
     *
     * @param mirror true to force a horizontal flip (the picture has to
     *   become a mirror of the scene).
     * @param frontLens true when the picture came from the selfie
     *   camera. The selfie sensor is mirrored, so the camera writes a
     *   "flip me" hint into the EXIF — following it would turn the
     *   photo the wrong way round (right became left). The hint is
     *   therefore ignored: the picture stays exactly as the scene was.
     */
    fun straightenPhoto(file: File, mirror: Boolean, frontLens: Boolean = false): Boolean {
        return try {
            val exif = ExifInterface(file.absolutePath)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            // The selfie hint must not flip the picture: the selfie
            // lens already delivers the scene as it really is.
            val effective = if (frontLens &&
                orientation == ExifInterface.ORIENTATION_FLIP_HORIZONTAL
            ) {
                ExifInterface.ORIENTATION_NORMAL
            } else {
                orientation
            }
            if (effective == ExifInterface.ORIENTATION_NORMAL && !mirror) return true

            val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return false
            val matrix = Matrix()
            when (effective) {
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.postRotate(90f)
                    matrix.postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.postRotate(270f)
                    matrix.postScale(-1f, 1f)
                }
                else -> Unit
            }
            // The front camera shows a mirror, so the picture is one too.
            if (mirror) matrix.postScale(-1f, 1f)

            val turned = if (matrix.isIdentity) bitmap
            else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            FileOutputStream(file).use { out ->
                turned.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            if (turned !== bitmap) bitmap.recycle()
            // The picture is straight now — the old hint would turn it twice.
            runCatching {
                val fixed = ExifInterface(file.absolutePath)
                fixed.setAttribute(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL.toString()
                )
                fixed.saveAttributes()
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Copies a picked content:// URI into a private cache file and
     * returns it. Handing a File (not the picker URI) to other
     * activities avoids read-grant losses between screens.
     */
    fun copyUriToCacheFile(context: Context, uri: Uri, prefix: String): java.io.File? = try {
        val f = java.io.File(context.cacheDir, prefix + "_" + System.currentTimeMillis() + ".jpg")
        context.contentResolver.openInputStream(uri)?.use { input ->
            f.outputStream().use { output -> input.copyTo(output) }
        }
        if (f.length() > 0) f else null
    } catch (_: Throwable) {
        null
    }

    data class SoundClip(val base64: String, val mime: String, val durationSec: Int)

    /**
     * Loads an avatar/group image without ever decoding the full-size source.
     * The returned square JPEG stays small enough for the avatar RPC payload.
     */
    fun compressSquareImageUri(
        context: Context,
        uri: Uri,
        maxPx: Int = 512,
        maxBytes: Int = 90_000
    ): CompressedImage? {
        if (maxPx <= 0 || maxBytes <= 0) return null
        var source: Bitmap? = null
        var square: Bitmap? = null
        try {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            val decodeLimit = maxPx * 2
            while (bounds.outWidth / sample > decodeLimit || bounds.outHeight / sample > decodeLimit) {
                sample *= 2
            }
            val decodedBitmap = resolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                })
            } ?: return null

            val orientation = try {
                resolver.openInputStream(uri)?.use { input ->
                    ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (_: Throwable) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val orientedBitmap = rotateIfNeeded(decodedBitmap, orientation)
            source = orientedBitmap
            val side = minOf(orientedBitmap.width, orientedBitmap.height)
            val croppedBitmap = Bitmap.createBitmap(
                orientedBitmap,
                (orientedBitmap.width - side) / 2,
                (orientedBitmap.height - side) / 2,
                side,
                side
            )
            square = croppedBitmap

            val sizes = listOf(maxPx, (maxPx * 3 / 4).coerceAtLeast(256), (maxPx / 2).coerceAtLeast(192)).distinct()
            val qualities = intArrayOf(82, 72, 62, 52, 42)
            for (size in sizes) {
                val rendered = Bitmap.createScaledBitmap(croppedBitmap, size, size, true)
                try {
                    val output = ByteArrayOutputStream()
                    for (quality in qualities) {
                        output.reset()
                        rendered.compress(Bitmap.CompressFormat.JPEG, quality, output)
                        if (output.size() <= maxBytes) {
                            val bytes = output.toByteArray()
                            return CompressedImage(
                                base64 = CryptoManager.encodeBase64(bytes),
                                mime = "image/jpeg",
                                byteSize = bytes.size
                            )
                        }
                    }
                } finally {
                    if (rendered !== square && rendered !== source && !rendered.isRecycled) rendered.recycle()
                }
            }
            return null
        } catch (_: Throwable) {
            return null
        } finally {
            square?.let { if (it !== source && !it.isRecycled) it.recycle() }
            source?.let { if (!it.isRecycled) it.recycle() }
        }
    }

    /** Max downloadable sound size: keeps the encrypted payload under the server limit. */
    const val MAX_SOUND_BYTES: Int = 360_000

    /** Only direct HTTPS audio links are accepted (cleartext traffic is disabled app-wide). */
    fun isHttpsSoundUrl(raw: String): Boolean {
        val u = raw.trim()
        if (!u.startsWith("https://", ignoreCase = true)) return false
        if (u.length < 12 || u.contains(' ') || u.contains('\n')) return false
        val host = u.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore(':')
        return host.contains('.') && !host.startsWith(".") && !host.endsWith(".")
    }

    /** Best-effort audio MIME from the URL extension or the server content type. */
    fun soundMimeFor(url: String, contentType: String?): String? {
        val ct = contentType?.substringBefore(';')?.trim()?.lowercase()
        if (ct != null && ct.startsWith("audio/")) return ct
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".mp3") -> "audio/mpeg"
            path.endsWith(".ogg") || path.endsWith(".oga") -> "audio/ogg"
            path.endsWith(".m4a") -> "audio/mp4"
            path.endsWith(".aac") -> "audio/aac"
            path.endsWith(".wav") -> "audio/wav"
            path.endsWith(".opus") -> "audio/opus"
            path.endsWith(".webm") -> "audio/webm"
            else -> null
        }
    }

    const val MAX_GIF_BYTES: Int = 360_000
    const val MAX_STATUS_VIDEO_BYTES: Int = 2_500_000
    /** A chat video: small enough to go up over a normal connection. */
    const val MAX_VIDEO_BYTES: Int = 2_500_000

    /** Reads raw bytes of a picked URI (blocking — call on IO). Returns bytes + MIME, or null if too large. */
    /**
     * How long a video is, in milliseconds (0 when it cannot be read).
     */
    fun videoDurationMs(file: File): Long = try {
        val mm = android.media.MediaMetadataRetriever()
        try {
            mm.setDataSource(file.absolutePath)
            mm.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } finally {
            try { mm.release() } catch (_: Throwable) { }
        }
    } catch (_: Throwable) {
        0L
    }

    /**
     * The frames of a video, evenly spread over its length.
     * They are the pictures of the trimming strip.
     */
    fun videoFrames(file: File, count: Int, maxPx: Int = 240): List<android.graphics.Bitmap> {
        val frames = ArrayList<android.graphics.Bitmap>()
        val duration = videoDurationMs(file)
        if (duration <= 0L) return frames
        val mm = android.media.MediaMetadataRetriever()
        try {
            mm.setDataSource(file.absolutePath)
            for (i in 0 until count) {
                val at = (duration * i / count.coerceAtLeast(1)).coerceAtLeast(0L)
                val bmp = mm.getFrameAtTime(
                    at * 1000L,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: continue
                val small = scaleDown(bmp, maxPx)
                frames.add(small)
                if (small !== bmp) bmp.recycle()
            }
        } catch (_: Throwable) {
        } finally {
            try { mm.release() } catch (_: Throwable) { }
        }
        return frames
    }

    /**
     * Cuts a video down to the part the user chose.
     *
     * The clip is not re-encoded: the samples are copied into a new
     * file with new time stamps, so the video keeps its quality and
     * the phone does not have to work for it.
     *
     * @param startMs where the clip begins.
     * @param endMs where the clip ends.
     */
    fun trimVideo(source: File, startMs: Long, endMs: Long, out: File): Boolean {
        if (!source.exists() || source.length() <= 0L) return false
        if (endMs <= startMs) return false
        val extractor = android.media.MediaExtractor()
        var muxer: android.media.MediaMuxer? = null
        return try {
            extractor.setDataSource(source.absolutePath)

            // The tracks we keep: the picture and the sound.
            val tracks = ArrayList<Int>()
            var videoTrack = -1
            var audioTrack = -1
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/") && videoTrack < 0) {
                    videoTrack = i
                    tracks.add(i)
                } else if (mime.startsWith("audio/") && audioTrack < 0) {
                    audioTrack = i
                    tracks.add(i)
                }
            }
            if (tracks.isEmpty()) return false

            for (t in tracks) extractor.selectTrack(t)

            val startUs = startMs * 1000L
            val endUs = endMs * 1000L
            extractor.seekTo(startUs, android.media.MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            muxer = android.media.MediaMuxer(
                out.absolutePath,
                android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )
            // Every track has to be added before the muxer starts.
            val muxerTracks = HashMap<Int, Int>()
            for (t in tracks) {
                val index = muxer.addTrack(extractor.getTrackFormat(t))
                muxerTracks[t] = index
            }
            muxer.start()

            // The buffer has to hold the biggest sample of the video:
            // a little more than the file itself is always enough.
            val size = (source.length() + 1024L * 1024L).coerceIn(1024L * 1024L, 24L * 1024L * 1024L)
            val buffer = java.nio.ByteBuffer.allocateDirect(size.toInt())
            val info = android.media.MediaCodec.BufferInfo()
            var written = 0
            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val timeUs = extractor.sampleTime
                if (timeUs < 0) break
                if (timeUs >= endUs) break
                val sourceTrack = extractor.sampleTrackIndex
                val target = muxerTracks[sourceTrack]
                if (target == null) {
                    extractor.advance()
                    continue
                }
                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = (timeUs - startUs).coerceAtLeast(0L)
                info.flags = extractor.sampleFlags
                muxer.writeSampleData(target, buffer, info)
                written++
                extractor.advance()
            }
            muxer.stop()
            muxer.release()
            muxer = null
            written > 0 && out.exists() && out.length() > 0L
        } catch (_: Throwable) {
            try { muxer?.stop() } catch (_: Throwable) { }
            try { muxer?.release() } catch (_: Throwable) { }
            out.delete()
            false
        } finally {
            try { extractor.release() } catch (_: Throwable) { }
        }
    }

    fun readUriBytes(context: Context, uri: Uri, maxBytes: Int): Pair<ByteArray, String?>? {
        return try {
            val mime = context.contentResolver.getType(uri)
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(32 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray() to mime
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** Downloads a GIF from a direct HTTPS link (blocking — call on IO). */
    fun downloadGif(context: Context, rawUrl: String): String? {
        if (!isHttpsSoundUrl(rawUrl)) return null
        val url = rawUrl.trim()
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "Wesal-Android")
            }
            if (conn.responseCode !in 200..299) return null
            if (conn.contentLength > MAX_GIF_BYTES) return null
            val ct = conn.contentType?.lowercase().orEmpty()
            if (!ct.startsWith("image/gif") && !url.lowercase().substringBefore('?').endsWith(".gif")) return null
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_GIF_BYTES) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            if (bytes.isEmpty()) return null
            android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Downloads a short sound clip from a direct HTTPS link (blocking — call on IO).
     * Returns null on any failure (bad link, too large, not audio).
     */
    fun downloadSound(context: Context, rawUrl: String): SoundClip? {
        if (!isHttpsSoundUrl(rawUrl)) return null
        val url = rawUrl.trim()
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", "Wesal-Android")
            }
            if (conn.responseCode !in 200..299) return null
            if (conn.contentLength > MAX_SOUND_BYTES) return null
            val mime = soundMimeFor(url, conn.contentType) ?: return null
            val bytes = conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_SOUND_BYTES) return null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            if (bytes.isEmpty()) return null
            val durationSec = try {
                val tmp = File.createTempFile("wesal_sound", ".bin", context.cacheDir)
                try {
                    tmp.writeBytes(bytes)
                    val mmr = android.media.MediaMetadataRetriever()
                    try {
                        mmr.setDataSource(tmp.absolutePath)
                        (mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L).div(1000L).toInt()
                    } finally {
                        mmr.release()
                    }
                } finally {
                    tmp.delete()
                }
            } catch (_: Throwable) {
                0
            }
            SoundClip(
                base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP),
                mime = mime,
                durationSec = durationSec
            )
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Reads an image URI, downscales & compresses JPEG under MAX_IMAGE_BYTES.
     * Gallery images get their EXIF orientation applied; in-app camera shots
     * are sent exactly as captured ([applyExifRotation] = false) — the app
     * never turns a camera photo to a different angle.
     */
    fun compressImageUri(context: Context, uri: Uri, applyExifRotation: Boolean = true): CompressedImage? {
        return try {
            val cr = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val dataSaver = try { LocalStore(context).isDataSaver() } catch (_: Throwable) { false }
            val byteLimit = if (dataSaver) 150_000 else AppConfig.MAX_IMAGE_BYTES
            var maxDim = if (dataSaver) 1024 else 1280
            var sample = 1
            while (bounds.outWidth / sample > maxDim * 2 || bounds.outHeight / sample > maxDim * 2) {
                sample *= 2
            }

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null

            // Gallery: respect EXIF orientation. Camera: send exactly as shot.
            if (applyExifRotation) {
                val orientation = try {
                    cr.openInputStream(uri)?.use {
                        ExifInterface(it).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL
                        )
                    } ?: ExifInterface.ORIENTATION_NORMAL
                } catch (_: Throwable) {
                    ExifInterface.ORIENTATION_NORMAL
                }
                bmp = rotateIfNeeded(bmp, orientation)
            }

            // Compress progressively until <= MAX_IMAGE_BYTES
            val baos = ByteArrayOutputStream()
            var resultBytes: ByteArray? = null
            for (step in 0..3) {
                val scaled = scaleDown(bmp, maxDim)
                var quality = 80
                while (quality >= 38) {
                    baos.reset()
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                    if (baos.size() <= byteLimit) {
                        resultBytes = baos.toByteArray()
                        break
                    }
                    quality -= 12
                }
                if (scaled !== bmp) scaled.recycle()
                if (resultBytes != null) break
                maxDim = (maxDim * 0.72f).toInt().coerceAtLeast(480)
            }
            bmp.recycle()
            val bytes = resultBytes ?: return null
            CompressedImage(
                base64 = CryptoManager.encodeBase64(bytes),
                mime = "image/jpeg",
                byteSize = bytes.size
            )
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Decodes an image URI into a bitmap with the EXIF rotation applied.
     * The status editor uses it to burn the text and the overlays into
     * the photo before it is published.
     */
    fun decodeUriBitmap(context: Context, uri: Uri, maxPx: Int = 1400): Bitmap? {
        return try {
            val cr = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > maxPx || bounds.outHeight / sample > maxPx) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: return null
            val orientation = try {
                cr.openInputStream(uri)?.use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                } ?: ExifInterface.ORIENTATION_NORMAL
            } catch (_: Throwable) {
                ExifInterface.ORIENTATION_NORMAL
            }
            rotateIfNeeded(bmp, orientation)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Compresses a bitmap the app rendered itself (the photo with the
     * text and the overlays already burned in) under the byte limit.
     */
    fun compressBitmap(context: Context, bmp: Bitmap, maxDim: Int = 1280): CompressedImage? {
        return try {
            val dataSaver = try { LocalStore(context).isDataSaver() } catch (_: Throwable) { false }
            val byteLimit = if (dataSaver) 150_000 else AppConfig.MAX_IMAGE_BYTES
            var dim = if (dataSaver) 1024 else maxDim
            val baos = ByteArrayOutputStream()
            var result: ByteArray? = null
            for (step in 0..3) {
                val scaled = scaleDown(bmp, dim)
                var quality = 85
                while (quality >= 40) {
                    baos.reset()
                    scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                    if (baos.size() <= byteLimit) {
                        result = baos.toByteArray()
                        break
                    }
                    quality -= 12
                }
                if (scaled !== bmp) scaled.recycle()
                if (result != null) break
                dim = (dim * 0.72f).toInt().coerceAtLeast(480)
            }
            val bytes = result ?: return null
            CompressedImage(CryptoManager.encodeBase64(bytes), "image/jpeg", bytes.size)
        } catch (_: Throwable) {
            null
        }
    }


    private fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        val longest = maxOf(w, h)
        if (longest <= maxDim) return src
        val ratio = maxDim.toFloat() / longest.toFloat()
        return Bitmap.createScaledBitmap(
            src,
            (w * ratio).toInt().coerceAtLeast(1),
            (h * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun rotateIfNeeded(src: Bitmap, orientation: Int): Bitmap {
        val deg = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return src
        }
        val m = Matrix().apply { postRotate(deg) }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (rotated !== src) src.recycle()
        return rotated
    }

    /**
     * Builds a WhatsApp-style collage out of 2..4 photos:
     * two side by side, one big + two small, or a clean 2x2 grid.
     * Every cell is centre-cropped so nothing gets stretched.
     */
    fun buildCollage(bitmaps: List<Bitmap>, size: Int = 1080): Bitmap? {
        val list = bitmaps.filter { !it.isRecycled && it.width > 0 && it.height > 0 }.take(4)
        if (list.size < 2) return null
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val s = size.toFloat()
        val cells: List<RectF> = when (list.size) {
            2 -> listOf(
                RectF(0f, 0f, s * 0.5f, s),
                RectF(s * 0.5f, 0f, s, s)
            )
            3 -> listOf(
                RectF(0f, 0f, s * 0.6f, s),
                RectF(s * 0.6f, 0f, s, s * 0.5f),
                RectF(s * 0.6f, s * 0.5f, s, s)
            )
            else -> listOf(
                RectF(0f, 0f, s * 0.5f, s * 0.5f),
                RectF(s * 0.5f, 0f, s, s * 0.5f),
                RectF(0f, s * 0.5f, s * 0.5f, s),
                RectF(s * 0.5f, s * 0.5f, s, s)
            )
        }
        for (i in list.indices) {
            drawCropped(canvas, list[i], cells[i], paint)
        }
        return out
    }

    /**
     * Reads 2..4 picked images and lays them out as one collage picture
     * inside the app cache. Returns the file, or null when there were
     * not enough readable images.
     */
    fun buildCollageFile(context: Context, uris: List<Uri>, prefix: String = "wesal_collage"): File? = try {
        val bitmaps = ArrayList<Bitmap>()
        for (uri in uris.take(4)) {
            val bmp = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                var sample = 1
                while (bounds.outWidth / sample > 1200 || bounds.outHeight / sample > 1200) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
            }.getOrNull()
            if (bmp != null) bitmaps.add(bmp)
        }
        if (bitmaps.size < 2) {
            bitmaps.forEach { runCatching { it.recycle() } }
            null
        } else {
            val collage = buildCollage(bitmaps)
            bitmaps.forEach { runCatching { it.recycle() } }
            if (collage == null) {
                null
            } else {
                val file = File(context.cacheDir, prefix + "_" + System.currentTimeMillis() + ".jpg")
                file.outputStream().use { collage.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                collage.recycle()
                file
            }
        }
    } catch (_: Throwable) {
        null
    }

    private fun drawCropped(canvas: Canvas, src: Bitmap, dst: RectF, paint: Paint) {
        val scale = maxOf(dst.width() / src.width, dst.height() / src.height)
        val w = dst.width() / scale
        val h = dst.height() / scale
        val left = (src.width - w) / 2f
        val top = (src.height - h) / 2f
        val srcRect = Rect(
            left.toInt().coerceAtLeast(0),
            top.toInt().coerceAtLeast(0),
            (left + w).toInt().coerceAtMost(src.width),
            (top + h).toInt().coerceAtMost(src.height)
        )
        if (srcRect.width() <= 0 || srcRect.height() <= 0) return
        canvas.drawBitmap(src, srcRect, dst, paint)
    }

    /**
     * The first frame of a video, small enough to travel inside the
     * message: it is what the chat shows before the video is played.
     */
    fun videoThumbnail(context: Context, uri: Uri, maxPx: Int = 480): CompressedImage? = try {
        val bmp = thumbnailOf(context, uri, maxPx)
        if (bmp == null) null else compressBitmap(context, bmp, maxPx)
    } catch (_: Throwable) {
        null
    }

    /**
     * The first frame of a video.
     *
     * The system's own thumbnail only works for the pictures the media
     * store knows about, so a video that comes from the app itself (a
     * shared status, a trimmed clip) has to be read with the
     * retriever — otherwise there is no picture to show in the chat.
     */
    fun thumbnailOf(context: Context, uri: Uri, maxPx: Int = 480): android.graphics.Bitmap? {
        var bmp: android.graphics.Bitmap? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                bmp = context.contentResolver.loadThumbnail(uri, android.util.Size(maxPx, maxPx), null)
            } catch (_: Throwable) {
                bmp = null
            }
        }
        if (bmp != null) return bmp
        val mm = android.media.MediaMetadataRetriever()
        return try {
            mm.setDataSource(context, uri)
            mm.getFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (_: Throwable) {
            null
        } finally {
            try { mm.release() } catch (_: Throwable) { }
        }
    }

    /**
     * The picture of an edited message has to travel inside the message
     * itself, and the server accepts a payload of 700,000 characters
     * (encrypted). This brings the picture down to a size that fits.
     */
    fun compressForPayload(
        bmp: Bitmap,
        maxBase64Chars: Int = 400_000,
        maxDim: Int = 1280
    ): ByteArray? {
        var dim = maxDim
        var quality = 88
        while (dim >= 320 && quality >= 40) {
            val scaled = scaleDown(bmp, dim)
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            val bytes = baos.toByteArray()
            val b64Len = (bytes.size + 2) / 3 * 4
            if (b64Len <= maxBase64Chars) {
                if (scaled !== bmp) scaled.recycle()
                return bytes
            }
            if (scaled !== bmp) scaled.recycle()
            if (quality > 60) quality -= 12 else dim = (dim * 3) / 4
        }
        return null
    }

    fun decodeBase64Bitmap(base64: String, maxSizePx: Int = 1024): Bitmap? {
        if (base64.isEmpty()) return null
        return try {
            val bytes = CryptoManager.decodeBase64(base64)
            decodeBytesBitmap(bytes, maxSizePx)
        } catch (_: Throwable) {
            null
        }
    }

    /** The same, but from bytes that are already on the disk. */
    fun decodeBytesBitmap(bytes: ByteArray, maxSizePx: Int = 1024): Bitmap? {
        if (bytes.isEmpty()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > maxSizePx || bounds.outHeight / sample > maxSizePx) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        }
    }

    fun saveImageToGallery(context: Context, base64: String, fileName: String = "Wesal_${System.currentTimeMillis()}.jpg"): Boolean {
        return try {
            saveBytesToGallery(context, CryptoManager.decodeBase64(base64), fileName)
        } catch (_: Throwable) {
            false
        }
    }

    /** The same, but from bytes that are already on the disk. */
    fun saveBytesToGallery(context: Context, bytes: ByteArray, fileName: String = "Wesal_${System.currentTimeMillis()}.jpg"): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Wesal")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir,
                    "Wesal"
                ).apply { mkdirs() }
                val out = File(dir, fileName)
                FileOutputStream(out).use { it.write(bytes) }
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun writeTempAudio(context: Context, cacheKey: String, base64: String, mime: String): File? {
        return try {
            writeTempAudioBytes(context, cacheKey, CryptoManager.decodeBase64(base64), mime)
        } catch (_: Throwable) {
            null
        }
    }

    /** The same, but from bytes that are already on the disk. */
    fun writeTempAudioBytes(context: Context, cacheKey: String, bytes: ByteArray, mime: String): File? {
        return try {
            val ext = if (mime.contains("webm", true)) "webm" else if (mime.contains("ogg", true)) "ogg" else "m4a"
            val dir = File(context.cacheDir, "voice_cache").apply { mkdirs() }
            val f = File(dir, "v_${cacheKey.replace(Regex("[^a-zA-Z0-9_]"), "")}.$ext")
            if (!f.exists() || f.length() == 0L) {
                // Write-then-rename so a process kill mid-write can never
                // leave a truncated file that would fail playback forever.
                val tmp = File(dir, f.name + ".part")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(f)) {
                    tmp.copyTo(f, overwrite = true)
                    tmp.delete()
                }
            }
            f
        } catch (_: Throwable) {
            null
        }
    }

    class VoiceRecorder(private val context: Context) {
        private var recorder: MediaRecorder? = null
        private var outFile: File? = null
        private var startMs: Long = 0L

        fun start(): Boolean {
            cancel()
            return try {
                val file = File(context.cacheDir, "rec_${System.currentTimeMillis()}.m4a")
                val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    MediaRecorder(context)
                } else {
                    @Suppress("DEPRECATION")
                    MediaRecorder()
                }
                r.setAudioSource(MediaRecorder.AudioSource.MIC)
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioChannels(1)
                r.setAudioSamplingRate(16_000)
                r.setAudioEncodingBitRate(24_000)
                r.setMaxDuration(AppConfig.MAX_VOICE_SECONDS * 1000)
                r.setOutputFile(file.absolutePath)
                r.prepare()
                r.start()
                recorder = r
                outFile = file
                startMs = System.currentTimeMillis()
                true
            } catch (_: Throwable) {
                cancel()
                false
            }
        }

        /** Peak amplitude since last call (0..32767) — used for silence detection in AI calls. */
        fun currentAmplitude(): Int = try {
            recorder?.maxAmplitude ?: 0
        } catch (_: Throwable) {
            0
        }

        fun elapsedSeconds(): Int =
            if (startMs == 0L) 0 else ((System.currentTimeMillis() - startMs) / 1000L).toInt()

        fun stopAndRead(): Pair<ByteArray, Int>? {
            val r = recorder ?: return null
            val f = outFile ?: return null
            val dur = elapsedSeconds().coerceAtLeast(1)
            recorder = null
            outFile = null
            startMs = 0L
            return try {
                // MediaRecorder stops itself when it reaches the maximum
                // duration, so stop() may throw here even though the clip
                // is already complete — the bytes are still on the disk.
                try { r.stop() } catch (_: Throwable) { }
                try { r.release() } catch (_: Throwable) { }
                val bytes = f.readBytes()
                f.delete()
                if (bytes.isEmpty() || bytes.size > AppConfig.MAX_AUDIO_BYTES) null else Pair(bytes, dur)
            } catch (_: Throwable) {
                try { r.release() } catch (_: Throwable) {}
                f.delete()
                null
            }
        }

        fun cancel() {
            try { recorder?.stop() } catch (_: Throwable) {}
            try { recorder?.release() } catch (_: Throwable) {}
            recorder = null
            try { outFile?.delete() } catch (_: Throwable) {}
            outFile = null
            startMs = 0L
        }
    }
}
