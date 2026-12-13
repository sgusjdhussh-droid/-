package com.wesal.chat

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.security.SecureRandom

/**
 * Wires Wesal's instant-delivery signal to this phone.
 *
 * How it works:
 *  1. The phone gets a random 128-bit token. There are two of them:
 *
 *     * an ACCOUNT token, registered once per PHONE
 *       (`wesal_account_signals`). The phone listens on the single
 *       Realtime topic `nt:<account token>` and the server announces
 *       EVERY room of the account there. This is the one that made the
 *       delivery truly event-driven: the per-room tokens could only
 *       reach a conversation the phone had already discovered, so the
 *       very first message of a brand-new contact still needed a poll.
 *
 *     * a ROOM token per conversation, kept for the conversations that
 *       do not belong to a registered account (the old code-based
 *       rooms) and for older versions of the app that still speak the
 *       old language.
 *
 *  2. When a message lands in one of those rooms, the server broadcasts
 *     a CONTENT-FREE ping on the topic. The app then syncs that room
 *     through the normal encrypted path.
 *  3. The same topic carries the instant typing signal: a content-free
 *     event that says "the partner started (or stopped) typing", so the
 *     indicator shows up in well under a second.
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
            onTyping = { event -> RealtimeSignal.dispatchTyping(event) },
            onRead = { roomHash -> RealtimeSignal.dispatchRead(roomHash) }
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
     * Makes sure the account token and every known room token are
     * registered, and that the signal listens to them.
     *
     * Cheap: the server call only happens when the token is new or the
     * device id changed.
     */
    fun refresh(context: Context) {
        val app = context.applicationContext
        scope.launch {
            val store = LocalStore(app)
            val deviceId = store.getOrCreateDeviceId()
            val topics = HashSet<String>()

            // The account token: one topic for everything.
            val accountTopic = ensureAccountToken(store, deviceId)
            if (accountTopic.isNotBlank()) topics.add("nt:$accountTopic")

            // The room tokens: the conversations that do not belong to a
            // registered account, and the rooms older versions of the app
            // still know about.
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
        val account = store.getAccountNotifyToken()
        if (account.isNotBlank()) out.add("nt:$account")
        for (room in store.getRooms()) {
            val token = store.getNotifyToken(room.roomHash)
            if (token.isNotBlank()) out.add("nt:$token")
        }
        return out
    }

    /**
     * The account signal token of THIS phone.
     *
     * It only exists for a registered account (a phone number): the
     * server stores one row per phone, so every room of that account —
     * including one the phone has not discovered yet — can announce
     * itself on the phone's own topic.
     *
     * The registration carries the account secret, so knowing an account
     * id is not enough to listen to somebody else's conversations, and
     * it carries the install id, so a second phone of the same account
     * registers its own token instead of overwriting this one.
     */
    private suspend fun ensureAccountToken(store: LocalStore, deviceId: String): String {
        if (!store.isPhoneRegistered()) return ""
        var token = store.getAccountNotifyToken()
        if (token.isBlank()) {
            token = randomToken()
            store.setAccountNotifyToken(token)
        }
        val installId = store.getInstallId()
        val registeredFor = store.getAccountNotifyTokenDevice()
        if (registeredFor != installId) {
            val res = SupabaseApi.setAccountSignal(
                accountId = deviceId,
                installId = installId,
                token = token,
                authTokenHash = store.getAuthTokenHash()
            )
            if (res is ApiResult.Success) {
                store.setAccountNotifyTokenDevice(installId)
            } else {
                // The server did not take it (the account may not exist
                // yet, or the secret did not match): do not mark it as
                // registered, so the next refresh tries again.
                return ""
            }
        }
        return token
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
