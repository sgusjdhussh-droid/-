package com.wesal.chat

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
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

    private var startedActivities = 0
    private var lastBackgroundMs: Long = 0L
    private var firstForeground = true

    override fun onCreate() {
        super.onCreate()
        store = LocalStore(this)
        VoicePlayback.appContext = applicationContext
        applySavedTheme(store.isDarkMode())
        NotificationHelper.ensureChannels(this)
        schedulePeriodicFallback(this)
        // Instant delivery: the push socket that tells us "there is
        // something new" long before the next poll would notice.
        InstantDelivery.start(this)
        if (store.isAppLockEnabled()) appLocked = true
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (startedActivities == 0) {
                    // App came to foreground: re-lock after 45s away (or on cold start)
                    val awayMs = if (firstForeground) Long.MAX_VALUE else System.currentTimeMillis() - lastBackgroundMs
                    if (store.isAppLockEnabled() && awayMs > 45_000L) appLocked = true
                    firstForeground = false
                    // Re-subscribe to the room topics (the socket may have
                    // been dropped while the app was in the background).
                    InstantDelivery.refresh(this@WesalApp)
                }
                startedActivities++
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities--
                if (startedActivities <= 0) {
                    startedActivities = 0
                    lastBackgroundMs = System.currentTimeMillis()
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    companion object {
        @Volatile
        var activeRoomHash: String? = null

        /** True while the app-lock PIN must be entered before showing any content. */
        @Volatile
        var appLocked: Boolean = false

        /** Launches the lock screen if the app is currently locked. Call from Activity.onResume. */
        fun guardWithLock(activity: Activity) {
            if (activity is LockActivity) return
            val store = LocalStore(activity)
            if (appLocked && store.isAppLockEnabled()) {
                activity.startActivity(Intent(activity, LockActivity::class.java))
            }
        }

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
