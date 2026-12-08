package com.wesal.chat

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.security.SecureRandom

/**
 * Wires Wesal's instant-delivery signal to the rooms on this device.
 *
 * How it works:
 *  1. Every room this device belongs to gets a random 128-bit token, kept
 *     only on this device (LocalStore) and on the server row of this
 *     member.
 *  2. The token is registered with the server (`wesal_set_notify_token`).
 *  3. The app subscribes to the Realtime topic `nt:<token>` for each room.
 *  4. When a message arrives in one of those rooms, the server broadcasts
 *     a content-free ping on that topic, and the app syncs that room
 *     immediately instead of waiting for the next poll.
 *
 * The same topic also carries the instant typing signal: a content-free
 * event that says "the partner started (or stopped) typing", so the
 * indicator shows up in well under a second instead of on the next poll.
 *
 * The ping carries no message content — the encrypted message still comes
 * through the normal sync — and the token is never exposed to anybody else,
 * so the push layer cannot be used to eavesdrop on a conversation.
 */
object InstantDelivery {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val random = SecureRandom()
    private var signal: RealtimeSignal? = null
    private var started = false

    /** Starts the signal and subscribes to every known room. */
    fun start(context: Context) {
        if (started) return
        started = true
        val created = RealtimeSignal(
            onPing = { roomHash -> RealtimeSignal.dispatch(roomHash) },
            onTyping = { event -> RealtimeSignal.dispatchTyping(event) }
        )
        signal = created
        refresh(context)
    }

    /** Stops the signal (app is being torn down). */
    fun stop() {
        signal?.shutdown()
        signal = null
        started = false
    }

    /** True when the push socket is open right now. */
    val isConnected: Boolean get() = signal?.isConnected == true

    /**
     * Makes sure every known room has a registered token and that the
     * signal listens to it. Cheap: the server call only happens when the
     * token is new or the device id changed.
     */
    fun refresh(context: Context) {
        val app = context.applicationContext
        scope.launch {
            val store = LocalStore(app)
            val deviceId = store.getOrCreateDeviceId()
            val topics = HashSet<String>()
            for (room in store.getRooms()) {
                val token = ensureToken(store, room.roomHash, deviceId)
                if (token.isNotBlank()) topics.add("nt:$token")
            }
            signal?.setTopics(topics)
        }
    }

    /**
     * Called when a room was just opened/created: makes sure it is
     * subscribed right away (the room may not be in the list yet).
     */
    fun ensureRoom(context: Context, roomHash: String) {
        val app = context.applicationContext
        scope.launch {
            val store = LocalStore(app)
            val deviceId = store.getOrCreateDeviceId()
            val token = ensureToken(store, roomHash, deviceId)
            if (token.isBlank()) return@launch
            signal?.setTopics(currentTopics(store) + "nt:$token")
        }
    }

    private fun currentTopics(store: LocalStore): Set<String> {
        val out = HashSet<String>()
        for (room in store.getRooms()) {
            val token = store.getNotifyToken(room.roomHash)
            if (token.isNotBlank()) out.add("nt:$token")
        }
        return out
    }

    /**
     * Returns this device's token for the room, creating and registering
     * one if needed.
     */
    private suspend fun ensureToken(store: LocalStore, roomHash: String, deviceId: String): String {
        var token = store.getNotifyToken(roomHash)
        val registeredFor = store.getNotifyTokenDevice()
        val mustRegister = token.isBlank() || registeredFor != deviceId
        if (token.isBlank()) {
            token = randomToken()
            store.setNotifyToken(roomHash, token)
        }
        if (mustRegister) {
            val res = SupabaseApi.setNotifyToken(roomHash, deviceId, token)
            if (res is ApiResult.Success) store.setNotifyTokenDevice(deviceId)
        }
        return token
    }

    /** 128 bits of randomness, hex encoded. */
    fun randomToken(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        val sb = StringBuilder(32)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }
}
