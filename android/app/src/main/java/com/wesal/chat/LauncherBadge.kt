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

    /**
     * The launcher that will really show the badge on this phone — or
     * the honest answer that there is none and the silent notification
     * does the job.
     */
    fun detectedProvider(context: Context): String {
        val names = mapOf(
            "com.sec.android.appbadge.provider" to "سامسونج ✅",
            "com.miui.player" to "شاومي (MIUI) ✅",
            "com.huawei.android.launcher" to "هواWEI/Honor ✅",
            "com.oppo.launcher" to "أوبو ✅",
            "com.vivo.launcher" to "فيفو ✅",
            "com.htc.launcher" to "HTC ✅",
            "com.ztedesktop.launcher" to "ZTE ✅",
            "com.asus.mobilelauncher" to "أسوس ✅"
        )
        for ((pkg, label) in names) {
            if (isInstalled(context, pkg)) return "$label — الشارة هتظهر على الأيقونة"
        }
        // No provider: the badge falls back to the silent notification.
        val notificationsOn = try {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        } catch (_: Throwable) {
            false
        }
        return if (notificationsOn) {
            "مفيش مزوّد خاص — الشارة هتظهر بإشعار صامت ✅"
        } else {
            "مفيش مزوّد خاص ⚠️ — الإشعارات مقفولة، فمفيش شارة"
        }
    }

    /** Puts the count on the launcher icon (0 removes it). */
    fun apply(context: Context, count: Int) {
        val safe = count.coerceAtLeast(0)
        if (safe == 0) {
            // Both ways have to be cleared, or the number sticks to the
            // icon after the app was opened.
            removeFromLauncher(context)
            cancelBadgeNotification(context)
            return
        }
        val done = setOnLauncher(context, safe)
        // The notification route only works while notifications are
        // allowed — so it is the second try, not the first.
        if (!done) showBadgeNotification(context, safe)
    }

    // ------------------------------------------------------------ launchers

    /**
     * The known launchers that keep their own counter. Every one of them
     * is tried: a device can carry more than one of these packages, and
     * the one that is actually the default launcher is the one that
     * answers.
     */
    private val badgeProviders = listOf(
        // Samsung
        Triple(
            "com.sec.android.appbadge.provider",
            "com.sec.android.appbadge.action.BADGE_COUNT_UPDATE",
            "android.intent.extra.badgecount"
        ),
        // Xiaomi (MIUI)
        Triple(
            "com.miui.player",
            "com.miui.player.intent.action.UPDATE_BADGE",
            "miui.intent.extra.count"
        ),
        // Huawei / Honor
        Triple(
            "com.huawei.android.launcher",
            "com.huawei.android.launcher.action.BADGE_COUNT_UPDATE",
            "huawei.intent.extra.badgecount"
        ),
        // Oppo
        Triple(
            "com.oppo.launcher",
            "com.oppo.launcher.action.BADGE_COUNT_UPDATE",
            "oppo.intent.extra.badgecount"
        ),
        // Vivo
        Triple(
            "com.vivo.launcher",
            "com.vivo.launcher.action.BADGE_COUNT_UPDATE",
            "vivo.intent.extra.badgecount"
        ),
        // HTC
        Triple(
            "com.htc.launcher",
            "com.htc.launcher.action.BADGE_COUNT_UPDATE",
            "htc.intent.extra.badgecount"
        ),
        // ZTE
        Triple(
            "com.ztedesktop.launcher",
            "com.ztedesktop.launcher.action.BADGE_COUNT_UPDATE",
            "ztedesktop.intent.extra.badgecount"
        ),
        // Asus
        Triple(
            "com.asus.mobilelauncher",
            "com.asus.mobilelauncher.action.BADGE_COUNT_UPDATE",
            "badgecount"
        )
    )

    private fun setOnLauncher(context: Context, count: Int): Boolean {
        var any = false
        for ((provider, action, extra) in badgeProviders) {
            if (broadcastProvider(context, provider, action, extra, count)) any = true
        }
        // The launchers that expose the counter through their own service.
        if (setThroughLauncherService(context, count)) any = true
        return any
    }

    private fun broadcastProvider(
        context: Context,
        provider: String,
        action: String,
        countExtra: String,
        count: Int
    ): Boolean {
        // The broadcast only reaches a launcher that is really installed:
        // sending it into the void would pretend the badge worked.
        if (!isInstalled(context, provider)) return false
        return try {
            val intent = Intent(action).apply {
                putExtra(countExtra, count)
                putExtra("badgecount", count)
                putExtra("badge_count", count)
                putExtra("badgeCount", count)
                // The receiver lives in the launcher's own package —
                // pointing it at our package would send the broadcast
                // into the void.
                component = android.content.ComponentName(provider, "$provider.BadgeProvider")
                putExtra("packageName", context.packageName)
                putExtra("className", context.javaClass.name)
            }
            context.sendBroadcast(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Is this launcher package really on the device? */
    private fun isInstalled(context: Context, pkg: String): Boolean = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: Throwable) {
        false
    }

    /** Some launchers (and the AOSP one) answer a service call. */
    private fun setThroughLauncherService(context: Context, count: Int): Boolean {
        val launcher = try {
            context.packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
            )?.activityInfo?.packageName
        } catch (_: Throwable) {
            null
        } ?: return false
        // Only the real default launcher is asked.
        if (launcher == context.packageName) return false
        return try {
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
