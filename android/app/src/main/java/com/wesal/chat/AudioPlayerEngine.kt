package com.wesal.chat

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * THE shared media engine for music previews.
 *
 * Playback history (each step driven by on-device failure reports):
 *  1. MediaPlayer streaming URLs directly — silent failures.
 *  2. Download-to-file, still MediaPlayer — it rejected files other
 *     players handle fine («تعذر تشغيل الصوت» on real devices).
 *  3. NOW: download-to-file + ExoPlayer (media3) — the forgiving,
 *     industry-standard decoder for MP3/AAC/WAV.
 *
 * One stream at a time, app-wide: starting anything stops whatever
 * was playing (including voice notes, via [stopExternalAudio]).
 * Audio focus is best-effort and can never kill the sound; failures
 * surface via [onPlaybackError] with a short diagnostic code.
 */
object AudioPlayerEngine {

    interface Listener {
        fun onPlaybackChanged()
    }

    var listener: Listener? = null

    /** Wired by ChatActivity: stops the voice-note player. */
    var stopExternalAudio: (() -> Unit)? = null

    /** Wired by ChatActivity: shows why playback failed. */
    var onPlaybackError: ((String) -> Unit)? = null

    @Volatile
    var currentKey: String? = null
        private set

    @Volatile
    var playing: Boolean = false
        private set

    private var player: ExoPlayer? = null
    private var appContext: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var ticker: Runnable? = null
    private var focusRequest: AudioFocusRequest? = null

    /** Invalidates stale async downloads when a new play/stop happens. */
    @Volatile
    private var generation = 0

    private val lastUrls = HashMap<String, String>()
    private val startPositionsMs = HashMap<String, Long>()
    private val retriedKeys = HashSet<String>()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun isCurrent(key: String): Boolean = currentKey == key

    fun positionMs(): Int = try {
        player?.currentPosition?.toInt() ?: 0
    } catch (_: Throwable) {
        0
    }

    fun durationMs(): Int = try {
        val d = player?.duration ?: C.TIME_UNSET
        if (d == C.TIME_UNSET || d < 0) 0 else d.toInt()
    } catch (_: Throwable) {
        0
    }

    /** Toggle semantics for play/pause buttons. */
    fun toggleUrl(key: String, url: String) {
        if (currentKey == key && player != null) {
            togglePause()
        } else {
            playUrl(key, url)
        }
    }

    fun playUrl(key: String, url: String, startPositionMs: Long = 0L) {
        val ctx = appContext ?: return
        lastUrls[key] = url
        startPositionsMs[key] = startPositionMs.coerceAtLeast(0L)
        stopExternalAudio?.invoke()
        stopPlayerOnly()
        currentKey = key
        playing = false
        requestFocus(ctx)
        notifyChanged()
        val gen = ++generation
        io.execute {
            val file = downloadToCache(ctx, key, url)
            main.post {
                if (gen != generation || currentKey != key) return@post
                if (file == null) {
                    fail("تعذر تحميل الصوت — اتأكد من الإنترنت وحاول تاني")
                } else {
                    startPlayer(key, file)
                }
            }
        }
    }

    /** Plays raw audio bytes from a cache file. */
    fun playBytes(key: String, bytes: ByteArray, extension: String = "wav") {
        val ctx = appContext ?: return
        stopExternalAudio?.invoke()
        stopPlayerOnly()
        currentKey = key
        playing = false
        requestFocus(ctx)
        notifyChanged()
        generation++
        try {
            val f = File(ctx.cacheDir, "wesal_sound_${key.hashCode()}.$extension")
            FileOutputStream(f).use { it.write(bytes) }
            startPlayer(key, f)
        } catch (_: Throwable) {
            fail("تعذر تشغيل الصوت")
        }
    }

    fun togglePause() {
        val p = player ?: return
        try {
            if (p.isPlaying) p.pause() else p.play()
        } catch (_: Throwable) {
            stopAll()
        }
    }

    fun seekToPositionMs(positionMs: Long) {
        val p = player ?: return
        try {
            p.seekTo(positionMs.coerceAtLeast(0L))
        } catch (_: Throwable) {
        }
    }

    fun seekToFraction(frac: Float) {
        val p = player ?: return
        try {
            val d = p.duration
            if (d != C.TIME_UNSET && d > 0) p.seekTo((d * frac.coerceIn(0f, 1f)).toLong())
        } catch (_: Throwable) {
        }
    }

    fun stopAll() {
        generation++
        stopTicker()
        stopPlayerOnly()
        currentKey = null
        playing = false
        abandonFocus()
        notifyChanged()
    }

    // ---------------- internals ----------------

    private fun downloadToCache(ctx: Context, key: String, url: String): File? {
        val ext = when {
            url.contains(".mp3", ignoreCase = true) -> "mp3"
            url.contains(".m4a", ignoreCase = true) -> "m4a"
            url.contains(".aac", ignoreCase = true) -> "aac"
            else -> "audio"
        }
        val out = File(ctx.cacheDir, "wesal_audio_${key.hashCode()}.$ext")
        // A cached file is trusted only if it still looks like audio —
        // a poisoned/partial file from an interrupted download in an
        // older build is deleted and fetched again.
        if (out.exists() && out.length() > 8_000 && sniffOk(out)) return out
        if (out.exists()) out.delete()
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "WesalMusic/1.0")
            }
            if (conn.responseCode !in 200..299) return null
            // Download to a temp name; only a COMPLETE download is
            // promoted to the cache name.
            val tmp = File(ctx.cacheDir, out.name + ".part")
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { input.copyTo(it) }
            }
            if (tmp.length() > 8_000 && sniffOk(tmp)) {
                tmp.renameTo(out)
                out
            } else {
                tmp.delete()
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun sniffOk(f: File): Boolean = try {
        val header = ByteArray(12)
        val read = f.inputStream().use { it.read(header) }
        read >= 4 && isPlausibleAudio(header.copyOf(read.coerceAtLeast(0)))
    } catch (_: Throwable) {
        false
    }

    private fun deleteCachedFor(key: String) {
        val ctx = appContext ?: return
        try {
            ctx.cacheDir.listFiles { f -> f.name.startsWith("wesal_audio_${key.hashCode()}.") }
                ?.forEach { it.delete() }
        } catch (_: Throwable) {
        }
    }

    private fun startPlayer(key: String, file: File) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { startPlayer(key, file) }
            return
        }
        val ctx = appContext ?: return
        try {
            val exo = ExoPlayer.Builder(ctx).build()
            exo.setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                false
            )
            exo.setHandleAudioBecomingNoisy(true)
            exo.volume = 1f
            exo.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    playing = isPlaying
                    if (isPlaying) startTicker()
                    notifyChanged()
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) stopAll()
                }

                override fun onPlayerError(error: PlaybackException) {
                    // Self-heal once: the cached file may be a partial
                    // download from an older build — drop it and fetch
                    // a fresh copy before bothering the user.
                    val url = lastUrls[key]
                    if (url != null && retriedKeys.add(key)) {
                        deleteCachedFor(key)
                        stopAll()
                        playUrl(key, url, startPositionsMs[key] ?: 0L)
                    } else {
                        fail("تعذر تشغيل الصوت (${error.errorCodeName.take(22)})")
                    }
                }
            })
            exo.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
            exo.prepare()
            val startAt = startPositionsMs[key] ?: 0L
            if (startAt > 0L) exo.seekTo(startAt)
            exo.play()
            player = exo
            notifyChanged()
        } catch (e: Throwable) {
            fail("تعذر تشغيل الصوت (${e.javaClass.simpleName.take(18)})")
        }
    }

    private fun fail(reason: String) {
        stopAll()
        main.post { onPlaybackError?.invoke(reason) }
    }

    private fun stopPlayerOnly() {
        try {
            player?.stop()
        } catch (_: Throwable) {
        }
        try {
            player?.release()
        } catch (_: Throwable) {
        }
        player = null
    }

    private fun startTicker() {
        stopTicker()
        val tick = object : Runnable {
            override fun run() {
                if (player == null) return
                notifyChanged()
                main.postDelayed(this, 400L)
            }
        }
        ticker = tick
        main.postDelayed(tick, 400L)
    }

    private fun stopTicker() {
        ticker?.let { main.removeCallbacks(it) }
        ticker = null
    }

    private fun notifyChanged() {
        main.post { listener?.onPlaybackChanged() }
    }

    /**
     * Best-effort focus: we ask, but denial or later focus events must
     * never silently kill the sound (vendor ROMs fired transient-loss
     * callbacks that stopped every preview). Only a permanent loss
     * pauses, and the user can resume with one tap.
     */
    private fun requestFocus(ctx: Context) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener { change ->
                        if (change == AudioManager.AUDIOFOCUS_LOSS) {
                            try {
                                player?.pause()
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    .build()
                focusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    { change ->
                        if (change == AudioManager.AUDIOFOCUS_LOSS) {
                            try {
                                player?.pause()
                            } catch (_: Throwable) {
                            }
                        }
                    },
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                )
            }
        } catch (_: Throwable) {
        }
    }

    private fun abandonFocus() {
        val ctx = appContext ?: return
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        } catch (_: Throwable) {
        }
        focusRequest = null
    }
}
