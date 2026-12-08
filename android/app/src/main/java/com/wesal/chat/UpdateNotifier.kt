package com.wesal.chat

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Posts the "new Wesal update" system notification.
 *
 * There is NO download action any more — and that is on purpose:
 *
 *  * the app used to be able to download a whole APK in the background
 *    (the «⬇️ تحميل التحديث» button) and to install it over itself.
 *    That is a ten-megabyte download the user never asked for, on a
 *    connection that is often a metered one, and it is exactly the kind
 *    of background traffic the app was asked to stop doing;
 *  * an app that installs itself needs the "install unknown apps"
 *    permission, which is a scary thing to ask a user for.
 *
 * What is left is the honest part: the app says a new version exists
 * and opens the release page, where the user decides what to do. The
 * app itself never downloads anything.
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
            // "update" buzz for the same version on every app open / poll.
            if (store.getUpdateNotifiedVersion() == info.version) return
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
            val notification = NotificationCompat.Builder(context, NotificationHelper.CHANNEL_UPDATES)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("🎉 في تحديث جديد لوصال v${info.version}")
                .setContentText("افتح وصال لتعرف التفاصيل — التطبيق نفسه مش بينزّل أي حاجة في الخلفية")
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .bigText("في إصدار جديد من وصال v${info.version}. افتح التطبيق وهتلاقي كل التفاصيل — ووصال مش بينزّل ولا بيستقبل أي ملف لوحده.")
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(contentPi)
                .build()
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: Throwable) {
        }
    }
}
