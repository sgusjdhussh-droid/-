package com.wesal.chat

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LiveSyncService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            LocalStore(this).setLiveBgEnabled(false)
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = NotificationHelper.buildForegroundNotification(this)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NotificationHelper.SERVICE_NOTIF_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NotificationHelper.SERVICE_NOTIF_ID, notif)
            }
        } catch (_: Throwable) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (pollJob?.isActive != true) {
            startPolling()
        }
        return START_STICKY
    }

    private fun startPolling() {
        val store = LocalStore(this)
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        pollJob = scope.launch {
            while (isActive) {
                if (!store.isLiveBgEnabled() || (!store.isPhoneRegistered() && store.getRooms().isEmpty())) {
                    stopSelf()
                    break
                }
                // If user isn't currently inside every room, check unread silently
                try {
                    NotificationHelper.pollUnreadAndNotify(this@LiveSyncService, store)
                } catch (_: Throwable) {
                }
                // Counted for the honest delivery readout in settings.
                DeliveryHealth.recordSync()
                val screenOn = try {
                    powerManager.isInteractive
                } catch (_: Throwable) {
                    true
                }
                val dataSaver = store.isDataSaver()
                val interval = if (screenOn) {
                    if (dataSaver) AppConfig.BG_SERVICE_SCREEN_ON_MS_DATA_SAVER
                    else AppConfig.BG_SERVICE_SCREEN_ON_MS
                } else {
                    if (dataSaver) AppConfig.BG_SERVICE_SCREEN_OFF_MS_DATA_SAVER
                    else AppConfig.BG_SERVICE_SCREEN_OFF_MS
                }
                delay(interval)
            }
        }
    }

    override fun onDestroy() {
        pollJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.wesal.chat.ACTION_STOP_LIVE_SYNC"
    }
}
