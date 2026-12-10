package com.wesal.chat

import org.json.JSONObject

data class SavedRoom(
    val roomHash: String,
    val displayCode: String,
    val pin: String = "",
    val normalizedSecret: String,
    val customLabel: String = "",
    val partnerName: String = "",
    val partnerPhoneHash: String = "",
    val partnerPhoneDisplay: String = "",
    val partnerAbout: String = "",
    val partnerPubSpki: String = "",
    val isGroup: Boolean = false,
    val groupName: String = "",
    val groupCreatorHash: String = "",
    val groupMemberCount: Int = 0,
    val iBlocked: Boolean = false,
    val blockedMe: Boolean = false,
    val lastPreview: String = "",
    val lastMessageAt: Long = 0L,
    val lastMessageId: Long = 0L,
    val lastReadId: Long = 0L,
    val lastNotifiedId: Long = 0L,
    val unreadCount: Int = 0,
    val partnerOnline: Boolean = false,
    val lastMsgMine: Boolean = false,
    val lastMsgRead: Boolean = false,
    val disappearingHours: Int = 0,
    val pinnedMsgId: Long = 0L,
    val pinnedPreview: String = "",
    val archived: Boolean = false,
    val partnerAvatarVer: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun isAutoPaired(): Boolean = normalizedSecret.startsWith(CryptoManager.ECDH_PREFIX)

    fun isPhoneDm(): Boolean = partnerPhoneHash.isNotBlank()

    fun effectiveTitle(): String = when {
        isGroup && groupName.isNotBlank() -> groupName
        customLabel.isNotBlank() -> customLabel
        partnerName.isNotBlank() -> partnerName
        partnerPhoneDisplay.isNotBlank() -> CryptoManager.formatPhonePretty(partnerPhoneDisplay)
        else -> "محادثة خاصة"
    }

    fun avatarLetter(): String {
        val title = effectiveTitle().trim()
        return title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "و"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("roomHash", roomHash)
        put("displayCode", displayCode)
        put("pin", pin)
        put("normalizedSecret", normalizedSecret)
        put("customLabel", customLabel)
        put("partnerName", partnerName)
        put("partnerPhoneHash", partnerPhoneHash)
        put("partnerPhoneDisplay", partnerPhoneDisplay)
        put("partnerAbout", partnerAbout)
        put("partnerPubSpki", partnerPubSpki)
        put("isGroup", isGroup)
        put("groupName", groupName)
        put("groupCreatorHash", groupCreatorHash)
        put("groupMemberCount", groupMemberCount)
        put("iBlocked", iBlocked)
        put("blockedMe", blockedMe)
        put("lastPreview", lastPreview)
        put("lastMessageAt", lastMessageAt)
        put("lastMessageId", lastMessageId)
        put("lastReadId", lastReadId)
        put("lastNotifiedId", lastNotifiedId)
        put("unreadCount", unreadCount)
        put("partnerOnline", partnerOnline)
        put("lastMsgMine", lastMsgMine)
        put("lastMsgRead", lastMsgRead)
        put("disappearingHours", disappearingHours)
        put("pinnedMsgId", pinnedMsgId)
        put("archived", archived)
        put("partnerAvatarVer", partnerAvatarVer)
        put("pinnedPreview", pinnedPreview)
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
            partnerPhoneHash = o.optString("partnerPhoneHash", ""),
            partnerPhoneDisplay = o.optString("partnerPhoneDisplay", ""),
            partnerAbout = o.optString("partnerAbout", ""),
            partnerPubSpki = o.optString("partnerPubSpki", ""),
            isGroup = o.optBoolean("isGroup", false),
            groupName = o.optString("groupName", ""),
            groupCreatorHash = o.optString("groupCreatorHash", ""),
            groupMemberCount = o.optInt("groupMemberCount", 0),
            iBlocked = o.optBoolean("iBlocked", false),
            blockedMe = o.optBoolean("blockedMe", false),
            lastPreview = o.optString("lastPreview", ""),
            lastMessageAt = o.optLong("lastMessageAt", 0L),
            lastMessageId = o.optLong("lastMessageId", 0L),
            lastReadId = o.optLong("lastReadId", 0L),
            lastNotifiedId = o.optLong("lastNotifiedId", 0L),
            unreadCount = o.optInt("unreadCount", 0),
            partnerOnline = o.optBoolean("partnerOnline", false),
            lastMsgMine = o.optBoolean("lastMsgMine", false),
            lastMsgRead = o.optBoolean("lastMsgRead", false),
            disappearingHours = o.optInt("disappearingHours", 0),
            pinnedMsgId = o.optLong("pinnedMsgId", 0L),
            archived = o.optBoolean("archived", false),
            partnerAvatarVer = o.optLong("partnerAvatarVer", 0L),
            pinnedPreview = o.optString("pinnedPreview", ""),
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
    val msgType: String, // "text" | "image" | "voice" | "file" | "music" | "location"
    val text: String = "",
    val mediaBase64: String = "",
    val mediaMime: String = "",
    val fileName: String = "",
    val filePath: String = "",
    val fileSize: Long = 0L,
    val localFileUri: String = "",
    val isAi: Boolean = false,
    val durationSec: Int = 0,
    val disappearSec: Int = 0,
    val edited: Boolean = false,
    val pollQuestion: String = "",
    val pollOptions: List<String> = emptyList(),
    val pollMulti: Boolean = false,
    val reply: ReplyRef? = null,
    /** «الخيط»: clientMsgId of the thread root; blank = main timeline. */
    val threadRootId: String = "",
    /** Call signalling payload (JSON string of the "call" object); blank
     *  for normal messages. Signals never render as chat messages. */
    val callJson: String = "",
    /** Music track JSON for msgType == "music". */
    val musicJson: String = "",
    val reactions: Map<String, String> = emptyMap(),
    val isDeleted: Boolean = false,
    val forwarded: Boolean = false,
    val systemEvent: String = "",
    // One-time location share (msgType == "location").
    val locLat: Double = 0.0,
    val locLng: Double = 0.0,
    val createdAtMs: Long = System.currentTimeMillis(),
    val sendState: SendState = SendState.SENT,
    val decryptFailed: Boolean = false,
    /** Local only: how far the picture got on its way up (0..100). */
    val sendProgress: Int = 0,
    /**
     * The name of the cached media file of this message (inside the
     * folder of its room).
     *
     * The bytes of a picture are NOT kept in the cache JSON: a chat
     * with a few dozen pictures produced a cache file of hundreds of
     * megabytes, and reading that file in one piece could kill the
     * app — the chat looked like it "reloads from scratch" (or worse)
     * every time it was opened. The bytes live in their own file and
     * are read only when the picture is really shown.
     */
    val mediaFile: String = ""
) {
    fun summaryPreview(): String = when {
        callJson.isNotBlank() -> "📞 مكالمة صوتية"
        msgType == "music" -> MusicTrack.parse(musicJson)?.let { "🎵 ${it.title} — ${it.artist}" } ?: "🎵 أغنية"
        systemEvent == "screenshot" -> "📸 تنبيه: لقطة شاشة من المحادثة"
        isDeleted -> "🚫 رسالة محذوفة"
        decryptFailed -> "🔒 رسالة مشفّرة"
        msgType == "image" -> if (text.isNotBlank()) "📷 $text" else "📷 صورة"
        MediaRules.isVideo(this) -> "🎬 فيديو"
        msgType == "voice" -> "🎤 رسالة صوتية (${TimeFormatter.formatDuration(durationSec)})"
        msgType == "file" -> "📎 ${fileName.ifBlank { "ملف" }}"
        msgType == "location" -> "📍 موقع"
        else -> text
    }

    fun toPayloadJson(): String = JSONObject().apply {
        put("k", msgType)
        if (text.isNotEmpty()) put("t", text)
        if (mediaBase64.isNotEmpty()) put("m", mediaBase64)
        if (mediaMime.isNotEmpty()) put("mm", mediaMime)
        if (fileName.isNotEmpty()) put("fn", fileName)
        if (filePath.isNotEmpty()) put("fp", filePath)
        if (fileSize > 0L) put("fs", fileSize)
        if (isAi) put("ai", 1)
        if (durationSec > 0) put("d", durationSec)
        if (disappearSec > 0) put("x", disappearSec)
        if (edited) put("e", 1)
        if (forwarded) put("fwd", 1)
        if (systemEvent.isNotEmpty()) put("sys", systemEvent)
        if (msgType == "location") {
            put("lat", locLat)
            put("lng", locLng)
        }
        if (pollQuestion.isNotBlank()) {
            put("poll", JSONObject().apply {
                put("q", pollQuestion)
                val arr = org.json.JSONArray()
                for (opt in pollOptions) arr.put(opt)
                put("o", arr)
                if (pollMulti) put("pm", 1)
            })
        }
        if (reply != null) put("r", reply.toJson())
        if (threadRootId.isNotBlank()) put("th", threadRootId)
        if (musicJson.isNotBlank()) {
            try { put("mu", JSONObject(musicJson)) } catch (_: Throwable) {}
        }
        if (callJson.isNotBlank()) {
            try {
                put("call", JSONObject(callJson))
            } catch (_: Throwable) {
            }
        }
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
        put("fileName", fileName)
        put("filePath", filePath)
        put("fileSize", fileSize)
        put("localFileUri", localFileUri)
        put("isAi", isAi)
        put("durationSec", durationSec)
        put("disappearSec", disappearSec)
        put("edited", edited)
        put("pollQuestion", pollQuestion)
        val pollArr = org.json.JSONArray()
        for (opt in pollOptions) pollArr.put(opt)
        put("pollOptions", pollArr)
        put("pollMulti", pollMulti)
        if (reply != null) put("reply", reply.toJson())
        put("threadRootId", threadRootId)
        put("musicJson", musicJson)
        val rxObj = JSONObject()
        reactions.forEach { (k, v) -> rxObj.put(k, v) }
        put("reactions", rxObj)
        put("isDeleted", isDeleted)
        put("forwarded", forwarded)
        put("systemEvent", systemEvent)
        put("locLat", locLat)
        put("locLng", locLng)
        put("createdAtMs", createdAtMs)
        put("sendState", sendState.name)
        put("decryptFailed", decryptFailed)
        if (mediaFile.isNotBlank()) put("mediaFile", mediaFile)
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
                msgType = o.optString("msgType", "text").let {
                    if (it == "sticker") "image" else it
                },
                text = o.optString("text", ""),
                mediaBase64 = o.optString("mediaBase64", ""),
                mediaMime = o.optString("mediaMime", ""),
                fileName = o.optString("fileName", ""),
                filePath = o.optString("filePath", ""),
                fileSize = o.optLong("fileSize", 0L),
                localFileUri = o.optString("localFileUri", ""),
                isAi = o.optBoolean("isAi", false),
                durationSec = o.optInt("durationSec", 0),
                disappearSec = o.optInt("disappearSec", 0),
                edited = o.optBoolean("edited", false),
                pollQuestion = o.optString("pollQuestion", ""),
                pollMulti = o.optBoolean("pollMulti", false),
                pollOptions = buildList {
                    val arr = o.optJSONArray("pollOptions")
                    if (arr != null) for (i in 0 until arr.length()) add(arr.optString(i, ""))
                },
                reply = ReplyRef.fromJson(o.optJSONObject("reply")),
                threadRootId = o.optString("threadRootId", ""),
                musicJson = o.optString("musicJson", ""),
                reactions = rxMap,
                isDeleted = o.optBoolean("isDeleted", false),
                forwarded = o.optBoolean("forwarded", false),
                systemEvent = o.optString("systemEvent", ""),
                locLat = o.optDouble("locLat", 0.0),
                locLng = o.optDouble("locLng", 0.0),
                createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis()),
                sendState = state,
                decryptFailed = o.optBoolean("decryptFailed", false),
                mediaFile = o.optString("mediaFile", "")
            )
        }
    }
}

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
    val partnerOnline: Boolean,
    val partnerLastReadId: Long = 0L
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

data class PhoneUser(
    val phoneHash: String,
    val phoneDisplay: String,
    val displayName: String,
    val about: String = "",
    val identityPubSpki: String,
    val isOnline: Boolean = false,
    val lastSeenAtMs: Long = 0L,
    val roomHash: String = "",
    val isFriend: Boolean = false,
    val iBlocked: Boolean = false,
    val blockedMe: Boolean = false,
    val isPrivate: Boolean = false
)

/** One person in the public Wesal directory (Discover). Names/about are the public profile fields. */
data class DirectoryUser(
    val phoneHash: String,
    val displayName: String,
    val about: String = "",
    val identityPubSpki: String,
    val isOnline: Boolean = false,
    val lastSeenAtMs: Long = 0L,
    val relation: String = "none", // none | pending_out | pending_in | friends
    val avatarB64: String = ""
) {
    fun toPhoneUser(): PhoneUser = PhoneUser(
        phoneHash = phoneHash, phoneDisplay = "", displayName = displayName,
        about = about, identityPubSpki = identityPubSpki,
        isOnline = isOnline, lastSeenAtMs = lastSeenAtMs
    )
}

/** A public profile avatar fetched on demand (versioned, cached locally). */
data class AvatarInfo(val phoneHash: String, val avatarVer: Long, val avatarB64: String, val avatarUrl: String = "")

/** One incoming friend request. */
data class FriendRequestUser(
    val phoneHash: String,
    val displayName: String,
    val about: String = "",
    val identityPubSpki: String,
    val createdAtMs: Long = 0L
) {
    fun toPhoneUser(): PhoneUser = PhoneUser(
        phoneHash = phoneHash, phoneDisplay = "", displayName = displayName,
        about = about, identityPubSpki = identityPubSpki
    )
}

/**
 * One ACCEPTED friend — the audience of a status.
 *
 * The list comes from the server, because only the server knows who
 * really accepted the request; a DM or a contact on the phone is not
 * a friendship.
 */
data class StatusFriend(
    val phoneHash: String,
    val displayName: String,
    val phoneDisplay: String = "",
    val about: String = "",
    val identityPubSpki: String,
    val isOnline: Boolean = false,
    val lastSeenAtMs: Long = 0L,
    val activeStatuses: Int = 0
)

/** View/like stats for one status (social layer, ids only — content stays E2EE). */
data class StatusSocial(
    val statusId: Long,
    val mine: Boolean,
    val views: Int,
    val likes: Int,
    val likedByMe: Boolean,
    val viewers: List<StatusViewerInfo> = emptyList(),
    val likers: List<StatusViewerInfo> = emptyList()
)

/** A group's public avatar fetched on demand (versioned, cached locally). */
data class GroupAvatarInfo(val roomHash: String, val avatarVer: Long, val avatarB64: String)

/**
 * How many people opened a message, and which devices did it.
 *
 * The ids are device ids, never names: the server only knows the
 * members of a room, and the app turns a device id into a name with
 * the roster it already has.
 */
data class MessageViews(
    val views: Int = 0,
    val viewers: List<String> = emptyList()
)

data class StatusViewerInfo(
    val phoneHash: String,
    val displayName: String,
    val atMs: Long
)

data class PhoneRegisterResult(
    val mode: String, // "registered" | "updated" | "recovered"
    val accountId: String,
    val phoneHash: String,
    val phoneDisplay: String,
    val displayName: String,
    val about: String,
    val hasPin: Boolean,
    val identityPubSpki: String = "",
    val privBackupEnc: String = ""
)

data class PhoneRegisterError(
    val code: String,
    val message: String,
    val existingName: String = "",
    val attemptsLeft: Int = -1,
    val retryAfterSec: Int = 0
)

data class DmSummary(
    val roomHash: String,
    val partnerPhoneHash: String,
    val partnerPhoneDisplay: String,
    val partnerName: String,
    val partnerAbout: String,
    val partnerPubSpki: String,
    val partnerOnline: Boolean,
    val partnerLastSeenMs: Long,
    val iBlocked: Boolean,
    val blockedMe: Boolean,
    val myLastReadId: Long,
    val unreadCount: Int,
    val latestMsgId: Long,
    val latestMsgType: String,
    val latestPayloadEnc: String,
    val latestDeleted: Boolean,
    val latestSenderId: String,
    val latestCreatedAtMs: Long,
    val partnerAvatarVer: Long = 0L
)

data class GroupMemberInput(
    val phoneHash: String,
    val nameEnc: String,
    val wrappedKeyEnc: String
)

data class GroupSummary(
    val roomHash: String,
    val groupNameEnc: String,
    val creatorHash: String,
    val creatorPubSpki: String,
    val wrappedKeyEnc: String,
    val memberCount: Int,
    val myLastReadId: Long,
    val unreadCount: Int,
    val latestMsgId: Long,
    val latestMsgType: String,
    val latestPayloadEnc: String,
    val latestDeleted: Boolean,
    val latestSenderId: String,
    val latestCreatedAtMs: Long
)

data class GroupMember(
    val accountId: String,
    val phoneHash: String,
    val phoneDisplay: String,
    val displayName: String,
    val isCreator: Boolean,
    val role: String = "member", // owner | admin | member
    val muted: Boolean = false
) {
    val isAdminLike: Boolean get() = role == "owner" || role == "admin"
}

/** Group members + group-wide settings returned together. */
data class GroupInfo(
    val members: List<GroupMember>,
    val adminsOnly: Boolean = false
)

data class ContactMatch(
    val user: PhoneUser,
    val localContactName: String
)

/**
 * The rules of the media in a message — pure, so they can be checked
 * without a phone.
 */
object MediaRules {
    /**
     * A video is a file whose first frame travels inside the message:
     * the server only knows these message types, so the video goes up
     * in the file chunks and the picture rides along.
     */
    fun isVideo(msg: ChatMessage): Boolean =
        msg.msgType == "file" && msg.mediaMime.startsWith("video/", ignoreCase = true)

    /**
     * A message shows a picture when it has one — either in memory or
     * in its cached media file (the cache keeps the bytes on disk, so
     * a picture that is not on the screen right now costs nothing).
     */
    fun hasPicture(msg: ChatMessage): Boolean =
        (msg.msgType == "image" || isVideo(msg)) &&
            (msg.mediaBase64.isNotEmpty() || msg.mediaFile.isNotBlank())
}

sealed class ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>()
    data class Error(val code: String, val message: String) : ApiResult<Nothing>()
}

/** One encrypted status (story) post as returned by wesal_list_statuses. */
data class StatusPost(
    val id: Long,
    val ownerHash: String,
    val ownerName: String,
    val ownerPhoneDisplay: String,
    val ownerPubSpki: String,
    val payloadEnc: String,
    val wrappedKeyEnc: String,
    val keySalt: String,
    val mine: Boolean,
    val createdAtMs: Long,
    val expiresAtMs: Long,
    val ownerAvatarVer: Long = 0L
)

/** A decrypted status ready to display. */
data class StatusBundle(val post: StatusPost, val content: StatusContent)

/** All active statuses of one owner, for the home ring row + viewer. */
data class OwnerStatuses(
    val ownerHash: String,
    val ownerName: String,
    val mine: Boolean,
    val items: List<StatusBundle>
)

/** Per-viewer wrapped status key sent when posting. */
data class StatusKeyInput(val viewerHash: String, val wrappedKeyEnc: String)

/** A locally scheduled outgoing text message (sent automatically when due). */
data class ScheduledMessage(
    val roomHash: String,
    val clientMsgId: String,
    val text: String,
    val sendAtMs: Long
)
