package com.wesal.chat

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatDelegate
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
        // The net under every screen: a crash must not take the app
        // down silently.
        CrashGuard.install(this)
        // The freeze hunter: if the main thread ever wedges (the
        // «isn't responding» dialog), its exact stack is written down
        // and shown in فحص الجهاز.
        AnrWatchdog.install(this)
        NotificationHelper.ensureChannels(this)
        // The push channel goes first: when it is there, the last-resort
        // sweep is not needed at all.
        PushManager.start(this)
        scheduleDeliveryFallback(this)
        scheduleDailyDigest(this)
        scheduleWeeklyDigest(this)
        // Instant delivery: the signal that tells us "there is something
        // new" long before anything else would notice. It is the ONLY
        // thing that keeps the app awake — there is no permanent service
        // and no polling loop any more.
        InstantDelivery.start(this)
        // The always-open ear. The screens listen too, but they only
        // exist while they are on top of the user — this one lives as
        // long as the process does, so a message that arrives while the
        // app is in the background is still delivered (and still shows
        // its notification).
        RealtimeSignal.addListener { roomHash ->
            DeliveryCoordinator.request(this, roomHash)
        }
        if (store.isAppLockEnabled()) appLocked = true
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                currentActivity = activity
                AnrWatchdog.noteActivity(activity)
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
                    currentActivity = null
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

        /** The unique name of the last-resort background sweep. */
        const val WORK_FALLBACK = "wesal_periodic_sync"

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

        /**
         * The screen on top right now.
         *
         * The crash guard needs it: a crash that happens on a click
         * leaves the screen alive, so the user can be told what went
         * wrong instead of watching the app die.
         */
        @Volatile
        var currentActivity: Activity? = null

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

        /**
         * The last-resort sweep.
         *
         * It exists for one reason only: to catch a message that arrived
         * while the phone was off AND the push channel was not available
         * (an app without a Firebase project). Every thirty minutes, not
         * every ten seconds — and not at all when the push channel works.
         */
        fun scheduleDeliveryFallback(context: Context) {
            val wm = WorkManager.getInstance(context)
            if (PushManager.isAvailable(context)) {
                // The push wakes the phone the moment something happens:
                // a fallback sweep would be pure waste.
                wm.cancelUniqueWork(WORK_FALLBACK)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<SyncWorker>(
                AppConfig.BACKGROUND_FALLBACK_MINUTES,
                TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()
            wm.enqueueUniquePeriodicWork(
                WORK_FALLBACK,
                ExistingPeriodicWorkPolicy.UPDATE,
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

        /**
         * Makes sure the phone is listening for the "something moved"
         * event.
         *
         * There is no service to start and nothing to stop: the signal
         * lives in the app itself and only listens. The user asked for
         * the app to stay asleep, so the only thing this does is make
         * sure the ear is open.
         */
        fun refreshDelivery(context: Context) {
            InstantDelivery.refresh(context)
        }
    }
}
