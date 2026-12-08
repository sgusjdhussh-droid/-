package com.wesal.chat

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * The scheduled daily summary («ملخص اللي فاتك امبارح»).
 *
 * It runs on its own — independent from the unread poller, which is
 * network-constrained and only cares about new messages. The summary is
 * pure local work: it reads the cache the phone already has, so it needs
 * no connection at all.
 *
 * Duplicate suppression lives in [DigestEngine.buildAndStore]: the day
 * key of the last summary is remembered, so a second run on the same day
 * produces nothing and sends nothing.
 */
class DigestWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val store = LocalStore(applicationContext)
            if (!store.isDailyDigestEnabled()) return Result.success()

            val digest = DigestEngine.buildAndStore(applicationContext)
            if (digest != null && !digest.isEmpty) {
                NotificationHelper.notifyDailyDigest(applicationContext, digest)
            }
            Result.success()
        } catch (_: Throwable) {
            // A summary that cannot be built must never become a retry
            // storm — tomorrow's run will try again.
            Result.retry()
        }
    }
}
