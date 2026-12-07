package com.wesal.chat

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Foreground service that keeps the process alive while a voice note plays
 * in the background, with a stop control in the notification shade.
 */
class VoicePlaybackService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            VoicePlayback.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        val openIntent = PendingIntent.getActivity(
            this, 992,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 993,
            Intent(this, VoicePlaybackService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, NotificationHelper.CHANNEL_BG_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("🎧 وصال — بيشغّل ريكورد")
            .setContentText("الصوت شغال في الخلفية — ارجع للتطبيق أو دوس إيقاف")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "⏹ إيقاف", stopIntent)
            .build()
        startForeground(NOTIF_ID, notif)
        return START_STICKY
    }

    companion object {
        const val ACTION_STOP = "com.wesal.chat.STOP_VOICE_PLAYBACK"
        const val NOTIF_ID = 992001
    }
}
