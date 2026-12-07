package com.wesal.chat

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Posts the "new Wesal update" system notification — both when the app is
 * opened and from the background message poll — with a direct
 * "⬇️ تحميل التحديث" action. Tapping it opens MainActivity, which downloads
 * the verified APK and hands it to the Android installer automatically.
 */
object UpdateNotifier {

    const val NOTIFICATION_ID = 991001
    private const val CHECK_INTERVAL_MS = 3 * 3600_000L

    /** Background-friendly check (throttled to once every 3 hours). */
    suspend fun checkAndNotify(context: Context) {
        try {
            val store = LocalStore(context)
            val now = System.currentTimeMillis()
            if (now - store.getLastUpdateCheckAt() < CHECK_INTERVAL_MS) return
            store.setLastUpdateCheckAt(now)
            val current = try {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
            } catch (_: Throwable) {
                ""
            }
            if (current.isBlank()) return
            val info = UpdateChecker.check(current) ?: return
            notify(context, info)
        } catch (_: Throwable) {
        }
    }

    fun notify(context: Context, info: UpdateChecker.UpdateInfo) {
        try {
            val store = LocalStore(context)
            // One notification per version, ever: users were getting a fresh
            // "update" buzz for the same version on every app open / poll,
            // including while a previous update was still being installed.
            if (store.getUpdateNotifiedVersion() == info.version) return
            if (store.getUpdateReadyVersion() == info.version) return
            if (UpdateDownloadService.running) return
            store.setUpdateNotifiedVersion(info.version)
            store.saveUpdateInfo(info)
            NotificationHelper.ensureChannels(context)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("wesal_open_update", true)
                putExtra("wesal_update_url", info.downloadUrl)
                putExtra("wesal_update_ver", info.version)
            }
            val contentPi = PendingIntent.getActivity(
                context, 991, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            // The download button downloads in the background service —
            // the app itself never has to open just to update.
            val svcIntent = Intent(context, UpdateDownloadService::class.java).apply {
                action = UpdateDownloadService.ACTION_START
                UpdateDownloadService.putInfo(this, info)
            }
            val downloadPi = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                PendingIntent.getForegroundService(
                    context, 992, svcIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            } else {
                PendingIntent.getService(
                    context, 992, svcIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            val notification = NotificationCompat.Builder(context, NotificationHelper.CHANNEL_UPDATES)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("🎉 تحديث وصال v${info.version} متاح")
                .setContentText("دوس «⬇️ تحميل التحديث» والباقي علينا — من غير ما التطبيق يفتح")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("في إصدار جديد من وصال v${info.version}. دوس «⬇️ تحميل التحديث»: هينزّل في الخلفية وانت بتستخدم موبايلك عادي، واما يجهز هيقولك دوس «تثبيت» — خطوة واحدة وبس.")
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(contentPi)
                .addAction(0, "⬇️ تحميل التحديث", downloadPi)
                .build()
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: Throwable) {
        }
    }
}
