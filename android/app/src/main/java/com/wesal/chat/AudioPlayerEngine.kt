package com.wesal.chat

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * THE shared media engine for music previews and sticker sounds.
 *
 * v1.89 playback core, rebuilt after on-device silence reports:
 * URLs are DOWNLOADED to a cache file first and played from disk
 * (streaming straight into MediaPlayer silently failed on some
 * devices/networks), audio focus is best-effort and can no longer
 * kill playback, and every failure is surfaced via [onPlaybackError]
 * instead of being swallowed. One stream at a time, app-wide:
 * starting anything stops whatever was playing (including voice
 * notes, via [stopExternalAudio]).
 */
object AudioPlayerEngine {

    interface Listener {
        fun onPlaybackChanged()
    }

    var listener: Listener? = null

    /** Wired by ChatActivity: stops the voice-note player. */
    var stopExternalAudio: (() -> Unit)? = null

    /** Wired by ChatActivity: shows a friendly reason when playback fails. */
    var onPlaybackError: ((String) -> Unit)? = null

    @Volatile
    var currentKey: String? = null
        private set

    @Volatile
    var playing: Boolean = false
        private set

    private var player: MediaPlayer? = null
    private var appContext: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var ticker: Runnable? = null
    private var focusRequest: AudioFocusRequest? = null

    /** Invalidates stale async downloads when a new play/stop happens. */
    @Volatile
    private var generation = 0

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun isCurrent(key: String): Boolean = currentKey == key

    fun positionMs(): Int = try {
        player?.currentPosition ?: 0
    } catch (_: Throwable) {
        0
    }

    fun durationMs(): Int = try {
        player?.duration ?: 0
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

    fun playUrl(key: String, url: String) {
        val ctx = appContext ?: return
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
                    startFilePlayer(key, file)
                }
            }
        }
    }

    /** Plays raw audio bytes (sticker sounds: synthesized WAV or a
     *  user sticker's small inline sound) from a cache file. */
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
            startFilePlayer(key, f)
        } catch (_: Throwable) {
            fail("تعذر تشغيل الصوت")
        }
    }

    fun togglePause() {
        val mp = player ?: return
        try {
            if (mp.isPlaying) {
                mp.pause()
                playing = false
            } else {
                mp.start()
                playing = true
            }
            notifyChanged()
        } catch (_: Throwable) {
            stopAll()
        }
    }

    fun seekToFraction(frac: Float) {
        val mp = player ?: return
        try {
            val d = mp.duration
            if (d > 0) mp.seekTo((d * frac.coerceIn(0f, 1f)).toInt())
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
        // Reuse a previously downloaded preview for this key.
        val ext = when {
            url.contains(".mp3", ignoreCase = true) -> "mp3"
            url.contains(".m4a", ignoreCase = true) -> "m4a"
            url.contains(".aac", ignoreCase = true) -> "aac"
            else -> "audio"
        }
        val out = File(ctx.cacheDir, "wesal_audio_${key.hashCode()}.$ext")
        if (out.exists() && out.length() > 8_000) return out
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "WesalMusic/1.0")
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { input ->
                FileOutputStream(out).use { input.copyTo(it) }
            }
            if (out.length() > 8_000) out else {
                out.delete()
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun startFilePlayer(key: String, file: File) {
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(file.absolutePath)
            mp.setVolume(1f, 1f)
            mp.setOnPreparedListener {
                try {
                    it.start()
                    playing = true
                    startTicker()
                } catch (_: Throwable) {
                    fail("تعذر تشغيل الصوت")
                }
                notifyChanged()
            }
            mp.setOnCompletionListener { stopAll() }
            mp.setOnErrorListener { _, _, _ ->
                fail("تعذر تشغيل الصوت")
                true
            }
            mp.prepareAsync()
            player = mp
            notifyChanged()
        } catch (_: Throwable) {
            fail("تعذر تشغيل الصوت")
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
                                if (player?.isPlaying == true) {
                                    player?.pause()
                                    playing = false
                                    notifyChanged()
                                }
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
                                if (player?.isPlaying == true) {
                                    player?.pause()
                                    playing = false
                                    notifyChanged()
                                }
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
