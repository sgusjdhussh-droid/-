package com.wesal.chat

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The delivery layer — and the reason the app does not poll any more.
 *
 * WHAT USED TO HAPPEN: a permanent foreground service asked the server
 * every 10–30 seconds, the home screen every 8, and a WorkManager job
 * every 15 minutes — all of them asking "did anything change?" The
 * answer was almost always "no", and the phone paid for it in data and
 * in battery, forever.
 *
 * WHAT HAPPENS NOW: the server announces that something moved (a
 * Realtime signal while the app is alive, a push when it is not), and
 * this coordinator wakes up, delivers, and goes back to sleep. The
 * safety nets (a slow sweep now and then) only exist for the rare case
 * where the announcement was lost.
 *
 * THE COALESCING: several events can arrive while one delivery is
 * running — five messages in a row, five pings. They must not become
 * five deliveries, and the last one must not be lost either. The
 * "dirty" flag does exactly that: whoever gets the lock first delivers,
 * and if more events came in meanwhile, exactly one more delivery runs
 * after it. The listing is incremental, so one pass picks up everything
 * that happened in the meantime.
 */
object DeliveryCoordinator {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val dirty = AtomicBoolean(false)

    /** The unique name of the wake-up work. */
    const val WORK_DELIVERY = "wesal_delivery"

    /**
     * Asks for a delivery. Many asks in a row become one.
     *
     * @param roomHash the room that moved, when the caller knows it.
     */
    fun request(context: Context, roomHash: String? = null) {
        dirty.set(true)
        val app = context.applicationContext
        scope.launch {
            runDelivery(app, roomHash)
        }
    }

    /**
     * Delivers right now, waiting for the lock.
     *
     * This is what the worker calls: it must not return before the
     * notification is on screen, otherwise the phone could go back to
     * sleep before the message was delivered.
     */
    suspend fun deliverNow(context: Context, store: LocalStore, roomHash: String? = null) {
        mutex.withLock {
            dirty.set(false)
            NotificationHelper.pollUnreadAndNotify(context, store, roomHash)
            DeliveryHealth.recordSync()
        }
    }

    private suspend fun runDelivery(app: Context, roomHash: String?) {
        mutex.withLock {
            // Somebody else already took the pending event.
            if (!dirty.compareAndSet(true, false)) return
            NotificationHelper.pollUnreadAndNotify(app, LocalStore(app), roomHash)
            DeliveryHealth.recordSync()
        }
    }

    /**
     * Wakes the app from the outside (a push arrived while the phone was
     * asleep). The work is expedited so it runs right away, and it needs
     * a connection — there is nothing to deliver without one.
     */
    fun enqueueWakeUp(context: Context) {
        val request = OneTimeWorkRequestBuilder<DeliveryWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        try {
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_DELIVERY,
                // Appended, never replacing: a delivery that is already
                // running must not be cancelled half-way through.
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request
            )
        } catch (_: Throwable) {
        }
    }
}
