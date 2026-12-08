package com.wesal.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * The red badge on the launcher icon: the number of messages that are
 * waiting for the user.
 *
 * Two ways are used together, because no single one works everywhere:
 *
 * 1. The launchers that keep their own badge counter (Samsung, Xiaomi,
 *    Huawei, Oppo, Vivo, HTC, ZTE, Asus…) are driven through their
 *    broadcast provider.
 * 2. Everything else gets a silent notification whose number the
 *    launcher turns into a badge (Pixel, stock launchers, …).
 */
object LauncherBadge {

    private const val CHANNEL = "wesal_badge_v1"
    private const val NOTIFICATION_ID = 4242

    /** Puts the count on the launcher icon (0 removes it). */
    fun apply(context: Context, count: Int) {
        val safe = count.coerceAtLeast(0)
        val done = if (safe == 0) {
            removeFromLauncher(context)
        } else {
            setOnLauncher(context, safe)
        }
        // The notification route only works while notifications are
        // allowed — so it is the second try, not the first.
        if (!done) {
            if (safe == 0) cancelBadgeNotification(context) else showBadgeNotification(context, safe)
        }
    }

    // ------------------------------------------------------------ launchers

    private fun setOnLauncher(context: Context, count: Int): Boolean {
        // Samsung
        if (broadcastProvider(
                context, "com.sec.android.appbadge.provider",
                "com.sec.android.appbadge.action.BADGE_COUNT_UPDATE",
                "android.intent.extra.badgecount", count
            )
        ) return true
        // Xiaomi (MIUI)
        if (broadcastProvider(
                context, "com.miui.player",
                "com.miui.player.intent.action.UPDATE_BADGE",
                "miui.intent.extra.count", count
            )
        ) return true
        // Huawei / Honor
        if (broadcastProvider(
                context, "com.huawei.android.launcher",
                "com.huawei.android.launcher.action.BADGE_COUNT_UPDATE",
                "huawei.intent.extra.badgecount", count
            )
        ) return true
        // Oppo
        if (broadcastProvider(
                context, "com.oppo.launcher",
                "com.oppo.launcher.action.BADGE_COUNT_UPDATE",
                "oppo.intent.extra.badgecount", count
            )
        ) return true
        // Vivo
        if (broadcastProvider(
                context, "com.vivo.launcher",
                "com.vivo.launcher.action.BADGE_COUNT_UPDATE",
                "vivo.intent.extra.badgecount", count
            )
        ) return true
        // HTC
        if (broadcastProvider(
                context, "com.htc.launcher",
                "com.htc.launcher.action.BADGE_COUNT_UPDATE",
                "htc.intent.extra.badgecount", count
            )
        ) return true
        // ZTE
        if (broadcastProvider(
                context, "com.ztedesktop.launcher",
                "com.ztedesktop.launcher.action.BADGE_COUNT_UPDATE",
                "ztedesktop.intent.extra.badgecount", count
            )
        ) return true
        // Asus
        if (broadcastProvider(
                context, "com.asus.mobilelauncher",
                "com.asus.mobilelauncher.action.BADGE_COUNT_UPDATE",
                "badgecount", count
            )
        ) return true
        // The launchers that expose the counter through their own service.
        return setThroughLauncherService(context, count)
    }

    private fun broadcastProvider(
        context: Context,
        provider: String,
        action: String,
        countExtra: String,
        count: Int
    ): Boolean = try {
        val intent = Intent(action).apply {
            putExtra(countExtra, count)
            putExtra("badgecount", count)
            putExtra("badge_count", count)
            putExtra("badgeCount", count)
            component = android.content.ComponentName(context.packageName, "$provider.BadgeProvider")
            putExtra("packageName", context.packageName)
            putExtra("className", context.javaClass.name)
        }
        context.sendBroadcast(intent)
        true
    } catch (_: Throwable) {
        false
    }

    /** Some launchers (and the AOSP one) answer a service call. */
    private fun setThroughLauncherService(context: Context, count: Int): Boolean = try {
        val launcher = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
        )?.activityInfo?.packageName ?: return false
        val service = launcher + ".badge"
        val intent = Intent("android.intent.action.BADGE_COUNT_UPDATE").apply {
            putExtra("badge_count", count)
            putExtra("badgeCount", count)
            putExtra("badgecount", count)
            setPackage(launcher)
        }
        context.sendBroadcast(intent)
        context.sendBroadcast(intent.setComponent(android.content.ComponentName(launcher, service)))
        true
    } catch (_: Throwable) {
        false
    }

    private fun removeFromLauncher(context: Context): Boolean = try {
        setOnLauncher(context, 0)
        true
    } catch (_: Throwable) {
        false
    }

    // --------------------------------------------------------- notifications

    private fun ensureBadgeChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val channel = NotificationChannel(
            CHANNEL,
            "شارة الوصل",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            setShowBadge(true)
            enableVibration(false)
            enableLights(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        nm.createNotificationChannel(channel)
    }

    private fun showBadgeNotification(context: Context, count: Int) {
        try {
            ensureBadgeChannel(context)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = android.app.PendingIntent.getActivity(
                context, NOTIFICATION_ID, intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.status_danger))
                .setContentTitle("عندك $count رسالة جديدة")
                .setContentText("اضغط على الأيقونة تفتح المحادثات")
                .setNumber(count)
                .setBadgeIconType(NotificationCompat.BADGE_ICON_SMALL)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(pi)
                .build()
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notif)
        } catch (_: Throwable) {
        }
    }

    private fun cancelBadgeNotification(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        } catch (_: Throwable) {
        }
    }
}
