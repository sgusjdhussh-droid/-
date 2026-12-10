package com.wesal.chat

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

/**
 * Lives only while something is on its way up.
 *
 * The app sleeps by design — no permanent background service (that is
 * the thing the user asked to get rid of). But an upload that starts
 * while the screen is open must survive the trip to the home screen:
 * without a foreground badge Android treats the process as a cached one
 * and kills it within minutes, taking the in-flight photo with it.
 *
 * So while at least one upload is running, the process wears this
 * quiet «جاري الرفع…» foreground notice — and drops it the moment the
 * last upload lands. Seconds or minutes, never all day.
 */
class UploadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notif: Notification =
            NotificationCompat.Builder(this, NotificationHelper.CHANNEL_UPLOAD)
                .setSmallIcon(R.drawable.ic_send)
                .setContentTitle("جاري رفع الوسائط…")
                .setContentText("وصال بتكمل الرفع في الخلفية ☁️")
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setShowWhen(false)
                .build()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Throwable) {
            // No badge is worth a crash — the upload itself continues.
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val NOTIF_ID = 0x5750

        private var active = 0

        /** One more upload in the air: keep the process alive for it. */
        fun begin(context: Context) {
            val app = context.applicationContext
            val first = synchronized(this) {
                active++
                active == 1
            }
            if (!first) return
            try {
                val intent = Intent(app, UploadService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    app.startForegroundService(intent)
                } else {
                    app.startService(intent)
                }
            } catch (_: Throwable) {
            }
        }

        /** An upload finished (sent, failed or cancelled): release. */
        fun end(context: Context) {
            val app = context.applicationContext
            val last = synchronized(this) {
                active = (active - 1).coerceAtLeast(0)
                active == 0
            }
            if (!last) return
            try {
                app.stopService(Intent(app, UploadService::class.java))
            } catch (_: Throwable) {
            }
        }
    }
}
