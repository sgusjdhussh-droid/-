package com.wesal.chat

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The opt-in persistent AI companion.
 *
 * The enabling phone is the companion operator: only that installation has
 * the per-room switch in LocalStore, so only it can start or stop the mode.
 * While enabled, newly arriving human messages in that exact room are given
 * (as a short recent transcript) to AiHelper and the answer is sent back as
 * a clearly marked AI message. AI/system/deleted/undecryptable messages are
 * never used as triggers, which prevents self-reply loops.
 */
object AiCompanionEngine {

    private val roomLocks = ConcurrentHashMap<String, Mutex>()

    fun isEligibleTrigger(message: ChatMessage): Boolean {
        if (message.isDeleted || message.decryptFailed || message.isAi) return false
        if (message.systemEvent.isNotBlank()) return false
        if (message.id < 0L) return false
        // Every real human message can wake the companion. Pure media is
        // labelled by type in the transcript; the prompt forbids pretending
        // to have heard/viewed content that was not supplied as text.
        return message.msgType in setOf("text", "image", "voice", "file") ||
            message.text.isNotBlank() ||
            message.pollQuestion.isNotBlank()
    }

    /**
     * The reply as an ORDINARY chat message.
     *
     * It is not a local note and not a system bubble: it travels the
     * normal encrypted path, everybody in the conversation sees it, and
     * it is marked as the third party so nobody mistakes it for a
     * human. The foreground and the background build it with the same
     * function, so both behave the same.
     */
    fun buildReplyMessage(
        text: String,
        myDeviceId: String,
        nowMs: Long = System.currentTimeMillis()
    ): ChatMessage = ChatMessage(
        id = 0L,
        rev = 0L,
        clientMsgId = UUID.randomUUID().toString(),
        senderDeviceId = myDeviceId,
        msgType = "text",
        text = text,
        isAi = true,
        createdAtMs = nowMs,
        sendState = SendState.SENDING
    )

    /**
     * Does this message mean "the human is here"?
     *
     * Everything a person writes does. The reply of the companion does
     * NOT: it is written by an automation in a conversation the human
     * may not even be looking at, so it must not move the human's
     * "last seen" and must not mark the chat as read — otherwise the
     * partner would believe the human is sitting right there.
     */
    fun carriesHumanPresence(message: ChatMessage): Boolean = !message.isAi

    suspend fun buildReply(
        store: LocalStore,
        room: SavedRoom,
        recentMessages: List<ChatMessage>,
        myDeviceId: String,
        nameForSender: (ChatMessage) -> String
    ): String? {
        val readable = recentMessages
            .filter { !it.isDeleted && !it.decryptFailed && it.systemEvent.isBlank() }
            .takeLast(12)
        if (readable.none { isEligibleTrigger(it) || it.id == 0L }) return null

        val transcript = readable.joinToString("\n") { message ->
            val body = when {
                message.isAi -> "🤖 وصال AI: ${message.text.take(500)}"
                message.pollQuestion.isNotBlank() ->
                    "${nameForSender(message)}: 📊 ${message.pollQuestion} (${message.pollOptions.joinToString(" / ")})"
                message.msgType == "file" ->
                    "${nameForSender(message)}: 📎 أرسل ملفًا (${message.fileName.ifBlank { "ملف" }})" +
                        if (message.text.isNotBlank()) " — ${message.text.take(300)}" else ""
                message.text.isNotBlank() -> "${nameForSender(message)}: ${message.text.take(600)}"
                message.msgType == "voice" -> "${nameForSender(message)}: 🎤 رسالة صوتية"
                message.msgType == "image" -> "${nameForSender(message)}: 📷 صورة"
                else -> "${nameForSender(message)}: ${message.summaryPreview().take(300)}"
            }
            body
        }
        if (transcript.isBlank()) return null

        val result = AiHelper.ask(
            store,
            AiHelper.buildCompanionPrompt(room.effectiveTitle(), transcript)
        )
        val answer = when (result) {
            is ApiResult.Success -> result.data
            is ApiResult.Error -> LocalAi.respond(transcript.substringAfterLast("\n"))
        }.trim()
        return answer.take(1800).ifBlank { null }
    }

    /** Background pass used by the delivery layer (the signal, not a poll). */
    suspend fun processEnabledRooms(context: Context, store: LocalStore) {
        val roomHashes = store.getAiCompanionRoomHashes()
        if (roomHashes.isEmpty()) return
        val deviceId = store.getOrCreateDeviceId()
        for (roomHash in roomHashes) {
            // The open chat owns its faster foreground loop; never race it.
            if (WesalApp.activeRoomHash == roomHash) continue
            val room = store.getRoom(roomHash) ?: continue
            val lock = roomLocks.getOrPut(roomHash) { Mutex() }
            if (!lock.tryLock()) continue
            try {
                processRoom(store, room, deviceId)
            } catch (_: Throwable) {
                // A failed background pass is retried by the next live poll.
            } finally {
                lock.unlock()
            }
        }
    }

    private suspend fun processRoom(store: LocalStore, room: SavedRoom, deviceId: String) {
        if (!store.isAiCompanionEnabled(room.roomHash)) return
        val afterRev = store.getLastRev(room.roomHash)
        val sync = SupabaseApi.syncRoom(
            roomHash = room.roomHash,
            deviceId = deviceId,
            afterRev = afterRev,
            passive = true,
            limit = 150
        )
        if (sync !is ApiResult.Success) return
        val data = sync.data

        val decrypted = withContext(Dispatchers.Default) {
            data.messages.map {
                SupabaseApi.decryptRawMessage(it, room.normalizedSecret, room.roomHash)
            }
        }

        val mergedByKey = LinkedHashMap<String, ChatMessage>()
        for (message in store.loadCachedMessages(room.roomHash)) {
            mergedByKey[messageKey(message)] = message
        }
        if (data.clearedBeforeId > 0L) {
            val iterator = mergedByKey.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().value.id in 1..data.clearedBeforeId) iterator.remove()
            }
        }
        for (message in decrypted) mergedByKey[messageKey(message)] = message

        if (data.maxRev > afterRev) store.setLastRev(room.roomHash, data.maxRev)

        val handledBefore = store.getAiCompanionLastHandledId(room.roomHash)

        val merged = mergedByKey.values.sortedWith(
            compareBy<ChatMessage> { if (it.id > 0L) 0 else 1 }
                .thenBy { if (it.id > 0L) it.id else it.createdAtMs }
                .thenBy { it.createdAtMs }
        )
        store.saveCachedMessages(room.roomHash, merged)

        // Inspect the merged cache too: the foreground chat may have already
        // advanced lastRev and then been closed before its debounced reply.
        val candidates = merged
            .filter { it.id > handledBefore && isEligibleTrigger(it) }
            .sortedBy { it.id }

        if (candidates.isEmpty()) return

        val answer = buildReply(store, room, merged, deviceId) { message ->
            when {
                message.isAi -> "وصال AI"
                message.senderDeviceId == deviceId -> "المشغّل"
                room.isGroup -> "عضو"
                else -> room.effectiveTitle()
            }
        }
        // Even a blank/failed AI generation is consumed once; otherwise a
        // background poll would retry the same message forever.
        if (answer.isNullOrBlank()) {
            store.setAiCompanionLastHandledId(room.roomHash, candidates.maxOf { it.id })
            return
        }

        val aiMessage = buildReplyMessage(answer, deviceId)
        val key = CryptoManager.deriveAesKey(room.normalizedSecret, room.roomHash)
        val encrypted = withContext(Dispatchers.Default) {
            CryptoManager.encryptString(aiMessage.toPayloadJson(), key)
        }
        val sent = SupabaseApi.sendMessage(
            roomHash = room.roomHash,
            deviceId = deviceId,
            clientMsgId = aiMessage.clientMsgId,
            msgType = aiMessage.msgType,
            payloadEnc = encrypted,
            // The reply is a normal chat message — everybody sees it and
            // it travels the normal encrypted path. But it is written by
            // the companion, not by the human, so it must not move the
            // human's "last seen" and must not mark the chat as read:
            // otherwise the partner would think the operator is sitting
            // in that conversation right now.
            presence = carriesHumanPresence(aiMessage),
            phoneHash = store.getMyPhoneHash(),
            authTokenHash = store.getAuthTokenHash()
        )
        if (sent is ApiResult.Success) {
            val saved = aiMessage.copy(
                id = sent.data.id,
                rev = sent.data.rev,
                createdAtMs = sent.data.createdAtMs,
                sendState = SendState.SENT
            )
            val withReply = (merged + saved).sortedBy { if (it.id > 0L) it.id else Long.MAX_VALUE }
            store.saveCachedMessages(room.roomHash, withReply)
            store.setAiCompanionLastHandledId(room.roomHash, candidates.maxOf { it.id })
            store.updateRoom(room.roomHash) { current ->
                current.copy(
                    // A locked chat shows nothing of its content.
                    lastPreview = if (store.isChatLocked(room.roomHash)) {
                        store.lockedChatPreview()
                    } else "🤖 ${answer.take(110)}",
                    lastMessageAt = maxOf(current.lastMessageAt, saved.createdAtMs),
                    lastMessageId = maxOf(current.lastMessageId, saved.id),
                    lastMsgMine = true,
                    lastMsgRead = false
                )
            }
        }
    }

    private fun messageKey(message: ChatMessage): String = when {
        message.id > 0L -> "id:${message.id}"
        message.clientMsgId.isNotBlank() -> "client:${message.senderDeviceId}:${message.clientMsgId}"
        else -> "time:${message.createdAtMs}:${message.text.hashCode()}"
    }
}
