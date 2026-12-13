package com.wesal.chat

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/**
 * Paper sounds («أصوات ورق») — Wesal's sonic fingerprint. No audio assets:
 * both sounds are synthesized to tiny WAVs on first use (a soft notebook
 * "tok" for sending, a paper swish for receiving), played quietly, only
 * when the in-app toggle is on AND the phone is not silenced.
 */
object SoundHelper {

    private var pool: SoundPool? = null
    private var sendSoundId: Int = 0
    private var receiveSoundId: Int = 0

    @Synchronized
    private fun ensurePool(context: Context) {
        if (pool != null) return
        val app = context.applicationContext
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        pool = SoundPool.Builder().setMaxStreams(3).setAudioAttributes(attrs).build()
        // filesDir, not cacheDir: the cache can be purged by the system,
        // which would silently kill the sounds. Missing/empty regenerates.
        val sendFile = java.io.File(app.filesDir, "paper_send.wav")
        val receiveFile = java.io.File(app.filesDir, "paper_receive.wav")
        if (!sendFile.isFile || sendFile.length() == 0L) synthPaperWav(sendFile, kind = 0)
        if (!receiveFile.isFile || receiveFile.length() == 0L) synthPaperWav(receiveFile, kind = 1)
        sendSoundId = if (sendFile.isFile) {
            pool?.load(sendFile.absolutePath, 1) ?: 0
        } else {
            pool?.load(app, R.raw.send_pop, 1) ?: 0
        }
        receiveSoundId = if (receiveFile.isFile) pool?.load(receiveFile.absolutePath, 1) ?: 0 else 0
    }

    private fun audible(context: Context): Boolean {
        if (!LocalStore(context).isSendSoundEnabled()) return false
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        return am?.ringerMode == android.media.AudioManager.RINGER_MODE_NORMAL
    }

    fun playSend(context: Context) {
        try {
            if (!audible(context)) return
            ensurePool(context)
            if (sendSoundId != 0) pool?.play(sendSoundId, 0.5f, 0.5f, 1, 0, 1f)
        } catch (_: Throwable) {
        }
    }

    fun playReceive(context: Context) {
        try {
            if (!audible(context)) return
            ensurePool(context)
            if (receiveSoundId != 0) pool?.play(receiveSoundId, 0.4f, 0.4f, 1, 0, 1f)
        } catch (_: Throwable) {
        }
    }

    /**
     * Synthesizes the two paper sounds as 16-bit mono WAV (22.05 kHz).
     * kind 0: notebook «tok» (90 ms thump + paper snap).
     * kind 1: paper swish (280 ms filtered noise, swelling then drying).
     */
    private fun synthPaperWav(file: java.io.File, kind: Int) {
        try {
            val rate = 22050
            val seconds = if (kind == 0) 0.09 else 0.28
            val n = (rate * seconds).toInt()
            val rnd = java.util.Random(1234L + kind)
            val pcm = ShortArray(n)
            var lp = 0.0
            for (i in 0 until n) {
                val t = i.toDouble() / rate
                val noise = rnd.nextDouble() * 2.0 - 1.0
                val sample = if (kind == 0) {
                    // low thump + a short papery snap on top
                    lp += 0.35 * (noise - lp)
                    val thump = Math.sin(2.0 * Math.PI * 155.0 * t) * Math.exp(-t * 55.0)
                    val snap = lp * Math.exp(-t * 70.0) * 0.7
                    (thump * 0.55 + snap) * Math.exp(-t * 18.0)
                } else {
                    // swish: low-passed noise whose brightness opens then closes
                    val k = 0.08 + 0.30 * Math.sin(Math.PI * (i.toDouble() / n))
                    lp += k * (noise - lp)
                    val env = Math.sin(Math.PI * (i.toDouble() / n))
                    lp * env * env * 0.9
                }
                pcm[i] = (sample.coerceIn(-1.0, 1.0) * 32767.0 * 0.8).toInt().toShort()
            }
            // Normalize: never peak above -6 dBFS on any speaker.
            var peak = 0
            for (s in pcm) {
                val a = kotlin.math.abs(s.toInt())
                if (a > peak) peak = a
            }
            val ceiling = (32767 * 0.5).toInt()
            if (peak > ceiling) {
                val gain = ceiling.toDouble() / peak
                for (i in pcm.indices) {
                    pcm[i] = (pcm[i] * gain).toInt().toShort()
                }
            }
            java.io.FileOutputStream(file).use { out ->
                // Minimal WAV header (PCM, mono, 16-bit)
                val dataSize = pcm.size * 2
                out.write("RIFF".toByteArray(Charsets.US_ASCII))
                out.write(intLe(36 + dataSize))
                out.write("WAVE".toByteArray(Charsets.US_ASCII))
                out.write("fmt ".toByteArray(Charsets.US_ASCII))
                out.write(intLe(16))
                out.write(shortLe(1))
                out.write(shortLe(1))
                out.write(intLe(rate))
                out.write(intLe(rate * 2))
                out.write(shortLe(2))
                out.write(shortLe(16))
                out.write("data".toByteArray(Charsets.US_ASCII))
                out.write(intLe(dataSize))
                val buf = ByteArray(dataSize)
                for (i in pcm.indices) {
                    buf[i * 2] = (pcm[i].toInt() and 0xFF).toByte()
                    buf[i * 2 + 1] = ((pcm[i].toInt() shr 8) and 0xFF).toByte()
                }
                out.write(buf)
            }
        } catch (_: Throwable) {
        }
    }

    private fun intLe(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
        ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte()
    )

    private fun shortLe(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte()
    )
}
