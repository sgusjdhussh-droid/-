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

/**
 * THE shared media engine for music previews and sticker sounds.
 * One player, one stream at a time: starting anything stops whatever
 * was playing (including voice notes, via [stopExternalAudio] which
 * the chat screen wires to its voice player). Playback survives
 * navigation between chats because the engine is app-scoped, and it
 * stops cleanly on audio-focus loss (calls, other apps).
 */
object AudioPlayerEngine {

    interface Listener {
        fun onPlaybackChanged()
    }

    var listener: Listener? = null

    /** Wired by ChatActivity: stops the voice-note player. */
    var stopExternalAudio: (() -> Unit)? = null

    @Volatile
    var currentKey: String? = null
        private set

    @Volatile
    var playing: Boolean = false
        private set

    private var player: MediaPlayer? = null
    private var appContext: Context? = null
    private val main = Handler(Looper.getMainLooper())
    private var ticker: Runnable? = null
    private var focusRequest: AudioFocusRequest? = null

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
        if (!requestFocus(ctx)) {
            currentKey = null
            notifyChanged()
            return
        }
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(url)
            mp.setOnPreparedListener {
                it.start()
                playing = true
                startTicker()
                notifyChanged()
            }
            mp.setOnCompletionListener {
                stopAll()
            }
            mp.setOnErrorListener { _, _, _ ->
                stopAll()
                true
            }
            mp.prepareAsync()
            player = mp
            playing = false
            notifyChanged()
        } catch (_: Throwable) {
            stopAll()
        }
    }

    /** Plays raw audio bytes (sticker sounds: synthesized WAV or a
     *  user sticker's small inline sound) from a cache file. */
    fun playBytes(key: String, bytes: ByteArray, extension: String = "wav") {
        val ctx = appContext ?: return
        stopExternalAudio?.invoke()
        stopPlayerOnly()
        currentKey = key
        if (!requestFocus(ctx)) {
            currentKey = null
            notifyChanged()
            return
        }
        try {
            val f = File(ctx.cacheDir, "wesal_sound_${key.hashCode()}.$extension")
            FileOutputStream(f).use { it.write(bytes) }
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(f.absolutePath)
            mp.setOnPreparedListener {
                it.start()
                playing = true
                startTicker()
                notifyChanged()
            }
            mp.setOnCompletionListener { stopAll() }
            mp.setOnErrorListener { _, _, _ ->
                stopAll()
                true
            }
            mp.prepareAsync()
            player = mp
            playing = false
            notifyChanged()
        } catch (_: Throwable) {
            stopAll()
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
        stopTicker()
        stopPlayerOnly()
        currentKey = null
        playing = false
        abandonFocus()
        notifyChanged()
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

    private fun requestFocus(ctx: Context): Boolean {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return true
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS ||
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                    ) {
                        stopAll()
                    }
                }
                .build()
            focusRequest = req
            am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS ||
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                    ) {
                        stopAll()
                    }
                },
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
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
