package com.wesal.chat

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * The scheduled summary («ملخص اللي فاتك امبارح»).
 *
 * It runs on its own — independent from the unread poller, which is
 * network-constrained and only cares about new messages. The summary is
 * pure local work: it reads the cache the phone already has, so it needs
 * no connection at all.
 *
 * The same worker serves every period: the daily one and the weekly one
 * differ only in the period they cover, which travels in the work's
 * input data.
 *
 * Duplicate suppression lives in [DigestEngine.buildAndStore]: the key of
 * the last summary is remembered per period, so a second run on the same
 * day (or the same week) produces nothing and sends nothing.
 */
class DigestWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val store = LocalStore(applicationContext)
            val period = DigestPeriod.fromId(inputData.getString(KEY_PERIOD))
            val enabled = when (period) {
                DigestPeriod.DAY -> store.isDailyDigestEnabled()
                DigestPeriod.WEEK -> store.isWeeklyDigestEnabled()
                DigestPeriod.MONTH -> false
            }
            if (!enabled) return Result.success()

            val digest = DigestEngine.buildAndStore(applicationContext, period)
            if (digest != null && !digest.isEmpty) {
                NotificationHelper.notifyDailyDigest(applicationContext, digest)
            }
            Result.success()
        } catch (_: Throwable) {
            // A summary that cannot be built must never become a retry
            // storm — the next run will try again.
            Result.retry()
        }
    }

    companion object {
        /** The input key that tells the worker which period to summarize. */
        const val KEY_PERIOD = "digest_period"
    }
}
