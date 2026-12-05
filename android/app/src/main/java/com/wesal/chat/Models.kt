package com.wesal.chat

import org.json.JSONObject

data class SavedRoom(
    val roomHash: String,
    val displayCode: String,
    val pin: String = "",
    val normalizedSecret: String,
    val customLabel: String = "",
    val partnerName: String = "",
    val lastPreview: String = "",
    val lastMessageAt: Long = 0L,
    val lastMessageId: Long = 0L,
    val lastReadId: Long = 0L,
    val lastNotifiedId: Long = 0L,
    val unreadCount: Int = 0,
    val partnerOnline: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun isAutoPaired(): Boolean = normalizedSecret.startsWith(CryptoManager.ECDH_PREFIX)

    fun effectiveTitle(): String = when {
        partnerName.isNotBlank() -> partnerName
        customLabel.isNotBlank() -> customLabel
        else -> "محادثة خاصة"
    }

    fun avatarLetter(): String {
        val title = effectiveTitle().trim()
        return title.firstOrNull()?.uppercase() ?: "و"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("roomHash", roomHash)
        put("displayCode", displayCode)
        put("pin", pin)
        put("normalizedSecret", normalizedSecret)
        put("customLabel", customLabel)
        put("partnerName", partnerName)
        put("lastPreview", lastPreview)
        put("lastMessageAt", lastMessageAt)
        put("lastMessageId", lastMessageId)
        put("lastReadId", lastReadId)
        put("lastNotifiedId", lastNotifiedId)
        put("unreadCount", unreadCount)
        put("partnerOnline", partnerOnline)
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(o: JSONObject): SavedRoom = SavedRoom(
            roomHash = o.getString("roomHash"),
            displayCode = o.optString("displayCode", ""),
            pin = o.optString("pin", ""),
            normalizedSecret = o.getString("normalizedSecret"),
            customLabel = o.optString("customLabel", ""),
            partnerName = o.optString("partnerName", ""),
            lastPreview = o.optString("lastPreview", ""),
            lastMessageAt = o.optLong("lastMessageAt", 0L),
            lastMessageId = o.optLong("lastMessageId", 0L),
            lastReadId = o.optLong("lastReadId", 0L),
            lastNotifiedId = o.optLong("lastNotifiedId", 0L),
            unreadCount = o.optInt("unreadCount", 0),
            partnerOnline = o.optBoolean("partnerOnline", false),
            createdAt = o.optLong("createdAt", System.currentTimeMillis())
        )
    }
}

data class ReplyRef(
    val msgId: Long,
    val senderName: String,
    val preview: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", msgId)
        put("s", senderName)
        put("p", preview)
    }

    companion object {
        fun fromJson(o: JSONObject?): ReplyRef? {
            if (o == null) return null
            val id = o.optLong("id", 0L)
            val s = o.optString("s", "")
            val p = o.optString("p", "")
            if (p.isEmpty()) return null
            return ReplyRef(id, s, p)
        }
    }
}

enum class SendState {
    SENDING, SENT, FAILED
}

data class ChatMessage(
    val id: Long,
    val rev: Long,
    val clientMsgId: String,
    val senderDeviceId: String,
    val msgType: String, // "text" | "image" | "voice"
    val text: String = "",
    val mediaBase64: String = "",
    val mediaMime: String = "",
    val durationSec: Int = 0,
    val reply: ReplyRef? = null,
    val reactions: Map<String, String> = emptyMap(),
    val isDeleted: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
    val sendState: SendState = SendState.SENT,
    val decryptFailed: Boolean = false
) {
    fun summaryPreview(): String = when {
        isDeleted -> "🚫 رسالة محذوفة"
        decryptFailed -> "🔒 رسالة مشفّرة"
        msgType == "image" -> if (text.isNotBlank()) "📷 $text" else "📷 صورة"
        msgType == "voice" -> "🎤 رسالة صوتية (${TimeFormatter.formatDuration(durationSec)})"
        else -> text
    }

    fun toPayloadJson(): String = JSONObject().apply {
        put("k", msgType)
        if (text.isNotEmpty()) put("t", text)
        if (mediaBase64.isNotEmpty()) put("m", mediaBase64)
        if (mediaMime.isNotEmpty()) put("mm", mediaMime)
        if (durationSec > 0) put("d", durationSec)
        if (reply != null) put("r", reply.toJson())
    }.toString()

    fun toCacheJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("rev", rev)
        put("clientMsgId", clientMsgId)
        put("senderDeviceId", senderDeviceId)
        put("msgType", msgType)
        put("text", text)
        put("mediaBase64", mediaBase64)
        put("mediaMime", mediaMime)
        put("durationSec", durationSec)
        if (reply != null) put("reply", reply.toJson())
        val rxObj = JSONObject()
        reactions.forEach { (k, v) -> rxObj.put(k, v) }
        put("reactions", rxObj)
        put("isDeleted", isDeleted)
        put("createdAtMs", createdAtMs)
        put("sendState", sendState.name)
        put("decryptFailed", decryptFailed)
    }

    companion object {
        fun fromCacheJson(o: JSONObject): ChatMessage {
            val rxMap = mutableMapOf<String, String>()
            o.optJSONObject("reactions")?.let { rx ->
                val it = rx.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    rxMap[k] = rx.optString(k, "")
                }
            }
            val state = try {
                SendState.valueOf(o.optString("sendState", SendState.SENT.name))
            } catch (_: Throwable) {
                SendState.SENT
            }
            return ChatMessage(
                id = o.optLong("id", 0L),
                rev = o.optLong("rev", 0L),
                clientMsgId = o.optString("clientMsgId", ""),
                senderDeviceId = o.optString("senderDeviceId", ""),
                msgType = o.optString("msgType", "text"),
                text = o.optString("text", ""),
                mediaBase64 = o.optString("mediaBase64", ""),
                mediaMime = o.optString("mediaMime", ""),
                durationSec = o.optInt("durationSec", 0),
                reply = ReplyRef.fromJson(o.optJSONObject("reply")),
                reactions = rxMap,
                isDeleted = o.optBoolean("isDeleted", false),
                createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis()),
                sendState = state,
                decryptFailed = o.optBoolean("decryptFailed", false)
            )
        }
    }
}

data class PartnerStatus(
    val deviceId: String,
    val displayNameEnc: String,
    val lastSeenMs: Long,
    val isOnline: Boolean,
    val isTyping: Boolean,
    val lastReadMsgId: Long
)

data class RemoteRawMessage(
    val id: Long,
    val rev: Long,
    val clientMsgId: String,
    val senderDeviceId: String,
    val msgType: String,
    val payloadEnc: String,
    val reactions: Map<String, String>,
    val isDeleted: Boolean,
    val createdAtMs: Long
)

data class SyncResult(
    val memberCount: Int,
    val clearedBeforeId: Long,
    val partner: PartnerStatus?,
    val messages: List<RemoteRawMessage>,
    val maxRev: Long,
    val serverNowMs: Long
)

data class JoinResult(
    val role: Int,
    val roomLabelEnc: String?,
    val partner: PartnerStatus?
)

data class UnreadRoomResult(
    val roomHash: String,
    val isMember: Boolean,
    val unreadCount: Int,
    val latestMsgId: Long,
    val latestSenderId: String,
    val latestMsgType: String,
    val latestPayloadEnc: String,
    val latestDeleted: Boolean,
    val latestCreatedAtMs: Long,
    val partnerNameEnc: String?,
    val partnerOnline: Boolean
)

data class NearbyHost(
    val pairId: String,
    val hostName: String
)

data class PairHeartbeatResult(
    val mode: String, // "waiting" | "knocking" | "incoming_knock" | "approved_guest" | "approved_host" | "rejected"
    val pairId: String = "",
    val pinCode: String = "",
    val hostName: String = "",
    val hostPubSpki: String = "",
    val guestDeviceId: String = "",
    val guestName: String = "",
    val guestPubSpki: String = "",
    val roomHash: String = "",
    val nearbyHosts: List<NearbyHost> = emptyList()
)

sealed class ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>()
    data class Error(val code: String, val message: String) : ApiResult<Nothing>()
}
