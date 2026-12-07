package com.wesal.chat

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * One-tap background updater.
 *
 * The user taps «⬇️ تحميل التحديث» on the system notification and everything
 * else happens here — the app is never opened just to update:
 *  1. the verified APK downloads with a progress notification,
 *  2. when it is ready the notification becomes «✅ التحديث جاهز — تثبيت»,
 *  3. tapping Install starts Android's installer (its own confirm screen is
 *     the only remaining step, as Android requires).
 *
 * A single download runs at a time; re-taps while downloading are ignored.
 */
class UpdateDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_INSTALL -> handleInstall()
            else -> handleStart(intent)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun handleStart(intent: Intent?) {
        val store = LocalStore(applicationContext)
        val info = intent?.let { readInfo(it) } ?: store.getSavedUpdateInfo()
        if (info == null || info.downloadUrl.isBlank()) {
            stopSelf()
            return
        }
        store.saveUpdateInfo(info)
        NotificationHelper.ensureChannels(applicationContext)

        if (!AppUpdater.canInstall(applicationContext)) {
            // One-time Android permission: only here must the app open.
            postSimpleNotification(
                title = "🔐 خطوة واحدة عشان التحديث يكمل",
                text = "دوس هنا وفعّل «السماح بتثبيت التطبيقات» لوصال (مرة واحدة بس)، وبعدها أي تحديث هيكمل من الإشعارات على طول.",
                openUpdate = true,
                info = info
            )
            stopSelf()
            return
        }
        if (running) {
            // Already downloading this (or a newer) update: do not stack.
            stopSelf()
            return
        }
        running = true
        try {
            startForeground(NOTIF_ID, progressNotification(info, 0))
        } catch (_: Throwable) {
            running = false
            stopSelf()
            return
        }
        scope.launch {
            try {
                when (val result = AppUpdater.download(applicationContext, info) { pct ->
                    try {
                        NotificationManagerCompat.from(applicationContext)
                            .notify(NOTIF_ID, progressNotification(info, pct))
                    } catch (_: Throwable) {
                    }
                }) {
                    is AppUpdater.DownloadResult.Success -> {
                        store.setUpdateReadyVersion(info.version)
                        NotificationManagerCompat.from(applicationContext).cancel(UpdateNotifier.NOTIFICATION_ID)
                        try {
                            NotificationManagerCompat.from(applicationContext)
                                .notify(NOTIF_ID, readyNotification(info))
                        } catch (_: Throwable) {
                        }
                    }
                    is AppUpdater.DownloadResult.Failure -> {
                        try {
                            NotificationManagerCompat.from(applicationContext)
                                .notify(NOTIF_ID, failureNotification(info, result.message))
                        } catch (_: Throwable) {
                        }
                    }
                }
            } finally {
                running = false
                try {
                    @Suppress("DEPRECATION")
                    stopForeground(false)
                } catch (_: Throwable) {
                }
                stopSelf()
            }
        }
    }

    private fun handleInstall() {
        val store = LocalStore(applicationContext)
        val file = AppUpdater.updateFile(applicationContext)
        if (!file.isFile) {
            stopSelf()
            return
        }
        when (AppUpdater.install(applicationContext, file)) {
            is AppUpdater.InstallResult.Started -> {
                store.setUpdateReadyVersion("")
                try {
                    NotificationManagerCompat.from(applicationContext).cancel(NOTIF_ID)
                } catch (_: Throwable) {
                }
            }
            is AppUpdater.InstallResult.Failure -> {
                store.getSavedUpdateInfo()?.let { info ->
                    try {
                        NotificationManagerCompat.from(applicationContext)
                            .notify(NOTIF_ID, readyNotification(info))
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        stopSelf()
    }

    // ------------------------------------------------------------ notifications

    private fun progressNotification(info: UpdateChecker.UpdateInfo, pct: Int): android.app.Notification =
        NotificationCompat.Builder(applicationContext, NotificationHelper.CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("⬇️ بيحدّث وصال v${info.version}")
            .setContentText("بينزّل التحديث في الخلفية… $pct% — كمّل استخدامك عادي")
            .setProgress(100, pct, pct == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private fun readyNotification(info: UpdateChecker.UpdateInfo): android.app.Notification {
        val installIntent = Intent(applicationContext, UpdateDownloadService::class.java).apply {
            action = ACTION_INSTALL
        }
        val installPi = servicePendingIntent(993, installIntent)
        return NotificationCompat.Builder(applicationContext, NotificationHelper.CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("✅ تحديث وصال v${info.version} جاهز")
            .setContentText("التحميل خلص وتم التحقق منه. دوس «تثبيت» وبس.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(false)
            .setContentIntent(installPi)
            .addAction(0, "⬆️ تثبيت", installPi)
            .build()
    }

    private fun failureNotification(info: UpdateChecker.UpdateInfo, message: String): android.app.Notification {
        val retryIntent = Intent(applicationContext, UpdateDownloadService::class.java).apply {
            action = ACTION_START
            putInfo(this, info)
        }
        val retryPi = servicePendingIntent(994, retryIntent)
        return NotificationCompat.Builder(applicationContext, NotificationHelper.CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("⚠️ تحميل التحديث مكملش")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(retryPi)
            .addAction(0, "🔁 إعادة المحاولة", retryPi)
            .build()
    }

    private fun postSimpleNotification(
        title: String,
        text: String,
        openUpdate: Boolean,
        info: UpdateChecker.UpdateInfo
    ) {
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (openUpdate) {
                putExtra("wesal_open_update", true)
                putExtra("wesal_update_url", info.downloadUrl)
                putExtra("wesal_update_ver", info.version)
            }
        }
        val pi = PendingIntent.getActivity(
            applicationContext, 995, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(applicationContext, NotificationHelper.CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try {
            NotificationManagerCompat.from(applicationContext).notify(NOTIF_ID, notif)
        } catch (_: Throwable) {
        }
    }

    private fun servicePendingIntent(requestCode: Int, intent: Intent): PendingIntent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                applicationContext, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                applicationContext, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

    companion object {
        const val NOTIF_ID = 991002
        const val ACTION_START = "com.wesal.chat.action.UPDATE_START"
        const val ACTION_INSTALL = "com.wesal.chat.action.UPDATE_INSTALL"

        @Volatile
        var running: Boolean = false
            private set

        private const val EX_URL = "wesal_upd_url"
        private const val EX_VER = "wesal_upd_ver"
        private const val EX_SHA = "wesal_upd_sha"
        private const val EX_SIZE = "wesal_upd_size"

        fun putInfo(intent: Intent, info: UpdateChecker.UpdateInfo) {
            intent.putExtra(EX_URL, info.downloadUrl)
            intent.putExtra(EX_VER, info.version)
            intent.putExtra(EX_SHA, info.expectedSha256)
            intent.putExtra(EX_SIZE, info.expectedSize)
        }

        fun readInfo(intent: Intent): UpdateChecker.UpdateInfo? {
            val url = intent.getStringExtra(EX_URL).orEmpty()
            if (url.isBlank()) return null
            return UpdateChecker.UpdateInfo(
                version = intent.getStringExtra(EX_VER).orEmpty(),
                downloadUrl = url,
                notes = "",
                expectedSha256 = intent.getStringExtra(EX_SHA).orEmpty(),
                expectedSize = intent.getLongExtra(EX_SIZE, -1L)
            )
        }

        /** Starts (or no-ops if already running) the background download. */
        fun start(context: Context, info: UpdateChecker.UpdateInfo) {
            LocalStore(context).saveUpdateInfo(info)
            val intent = Intent(context, UpdateDownloadService::class.java).apply {
                action = ACTION_START
                putInfo(this, info)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
            }
        }
    }
}
