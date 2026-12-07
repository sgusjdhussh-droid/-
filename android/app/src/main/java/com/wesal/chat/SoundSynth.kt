package com.wesal.chat

import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Procedurally generated sound effects for the built-in sound-sticker
 * pack. No audio files, no downloads, no licensing surface: every
 * effect is synthesized on-device into a small 22.05 kHz WAV the first
 * time it is needed, then cached. Both sides generate the IDENTICAL
 * bytes from the effect id alone, so built-in sticker sounds never
 * travel inside message payloads.
 */
object SoundSynth {

    private const val RATE = 22050
    private val cache = HashMap<String, ByteArray>()

    val effectIds = listOf(
        "laugh", "cry", "shock", "anger", "love", "horror", "clap", "welcome", "drum"
    )

    fun wavBytes(effectId: String): ByteArray {
        cache[effectId]?.let { return it }
        val samples = when (effectId) {
            "clap" -> claps()
            "laugh" -> laugh()
            "shock" -> shock()
            "cry" -> cry()
            "anger" -> anger()
            "love" -> love()
            "horror" -> horror()
            "welcome" -> welcome()
            "drum" -> drum()
            else -> tone(660.0, 0.35)
        }
        val wav = encodeWav(samples)
        cache[effectId] = wav
        return wav
    }

    // ---------- building blocks ----------

    private fun tone(freq: Double, durSec: Double, glideTo: Double = freq, vol: Double = 0.5): FloatArray {
        val n = (RATE * durSec).toInt()
        return FloatArray(n) { i ->
            val t = i.toDouble() / RATE
            val f = freq + (glideTo - freq) * (i.toDouble() / n)
            val env = exp(-2.2 * t / durSec)
            (sin(2 * PI * f * t) * env * vol).toFloat()
        }
    }

    private fun noise(durSec: Double, vol: Double = 0.6, seed: Int = 42): FloatArray {
        val n = (RATE * durSec).toInt()
        var s = seed
        return FloatArray(n) { i ->
            s = (s * 1103515245 + 12345) and 0x7fffffff
            val v = (s.toDouble() / 0x7fffffff - 0.5) * 2
            val env = exp(-6.0 * i / n)
            (v * env * vol).toFloat()
        }
    }

    private fun concat(vararg parts: FloatArray): FloatArray {
        val out = FloatArray(parts.sumOf { it.size })
        var pos = 0
        for (part in parts) {
            part.copyInto(out, pos)
            pos += part.size
        }
        return out
    }

    private fun mix(vararg parts: FloatArray): FloatArray {
        val len = parts.maxOf { it.size }
        val out = FloatArray(len)
        for (part in parts) {
            for (i in part.indices) out[i] += part[i]
        }
        val peak = out.maxOfOrNull { abs(it) } ?: 1f
        if (peak > 0.95f) {
            for (i in out.indices) out[i] = out[i] / peak * 0.95f
        }
        return out
    }

    private fun claps(): FloatArray {
        val one = noise(0.09, 0.7, 7)
        val gap = FloatArray((RATE * 0.07).toInt())
        return concat(one, gap, noise(0.09, 0.65, 13), gap, noise(0.14, 0.75, 29), noise(0.2, 0.3, 3))
    }

    private fun laugh(): FloatArray {
        // Five bouncy descending "ha" chirps.
        var out = FloatArray(0)
        var f = 620.0
        repeat(5) {
            out = concat(out, tone(f, 0.11, f * 0.72, 0.45), FloatArray((RATE * 0.03).toInt()))
            f *= 0.94
        }
        return out
    }

    private fun shock(): FloatArray =
        mix(tone(392.0, 0.5, 196.0, 0.4), tone(415.0, 0.5, 208.0, 0.4), tone(98.0, 0.55, 65.0, 0.35))

    private fun cry(): FloatArray =
        concat(tone(520.0, 0.28, 430.0, 0.4), tone(470.0, 0.3, 340.0, 0.42), tone(390.0, 0.42, 260.0, 0.4))

    private fun anger(): FloatArray {
        val n = (RATE * 0.55).toInt()
        return FloatArray(n) { i ->
            val t = i.toDouble() / RATE
            val pulse = if ((t * 9).toInt() % 2 == 0) 1.0 else 0.25
            val saw = ((t * 110) % 1.0) * 2 - 1
            (saw * 0.32 * pulse).toFloat()
        }
    }

    private fun love(): FloatArray =
        concat(
            tone(523.25, 0.16, vol = 0.4), tone(659.25, 0.16, vol = 0.4),
            tone(783.99, 0.16, vol = 0.4), tone(1046.5, 0.34, vol = 0.45)
        )

    private fun horror(): FloatArray =
        mix(tone(73.4, 1.1, 69.3, 0.5), tone(77.8, 1.1, 73.4, 0.35), noise(1.1, 0.06, 99))

    private fun welcome(): FloatArray =
        concat(
            tone(523.25, 0.13, vol = 0.42), tone(523.25, 0.13, vol = 0.42),
            tone(523.25, 0.13, vol = 0.42), tone(659.25, 0.4, vol = 0.5)
        )

    private fun drum(): FloatArray {
        val kick = tone(120.0, 0.16, 45.0, 0.65)
        val snare = noise(0.12, 0.5, 55)
        val gap = FloatArray((RATE * 0.1).toInt())
        return concat(kick, gap, snare, gap, kick, snare)
    }

    private fun encodeWav(samples: FloatArray): ByteArray {
        val data = ByteArrayOutputStream()
        val byteRate = RATE * 2
        fun writeStr(s: String) = data.write(s.toByteArray(Charsets.US_ASCII))
        fun writeInt(v: Int) = data.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
        fun writeShort(v: Int) = data.write(byteArrayOf(v.toByte(), (v shr 8).toByte()))
        writeStr("RIFF")
        writeInt(36 + samples.size * 2)
        writeStr("WAVEfmt ")
        writeInt(16)
        writeShort(1) // PCM
        writeShort(1) // mono
        writeInt(RATE)
        writeInt(byteRate)
        writeShort(2)
        writeShort(16)
        writeStr("data")
        writeInt(samples.size * 2)
        for (s in samples) {
            val v = (s.coerceIn(-1f, 1f) * 32767).toInt()
            writeShort(v and 0xffff)
        }
        return data.toByteArray()
    }
}
