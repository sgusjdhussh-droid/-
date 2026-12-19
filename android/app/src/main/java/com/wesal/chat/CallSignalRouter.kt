package com.wesal.chat

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/**
 * The incoming call, even when the app is not on the screen.
 *
 * THE PROBLEM: the call signals ride the normal encrypted messages,
 * and the only place that used to read them was the chat screen. So a
 * call only rang when that ONE conversation happened to be open — and
 * the person on the other end heard the ringtone forever with nobody
 * to pick up.
 *
 * THE FIX: the delivery layer (the part that runs while the app is in
 * the background) now recognises a call offer and rings the phone for
 * real: the ringtone starts, the call screen opens over everything
 * (even over the lock screen), and the accept button answers.
 *
 * Answering needs a way back to the other side, and that way must not
 * depend on a chat screen being open — so the transport is built here,
 * from the room key the delivery layer already has.
 */
object CallSignalRouter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The call ids that already rang here (a re-delivery must not ring twice). */
    private val handled = HashSet<String>()

    /** The transport this router installed (null = nothing installed yet). */
    private var routerTransport: ((String, String, Boolean) -> Unit)? = null

    /** True once the end-of-call hook is in place. */
    private var endHookInstalled = false

    /**
     * Handles one call signal that arrived while the app was away.
     *
     * @param roomSecret the room's ECDH secret — the key the signals are sealed with.
     * @return true when the signal was a call offer that rang the phone.
     */
    fun route(
        context: Context,
        store: LocalStore,
        roomHash: String,
        peerName: String,
        callJson: String,
        roomSecret: String
    ): Boolean {
        val call = try {
            JSONObject(callJson)
        } catch (_: Throwable) {
            return false
        }
        val type = call.optString("type", "")
        val callId = call.optString("id", "")
        if (type.isBlank() || callId.isBlank()) return false

        // The offer is only alive for half a minute: after that it is
        // an old echo, not a call.
        if (type == "offer" && !CallSignalLogic.isLiveOffer(callJson)) return false

        // One signal, one ring. The KEY carries the type: the offer,
        // the answer and the end share the same call id.
        val key = CallSignalLogic.signalKey(callJson)
        if (key.isBlank()) return false
        synchronized(handled) {
            if (!handled.add(key)) return false
            if (handled.size > 200) handled.clear()
        }

        installTransport(context, store)

        val consumed = try {
            CallManager.onSignal(roomHash, peerName, callJson)
        } catch (_: Throwable) {
            false
        }

        if (type != "offer") {
            // "answer", "end", "decline", "busy" — the other side is
            // talking; the state machine has to hear it.
            if (consumed) logCall(context, store, roomHash, callId, CallSignalLogic.logReasonFor(type), isCaller = false)
            return false
        }

        if (!consumed || CallManager.state != CallManager.State.INCOMING) return false

        store.setCallRole(roomHash, CallManager.callId, isCaller = false)
        // The phone rings NOW: the call screen starts the sound too, but
        // it may take a moment to appear, and a call that is silent for
        // two seconds reads as "nobody is there".
        CallSoundHelper.startIncoming(context)
        try {
            context.startActivity(
                Intent(context, CallActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                    addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                }
            )
        } catch (_: Throwable) {
        }
        return true
    }

    /**
     * The way back to the other side, without a chat screen.
     *
     * The signal is encrypted with the room key and sent the same way
     * every other message goes — the caller cannot tell the difference.
     */
    private fun installTransport(context: Context, store: LocalStore) {
        // The transport of an open chat is better (it knows the room
        // key and the local echo), so it is never replaced — the chat
        // keeps the router's one as a fallback for the other rooms.
        if (routerTransport == null) {
            routerTransport = { targetRoom, callJson, isPing ->
                scope.launch {
                    try {
                        val room = store.getRoom(targetRoom) ?: return@launch
                        val secret = room.normalizedSecret
                        if (secret.isBlank()) return@launch
                        val key = CryptoManager.deriveAesKey(secret, targetRoom)
                        val deviceId = store.getOrCreateDeviceId()
                        val msg = ChatMessage(
                            id = 0L,
                            rev = 0L,
                            clientMsgId = UUID.randomUUID().toString(),
                            senderDeviceId = deviceId,
                            msgType = if (isPing) "call_ping" else "call_signal",
                            callJson = callJson,
                            createdAtMs = System.currentTimeMillis(),
                            sendState = SendState.SENDING
                        )
                        val encrypted = CryptoManager.encryptString(msg.toPayloadJson(), key)
                        SupabaseApi.sendMessage(
                            roomHash = targetRoom,
                            deviceId = deviceId,
                            clientMsgId = msg.clientMsgId,
                            msgType = msg.msgType,
                            payloadEnc = encrypted,
                            phoneHash = store.getMyPhoneHash(),
                            authTokenHash = store.getAuthTokenHash()
                        )
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        if (CallManager.transport == null || CallManager.transport === routerTransport) {
            CallManager.transport = routerTransport
        }
        // The call-log line has to be written even when the call ended
        // with the app in the background (nobody is in a chat to do it).
        // The hook is installed once, and it covers every room.
        if (!endHookInstalled) {
            endHookInstalled = true
            val previousEnded = CallManager.onCallEnded
            CallManager.onCallEnded = { reason, endedCallId, wasCaller, endedRoom, durationMs ->
                logCall(context, store, endedRoom, endedCallId, reason, wasCaller, durationMs)
                previousEnded?.invoke(reason, endedCallId, wasCaller, endedRoom, durationMs)
            }
        }
    }

    /**
     * The local call-log line — the same one the chat screen writes, so
     * both sides end up with matching history.
     */
    private fun logCall(
        context: Context,
        store: LocalStore,
        roomHash: String,
        callId: String,
        reason: String,
        isCaller: Boolean,
        durationMs: Long = 0L
    ) {
        try {
            val key = "calllog_${callId}_" + if (isCaller) "out" else "in"
            val cached = store.loadCachedMessages(roomHash)
            if (cached.any { it.clientMsgId == key }) return
            val text = CallManager.deriveLogText(isCaller, reason, durationMs)
            val msg = ChatMessage(
                id = 0L,
                rev = 0L,
                clientMsgId = key,
                senderDeviceId = store.getOrCreateDeviceId(),
                msgType = "text",
                text = text,
                systemEvent = "call_log",
                createdAtMs = System.currentTimeMillis(),
                sendState = SendState.SENT
            )
            store.saveCachedMessages(roomHash, cached + msg)
        } catch (_: Throwable) {
        }
    }

}
