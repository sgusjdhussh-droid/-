package com.wesal.chat

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * The last-resort sweep.
 *
 * It runs once every thirty minutes — and not at all when the push
 * channel works, because the push already wakes the phone the moment a
 * message lands. Its only job is to catch a message that arrived while
 * the phone was off and the push could not reach it.
 *
 * It is deliberately NOT a repeating foreground anything: it runs, it
 * delivers, it stops.
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            // The push channel is alive: nothing to sweep for.
            if (PushManager.isAvailable(applicationContext)) {
                return Result.success()
            }
            val store = LocalStore(applicationContext)
            DeliveryCoordinator.deliverNow(applicationContext, store)
            Result.success()
        } catch (_: Throwable) {
            Result.retry()
        }
    }
}
