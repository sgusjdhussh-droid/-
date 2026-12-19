package com.wesal.chat

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The instant typing indicator.
 *
 * Until v1.111 "the partner is typing" was only ever a by-product of the
 * polling loop: the app wrote `typing_until` inside `wesal_sync` and the
 * other device read it back on its next poll — 1.8 s while the chat is
 * open, up to 8 s otherwise. The indicator therefore lagged behind the
 * keyboard by seconds, which is exactly when the user is looking at it.
 *
 * From v1.111 the signal is an event:
 *
 *   1. the device that is typing calls `wesal_set_typing`,
 *   2. the server writes the state (so the old polling path still
 *      works), stamps it with a per-room sequence number and broadcasts
 *      a CONTENT-FREE event on the other member's private topic,
 *   3. the other device applies the event, drops it when it is not newer
 *      than the last one it saw, and holds it for five seconds.
 *
 * Nothing about the conversation travels with the event: it carries the
 * room hash (the subscriber is a member of it), a boolean, the sequence
 * number and the expiry — no message, no text, no key, no name.
 *
 * The two halves live here:
 *
 *   * [TypingTracker] — the receiving half (ordering, duplicate
 *     rejection, expiry). Pure Kotlin, so CI can exercise it.
 *   * [TypingSignal] — the sending half (the RPC, the keep-alive, the
 *     privacy switch).
 */

/** One typing event, exactly as it came off the wire. */
data class TypingEvent(
    val roomHash: String,
    val typing: Boolean,
    /** The per-room ordering number — only ever grows. */
    val seq: Long,
    /** When the state runs out on the server (0 when unknown). */
    val expiresAtMs: Long,
    /** The server clock at the moment the event was made (0 when unknown). */
    val serverNowMs: Long
)

/**
 * The receiving half of the instant typing indicator.
 *
 * Realtime may deliver the same frame twice, or two frames out of order.
 * The server stamps every event with a per-room sequence number that only
 * grows, so the client simply drops anything that is not newer than the
 * last one it applied — that is the whole of the "stale / duplicate"
 * rule, and it needs no clock at all.
 *
 * The state expires by itself: the server holds a typing state for five
 * seconds, so the client holds it for the same window and drops it
 * afterwards. A lost "stopped typing" event therefore cannot leave a
 * ghost indicator on the screen.
 *
 * The class is deliberately free of Android APIs so the exact same code
 * can be exercised by a JVM test in CI.
 */
class TypingTracker(private val ttlMs: Long = TypingSignal.TTL_MS) {

    private val lock = Any()
    private val lastSeq = HashMap<String, Long>()
    private val expiresAt = HashMap<String, Long>()

    /**
     * Applies an event.
     *
     * Returns true when the event was fresh enough to change the state,
     * and false when it was a duplicate or an older event that arrived
     * late — in that case nothing at all changes.
     */
    fun apply(event: TypingEvent, nowMs: Long = System.currentTimeMillis()): Boolean {
        synchronized(lock) {
            val previous = lastSeq[event.roomHash] ?: 0L
            if (event.seq <= previous) return false
            lastSeq[event.roomHash] = event.seq
            expiresAt[event.roomHash] = if (event.typing) nowMs + ttlMs else 0L
            return true
        }
    }

    /** True while the partner is typing (and the state has not expired). */
    fun isTyping(roomHash: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        synchronized(lock) { (expiresAt[roomHash] ?: 0L) > nowMs }

    /** When the current typing state runs out (0 when there is none). */
    fun expiresAtMs(roomHash: String): Long =
        synchronized(lock) { expiresAt[roomHash] ?: 0L }

    /**
     * Forgets the typing state of a room — but keeps the ordering
     * watermark, so an old event that arrives late is still rejected.
     */
    fun clearTyping(roomHash: String) {
        synchronized(lock) { expiresAt[roomHash] = 0L }
    }
}

/**
 * The sending half of the instant typing indicator.
 *
 * The device that is typing tells the server the moment the state
 * changes (not on the next poll), and keeps telling it while the user
 * keeps typing: the server holds a typing state for five seconds, so a
 * refresh every 2.5 s is enough to keep it alive — and the moment the
 * user stops, the "stopped" write lands right away.
 *
 * Two rules the sender never breaks:
 *
 *   * **Privacy** — the "hide typing" switch wins. While it is on, this
 *     device never announces that it is typing, and if it was announcing
 *     before, the switch clears the state on the server as well.
 *   * **Order** — the writes of one room are serialised, so the server
 *     never sees a stale "I am typing" after a "I stopped typing".
 */
object TypingSignal {

    /** How long a typing state stays alive without a refresh. */
    const val TTL_MS = 5_000L

    /** How often an active typing state is refreshed (must stay under the TTL). */
    const val KEEPALIVE_MS = 2_500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val rooms = HashMap<String, RoomState>()

    /** The per-room state of the sender. */
    private class RoomState(val hash: String) {
        /** Serialises the writes of this room, so their order is kept. */
        val mutex = Mutex()
        /** What the user is doing right now (the truth we announce). */
        @Volatile var desired = false
        /** True when the server currently believes we are typing. */
        @Volatile var announced = false
    }

    /**
     * Announces — or withdraws — that this device is typing in a room.
     *
     * Fire and forget: a failure is not worth a dialog, the next
     * keep-alive tries again and the polling path still carries the
     * truth on the server.
     */
    fun setTyping(context: Context, roomHash: String, isTyping: Boolean) {
        val app = context.applicationContext
        val state = roomState(roomHash)
        state.desired = isTyping
        if (!isTyping) {
            // The write goes through the same lock as the keep-alive, so
            // it can never be overtaken by a stale "I am typing".
            scope.launch {
                state.mutex.withLock {
                    push(app, state, false)
                }
            }
            return
        }
        // The user types in one chat at a time: any other room that
        // still holds a typing state must let it go, or the partner
        // would keep seeing "typing" in a chat nobody is writing in.
        stopOtherRooms(app, roomHash)
        scope.launch {
            while (isActive) {
                // The "do I still want to type?" question is asked
                // INSIDE the lock, so a "stopped typing" that is already
                // on its way can never be overtaken by a late
                // "I am typing".
                val finished = state.mutex.withLock {
                    if (!state.desired) {
                        true
                    } else {
                        val store = LocalStore(app)
                        if (store.isHideTyping()) {
                            // The user asked us not to show "typing":
                            // make sure the server holds no typing
                            // state for this room, and stay quiet from
                            // now on.
                            if (state.announced) push(app, state, false)
                        } else {
                            push(app, state, true)
                        }
                        false
                    }
                }
                if (finished) break
                delay(KEEPALIVE_MS)
            }
        }
    }

    /** Releases the typing state of every room except the given one. */
    private fun stopOtherRooms(app: Context, exceptHash: String) {
        val others = synchronized(lock) {
            rooms.values.filter { it.hash != exceptHash && it.desired }
        }
        for (other in others) {
            other.desired = false
            scope.launch {
                other.mutex.withLock {
                    push(app, other, false)
                }
            }
        }
    }

    /**
     * Withdraws the typing state of a room — used when the chat is left
     * or the app goes to the background.
     */
    fun clear(context: Context, roomHash: String) = setTyping(context, roomHash, false)

    private fun roomState(roomHash: String): RoomState = synchronized(lock) {
        rooms.getOrPut(roomHash) { RoomState(roomHash) }
    }

    /** One write to the server. Returns true when it landed. */
    private suspend fun push(app: Context, state: RoomState, typing: Boolean): Boolean {
        val store = LocalStore(app)
        val deviceId = store.getOrCreateDeviceId()
        val res = SupabaseApi.setTyping(state.hash, deviceId, typing)
        val ok = res is ApiResult.Success
        if (ok) state.announced = typing
        return ok
    }
}
