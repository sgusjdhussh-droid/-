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

    /**
     * The fast path: the server pushes a content-free ping the moment a
     * message lands in one of our rooms, so the notification does not have
     * to wait for the next polling tick.
     */
    private val instantPingListener: (String) -> Unit = { _ ->
        scope.launch {
            runCatching { NotificationHelper.pollUnreadAndNotify(this@LiveSyncService, LocalStore(this@LiveSyncService)) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        RealtimeSignal.addListener(instantPingListener)
    }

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
                // When the Realtime path is proven alive (the server answers
                // our heartbeat), the ping wakes us up the moment something
                // happens — so the safety poll can breathe. Measured, not
                // guessed: if the fast path is down, the old cadence stays.
                val fast = DeliveryHealth.isFastPathAlive()
                val interval = if (screenOn) {
                    if (dataSaver) AppConfig.BG_SERVICE_SCREEN_ON_MS_DATA_SAVER
                    else if (fast) AppConfig.BG_SERVICE_SCREEN_ON_MS_RELAXED
                    else AppConfig.BG_SERVICE_SCREEN_ON_MS
                } else {
                    if (dataSaver) AppConfig.BG_SERVICE_SCREEN_OFF_MS_DATA_SAVER
                    else if (fast) AppConfig.BG_SERVICE_SCREEN_OFF_MS_RELAXED
                    else AppConfig.BG_SERVICE_SCREEN_OFF_MS
                }
                delay(interval)
            }
        }
    }

    override fun onDestroy() {
        RealtimeSignal.removeListener(instantPingListener)
        pollJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.wesal.chat.ACTION_STOP_LIVE_SYNC"
    }
}
