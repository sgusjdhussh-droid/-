package com.wesal.chat

import android.content.Context

/**
 * Turns what the device already holds into «ملخص اللي فاتك امبارح».
 *
 * This is the only impure part of the feature: it reads the local room
 * cache, hands the messages to the pure [DailyDigestBuilder], and writes
 * the result back to the device. There is no network call anywhere in
 * this file — the summary is built from messages that were already
 * decrypted and cached on this phone.
 */
object DigestEngine {

    /** The notification id of the daily summary. */
    val NOTIFICATION_ID: Int = DigestPeriod.DAY.notificationId

    /**
     * Builds the digest of a period out of the local cache.
     *
     * The coverage is exactly what the device holds: a conversation that
     * was opened here is summarized from its cached history, while one
     * that was never opened contributes only the last message the device
     * already knows — and the summary marks that count as a floor instead
     * of pretending it is the whole story.
     */
    fun build(
        context: Context,
        window: DigestWindow,
        period: DigestPeriod = DigestPeriod.DAY
    ): DailyDigest {
        val store = LocalStore(context)
        val deviceId = store.getOrCreateDeviceId()
        val sources = ArrayList<DigestRoomSource>()

        for (room in store.getRooms()) {
            // A PIN-locked chat stays locked: its content never leaks into
            // the summary — not even into a summary shown on this phone.
            if (store.isChatLocked(room.roomHash)) continue

            val cached = store.loadCachedMessages(room.roomHash)
            val messages = ArrayList<DigestMessageSource>(cached.size)
            for (m in cached) {
                if (!window.contains(m.createdAtMs)) continue
                val mine = m.senderDeviceId.isNotBlank() && m.senderDeviceId == deviceId
                val text = digestText(m)
                messages.add(
                    DigestMessageSource(
                        text = text.orEmpty(),
                        atMs = m.createdAtMs,
                        mine = mine,
                        readable = text != null
                    )
                )
            }

            // The room was never opened on this phone, so its history was
            // never cached — but the room list already holds the decrypted
            // last message. When that message belongs to the period, the
            // period had at least that one message: say so honestly
            // instead of pretending the conversation was silent. The
            // count then becomes a floor, and the summary marks it.
            var approximate = false
            val newestCached = messages.maxOfOrNull { it.atMs } ?: 0L
            if (room.lastMessageAt > newestCached && window.contains(room.lastMessageAt)) {
                val preview = room.lastPreview.trim()
                if (preview.isNotEmpty()) {
                    messages.add(
                        DigestMessageSource(
                            text = preview,
                            atMs = room.lastMessageAt,
                            mine = room.lastMsgMine,
                            readable = true
                        )
                    )
                    approximate = true
                }
            }

            if (messages.isEmpty()) continue
            sources.add(
                DigestRoomSource(
                    roomHash = room.roomHash,
                    title = room.effectiveTitle(),
                    messages = messages,
                    previewOnly = approximate
                )
            )
        }

        return DailyDigestBuilder.build(sources, window, period = period)
    }

    /**
     * Builds the digest of a period and remembers it on the device.
     *
     * Returns null when a summary for that period was already produced —
     * one summary per day, one per week, never two. [force] rebuilds it
     * anyway (the user asked for it) but still updates the stored copy.
     *
     * [markProduced] is what separates the two callers: the scheduled
     * worker marks the period as done, while the user simply opening the
     * screen does not — otherwise looking at the summary would silently
     * cancel tonight's notification.
     */
    fun buildAndStore(
        context: Context,
        period: DigestPeriod,
        nowMs: Long = System.currentTimeMillis(),
        force: Boolean = false,
        markProduced: Boolean = true
    ): DailyDigest? {
        val store = LocalStore(context)
        val zone = java.util.TimeZone.getDefault()
        val window = DigestWindows.windowFor(period, nowMs, zone)
        val lastKey = store.getDigestPeriodKey(period.id)
        if (markProduced && !force &&
            !DigestWindows.shouldProduce(period, lastKey, nowMs, zone)
        ) {
            return null
        }
        val digest = build(context, window, period)
        if (markProduced) {
            store.setDigestPeriodKey(period.id, DigestWindows.dayKeyOf(nowMs, zone))
        }
        store.setLastDigestJson(digest.toJson().toString())
        return digest
    }

    /** The stored summary, when it is still about the period we want. */
    fun storedDigest(
        context: Context,
        period: DigestPeriod,
        nowMs: Long = System.currentTimeMillis()
    ): DailyDigest? {
        val store = LocalStore(context)
        val zone = java.util.TimeZone.getDefault()
        val window = DigestWindows.windowFor(period, nowMs, zone)
        val raw = store.getLastDigestJson() ?: return null
        val digest = DailyDigest.fromJson(org.json.JSONObject(raw)) ?: return null
        if (digest.period != period) return null
        if (digest.dayKey != window.dayKey) return null
        return digest
    }

    /**
     * The readable line for one message, or null when the message carries
     * nothing a summary can honestly mention (deleted, call signalling,
     * system events).
     */
    private fun digestText(m: ChatMessage): String? {
        if (m.isDeleted) return null
        if (m.callJson.isNotBlank()) return null
        if (m.systemEvent.isNotBlank()) return null
        if (m.pollQuestion.isNotBlank()) {
            val options = m.pollOptions.joinToString(" / ")
            return if (options.isBlank()) "📊 ${m.pollQuestion}" else "📊 ${m.pollQuestion} — $options"
        }
        return when (m.msgType) {
            "text" -> m.text.ifBlank { null }
            "image" -> if (m.text.isNotBlank()) "📷 صورة — ${m.text}" else "📷 صورة"
            "voice" -> "🎤 رسالة صوتية"
            "file" -> if (m.fileName.isNotBlank()) "📎 ${m.fileName}" else "📎 ملف"
            "sticker" -> "✨ استيكر"
            "location" -> "📍 موقع"
            "music" -> "🎵 أغنية"
            else -> m.text.ifBlank { null }
        }
    }
}
