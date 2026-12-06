package com.wesal.chat

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class WesalApp : Application() {

    lateinit var store: LocalStore
        private set

    override fun onCreate() {
        super.onCreate()
        store = LocalStore(this)
        applySavedTheme(store.isDarkMode())
        NotificationHelper.ensureChannels(this)
        schedulePeriodicFallback(this)
    }

    companion object {
        @Volatile
        var activeRoomHash: String? = null

        fun applySavedTheme(dark: Boolean) {
            AppCompatDelegate.setDefaultNightMode(
                if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
            )
        }

        fun schedulePeriodicFallback(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "wesal_periodic_sync",
                ExistingPeriodicWorkPolicy.KEEP,
                req
            )
        }

        fun syncBackgroundServiceState(context: Context) {
            val store = LocalStore(context)
            val shouldRun = store.isLiveBgEnabled() && (store.isPhoneRegistered() || store.getRooms().isNotEmpty())
            val intent = Intent(context, LiveSyncService::class.java)
            if (shouldRun) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        ContextCompat.startForegroundService(context, intent)
                    } else {
                        context.startService(intent)
                    }
                } catch (_: Throwable) {
                    // Android 12+ may restrict starting FGS if app already moved to background
                }
            } else {
                try {
                    context.stopService(intent)
                } catch (_: Throwable) {
                }
            }
        }
    }
}
