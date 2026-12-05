package com.wesal.chat

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        return try {
            val store = LocalStore(applicationContext)
            NotificationHelper.pollUnreadAndNotify(applicationContext, store)
            Result.success()
        } catch (_: Throwable) {
            Result.retry()
        }
    }
}
