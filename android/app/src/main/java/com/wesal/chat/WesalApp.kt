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
import androidx.work.workDataOf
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
        scheduleDailyDigest(this)
        scheduleWeeklyDigest(this)
        // Instant delivery: the push socket that tells us "there is
        // something new" long before the next poll would notice.
        InstantDelivery.start(this)
        if (store.isAppLockEnabled()) appLocked = true
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (startedActivities == 0) {
                    isForeground = true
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
                    isForeground = false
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
        /** The unique name of the daily-summary work. */
        const val WORK_DAILY_DIGEST = "wesal_daily_digest"

        /** The unique name of the weekly-summary work. */
        const val WORK_WEEKLY_DIGEST = "wesal_weekly_digest"

        @Volatile
        var activeRoomHash: String? = null

        /** True while the app-lock PIN must be entered before showing any content. */
        @Volatile
        var appLocked: Boolean = false

        /**
         * True while one of our screens is on top. The launcher badge
         * only belongs to the background: an open app shows the count
         * inside it, not on its icon.
         */
        @Volatile
        var isForeground: Boolean = false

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

        /**
         * The daily summary («ملخص اللي فاتك امبارح»).
         *
         * It is deliberately independent from the unread poller: that one
         * is network-constrained and only cares about new messages, while
         * the summary is pure local work over the messages the phone
         * already has — so it needs no connection at all.
         *
         * The work is unique, so enabling it twice never doubles the
         * summary, and the day key inside the worker keeps it to one
         * summary per day.
         */
        fun scheduleDailyDigest(context: Context) {
            val store = LocalStore(context)
            val wm = WorkManager.getInstance(context)
            if (!store.isDailyDigestEnabled()) {
                wm.cancelUniqueWork(WORK_DAILY_DIGEST)
                return
            }
            val hour = store.getDigestHour()
            val delay = DigestWindows.msUntilNextHour(System.currentTimeMillis(), hour)
            val req = PeriodicWorkRequestBuilder<DigestWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(DigestWorker.KEY_PERIOD to DigestPeriod.DAY.id))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            wm.enqueueUniquePeriodicWork(
                WORK_DAILY_DIGEST,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }

        /**
         * The weekly summary — the same local engine over the last seven
         * completed days.
         *
         * It lands on the weekday the user picked, at the same hour as
         * the daily summary, and it is unique work like the daily one:
         * turning it off cancels it, turning it on never doubles it.
         */
        fun scheduleWeeklyDigest(context: Context) {
            val store = LocalStore(context)
            val wm = WorkManager.getInstance(context)
            if (!store.isWeeklyDigestEnabled()) {
                wm.cancelUniqueWork(WORK_WEEKLY_DIGEST)
                return
            }
            val weekday = store.getDigestWeekday()
            val hour = store.getDigestHour()
            val delay = DigestWindows.msUntilNextWeekdayHour(
                System.currentTimeMillis(), weekday, hour
            )
            val req = PeriodicWorkRequestBuilder<DigestWorker>(7, TimeUnit.DAYS)
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(DigestWorker.KEY_PERIOD to DigestPeriod.WEEK.id))
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            wm.enqueueUniquePeriodicWork(
                WORK_WEEKLY_DIGEST,
                ExistingPeriodicWorkPolicy.UPDATE,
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
