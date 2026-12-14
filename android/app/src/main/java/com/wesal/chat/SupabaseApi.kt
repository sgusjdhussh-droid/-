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
        // The ULTIMATE watchdog: without it a call can sit in the
        // socket for ever (a dead network that never errors out), and
        // the bubble of the user stays pending and looks like an
        // upload that hangs. 90 seconds is long enough for a picture
        // on a slow line and short enough that the user gets an
        // answer instead of waiting.
        .callTimeout(90, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * The serialized RPC body is written in chunks. This reports local
     * request-body write progress, including encoded media, not server receipt.
     */
    private class ProgressRequestBody(
        private val bytes: ByteArray,
        private val onProgress: (Float) -> Unit
    ) : okhttp3.RequestBody() {
        override fun contentType() = "application/json; charset=utf-8".toMediaType()
        override fun contentLength(): Long = bytes.size.toLong()
        override fun writeTo(sink: okio.BufferedSink) {
            val chunk = 24 * 1024
            var sent = 0
            while (sent < bytes.size) {
                val n = minOf(chunk, bytes.size - sent)
                sink.write(bytes, sent, n)
                sink.flush()
                sent += n
                onProgress(sent.toFloat() / bytes.size)
            }
        }
    }

    private suspend fun callRpc(
        functionName: String,
        body: JSONObject,
        onProgress: ((Float) -> Unit)? = null
    ): ApiResult<JSONObject> =
        withContext(Dispatchers.IO) {
            val url = "${AppConfig.SUPABASE_URL}/rest/v1/rpc/$functionName"
            val payload: okhttp3.RequestBody = if (onProgress == null) {
                body.toString().toRequestBody(jsonMediaType)
            } else {
                ProgressRequestBody(body.toString().toByteArray(Charsets.UTF_8), onProgress)
            }
            val req = Request.Builder()
                .url(url)
                .header("apikey", AppConfig.SUPABASE_ANON_KEY)
                .header("Authorization", "Bearer ${AppConfig.SUPABASE_ANON_KEY}")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .post(payload)
                .build()

            try {
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        return@withContext ApiResult.Error(
                            "http_${resp.code}",
                            describeHttpError(resp.code, raw)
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

    /** Turns a PostgREST error body into a short, human-readable reason. */
    fun describeHttpError(httpCode: Int, rawBody: String): String {
        var detail = ""
        try {
            val o = JSONObject(rawBody)
            detail = sequenceOf(
                o.optString("message", ""),
                o.optString("hint", ""),
                o.optString("details", "")
            ).firstOrNull { it.isNotBlank() && it != "null" }.orEmpty()
        } catch (_: Throwable) {
        }
        val base = "تعذر الاتصال بالسيرفر ($httpCode)"
        return if (detail.isBlank()) base else "$base — ${detail.take(140)}"
    }

    fun mapArabicError(code: String): String = when (code) {
        "room_already_exists" -> "الكود ده مستخدم قبل كده — اختر كود تاني أو اضغط «تغيير ↻»"
        "room_not_found" -> "الكود غير صحيح أو المحادثة غير موجودة — تأكد من الكود والـ PIN"
        "room_full" -> "المحادثة مكتملة (طرفان فقط بالفعل) ولا يمكن دخول جهاز ثالث 🔒"
        "not_member" -> "أنت غير منضم لهذه المحادثة"
        "invalid_room_hash" -> "المحادثة غير صالحة — أعد فتحها من جديد"
        "invalid_device_id" -> "معرّف الجهاز غير صالح — أعد فتح التطبيق"
        "invalid_state" -> "حالة الكتابة غير صالحة"
        "payload_too_large" -> "حجم الملف كبير جداً — جرّب صورة أصغر أو تسجيل أقصر"
        "invalid_name" -> "يرجى كتابة اسم صالح"
        "invalid_pin" -> "كلمة السر لازم تكون 4 حروف أو أكتر"
        "pin_not_found" -> "الرقم غير صحيح أو الشخص التاني قفل شاشة الربط"
        "pin_in_use" -> "الرقم مستخدم حالياً — جرّب رقم تاني"
        "pair_unavailable" -> "الجهاز لم يعد متاحاً للربط — حاول مرة أخرى"
        "pair_not_found" -> "انتهى طلب الربط — اطلب من الطرف التاني المحاولة مرة أخرى"
        "invalid_phone" -> "رقم الهاتف غير صحيح — تأكد من الرقم وكود الدولة"
        "phone_taken_no_pin" -> "الرقم ده مسجّل بالفعل على جهاز تاني بدون رقم سري للاسترجاع"
        "pin_required" -> "الرقم مسجّل بالفعل — اكتب كلمة السر لاسترجاع حسابك"
        "wrong_pin" -> "الرقم السري غير صحيح"
        "pin_locked" -> "تم إيقاف المحاولات مؤقتاً (15 دقيقة) لحماية الرقم"
        "user_not_found" -> "الرقم ده لسه مش مسجّل في تطبيق وصال"
        "self_phone" -> "ده رقمك الشخصي! اكتب رقم صديقك للمراسلة"
        "invalid_members" -> "اختار صديقين على الأقل للمجموعة"
        "blocked" -> "لا يمكن إرسال رسائل — تم حظر المراسلة مع هذا الرقم 🚫"
        // The DIRECTION of the block. The flat "blocked" told the user
        // nothing: they could not tell a block they set themselves from
        // a block they ran into. Those are two different situations and
        // they need two different answers.
        "blocked_by_me" -> "🚫 انت اللي حظرت هذا الاتصال — شيل الحظر لو عايز تكتب"
        "blocked_by_them" -> "🚫 هذا الاتصال حظرك — مش هيوصلك منه رسالة"
        "unauthorized" -> "انتهت الجلسة — سجّل دخولك برقمك مرة أخرى"
        "auth_required" -> "للإرسال الآمن، سجّل حسابك برقم هاتفك أولاً"
        "network" -> "لا يوجد اتصال بالإنترنت"
        else -> "حدث خطأ — حاول مرة أخرى"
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

    /**
     * A tiny call that only proves the server is there: the device
     * check shows how long it took.
     */
    suspend fun ping(deviceId: String): ApiResult<JSONObject> {
        val body = JSONObject().apply {
            put("p_rooms", JSONArray())
            put("p_device_id", deviceId)
        }
        return callRpc("wesal_check_unread", body)
    }

    suspend fun sendMessage(
        roomHash: String,
        deviceId: String,
        clientMsgId: String,
        msgType: String,
        payloadEnc: String,
        /** How much of the payload really went out (0..1). */
        onProgress: ((Float) -> Unit)? = null,
        /**
         * Does this message mean "the human is here"?
         *
         * True for everything a person writes. False for the automated
         * reply of the AI companion: the message is real and everybody
         * sees it, but it must not move the human's "last seen", must
         * not mark the chat as read, and must not make the partner think
         * the human is sitting in that conversation.
         */
        presence: Boolean = true,
        phoneHash: String,
        authTokenHash: String
    ): ApiResult<RemoteRawMessage> {
        if (phoneHash.isBlank() || authTokenHash.isBlank()) {
            return ApiResult.Error("auth_required", mapArabicError("auth_required"))
        }
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_client_msg_id", clientMsgId)
            put("p_msg_type", msgType)
            put("p_payload_enc", payloadEnc)
            put("p_presence", presence)
            put("p_phone_hash", phoneHash)
            put("p_auth_token_hash", authTokenHash)
        }
        // Automatic retries with the same client_msg_id (the send RPC is
        // idempotent per client_msg_id): a momentary network drop right
        // after a file's chunks uploaded must not strand the message.
        var lastError: ApiResult.Error? = null
        repeat(3) { attempt ->
            when (val res = callRpc("wesal_send_message", body, onProgress)) {
                is ApiResult.Success -> {
                    val msgObj = res.data.getJSONObject("message")
                    return ApiResult.Success(parseRawMessage(msgObj))
                }
                is ApiResult.Error -> {
                    lastError = res
                    if (res.code == "muted") return res
                    // v1.69: retry only transient failures (network / 5xx).
                    // Deterministic rejections (not a member, invalid…) came
                    // back ~3.6 s late for no reason.
                    val transient = res.code == "network" ||
                        (res.code.startsWith("http_") &&
                            (res.code.removePrefix("http_").toIntOrNull() ?: 0) >= 500)
                    if (!transient) return res
                    if (attempt < 2) kotlinx.coroutines.delay(1_200L * (attempt + 1))
                }
            }
        }
        return lastError ?: ApiResult.Error("network", "تعذر إرسال الرسالة")
    }

    suspend fun syncRoom(
        roomHash: String,
        deviceId: String,
        afterRev: Long,
        markReadId: Long? = null,
        isTyping: Boolean? = null,
        isRecording: Boolean? = null,
        displayNameEnc: String? = null,
        passive: Boolean = false,
        /**
         * How many messages the answer may carry. The sync is a delta
         * (everything after the revision this phone already has), so the
         * limit is a safety net, not a cap: if there is more, the phone
         * simply asks for the next slice on the next round.
         *
         * The very first sync of a conversation (no revision yet) is the
         * one case that needs the whole visible history, so it asks for
         * more; every later sync is a delta and stays small.
         */
        limit: Int = DeliveryPolicy.syncPageLimit(afterRev)
    ): ApiResult<SyncResult> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_after_rev", afterRev)
            put("p_mark_read_id", markReadId ?: JSONObject.NULL)
            put("p_is_typing", isTyping ?: JSONObject.NULL)
            put("p_is_recording", isRecording ?: JSONObject.NULL)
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

    /**
     * Records that I opened somebody else's message.
     *
     * The server counts one view per person per message, so the number
     * it answers with is the number of PEOPLE who looked, not the number
     * of times somebody scrolled past. My own message is refused by the
     * server (`own_message`) — you do not "view" yourself.
     */
    suspend fun recordMessageView(
        roomHash: String,
        deviceId: String,
        messageId: Long
    ): ApiResult<MessageViews> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_message_id", messageId)
        }
        return when (val res = callRpc("wesal_message_view", body)) {
            is ApiResult.Success -> ApiResult.Success(
                MessageViews(
                    views = res.data.optInt("views", 0),
                    viewers = res.data.optJSONArray("viewers").toStringList()
                )
            )
            is ApiResult.Error -> res
        }
    }

    /**
     * Records that I opened a WHOLE PAGE of messages in one request.
     *
     * The chat screen reads the visible page, not one message at a
     * time: a screen full of pictures would otherwise fire forty
     * requests before the user reads a word.
     */
    suspend fun recordMessageViews(
        roomHash: String,
        deviceId: String,
        messageIds: List<Long>
    ): ApiResult<Map<Long, Int>> {
        if (messageIds.isEmpty()) return ApiResult.Success(emptyMap())
        val arr = JSONArray()
        for (id in messageIds.take(120)) arr.put(id)
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_message_ids", arr)
        }
        return when (val res = callRpc("wesal_message_view_many", body)) {
            is ApiResult.Success -> {
                val items = res.data.optJSONArray("items") ?: JSONArray()
                val out = LinkedHashMap<Long, Int>()
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i) ?: continue
                    val id = o.optLong("message_id", 0L)
                    if (id > 0L) out[id] = o.optInt("views", 0)
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    /**
     * The view counters of a whole page of messages in ONE round trip.
     *
     * The chat screen asks for the visible page, not one message at a
     * time: a screen full of pictures would otherwise fire forty
     * requests before the user reads a word.
     */
    suspend fun messageViews(
        roomHash: String,
        deviceId: String,
        messageIds: List<Long>
    ): ApiResult<Map<Long, MessageViews>> {
        if (messageIds.isEmpty()) return ApiResult.Success(emptyMap())
        val arr = JSONArray()
        for (id in messageIds.take(120)) arr.put(id)
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_message_ids", arr)
        }
        return when (val res = callRpc("wesal_message_views", body)) {
            is ApiResult.Success -> {
                val items = res.data.optJSONArray("items") ?: JSONArray()
                val out = LinkedHashMap<Long, MessageViews>()
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i) ?: continue
                    val id = o.optLong("message_id", 0L)
                    if (id <= 0L) continue
                    out[id] = MessageViews(
                        views = o.optInt("views", 0),
                        viewers = o.optJSONArray("viewers").toStringList()
                    )
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    /** Edits my own message payload (sender-only, enforced server-side). Returns the new rev. */
    suspend fun editMessage(
        roomHash: String,
        deviceId: String,
        messageId: Long,
        payloadEnc: String
    ): ApiResult<Long> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_message_id", messageId)
            put("p_payload_enc", payloadEnc)
        }
        return when (val res = callRpc("wesal_edit_message", body)) {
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

    internal fun buildScheduleMessageBody(
        roomHash: String, deviceId: String, clientMsgId: String,
        msgType: String, payloadEnc: String, sendAtMs: Long,
        phoneHash: String, authTokenHash: String
    ): JSONObject = JSONObject().apply {
        put("p_room_hash", roomHash)
        put("p_device_id", deviceId)
        put("p_phone_hash", phoneHash)
        put("p_auth_token_hash", authTokenHash)
        put("p_client_msg_id", clientMsgId)
        put("p_msg_type", msgType)
        put("p_payload_enc", payloadEnc)
        put("p_send_at_ms", sendAtMs)
    }

    internal fun hasScheduleCredentials(phoneHash: String, authTokenHash: String): Boolean =
        phoneHash.isNotBlank() && authTokenHash.isNotBlank()

    /** Stores a scheduled message SERVER-side: pg_cron delivers it at the due
     *  time even if the sender's phone is off (client_msg_id dedupes). */
    suspend fun scheduleMessageServer(
        roomHash: String, deviceId: String, clientMsgId: String,
        msgType: String, payloadEnc: String, sendAtMs: Long,
        phoneHash: String, authTokenHash: String
    ): ApiResult<Boolean> {
        if (!hasScheduleCredentials(phoneHash, authTokenHash)) {
            return ApiResult.Error("unauthorized", "Missing account credentials")
        }
        val body = buildScheduleMessageBody(
            roomHash, deviceId, clientMsgId, msgType, payloadEnc, sendAtMs,
            phoneHash, authTokenHash
        )
        return when (val res = callRpc("wesal_schedule_message", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("ok", false))
            is ApiResult.Error -> res
        }
    }

    suspend fun cancelScheduledServer(roomHash: String, deviceId: String, clientMsgId: String): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_client_msg_id", clientMsgId)
        }
        return when (val res = callRpc("wesal_cancel_scheduled", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("ok", false))
            is ApiResult.Error -> res
        }
    }

    /** Arms the server-side away reply for one room with a pre-encrypted text. */
    suspend fun setAwayServer(deviceId: String, roomHash: String, payloadEnc: String): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_device_id", deviceId)
            put("p_room_hash", roomHash)
            put("p_payload_enc", payloadEnc)
        }
        return when (val res = callRpc("wesal_set_away", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("ok", false))
            is ApiResult.Error -> res
        }
    }

    suspend fun awayOffServer(deviceId: String): ApiResult<Boolean> {
        val body = JSONObject().apply { put("p_device_id", deviceId) }
        return when (val res = callRpc("wesal_away_off", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("ok", false))
            is ApiResult.Error -> res
        }
    }

    /** I'm back: disarm + re-arm counter so the NEXT away period replies once again. */
    suspend fun awayBackServer(deviceId: String): ApiResult<Boolean> {
        val body = JSONObject().apply { put("p_device_id", deviceId) }
        return when (val res = callRpc("wesal_away_back", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("ok", false))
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

    /**
     * Registers (or rotates) this device's private notification token for a
     * room. The server then pushes a content-free "something new" ping on
     * the topic `nt:<token>` so the app can sync immediately instead of
     * waiting for the next poll.
     */
    suspend fun setNotifyToken(
        roomHash: String,
        deviceId: String,
        token: String
    ): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_token", token)
        }
        return when (val res = callRpc("wesal_set_notify_token", body)) {
            is ApiResult.Success -> ApiResult.Success(true)
            is ApiResult.Error -> res
        }
    }

    /**
     * Announces (or withdraws) that this device is typing in a room.
     *
     * The server writes the state — so the polling path still sees it —
     * and broadcasts a content-free, ordered event to the other member.
     */
    suspend fun setTyping(
        roomHash: String,
        deviceId: String,
        isTyping: Boolean
    ): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_device_id", deviceId)
            put("p_is_typing", isTyping)
        }
        return when (val res = callRpc("wesal_set_typing", body)) {
            is ApiResult.Success -> ApiResult.Success(true)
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
                            partnerOnline = partner?.optBoolean("is_online", false) ?: false,
                            partnerLastReadId = partner?.optLong("last_read_msg_id", 0L) ?: 0L
                        )
                    )
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    // --- Personal Phone Number Accounts, Contact Matching & Direct E2EE DMs ---

    suspend fun registerPhoneRaw(
        phoneHash: String,
        phoneDisplay: String,
        displayName: String,
        accountId: String,
        authTokenHash: String,
        identityPubSpki: String,
        pinVerifierHash: String? = null,
        privBackupEnc: String? = null
    ): Pair<PhoneRegisterResult?, PhoneRegisterError?> = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("p_phone_hash", phoneHash)
            put("p_phone_display", phoneDisplay.filter { !it.isWhitespace() && it != '-' && it != '(' && it != ')' })
            put("p_display_name", displayName)
            put("p_account_id", accountId)
            put("p_auth_token_hash", authTokenHash)
            put("p_identity_pub_spki", identityPubSpki)
            put("p_pin_verifier_hash", pinVerifierHash ?: JSONObject.NULL)
            put("p_priv_backup_enc", privBackupEnc ?: JSONObject.NULL)
        }
        val req = Request.Builder()
            .url("${AppConfig.SUPABASE_URL}/rest/v1/rpc/wesal_register_phone")
            .addHeader("apikey", AppConfig.SUPABASE_ANON_KEY)
            .addHeader("Authorization", "Bearer ${AppConfig.SUPABASE_ANON_KEY}")
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext null to PhoneRegisterError("http_${resp.code}", "خطأ في الاتصال بالسيرفر (${resp.code})")
                }
                val o = JSONObject(raw)
                if (o.optBoolean("ok", false)) {
                    val okRes = PhoneRegisterResult(
                        mode = o.optString("mode", "registered"),
                        accountId = o.optString("account_id", accountId),
                        phoneHash = o.optString("phone_hash", phoneHash),
                        phoneDisplay = o.optString("phone_display", phoneDisplay),
                        displayName = o.optString("display_name", displayName),
                        about = o.optString("about", "متاح على وصال 💬"),
                        hasPin = o.optBoolean("has_pin", false),
                        identityPubSpki = o.optString("identity_pub_spki", identityPubSpki),
                        privBackupEnc = o.optString("priv_backup_enc", "")
                    )
                    return@withContext okRes to null
                }
                val code = o.optString("error", "unknown")
                val left = o.optInt("attempts_left", -1)
                val retry = o.optInt("retry_after_sec", 0)
                val msg = when {
                    code == "wrong_pin" && left > 0 -> "الرقم السري غير صحيح (متبقي $left محاولات)"
                    code == "pin_locked" && retry > 0 -> "تم إيقاف المحاولات لحماية الحساب — حاول بعد ${(retry + 59) / 60} دقيقة"
                    else -> mapArabicError(code)
                }
                null to PhoneRegisterError(
                    code = code,
                    message = msg,
                    existingName = o.optString("display_name", ""),
                    attemptsLeft = left,
                    retryAfterSec = retry
                )
            }
        } catch (_: Throwable) {
            null to PhoneRegisterError("network", mapArabicError("network"))
        }
    }

    suspend fun updateProfile(
        phoneHash: String,
        authTokenHash: String,
        displayName: String,
        about: String?,
        pinVerifierHash: String? = null,
        privBackupEnc: String? = null
    ): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", phoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_display_name", displayName)
            put("p_about", about ?: JSONObject.NULL)
            put("p_pin_verifier_hash", pinVerifierHash ?: JSONObject.NULL)
            put("p_priv_backup_enc", privBackupEnc ?: JSONObject.NULL)
        }
        return when (val res = callRpc("wesal_update_profile", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("has_pin", false))
            is ApiResult.Error -> res
        }
    }

    suspend fun lookupPhone(
        myPhoneHash: String,
        authTokenHash: String,
        targetPhoneHash: String
    ): ApiResult<PhoneUser> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_target_phone_hash", targetPhoneHash)
        }
        return when (val res = callRpc("wesal_lookup_phone", body)) {
            is ApiResult.Success -> {
                val u = res.data.getJSONObject("user")
                ApiResult.Success(parsePhoneUser(u, res.data.optString("room_hash", "")))
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun openDmByPhone(
        myPhoneHash: String,
        authTokenHash: String,
        targetPhoneHash: String,
        myNameEnc: String,
        targetNameEnc: String
    ): ApiResult<PhoneUser> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_target_phone_hash", targetPhoneHash)
            put("p_my_name_enc", myNameEnc)
            put("p_target_name_enc", targetNameEnc)
        }
        return when (val res = callRpc("wesal_open_dm_by_phone", body)) {
            is ApiResult.Success -> {
                val p = res.data.getJSONObject("partner")
                ApiResult.Success(parsePhoneUser(p, res.data.optString("room_hash", "")))
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun syncContacts(
        myPhoneHash: String,
        authTokenHash: String,
        contactHashes: List<String>
    ): ApiResult<List<PhoneUser>> {
        val arr = JSONArray()
        for (h in contactHashes.take(500)) arr.put(h)
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_contact_hashes", arr)
        }
        return when (val res = callRpc("wesal_sync_contacts", body)) {
            is ApiResult.Success -> {
                val listArr = res.data.optJSONArray("matches") ?: JSONArray()
                val out = ArrayList<PhoneUser>(listArr.length())
                for (i in 0 until listArr.length()) {
                    val u = listArr.getJSONObject(i)
                    out.add(parsePhoneUser(u, u.optString("room_hash", "")))
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun listMyDms(
        myPhoneHash: String,
        authTokenHash: String
    ): ApiResult<List<DmSummary>> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
        }
        return when (val res = callRpc("wesal_list_my_dms", body)) {
            is ApiResult.Success -> {
                val arr = res.data.optJSONArray("dms") ?: JSONArray()
                val out = ArrayList<DmSummary>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val lm = o.optJSONObject("latest_message")
                    out.add(
                        DmSummary(
                            roomHash = o.getString("room_hash"),
                            partnerPhoneHash = o.getString("partner_phone_hash"),
                            partnerPhoneDisplay = o.optString("partner_phone_display", ""),
                            partnerName = o.optString("partner_name", ""),
                            partnerAbout = o.optString("partner_about", ""),
                            partnerPubSpki = o.optString("partner_pub_spki", ""),
                            partnerOnline = o.optBoolean("partner_is_online", false),
                            partnerLastSeenMs = TimeFormatter.parseIsoToMillisOrNull(
                                o.optString("partner_last_seen", "")
                            )?.takeIf { it > 0L } ?: 0L,
                            partnerAvatarVer = o.optLong("partner_avatar_ver", 0L),
                            iBlocked = o.optBoolean("i_blocked", false),
                            blockedMe = o.optBoolean("blocked_me", false),
                            myLastReadId = o.optLong("my_last_read_id", 0L),
                            unreadCount = o.optInt("unread_count", 0),
                            latestMsgId = lm?.optLong("id", 0L) ?: 0L,
                            latestMsgType = lm?.optString("msg_type", "text").orEmpty(),
                            latestPayloadEnc = if (lm != null && !lm.isNull("payload_enc")) lm.optString("payload_enc", "") else "",
                            latestDeleted = lm?.optBoolean("is_deleted", false) ?: false,
                            latestSenderId = lm?.optString("sender_device_id", "").orEmpty(),
                            latestCreatedAtMs = lm?.let { TimeFormatter.parseIsoMs(it.optString("created_at", "")) } ?: 0L
                        )
                    )
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    /**
     * The incremental conversation listing.
     *
     * `known` is what this phone already has: { room_hash: last_message_id }.
     * The server answers with the conversations that moved (or that have
     * something unread) instead of every conversation with every
     * encrypted body — that is the difference between a phone that
     * downloads a few hundred bytes every time something happens and one
     * that downloads the whole list every few seconds.
     *
     * `full` asks for everything anyway (the app does that when it opens
     * and when the signal socket reconnects, so a room that was silent
     * for a long time still shows a fresh "last seen").
     */
    suspend fun listMyDmsLight(
        myPhoneHash: String,
        authTokenHash: String,
        known: JSONObject,
        full: Boolean = false
    ): ApiResult<List<DmSummary>> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_known", known)
            put("p_full", full)
        }
        return when (val res = callRpc("wesal_list_my_dms_light", body)) {
            is ApiResult.Success -> {
                val arr = res.data.optJSONArray("dms") ?: JSONArray()
                val out = ArrayList<DmSummary>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val lm = o.optJSONObject("latest_message")
                    out.add(
                        DmSummary(
                            roomHash = o.getString("room_hash"),
                            partnerPhoneHash = o.getString("partner_phone_hash"),
                            partnerPhoneDisplay = o.optString("partner_phone_display", ""),
                            partnerName = o.optString("partner_name", ""),
                            partnerAbout = o.optString("partner_about", ""),
                            partnerPubSpki = o.optString("partner_pub_spki", ""),
                            partnerOnline = o.optBoolean("partner_is_online", false),
                            partnerLastSeenMs = TimeFormatter.parseIsoToMillisOrNull(
                                o.optString("partner_last_seen", "")
                            )?.takeIf { it > 0L } ?: 0L,
                            partnerAvatarVer = o.optLong("partner_avatar_ver", 0L),
                            iBlocked = o.optBoolean("i_blocked", false),
                            blockedMe = o.optBoolean("blocked_me", false),
                            myLastReadId = o.optLong("my_last_read_id", 0L),
                            unreadCount = o.optInt("unread_count", 0),
                            latestMsgId = lm?.optLong("id", 0L) ?: 0L,
                            latestMsgType = lm?.optString("msg_type", "text").orEmpty(),
                            latestPayloadEnc = if (lm != null && !lm.isNull("payload_enc")) lm.optString("payload_enc", "") else "",
                            latestDeleted = lm?.optBoolean("is_deleted", false) ?: false,
                            latestSenderId = lm?.optString("sender_device_id", "").orEmpty(),
                            latestCreatedAtMs = lm?.let { TimeFormatter.parseIsoMs(it.optString("created_at", "")) } ?: 0L
                        )
                    )
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    /**
     * Registers the account signal token of THIS phone: the phone listens
     * on the single Realtime topic `nt:<token>` and the server announces
     * every room of the account there — including a conversation this
     * phone has not discovered yet.
     *
     * The account secret (`p_auth_token_hash`) is the proof that the
     * caller really is that account: knowing an account id is not enough
     * to hijack the signal of another person. The token belongs to the
     * installation (`p_device_id`), so a second phone of the same account
     * gets its own token instead of overwriting the first one.
     */
    suspend fun setAccountSignal(
        accountId: String,
        installId: String,
        token: String,
        authTokenHash: String
    ): ApiResult<JSONObject> {
        val body = JSONObject().apply {
            put("p_account_id", accountId)
            put("p_device_id", installId)
            put("p_token", token)
            put("p_auth_token_hash", authTokenHash)
        }
        return callRpc("wesal_set_account_signal", body)
    }

    /** Forgets the signal of this phone (the user turned the delivery off). */
    suspend fun unregisterAccountSignal(
        accountId: String,
        installId: String,
        authTokenHash: String
    ): ApiResult<JSONObject> {
        val body = JSONObject().apply {
            put("p_account_id", accountId)
            put("p_device_id", installId)
            put("p_auth_token_hash", authTokenHash)
        }
        return callRpc("wesal_unregister_account_signal", body)
    }

    /**
     * Registers the Firebase Cloud Messaging token of this phone.
     *
     * The account secret is the proof: without it a stolen device id
     * could not push to somebody else's phone.
     */
    suspend fun registerPushToken(
        accountId: String,
        deviceId: String,
        token: String,
        authTokenHash: String
    ): ApiResult<JSONObject> {
        val body = JSONObject().apply {
            put("p_account_id", accountId)
            put("p_device_id", deviceId)
            put("p_token", token)
            put("p_auth_token_hash", authTokenHash)
        }
        return callRpc("wesal_register_push_token", body)
    }

    /** Forgets the push token of this phone (the user turned push off). */
    suspend fun unregisterPushToken(
        accountId: String,
        deviceId: String,
        authTokenHash: String
    ): ApiResult<JSONObject> {
        val body = JSONObject().apply {
            put("p_account_id", accountId)
            put("p_device_id", deviceId)
            put("p_auth_token_hash", authTokenHash)
        }
        return callRpc("wesal_unregister_push_token", body)
    }

    suspend fun createGroup(
        myPhoneHash: String,
        authTokenHash: String,
        roomHash: String,
        groupNameEnc: String,
        myNameEnc: String,
        selfWrappedEnc: String,
        members: List<GroupMemberInput>
    ): ApiResult<Int> {
        val arr = JSONArray()
        for (m in members) {
            arr.put(JSONObject().apply {
                put("phone_hash", m.phoneHash)
                put("name_enc", m.nameEnc)
                put("wrapped_key_enc", m.wrappedKeyEnc)
            })
        }
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_room_hash", roomHash)
            put("p_group_name_enc", groupNameEnc)
            put("p_my_name_enc", myNameEnc)
            put("p_self_wrapped_enc", selfWrappedEnc)
            put("p_members", arr)
        }
        return when (val res = callRpc("wesal_create_group", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optInt("member_count", members.size + 1))
            is ApiResult.Error -> res
        }
    }

    suspend fun listMyGroups(
        myPhoneHash: String,
        authTokenHash: String
    ): ApiResult<List<GroupSummary>> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
        }
        return when (val res = callRpc("wesal_list_my_groups", body)) {
            is ApiResult.Success -> {
                val arr = res.data.optJSONArray("groups") ?: JSONArray()
                val out = ArrayList<GroupSummary>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val lm = o.optJSONObject("latest_message")
                    out.add(
                        GroupSummary(
                            roomHash = o.getString("room_hash"),
                            groupNameEnc = o.optString("group_name_enc", ""),
                            creatorHash = o.optString("creator_hash", ""),
                            creatorPubSpki = o.optString("creator_pub_spki", ""),
                            wrappedKeyEnc = if (o.isNull("wrapped_key_enc")) "" else o.optString("wrapped_key_enc", ""),
                            memberCount = o.optInt("member_count", 0),
                            myLastReadId = o.optLong("my_last_read_id", 0L),
                            unreadCount = o.optInt("unread_count", 0),
                            latestMsgId = lm?.optLong("id", 0L) ?: 0L,
                            latestMsgType = lm?.optString("msg_type", "text").orEmpty(),
                            latestPayloadEnc = if (lm != null && !lm.isNull("payload_enc")) lm.optString("payload_enc", "") else "",
                            latestDeleted = lm?.optBoolean("is_deleted", false) ?: false,
                            latestSenderId = lm?.optString("sender_device_id", "").orEmpty(),
                            latestCreatedAtMs = lm?.let { TimeFormatter.parseIsoMs(it.optString("created_at", "")) } ?: 0L
                        )
                    )
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    /** Anonymous group pulse: counts only, never identities. */
    data class GroupPulse(val memberCount: Int, val onlineCount: Int, val typingCount: Int)

    suspend fun groupPulse(
        roomHash: String,
        myPhoneHash: String,
        authTokenHash: String
    ): ApiResult<GroupPulse> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
        }
        return when (val res = callRpc("wesal_group_pulse", body)) {
            is ApiResult.Success -> ApiResult.Success(
                GroupPulse(
                    memberCount = res.data.optInt("member_count", 0),
                    onlineCount = res.data.optInt("online_count", 0),
                    typingCount = res.data.optInt("typing_count", 0)
                )
            )
            is ApiResult.Error -> res
        }
    }

    suspend fun setGroupPulseMode(
        myPhoneHash: String,
        authTokenHash: String,
        mode: Int
    ): ApiResult<Unit> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_mode", mode)
        }
        return when (val res = callRpc("wesal_set_group_pulse_mode", body)) {
            is ApiResult.Success -> ApiResult.Success(Unit)
            is ApiResult.Error -> res
        }
    }

    suspend fun groupMembers(
        roomHash: String,
        myPhoneHash: String,
        authTokenHash: String
    ): ApiResult<GroupInfo> {
        val body = JSONObject().apply {
            put("p_room_hash", roomHash)
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
        }
        return when (val res = callRpc("wesal_group_members", body)) {
            is ApiResult.Success -> {
                val arr = res.data.optJSONArray("members") ?: JSONArray()
                val out = ArrayList<GroupMember>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out.add(
                        GroupMember(
                            accountId = o.optString("account_id", ""),
                            phoneHash = o.optString("phone_hash", ""),
                            phoneDisplay = o.optString("phone_display", ""),
                            displayName = o.optString("display_name", ""),
                            isCreator = o.optBoolean("is_creator", false),
                            role = o.optString("role", if (o.optBoolean("is_creator", false)) "owner" else "member"),
                            muted = o.optBoolean("muted", false)
                        )
                    )
                }
                ApiResult.Success(GroupInfo(out, res.data.optBoolean("admins_only", false)))
            }
            is ApiResult.Error -> res
        }
    }

    /** Admin action on a group member: kick | promote | demote (server-checked). */
    suspend fun groupAdminAction(myPhoneHash: String, authTokenHash: String, roomHash: String, targetAccountId: String, action: String): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_room_hash", roomHash)
            put("p_target_account_id", targetAccountId)
            put("p_action", action)
        }
        return when (val res = callRpc("wesal_group_admin_action", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("ok", false))
            is ApiResult.Error -> res
        }
    }

    /** Group admin power: delete anyone's message for everyone (server-checked). */
    suspend fun adminDeleteMessage(myPhoneHash: String, authTokenHash: String, roomHash: String, messageId: Long): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_room_hash", roomHash)
            put("p_message_id", messageId)
        }
        return when (val res = callRpc("wesal_admin_delete_message", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("ok", false))
            is ApiResult.Error -> res
        }
    }

    /** Toggles "only admins can post" for a group (server-checked + enforced). */
    suspend fun setGroupAdminsOnly(myPhoneHash: String, authTokenHash: String, roomHash: String, enabled: Boolean): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_room_hash", roomHash)
            put("p_enabled", enabled)
        }
        return when (val res = callRpc("wesal_set_group_admins_only", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("admins_only", enabled))
            is ApiResult.Error -> res
        }
    }

    suspend fun setBlock(
        myPhoneHash: String,
        authTokenHash: String,
        targetPhoneHash: String,
        blocked: Boolean
    ): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_target_phone_hash", targetPhoneHash)
            put("p_blocked", blocked)
        }
        return when (val res = callRpc("wesal_set_block", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("blocked", blocked))
            is ApiResult.Error -> res
        }
    }

    /**
     * Removes a friend for good: the friendship goes away on the
     * server, so the person does not come back with the next sync.
     */
    suspend fun removeFriend(
        myPhoneHash: String,
        authTokenHash: String,
        targetPhoneHash: String
    ): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_target_phone_hash", targetPhoneHash)
        }
        return when (val res = callRpc("wesal_remove_friend", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("ok", false))
            is ApiResult.Error -> res
        }
    }

    /** Saves the preferences of the account, so they follow it. */
    suspend fun setAccountSettings(
        myPhoneHash: String,
        authTokenHash: String,
        settings: org.json.JSONObject
    ): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_settings", settings)
        }
        return when (val res = callRpc("wesal_set_account_settings", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("ok", false))
            is ApiResult.Error -> res
        }
    }

    /** The preferences of the account. */
    suspend fun getAccountSettings(
        myPhoneHash: String,
        authTokenHash: String
    ): ApiResult<org.json.JSONObject> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
        }
        return when (val res = callRpc("wesal_get_account_settings", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optJSONObject("settings") ?: org.json.JSONObject())
            is ApiResult.Error -> res
        }
    }

    /** The people that were removed — they stay out of the friends list. */
    suspend fun listRemovedFriends(
        myPhoneHash: String,
        authTokenHash: String
    ): ApiResult<Set<String>> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
        }
        return when (val res = callRpc("wesal_list_removed_friends", body)) {
            is ApiResult.Success -> {
                val arr = res.data.optJSONArray("removed") ?: JSONArray()
                val out = LinkedHashSet<String>()
                for (i in 0 until arr.length()) {
                    val h = arr.optString(i)
                    if (h.isNotBlank()) out.add(h)
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    /** Privacy: hide/show my last-seen & online state for everyone (enforced server-side). */
    suspend fun setPrivacy(
        myPhoneHash: String,
        authTokenHash: String,
        hideLastSeen: Boolean
    ): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_hide_last_seen", hideLastSeen)
        }
        return when (val res = callRpc("wesal_set_privacy", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("hide_last_seen", hideLastSeen))
            is ApiResult.Error -> res
        }
    }

    /** Account privacy: private accounts require an accepted friend request before new DMs. */
    suspend fun setAccountPrivacy(
        myPhoneHash: String,
        authTokenHash: String,
        isPrivate: Boolean
    ): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_is_private", isPrivate)
        }
        return when (val res = callRpc("wesal_set_account_privacy", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("is_private", isPrivate))
            is ApiResult.Error -> res
        }
    }

    /** Ghost mode: invisible in directory/search/contacts-sync to non-friends. */
    suspend fun setHiddenMode(
        myPhoneHash: String,
        authTokenHash: String,
        hidden: Boolean
    ): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_hidden", hidden)
        }
        return when (val res = callRpc("wesal_set_hidden_mode", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("hidden_mode", hidden))
            is ApiResult.Error -> res
        }
    }

    // --- Statuses (stories): E2EE with a per-status key wrapped per friend ---

    suspend fun postStatus(
        myPhoneHash: String,
        authTokenHash: String,
        payloadEnc: String,
        keySalt: String,
        expiresHours: Int,
        keys: List<StatusKeyInput>,
        /**
         * The real progress of the upload: 0..1 of the bytes that
         * actually left the phone. A status carries a whole picture, so
         * a bar that only follows the clock would lie.
         */
        onProgress: ((Float) -> Unit)? = null
    ): ApiResult<Long> {
        val arr = JSONArray()
        for (k in keys) {
            arr.put(JSONObject().apply {
                put("viewer_hash", k.viewerHash)
                put("wrapped_key_enc", k.wrappedKeyEnc)
            })
        }
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_payload_enc", payloadEnc)
            put("p_key_salt", keySalt)
            put("p_expires_hours", expiresHours)
            put("p_keys", arr)
        }
        return when (val res = callRpc("wesal_post_status", body, onProgress)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optLong("id", 0L))
            is ApiResult.Error -> res
        }
    }

    suspend fun listStatuses(myPhoneHash: String, authTokenHash: String): ApiResult<List<StatusPost>> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
        }
        return when (val res = callRpc("wesal_list_statuses", body)) {
            is ApiResult.Success -> {
                val arr = res.data.optJSONArray("statuses") ?: JSONArray()
                val out = ArrayList<StatusPost>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    out.add(
                        StatusPost(
                            id = o.optLong("id", 0L),
                            ownerHash = o.optString("owner_hash", ""),
                            ownerName = o.optString("owner_name", ""),
                            ownerPhoneDisplay = o.optString("owner_phone_display", ""),
                            ownerPubSpki = o.optString("owner_pub_spki", ""),
                            payloadEnc = o.optString("payload_enc", ""),
                            wrappedKeyEnc = o.optString("wrapped_key_enc", ""),
                            keySalt = o.optString("key_salt", ""),
                            mine = o.optBoolean("mine", false),
                            ownerAvatarVer = o.optLong("owner_avatar_ver", 0L),
                            createdAtMs = TimeFormatter.parseIsoMs(o.optString("created_at", "")),
                            expiresAtMs = TimeFormatter.parseIsoMs(o.optString("expires_at", ""))
                        )
                    )
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun deleteStatus(myPhoneHash: String, authTokenHash: String, statusId: Long): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_status_id", statusId)
        }
        return when (val res = callRpc("wesal_delete_status", body)) {
            is ApiResult.Success -> ApiResult.Success(true)
            is ApiResult.Error -> res
        }
    }

    // --- Discover people + friend requests + status views/likes ---

    /**
     * The accepted friends — the only people a status may be shared
     * with, and the only people whose statuses are shown.
     *
     * The server knows the truth here (a request that was really
     * accepted); a DM or a contact on the phone is not a friendship.
     */
    suspend fun listFriends(myPhoneHash: String, authTokenHash: String): ApiResult<List<StatusFriend>> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
        }
        return when (val res = callRpc("wesal_list_friends", body)) {
            is ApiResult.Success -> {
                val arr = res.data.optJSONArray("friends") ?: JSONArray()
                val out = ArrayList<StatusFriend>(arr.length())
                for (i in 0 until arr.length()) {
                    val u = arr.optJSONObject(i) ?: continue
                    out.add(
                        StatusFriend(
                            phoneHash = u.optString("phone_hash", ""),
                            displayName = u.optString("display_name", ""),
                            phoneDisplay = u.optString("phone_display", ""),
                            about = u.optString("about", ""),
                            identityPubSpki = u.optString("identity_pub_spki", ""),
                            isOnline = u.optBoolean("is_online", false),
                            // Strict: a hidden last seen must never look
                            // like "just now".
                            lastSeenAtMs = TimeFormatter.parseIsoToMillisOrNull(u.optString("last_seen_at", ""))
                                ?.takeIf { it > 0L } ?: 0L,
                            activeStatuses = u.optInt("active_statuses", 0)
                        )
                    )
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun sendFriendRequest(
        myPhoneHash: String,
        authTokenHash: String,
        targetHash: String,
        introMessageEnc: String? = null,
        introClientMsgId: String? = null
    ): ApiResult<Boolean> {
        val hasIntroMessage = !introMessageEnc.isNullOrBlank()
        val hasIntroClientId = !introClientMsgId.isNullOrBlank()
        if (hasIntroMessage != hasIntroClientId) {
            return ApiResult.Error(
                "invalid_friend_request_intro",
                "Encrypted introduction and client message id must be supplied together"
            )
        }
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_target_hash", targetHash)
            // Keep the legacy 3-argument RPC signature for normal requests.
            // The expanded signature is only sent when the proposed intro
            // feature has both values; it requires a matching backend rollout.
            if (hasIntroMessage) {
                put("p_intro_message_enc", introMessageEnc)
                put("p_intro_client_msg_id", introClientMsgId)
            }
        }
        return when (val res = callRpc("wesal_send_friend_request", body)) {
            is ApiResult.Success -> ApiResult.Success(true)
            is ApiResult.Error -> res
        }
    }

    suspend fun listFriendRequests(myPhoneHash: String, authTokenHash: String): ApiResult<List<FriendRequestUser>> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
        }
        return when (val res = callRpc("wesal_list_friend_requests", body)) {
            is ApiResult.Success -> {
                val arr = res.data.optJSONArray("requests") ?: JSONArray()
                val out = ArrayList<FriendRequestUser>(arr.length())
                for (i in 0 until arr.length()) {
                    val u = arr.optJSONObject(i) ?: continue
                    out.add(
                        FriendRequestUser(
                            phoneHash = u.optString("phone_hash", ""),
                            displayName = u.optString("display_name", ""),
                            about = u.optString("about", ""),
                            identityPubSpki = u.optString("identity_pub_spki", ""),
                            createdAtMs = TimeFormatter.parseIsoMs(u.optString("created_at", "")),
                            introMessageEnc = u.optString("intro_message_enc", ""),
                            avatarB64 = u.optString("avatar_b64", ""),
                            avatarVer = u.optLong("avatar_ver", 0L)
                        )
                    )
                }
                ApiResult.Success(out.filter { it.phoneHash.isNotBlank() })
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun respondFriendRequest(myPhoneHash: String, authTokenHash: String, fromHash: String, accept: Boolean): ApiResult<Boolean> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_from_hash", fromHash)
            put("p_accept", accept)
        }
        return when (val res = callRpc("wesal_respond_friend_request", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optBoolean("ok", false))
            is ApiResult.Error -> res
        }
    }

    /** Uploads (or clears, with empty text) my public profile avatar. Returns the new version. */
    suspend fun setAvatar(myPhoneHash: String, authTokenHash: String, avatarB64: String, avatarUrl: String?): ApiResult<Long> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_avatar_b64", avatarB64)
            put("p_avatar_url", avatarUrl ?: JSONObject.NULL)
        }
        return when (val res = callRpc("wesal_set_avatar", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optLong("avatar_ver", 0L))
            // Older deployed DBs may not yet expose the four-argument RPC in
            // PostgREST's schema cache. Retry the compatible three-argument RPC;
            // it stores the same account-bound image bytes without the optional URL.
            // Also handle deployments with the older, over-escaped URL validator.
            is ApiResult.Error -> if (
                res.code == "invalid_avatar_url" ||
                res.code == "http_404" ||
                res.message.contains("PGRST202", ignoreCase = true) ||
                res.message.contains("function public.wesal_set_avatar", ignoreCase = true)
            ) {
                val legacyBody = JSONObject().apply {
                    put("p_phone_hash", myPhoneHash)
                    put("p_auth_token_hash", authTokenHash)
                    put("p_avatar_b64", avatarB64)
                }
                when (val fallback = callRpc("wesal_set_avatar", legacyBody)) {
                    is ApiResult.Success -> ApiResult.Success(fallback.data.optLong("avatar_ver", 0L))
                    is ApiResult.Error -> fallback
                }
            } else res
        }
    }

    /** Fetches public avatars for a batch of user hashes (only users who have one). */
    suspend fun getAvatars(myPhoneHash: String, authTokenHash: String, hashes: List<String>): ApiResult<List<AvatarInfo>> {
        val arr = JSONArray()
        for (h in hashes.take(50)) arr.put(h)
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_hashes", arr)
        }
        return when (val res = callRpc("wesal_get_avatars", body)) {
            is ApiResult.Success -> {
                val items = res.data.optJSONArray("avatars") ?: JSONArray()
                val out = ArrayList<AvatarInfo>(items.length())
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i) ?: continue
                    out.add(
                        AvatarInfo(
                            phoneHash = o.optString("phone_hash", ""),
                            avatarVer = o.optLong("avatar_ver", 0L),
                            avatarB64 = o.optString("avatar_b64", ""),
                            avatarUrl = o.optString("avatar_url", "")
                        )
                    )
                }
                ApiResult.Success(out.filter { it.phoneHash.isNotBlank() && it.avatarB64.isNotBlank() })
            }
            is ApiResult.Error -> res
        }
    }

    /** Records a status view, or toggles a like. Returns fresh counts. */
    suspend fun statusEvent(myPhoneHash: String, authTokenHash: String, statusId: Long, kind: String): ApiResult<StatusSocial> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_status_id", statusId)
            put("p_kind", kind)
        }
        return when (val res = callRpc("wesal_status_event", body)) {
            is ApiResult.Success -> ApiResult.Success(
                StatusSocial(
                    statusId = statusId,
                    mine = res.data.optBoolean("mine", false),
                    views = res.data.optInt("views", 0),
                    likes = res.data.optInt("likes", 0),
                    likedByMe = res.data.optBoolean("liked", false)
                )
            )
            is ApiResult.Error -> res
        }
    }

    /** Views/likes (and viewer names for my own statuses) for a batch of status ids. */
    suspend fun statusSocial(myPhoneHash: String, authTokenHash: String, statusIds: List<Long>): ApiResult<List<StatusSocial>> {
        val arr = JSONArray()
        for (id in statusIds.take(60)) arr.put(id)
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_status_ids", arr)
        }
        return when (val res = callRpc("wesal_status_social", body)) {
            is ApiResult.Success -> {
                val items = res.data.optJSONArray("items") ?: JSONArray()
                val out = ArrayList<StatusSocial>(items.length())
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i) ?: continue
                    val viewersArr = o.optJSONArray("viewers") ?: JSONArray()
                    val viewers = ArrayList<StatusViewerInfo>(viewersArr.length())
                    for (j in 0 until viewersArr.length()) {
                        val v = viewersArr.optJSONObject(j) ?: continue
                        viewers.add(
                            StatusViewerInfo(
                                phoneHash = v.optString("phone_hash", ""),
                                displayName = v.optString("display_name", ""),
                                atMs = TimeFormatter.parseIsoMs(v.optString("at", ""))
                            )
                        )
                    }
                    out.add(
                        StatusSocial(
                            statusId = o.optLong("status_id", 0L),
                            mine = o.optBoolean("mine", false),
                            views = o.optInt("views", 0),
                            likes = o.optInt("likes", 0),
                            likedByMe = o.optBoolean("liked_by_me", false),
                            viewers = viewers,
                            likers = run {
                                val arrL = o.optJSONArray("likers") ?: JSONArray()
                                val listL = ArrayList<StatusViewerInfo>(arrL.length())
                                for (j in 0 until arrL.length()) {
                                    val v = arrL.optJSONObject(j) ?: continue
                                    listL.add(
                                        StatusViewerInfo(
                                            phoneHash = v.optString("phone_hash", ""),
                                            displayName = v.optString("display_name", ""),
                                            atMs = TimeFormatter.parseIsoMs(v.optString("at", ""))
                                        )
                                    )
                                }
                                listL
                            }
                        )
                    )
                }
                ApiResult.Success(out)
            }
            is ApiResult.Error -> res
        }
    }

    /** Sets (or clears) a group's public photo. Members only (server-checked). */
    suspend fun setGroupAvatar(myPhoneHash: String, authTokenHash: String, deviceId: String, roomHash: String, avatarB64: String): ApiResult<Long> {
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_device_id", deviceId)
            put("p_room_hash", roomHash)
            put("p_avatar_b64", avatarB64)
        }
        return when (val res = callRpc("wesal_set_group_avatar", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optLong("avatar_ver", 0L))
            is ApiResult.Error -> res
        }
    }

    /** Fetches group photos for groups I belong to. */
    suspend fun getGroupAvatars(myPhoneHash: String, authTokenHash: String, deviceId: String, roomHashes: List<String>): ApiResult<List<GroupAvatarInfo>> {
        val arr = JSONArray()
        for (h in roomHashes.take(50)) arr.put(h)
        val body = JSONObject().apply {
            put("p_phone_hash", myPhoneHash)
            put("p_auth_token_hash", authTokenHash)
            put("p_device_id", deviceId)
            put("p_room_hashes", arr)
        }
        return when (val res = callRpc("wesal_get_group_avatars", body)) {
            is ApiResult.Success -> {
                val items = res.data.optJSONArray("avatars") ?: JSONArray()
                val out = ArrayList<GroupAvatarInfo>(items.length())
                for (i in 0 until items.length()) {
                    val o = items.optJSONObject(i) ?: continue
                    out.add(GroupAvatarInfo(o.optString("room_hash", ""), o.optLong("avatar_ver", 0L), o.optString("avatar_b64", "")))
                }
                ApiResult.Success(out.filter { it.roomHash.isNotBlank() && it.avatarB64.isNotBlank() })
            }
            is ApiResult.Error -> res
        }
    }

    private fun parsePhoneUser(u: JSONObject, fallbackRoomHash: String): PhoneUser = PhoneUser(
        phoneHash = u.getString("phone_hash"),
        phoneDisplay = u.optString("phone_display", ""),
        displayName = u.optString("display_name", ""),
        about = u.optString("about", ""),
        identityPubSpki = u.optString("identity_pub_spki", ""),
        isOnline = u.optBoolean("is_online", false),
        // The STRICT parser: the lenient one falls back to the local
        // clock, which made the app show "last seen just now" for
        // somebody who hid their last seen.
        lastSeenAtMs = TimeFormatter.parseIsoToMillisOrNull(u.optString("last_seen_at", ""))
            ?.takeIf { it > 0L } ?: 0L,
        roomHash = u.optString("room_hash", fallbackRoomHash).ifBlank { fallbackRoomHash },
        isFriend = u.optBoolean("is_friend", false),
        iBlocked = u.optBoolean("i_blocked", false),
        blockedMe = u.optBoolean("blocked_me", false),
        isPrivate = u.optBoolean("is_private", false)
    )

    // --- Zero-Code Automatic Pairing (ECDH P-256) ---

    suspend fun pairAutoHeartbeat(
        deviceId: String,
        name: String,
        pubSpki: String,
        autoKnock: Boolean = true,
        pinCode: String? = null
    ): ApiResult<PairHeartbeatResult> {
        val body = JSONObject().apply {
            put("p_device_id", deviceId)
            put("p_name", name)
            put("p_pub_spki", pubSpki)
            put("p_auto_knock", autoKnock)
            put("p_pin_code", pinCode ?: JSONObject.NULL)
        }
        return when (val res = callRpc("wesal_pair_auto_heartbeat", body)) {
            is ApiResult.Success -> {
                val o = res.data
                val nearbyArr = o.optJSONArray("nearby_hosts") ?: JSONArray()
                val nearby = ArrayList<NearbyHost>(nearbyArr.length())
                for (i in 0 until nearbyArr.length()) {
                    val item = nearbyArr.getJSONObject(i)
                    nearby.add(
                        NearbyHost(
                            pairId = item.optString("pair_id", ""),
                            hostName = item.optString("host_name", "جهاز")
                        )
                    )
                }
                ApiResult.Success(
                    PairHeartbeatResult(
                        mode = o.optString("mode", "waiting"),
                        pairId = o.optString("pair_id", ""),
                        pinCode = o.optString("pin_code", ""),
                        hostName = o.optString("host_name", ""),
                        hostPubSpki = o.optString("host_pub_spki", ""),
                        guestDeviceId = o.optString("guest_device_id", ""),
                        guestName = o.optString("guest_name", ""),
                        guestPubSpki = o.optString("guest_pub_spki", ""),
                        roomHash = o.optString("room_hash", ""),
                        nearbyHosts = nearby
                    )
                )
            }
            is ApiResult.Error -> res
        }
    }

    suspend fun pairKnock(
        pairId: String,
        guestDeviceId: String,
        guestName: String,
        guestPubSpki: String
    ): ApiResult<String> {
        val body = JSONObject().apply {
            put("p_pair_id", pairId)
            put("p_guest_device_id", guestDeviceId)
            put("p_guest_name", guestName)
            put("p_guest_pub_spki", guestPubSpki)
        }
        return when (val res = callRpc("wesal_pair_knock", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optString("host_name", ""))
            is ApiResult.Error -> res
        }
    }

    suspend fun pairJoinPin(
        pinCode: String,
        guestDeviceId: String,
        guestName: String,
        guestPubSpki: String
    ): ApiResult<String> {
        val body = JSONObject().apply {
            put("p_pin_code", pinCode)
            put("p_guest_device_id", guestDeviceId)
            put("p_guest_name", guestName)
            put("p_guest_pub_spki", guestPubSpki)
        }
        return when (val res = callRpc("wesal_pair_join_pin", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optString("host_name", ""))
            is ApiResult.Error -> res
        }
    }

    suspend fun pairApprove(
        pairId: String,
        hostDeviceId: String,
        roomHash: String,
        hostNameEnc: String,
        guestNameEnc: String
    ): ApiResult<String> {
        val body = JSONObject().apply {
            put("p_pair_id", pairId)
            put("p_host_device_id", hostDeviceId)
            put("p_room_hash", roomHash)
            put("p_host_name_enc", hostNameEnc)
            put("p_guest_name_enc", guestNameEnc)
        }
        return when (val res = callRpc("wesal_pair_approve", body)) {
            is ApiResult.Success -> ApiResult.Success(res.data.optString("room_hash", roomHash))
            is ApiResult.Error -> res
        }
    }

    suspend fun pairReject(pairId: String, hostDeviceId: String): ApiResult<Unit> {
        val body = JSONObject().apply {
            put("p_pair_id", pairId)
            put("p_host_device_id", hostDeviceId)
        }
        return when (val res = callRpc("wesal_pair_reject", body)) {
            is ApiResult.Success -> ApiResult.Success(Unit)
            is ApiResult.Error -> res
        }
    }

    suspend fun pairConsume(pairId: String, guestDeviceId: String): ApiResult<Unit> {
        val body = JSONObject().apply {
            put("p_pair_id", pairId)
            put("p_guest_device_id", guestDeviceId)
        }
        return when (val res = callRpc("wesal_pair_consume", body)) {
            is ApiResult.Success -> ApiResult.Success(Unit)
            is ApiResult.Error -> res
        }
    }

    suspend fun pairCancel(deviceId: String): ApiResult<Unit> {
        val body = JSONObject().apply {
            put("p_device_id", deviceId)
        }
        return when (val res = callRpc("wesal_pair_cancel", body)) {
            is ApiResult.Success -> ApiResult.Success(Unit)
            is ApiResult.Error -> res
        }
    }

    private fun parsePartner(o: JSONObject?): PartnerStatus? {
        if (o == null) return null
        // The STRICT parser: the lenient one falls back to the local
        // clock, which made the app say "last seen just now" for a
        // partner who never was seen — or who hid their last seen.
        val lastSeen = TimeFormatter.parseIsoToMillisOrNull(o.optString("last_seen_at"))
            ?.takeIf { it > 0L }
        return PartnerStatus(
            deviceId = o.optString("device_id", ""),
            displayNameEnc = o.optString("display_name_enc", ""),
            lastSeenMs = lastSeen ?: 0L,
            isOnline = o.optBoolean("is_online", false),
            isTyping = o.optBoolean("is_typing", false),
            isRecording = o.optBoolean("is_recording", false),
            lastReadMsgId = o.optLong("last_read_msg_id", 0L),
            lastSeenHidden = o.optBoolean("last_seen_hidden", false),
            hasLastSeen = o.optBoolean("has_last_seen", lastSeen != null)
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
                msgType = p.optString("k", raw.msgType).let {
                    if (it == "sticker") "image" else it
                },
                text = p.optString("t", ""),
                mediaBase64 = p.optString("m", ""),
                mediaMime = p.optString("mm", ""),
                fileName = p.optString("fn", ""),
                filePath = p.optString("fp", ""),
                fileSize = p.optLong("fs", 0L),
                isAi = p.optInt("ai", 0) == 1,
                durationSec = p.optInt("d", 0),
                disappearSec = p.optInt("x", 0),
                edited = p.optInt("e", 0) == 1,
                forwarded = p.optInt("fwd", 0) == 1,
                systemEvent = p.optString("sys", ""),
                locLat = p.optDouble("lat", 0.0),
                locLng = p.optDouble("lng", 0.0),
                pollQuestion = p.optJSONObject("poll")?.optString("q", "").orEmpty(),
                pollOptions = buildList {
                    val arr = p.optJSONObject("poll")?.optJSONArray("o")
                    if (arr != null) for (i in 0 until arr.length()) add(arr.optString(i, ""))
                },
                pollMulti = p.optJSONObject("poll")?.optInt("pm", 0) == 1,
                reply = ReplyRef.fromJson(p.optJSONObject("r")),
                threadRootId = p.optString("th", ""),
                callJson = p.optJSONObject("call")?.toString().orEmpty(),
                musicJson = p.optJSONObject("mu")?.toString().orEmpty(),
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

/**
 * A JSON array of plain strings as a Kotlin list.
 *
 * A missing array is an empty list, not a crash: the server sends the
 * field only when there is something in it.
 */
private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    val out = ArrayList<String>(length())
    for (i in 0 until length()) {
        val s = optString(i, "")
        if (s.isNotBlank()) out.add(s)
    }
    return out
}
