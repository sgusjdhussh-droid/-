package com.wesal.chat

import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executors

/**
 * Process-wide voice-note player: keeps playing when the user leaves the
 * chat (background), and automatically continues to the next voice note in
 * the conversation when one finishes (WhatsApp-style continuous play).
 */
object VoicePlayback {

    fun interface Listener {
        fun onPlaybackChanged()
    }

    @Volatile
    var listener: Listener? = null

    private val main = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor()
    private var player: MediaPlayer? = null
    private var queue: List<String> = emptyList()
    private var resolver: ((String) -> File?)? = null

    @Volatile
    private var generation = 0

    var currentKey: String? = null
        private set

    var speed: Float = 1.0f
        private set

    fun isPlayingKey(key: String): Boolean = currentKey == key && player != null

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

    /** Starts playing [startKey] and queues the rest of [keys] in order. */
    fun play(startKey: String, keys: List<String>, fileResolver: (String) -> File?) {
        val gen = ++generation
        queue = keys
        resolver = fileResolver
        stopPlayerOnly()
        currentKey = null
        playKey(startKey, gen)
    }

    private fun playKey(key: String, gen: Int) {
        bg.execute {
            val file = try {
                resolver?.invoke(key)
            } catch (_: Throwable) {
                null
            }
            main.post {
                if (gen != generation) return@post
                if (file == null) {
                    advance(key, gen)
                    return@post
                }
                try {
                    stopPlayerOnly()
                    val mp = MediaPlayer()
                    mp.setDataSource(file.absolutePath)
                    mp.setOnCompletionListener { advance(key, gen) }
                    mp.setOnErrorListener { _, _, _ ->
                        advance(key, gen)
                        true
                    }
                    mp.prepare()
                    if (Build.VERSION.SDK_INT >= 23 && speed != 1.0f) {
                        try {
                            mp.playbackParams = mp.playbackParams.setSpeed(speed)
                        } catch (_: Throwable) {
                        }
                    }
                    mp.start()
                    player = mp
                    currentKey = key
                    listener?.onPlaybackChanged()
                } catch (_: Throwable) {
                    advance(key, gen)
                }
            }
        }
    }

    private fun advance(finishedKey: String, gen: Int) {
        if (gen != generation) return
        val idx = queue.indexOf(finishedKey)
        stopPlayerOnly()
        currentKey = null
        if (idx >= 0 && idx + 1 < queue.size) {
            listener?.onPlaybackChanged()
            playKey(queue[idx + 1], gen)
        } else {
            queue = emptyList()
            listener?.onPlaybackChanged()
        }
    }

    fun setSpeed(rate: Float) {
        speed = rate
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                player?.let { it.playbackParams = it.playbackParams.setSpeed(rate) }
            } catch (_: Throwable) {
            }
        }
    }

    fun stop() {
        generation++
        queue = emptyList()
        stopPlayerOnly()
        currentKey = null
        listener?.onPlaybackChanged()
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
}
