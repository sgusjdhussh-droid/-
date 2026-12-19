package com.wesal.chat

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Sends a quick reply typed inside the system notification (RemoteInput)
 * through the exact same encrypted path as the chat screen — the app never
 * has to be opened.
 */
class NotificationReplyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_REPLY) return
        val text = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(KEY_REPLY_TEXT)?.toString()?.trim().orEmpty()
        val roomHash = intent.getStringExtra(EXTRA_ROOM_HASH).orEmpty()
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, 0)
        if (text.isBlank() || roomHash.isBlank()) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val store = LocalStore(context)
                val room = store.getRoom(roomHash)
                if (room == null) {
                    postResult(context, notifId, "تعذر إيجاد المحادثة")
                    return@launch
                }
                val deviceId = store.getOrCreateDeviceId()
                val clientMsgId = UUID.randomUUID().toString()
                val msg = ChatMessage(
                    id = 0L,
                    rev = 0L,
                    clientMsgId = clientMsgId,
                    senderDeviceId = deviceId,
                    msgType = "text",
                    text = text,
                    createdAtMs = System.currentTimeMillis(),
                    sendState = SendState.SENDING
                )
                val key = CryptoManager.deriveAesKey(room.normalizedSecret, room.roomHash)
                val encrypted = CryptoManager.encryptString(msg.toPayloadJson(), key)
                if (encrypted == null) {
                    postResult(context, notifId, "تعذر تشفير الرد")
                    return@launch
                }
                when (val res = SupabaseApi.sendMessage(
                    room.roomHash, deviceId, clientMsgId, "text", encrypted,
                    phoneHash = store.getMyPhoneHash(), authTokenHash = store.getAuthTokenHash()
                )) {
                    is ApiResult.Success -> {
                        val saved = res.data
                        // keep the local chat cache + room preview in sync
                        val cached = store.loadCachedMessages(room.roomHash).toMutableList()
                        cached.add(
                            msg.copy(
                                id = saved.id, rev = saved.rev,
                                createdAtMs = saved.createdAtMs, sendState = SendState.SENT
                            )
                        )
                        store.saveCachedMessages(room.roomHash, cached)
                        store.updateRoom(room.roomHash) { r ->
                            r.copy(
                                // A locked chat keeps its placeholder: the
                                // content never lands in the recents.
                                lastPreview = if (store.isChatLocked(room.roomHash))
                                    store.lockedChatPreview() else msg.summaryPreview(),
                                lastMessageAt = saved.createdAtMs,
                                lastMessageId = maxOf(r.lastMessageId, saved.id),
                                unreadCount = 0
                            )
                        }
                        postResult(context, notifId, "تم إرسال ردك ✓")
                    }
                    is ApiResult.Error -> postResult(context, notifId, "تعذر إرسال الرد — افتح التطبيق وحاول تاني")
                }
            } catch (_: Throwable) {
                postResult(context, notifId, "تعذر إرسال الرد — افتح التطبيق وحاول تاني")
            } finally {
                pending.finish()
            }
        }
    }

    private fun postResult(context: Context, notifId: Int, text: String) {
        if (notifId == 0) return
        try {
            val notif: Notification = NotificationCompat.Builder(context, NotificationHelper.CHANNEL_MESSAGES)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(androidx.core.content.ContextCompat.getColor(context, R.color.brand_primary))
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(notifId, notif)
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val ACTION_REPLY = "com.wesal.chat.ACTION_NOTIFICATION_REPLY"
        const val EXTRA_ROOM_HASH = "extra_reply_room_hash"
        const val EXTRA_NOTIF_ID = "extra_reply_notif_id"
        const val KEY_REPLY_TEXT = "key_reply_text"
    }
}
