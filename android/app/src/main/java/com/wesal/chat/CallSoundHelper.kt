package com.wesal.chat

import android.content.Context
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator

/**
 * Ringback (caller hears "it's ringing") and ringtone + vibration
 * (callee hears the call). Pure media players — no WebRTC needed, so
 * they ship ahead of the audio engine. Everything stops explicitly:
 * a ringtone that survives its call is a bug users remember.
 */
object CallSoundHelper {

    private var ringtone: Ringtone? = null
    private var toneGen: ToneGenerator? = null
    private var vibrator: Vibrator? = null

    fun startIncoming(context: Context) {
        stopAll()
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(context.applicationContext, uri)
            ringtone?.play()
        } catch (_: Throwable) {
        }
        try {
            vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            val pattern = longArrayOf(0, 900, 700, 900, 700)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(pattern, 0)
            }
        } catch (_: Throwable) {
        }
    }

    fun startRingback() {
        stopAll()
        try {
            toneGen = ToneGenerator(AudioManager.STREAM_VOICE_CALL, 70)
            toneGen?.startTone(ToneGenerator.TONE_SUP_RINGTONE)
        } catch (_: Throwable) {
        }
    }

    fun stopAll() {
        try {
            ringtone?.stop()
        } catch (_: Throwable) {
        }
        ringtone = null
        try {
            toneGen?.stopTone()
            toneGen?.release()
        } catch (_: Throwable) {
        }
        toneGen = null
        try {
            vibrator?.cancel()
        } catch (_: Throwable) {
        }
        vibrator = null
    }
}
