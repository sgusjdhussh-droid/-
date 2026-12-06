package com.wesal.chat

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/** Tiny WhatsApp-style "bloop" when a message leaves. Respects the in-app toggle. */
object SoundHelper {

    private var pool: SoundPool? = null
    private var sendSoundId: Int = 0

    @Synchronized
    private fun ensurePool(context: Context) {
        if (pool != null) return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        pool = SoundPool.Builder().setMaxStreams(2).setAudioAttributes(attrs).build()
        sendSoundId = pool?.load(context.applicationContext, R.raw.send_pop, 1) ?: 0
    }

    fun playSend(context: Context) {
        try {
            if (!LocalStore(context).isSendSoundEnabled()) return
            ensurePool(context)
            if (sendSoundId != 0) pool?.play(sendSoundId, 0.55f, 0.55f, 1, 0, 1f)
        } catch (_: Throwable) {
        }
    }
}
