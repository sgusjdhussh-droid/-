package com.wesal.chat

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * The wake-up.
 *
 * It runs once — when a push arrived, or when the last-resort sweep is
 * due — and it stops as soon as the message is on screen. It is not a
 * repeating job: there is no permanent background anything in Wesal
 * any more.
 */
class DeliveryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val store = LocalStore(applicationContext)
            DeliveryCoordinator.deliverNow(applicationContext, store)
            Result.success()
        } catch (_: Throwable) {
            Result.retry()
        }
    }
}
