package com.wesal.chat

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

object NotificationHelper {

    const val CHANNEL_MESSAGES = "wesal_messages_v1"
    const val CHANNEL_BG_SERVICE = "wesal_live_service_v1"
    const val SERVICE_NOTIF_ID = 9001

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val msgChannel = NotificationChannel(
            CHANNEL_MESSAGES,
            "رسائل وصال",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "إشعارات الرسائل الجديدة الواردة"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 90, 180)
            val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            setSound(
                sound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }
        nm.createNotificationChannel(msgChannel)

        val bgChannel = NotificationChannel(
            CHANNEL_BG_SERVICE,
            "الاستقبال الفوري في الخلفية",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "يحافظ على استقبال الرسائل فوراً عندما يكون التطبيق مغلقاً"
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        nm.createNotificationChannel(bgChannel)
    }

    fun buildForegroundNotification(context: Context): Notification {
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            context,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(context, LiveSyncService::class.java).apply {
            action = LiveSyncService.ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            context,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_BG_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("وصال جاهز لاستقبال الرسائل 🔒")
            .setContentText("اضغط لفتح المحادثات")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPi)
            .addAction(0, "إيقاف", stopPi)
            .build()
    }

    fun notifyNewMessage(
        context: Context,
        room: SavedRoom,
        senderTitle: String,
        bodyPreview: String,
        unreadCount: Int
    ) {
        if (WesalApp.activeRoomHash == room.roomHash) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        ensureChannels(context)

        val intent = Intent(context, ChatActivity::class.java).apply {
            putExtra(ChatActivity.EXTRA_ROOM_HASH, room.roomHash)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val notifId = (room.roomHash.hashCode() and 0x00FFFFFF) + 1000
        val pi = PendingIntent.getActivity(
            context,
            notifId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val subtitle = if (unreadCount > 1) "$senderTitle ($unreadCount رسائل جديدة)" else senderTitle
        val notif = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.brand_primary))
            .setContentTitle(subtitle)
            .setContentText(bodyPreview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyPreview))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
            .setContentIntent(pi)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(notifId, notif)
        } catch (_: SecurityException) {
        }
    }

    fun cancelRoomNotification(context: Context, roomHash: String) {
        val notifId = (roomHash.hashCode() and 0x00FFFFFF) + 1000
        NotificationManagerCompat.from(context).cancel(notifId)
    }

    /** Shared unread poll + notification dispatcher used by LiveSyncService and SyncWorker. */
    suspend fun pollUnreadAndNotify(context: Context, store: LocalStore) = withContext(Dispatchers.IO) {
        val rooms = store.getRooms()
        if (rooms.isEmpty()) return@withContext
        val deviceId = store.getOrCreateDeviceId()
        val result = SupabaseApi.checkUnread(rooms, deviceId)
        if (result !is ApiResult.Success) return@withContext

        val roomMap = rooms.associateBy { it.roomHash }
        for (info in result.data) {
            val saved = roomMap[info.roomHash] ?: continue
            if (!info.isMember) continue

            val key = CryptoManager.deriveAesKey(saved.normalizedSecret, saved.roomHash)
            val partnerName = info.partnerNameEnc
                ?.let { CryptoManager.decryptString(it, key) }
                ?.takeIf { it.isNotBlank() }
                ?: saved.partnerName

            val preview = when {
                info.latestMsgId <= 0L -> saved.lastPreview
                info.latestDeleted -> "🚫 رسالة محذوفة"
                info.latestMsgType == "image" -> "📷 صورة جديدة"
                info.latestMsgType == "voice" -> "🎤 رسالة صوتية"
                info.latestPayloadEnc.isNotEmpty() -> {
                    val plain = CryptoManager.decryptString(info.latestPayloadEnc, key)
                    if (plain != null) {
                        try {
                            JSONObject(plain).optString("t", plain).ifBlank { "رسالة جديدة" }
                        } catch (_: Throwable) {
                            plain
                        }
                    } else {
                        "رسالة مشفّرة جديدة"
                    }
                }
                else -> saved.lastPreview
            }

            val isFromPartner = info.latestSenderId.isNotEmpty() && info.latestSenderId != deviceId
            val shouldAlert = isFromPartner &&
                info.unreadCount > 0 &&
                !info.latestDeleted &&
                info.latestMsgId > saved.lastNotifiedId &&
                info.latestMsgId > saved.lastReadId &&
                WesalApp.activeRoomHash != saved.roomHash

            store.updateRoom(saved.roomHash) { r ->
                r.copy(
                    partnerName = partnerName,
                    partnerOnline = info.partnerOnline,
                    unreadCount = if (WesalApp.activeRoomHash == r.roomHash) 0 else info.unreadCount,
                    lastPreview = preview,
                    lastMessageId = maxOf(r.lastMessageId, info.latestMsgId),
                    lastMessageAt = maxOf(r.lastMessageAt, info.latestCreatedAtMs),
                    lastNotifiedId = if (shouldAlert) maxOf(r.lastNotifiedId, info.latestMsgId) else r.lastNotifiedId
                )
            }

            if (shouldAlert) {
                val title = partnerName.ifBlank { saved.customLabel.ifBlank { "وصال" } }
                notifyNewMessage(context, saved, title, preview, info.unreadCount)
            }
        }
    }
}
