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
            val downloadPi = PendingIntent.getActivity(
                context, 992, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, NotificationHelper.CHANNEL_MESSAGES)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("🎉 تحديث وصال v${info.version} متاح")
                .setContentText("اضغط «تحميل التحديث» وهننزّله ونثبّته على طول")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("في إصدار جديد من وصال v${info.version}. اضغط «تحميل التحديث»: هيتم التنزيل والتحقق من الملف تلقائيًا، وبعدها دوس «تثبيت» في شاشة أندرويد.")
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
