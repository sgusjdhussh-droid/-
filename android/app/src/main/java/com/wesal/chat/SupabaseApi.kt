package com.wesal.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

object SupabaseApi {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private suspend fun callRpc(functionName: String, body: JSONObject): ApiResult<JSONObject> =
        withContext(Dispatchers.IO) {
            val url = "${AppConfig.SUPABASE_URL}/rest/v1/rpc/$functionName"
            val req = Request.Builder()
                .url(url)
                .header("apikey", AppConfig.SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer ${AppConfig.SUPABASE_ANON_KEY}")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .post(body.toString().toRequestBody(jsonMediaType))
                .build()

            try {
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext ApiResult.Error(
                            "http_${resp.code}",
                            "تعذر الاتصال بالسيرفر (${resp.code})"
                        )
                    }
                    val obj = JSONObject(raw)
                    if (!obj.optBoolean("ok", false)) {
                        val errCode = obj.optString("error", "unknown")
                        return@withContext ApiResult.Error(errCode, mapArabicError(errCode))
                    }
                    ApiResult.Success(obj)
                }
            } catch (_: IOException) {
                ApiResult.Error("network", "تأكد من الاتصال بالإنترنت وحاول مرة أخرى")
            } catch (e: Throwable) {
                ApiResult.Error("parse", e.message ?: "حدث خطأ غير متوقع")
            }
        }

    fun mapArabicError(code: String): String = when (code) {
        "room_already_exists" -> "الكود ده مستخدم قبل كده — اختر كود تاني أو اضغط «تغيير ↻»"
        "room_not_found" -> "الكود غير صحيح أو المحادثة غير موجودة — تأكد من الكود والـ PIN"
        "room_full" -> "المحادثة مكتملة (طرفان فقط بالفعل) ولا يمكن دخول جهاز ثالث 🔒"
        "not_member" -> "أنت غير منضم لهذه المحادثة"
        "payload_too_large" -> "حجم الملف كبير جداً — جرّب صورة أصغر أو تسجيل أقصر"
        "invalid_name" -> "يرجى كتابة اسم صالح"
        "network" -> "لا يوجد اتصال بالإنترنت"
        else -> "حدث خطأ ($code) — حاول مرة أخرى"
    }

    suspend fun createRoom(
        roomHash: String,
        deviceId: String,
        displayNameEnc: String,
        roomLabelEnc: String?
    ): ApiResult<Int> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_display_name_enc", displayNameEnc)
            if (roomLabelEnc != null) put("p_room_label_enc", roomLabelEnc) else put("p_room_label_enc", JSONObject.NULL)
        }
        return when (val res = callRpc("wesal_create_room", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optInt("role", 1))
            is ApiResult.Error -> res
        }
    }

    suspend fun joinRoom(
        roomHash: String,
        deviceId: String,
        displayNameEnc: String
    ): ApiResult<JoinResult> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_display_name_enc", displayNameEnc)
        }
        return when (val res = callRpc("wesal_join_room", body)) {
            is ApiResult.Success -> {
                val o = res.data
                ApiResult.Success(
                    JoinResult(
                        role = o.optInt("role", 2),
                        roomLabelEnc = o.optString("room_label_enc", "").ifEmpty { null },
                        partner = parsePartner(o.optJSONObject("partner"))
                    )
                )
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun sendMessage(
        roomHash: String,
        deviceId: String,
        clientMsgId: String,
        msgType: String,
        payloadEnc: String
    ): ApiResult<RemoteRawMessage> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_client_msg_id", clientMsgId)
            put("p_msg_type", msgType)
            put("p_payload_enc", payloadEnc)
        }
        return when (val res = callRpc("wesal_send_message", body)) {
            is ApiResult.Success -> {
                val msgObj = res.data.getJSONObject("message")
                ApiResult.Success(parseRawMessage(msgObj))
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun syncRoom(
        roomHash: String,
        deviceId: String,
        afterRev: Long,
        markReadId: Long? = null,
        isTyping: Boolean? = null,
        displayNameEnc: String? = null,
        passive: Boolean = false,
        limit: Int = 150
    ): ApiResult<SyncResult> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_after_rev", afterRev)
            put("p_mark_read_id", markReadId ?: JSONObject.NULL)
            put("p_is_typing", isTyping ?: JSONObject.NULL)
            put("p_display_name_enc", displayNameEnc ?: JSONObject.NULL)
            put("p_passive", passive)
            put("p_limit", limit)
        }
        return when (val res = callRpc("wesal_sync", body)) {
            is ApiResult.Success -> {
                val o = res.data
                val arr = o.optJSONArray("messages") ?: JSONArray()
                val msgs = ArrayList<RemoteRawMessage>(arr.length())
                for (i in 0 until arr.length()) {
                    msgs.add(parseRawMessage(arr.getJSONObject(i)))
                }
                ApiResult.Success(
                    SyncResult(
                        memberCount = o.optInt("member_count", 1),
                        clearedBeforeId = o.optLong("cleared_before_id", 0L),
                        partner = parsePartner(o.optJSONObject("partner")),
                        messages = msgs,
                        maxRev = o.optLong("max_rev", afterRev),
                        serverNowMs = TimeFormatter.parseIsoToMillis(o.optString("server_now"))
                    )
                )
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun reactMessage(
        roomHash: String,
        deviceId: String,
        messageId: Long,
        emoji: String
    ): ApiResult<Long> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_message_id", messageId)
            put("p_emoji", emoji)
        }
        return when (val res = callRpc("wesal_react_message", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optLong("rev", 0L))
            is ApiResult.Error -> res
        }
    }

    suspend fun deleteMessage(
        roomHash: String,
        deviceId: String,
        messageId: Long
    ): ApiResult<Long> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_message_id", messageId)
        }
        return when (val res = callRpc("wesal_delete_message", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optLong("rev", 0L))
            is ApiResult.Error -> res
        }
    }

    suspend fun clearChat(roomHash: String, deviceId: String): ApiResult<Long> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
        }
        return when (val res = callRpc("wesal_clear_chat", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optLong("cleared_before_id", 0L))
            is ApiResult.Error -> res
        }
    }

    suspend fun leaveRoom(roomHash: String, deviceId: String): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
        }
        return when (val res = callRpc("wesal_leave_room", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("room_deleted", false))
            is ApiResult.Error -> res
        }
    }

    suspend fun checkUnread(
        rooms: List<SavedRoom>,
        deviceId: String
    ): ApiResult<List<UnreadRoomResult>> {
        if (rooms.isEmpty()) return ApiResult.Success(emptyList())
        val arr = JSONArray()
        rooms.take(20).forEach { r ->
            arr.put(JSONObject().apply {
                put("room_hash", r.roomHash)
                put("after_id", r.lastReadId)
            })
        }
        val body = JSONObject().apply {
            put("p_rooms", arr)
            put("p_device_id", deviceId)
        }
        return when (val res = callRpc("wesal_check_unread", body)) {
            is ApiResult.Success -> {
                val out = mutableListOf<UnreadRoomResult>()
                val list = res.data.optJSONArray("rooms") ?: JSONArray()
                for (i in 0 until list.length()) {
                    val o = list.getJSONObject(i)
                    val latest = o.optJSONObject("latest_message")
                    val partner = o.optJSONObject("partner")
                    out.add(
                        UnreadRoomResult(
                            roomHash = o.getString("room_hash"),
                            isMember = o.optBoolean("is_member", false),
                            unreadCount = o.optInt("unread_count", 0),
                            latestMsgId = latest?.optLong("id", 0L) ?: 0L,
                            latestSenderId = latest?.optString("sender_device_id", "").orEmpty(),
                            latestMsgType = latest?.optString("msg_type", "text") ?: "text",
                            latestPayloadEnc = latest?.optString("payload_enc", "").orEmpty(),
                            latestDeleted = latest?.optBoolean("is_deleted", false) ?: false,
                            latestCreatedAtMs = latest?.let {
                                TimeFormatter.parseIsoToMillis(it.optString("created_at"))
                            } ?: 0L,
                            partnerNameEnc = partner?.optString("display_name_enc", "")?.ifEmpty { null },
                            partnerOnline = partner?.optBoolean("is_online", false) ?: false
                        )
                    )
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    private fun parsePartner(o: JSONObject?): PartnerStatus? {
        if (o == null) return null
        return PartnerStatus(
            deviceId = o.optString("device_id", ""),
            displayNameEnc = o.optString("display_name_enc", ""),
            lastSeenMs = TimeFormatter.parseIsoToMillis(o.optString("last_seen_at")),
            isOnline = o.optBoolean("is_online", false),
            isTyping = o.optBoolean("is_typing", false),
            lastReadMsgId = o.optLong("last_read_msg_id", 0L)
        )
    }

    private fun parseRawMessage(o: JSONObject): RemoteRawMessage {
        val rxMap = mutableMapOf<String, String>()
        o.optJSONObject("reactions")?.let { rx ->
            val keys = rx.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = rx.optString(k, "")
                if (v.isNotEmpty()) rxMap[k] = v
            }
        }
        return RemoteRawMessage(
            id = o.getLong("id"),
            rev = o.optLong("rev", o.getLong("id")),
            clientMsgId = o.optString("client_msg_id", ""),
            senderDeviceId = o.optString("sender_device_id", ""),
            msgType = o.optString("msg_type", "text"),
            payloadEnc = o.optString("payload_enc", ""),
            reactions = rxMap,
            isDeleted = o.optBoolean("is_deleted", false),
            createdAtMs = TimeFormatter.parseIsoToMillis(o.optString("created_at"))
        )
    }

    fun decryptRawMessage(raw: RemoteRawMessage, secret: String, roomHash: String): ChatMessage {
        if (raw.isDeleted) {
            return ChatMessage(
                id = raw.id,
                rev = raw.rev,
                clientMsgId = raw.clientMsgId,
                senderDeviceId = raw.senderDeviceId,
                msgType = raw.msgType,
                isDeleted = true,
                createdAtMs = raw.createdAtMs,
                sendState = SendState.SENT
            )
        }
        val key = CryptoManager.deriveAesKey(secret, roomHash)
        val plain = CryptoManager.decryptString(raw.payloadEnc, key)
            ?: return ChatMessage(
                id = raw.id,
                rev = raw.rev,
                clientMsgId = raw.clientMsgId,
                senderDeviceId = raw.senderDeviceId,
                msgType = raw.msgType,
                reactions = raw.reactions,
                createdAtMs = raw.createdAtMs,
                sendState = SendState.SENT,
                decryptFailed = true
            )

        return try {
            val p = JSONObject(plain)
            ChatMessage(
                id = raw.id,
                rev = raw.rev,
                clientMsgId = raw.clientMsgId,
                senderDeviceId = raw.senderDeviceId,
                msgType = p.optString("k", raw.msgType),
                text = p.optString("t", ""),
                mediaBase64 = p.optString("m", ""),
                mediaMime = p.optString("mm", ""),
                durationSec = p.optInt("d", 0),
                reply = ReplyRef.fromJson(p.optJSONObject("r")),
                reactions = raw.reactions,
                isDeleted = false,
                createdAtMs = raw.createdAtMs,
                sendState = SendState.SENT
            )
        } catch (_: Throwable) {
            ChatMessage(
                id = raw.id,
                rev = raw.rev,
                clientMsgId = raw.clientMsgId,
                senderDeviceId = raw.senderDeviceId,
                msgType = "text",
                text = plain,
                reactions = raw.reactions,
                createdAtMs = raw.createdAtMs,
                sendState = SendState.SENT
            )
        }
    }
}
