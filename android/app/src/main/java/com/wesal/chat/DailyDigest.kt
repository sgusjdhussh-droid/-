package com.wesal.chat

import org.json.JSONArray
import org.json.JSONObject

/**
 * «ملخص اللي فاتك امبارح» — the daily summary.
 *
 * Everything in this file is pure and offline: the digest is built from
 * messages that are already on the device, ranked by the same extractive
 * engine the in-app «لخّص ما فاتني» uses, and rendered here. No network,
 * no server, no account — a summary the phone can produce with the radio
 * off.
 *
 * The model is deliberately decoupled from [SavedRoom]/[ChatMessage] so
 * the whole thing is unit-testable on the JVM.
 */

/** One message, as the digest sees it. */
data class DigestMessageSource(
    val text: String,
    val atMs: Long,
    /** True when this device sent it. */
    val mine: Boolean,
    /** False for media/system messages that carry no readable text. */
    val readable: Boolean = true
)

/** One conversation, as the digest sees it. */
data class DigestRoomSource(
    val roomHash: String,
    val title: String,
    val messages: List<DigestMessageSource>,
    /**
     * True when only the conversation's last known message could be used
     * (the room was never opened, so its history was never cached). The
     * day then holds at least that one message — the count is a floor,
     * not a total, and the summary says so.
     */
    val previewOnly: Boolean = false
)

/** What one conversation contributed to the day. */
data class DigestRoomEntry(
    val roomHash: String,
    val title: String,
    val messageCount: Int,
    val incomingCount: Int,
    val outgoingCount: Int,
    val points: List<String>,
    val questions: List<String>,
    val lastMessageAtMs: Long,
    /** True when the count is a floor, not the real total. */
    val approximate: Boolean = false
)

/** The whole period, summarized. */
data class DailyDigest(
    val dayKey: String,
    val windowStartMs: Long,
    val windowEndMs: Long,
    val rooms: List<DigestRoomEntry>,
    val totalMessages: Int,
    /** Which stretch of days this summary covers. */
    val period: DigestPeriod = DigestPeriod.DAY
) {
    val totalRooms: Int get() = rooms.size

    /** True when the day had nothing worth reporting. */
    val isEmpty: Boolean get() = rooms.isEmpty()

    val totalQuestions: Int get() = rooms.sumOf { it.questions.size }

    /** The one-line version that fits in a notification. */
    fun notificationText(): String {
        if (isEmpty) return period.emptyText
        val sb = StringBuilder()
        if (rooms.any { it.approximate }) sb.append("${totalMessages}+")
        else sb.append(totalMessages)
        sb.append(" رسالة في ${totalRooms} محادثة")
        if (totalQuestions > 0) sb.append(" • ${totalQuestions} سؤال محتاج رد")
        return sb.toString()
    }

    /** The full, human-readable version (in-app sheet + notification body). */
    fun fullText(maxRooms: Int = 6): String {
        if (isEmpty) return "📋 ${period.title}\n\n${period.emptyText}"
        val sb = StringBuilder()
        sb.append("📋 ${period.title} — ${totalMessages} رسالة في ${totalRooms} محادثة\n")
        for (room in rooms.take(maxRooms)) {
            sb.append("\n👤 ${room.title} (${room.messageCount}")
            if (room.approximate) sb.append("+") 
            sb.append(" رسالة")
            if (room.incomingCount > 0) sb.append(" • ${room.incomingCount} وصلتك")
            if (room.outgoingCount > 0) sb.append(" • ${room.outgoingCount} بعتها")
            sb.append(")\n")
            for (p in room.points) sb.append("• ").append(p).append('\n')
            for (q in room.questions) sb.append("❓ ").append(q).append('\n')
        }
        val hidden = totalRooms - minOf(maxRooms, totalRooms)
        if (hidden > 0) sb.append("\n… وكمان $hidden محادثة تانية")
        sb.append("\n\n🔒 ملخص محلي على جهازك — تفاصيل المحادثات نفسها ما خرجتش من الموبايل")
        if (rooms.any { it.approximate }) {
            sb.append("\nℹ️ المحادثات المعلّمة بـ (+) ظهرت بآخر رسالة متسجّلة عندك بس.")
        }
        return sb.toString().trim()
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("dayKey", dayKey)
        put("windowStartMs", windowStartMs)
        put("windowEndMs", windowEndMs)
        put("totalMessages", totalMessages)
        put("period", period.id)
        val arr = JSONArray()
        for (room in rooms) {
            arr.put(JSONObject().apply {
                put("roomHash", room.roomHash)
                put("title", room.title)
                put("messageCount", room.messageCount)
                put("incomingCount", room.incomingCount)
                put("outgoingCount", room.outgoingCount)
                put("lastMessageAtMs", room.lastMessageAtMs)
                put("points", JSONArray().also { a -> room.points.forEach { a.put(it) } })
                put("questions", JSONArray().also { a -> room.questions.forEach { a.put(it) } })
                put("approximate", room.approximate)
            })
        }
        put("rooms", arr)
    }

    companion object {
        fun fromJson(o: JSONObject): DailyDigest? = try {
            val arr = o.optJSONArray("rooms") ?: JSONArray()
            val rooms = ArrayList<DigestRoomEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val r = arr.optJSONObject(i) ?: continue
                val pointsArr = r.optJSONArray("points") ?: JSONArray()
                val qArr = r.optJSONArray("questions") ?: JSONArray()
                rooms.add(
                    DigestRoomEntry(
                        roomHash = r.optString("roomHash", ""),
                        title = r.optString("title", ""),
                        messageCount = r.optInt("messageCount", 0),
                        incomingCount = r.optInt("incomingCount", 0),
                        outgoingCount = r.optInt("outgoingCount", 0),
                        points = (0 until pointsArr.length()).map { pointsArr.optString(it) },
                        questions = (0 until qArr.length()).map { qArr.optString(it) },
                        lastMessageAtMs = r.optLong("lastMessageAtMs", 0L),
                        approximate = r.optBoolean("approximate", false)
                    )
                )
            }
            DailyDigest(
                dayKey = o.optString("dayKey", ""),
                windowStartMs = o.optLong("windowStartMs", 0L),
                windowEndMs = o.optLong("windowEndMs", 0L),
                rooms = rooms,
                totalMessages = o.optInt("totalMessages", rooms.sumOf { it.messageCount }),
                period = DigestPeriod.fromId(o.optString("period", DigestPeriod.DAY.id))
            )
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Builds the digest out of what the device already holds.
 *
 * Pure: the caller supplies the rooms and their messages, and gets a
 * deterministic result — the same input always yields the same digest,
 * with the same ordering, so the tests can assert on it.
 */
object DailyDigestBuilder {

    /** Rooms shown in the rendered summary (the busiest ones win). */
    const val MAX_ROOMS_RENDERED = 6

    /** Points kept per conversation. */
    const val MAX_POINTS_PER_ROOM = 3

    /** Open questions kept per conversation. */
    const val MAX_QUESTIONS_PER_ROOM = 3

    fun build(
        sources: List<DigestRoomSource>,
        window: DigestWindow,
        maxPointsPerRoom: Int = MAX_POINTS_PER_ROOM,
        period: DigestPeriod = DigestPeriod.DAY
    ): DailyDigest {
        val entries = ArrayList<DigestRoomEntry>()
        var totalMessages = 0

        for (src in sources) {
            val inWindow = src.messages.filter { window.contains(it.atMs) }
            if (inWindow.isEmpty()) continue
            totalMessages += inWindow.size

            val readable = inWindow.filter { it.readable && it.text.isNotBlank() }
            val transcript = readable.joinToString("\n") { it.text }
            val points = LocalAi.keyPoints(transcript, maxPointsPerRoom)
            val questions = readable
                .filter { !it.mine && (it.text.contains('؟') || it.text.contains('?')) }
                .map { it.text.trim().take(180) }
                .filter { it.isNotBlank() }
                .distinct()
                .take(MAX_QUESTIONS_PER_ROOM)
            // An open question is listed once, as a question — repeating it
            // in the points as well would just be noise.
            val pointsWithoutQuestions = points.filter { p ->
                questions.none { q -> p.contains(q) }
            }

            entries.add(
                DigestRoomEntry(
                    roomHash = src.roomHash,
                    title = src.title.ifBlank { "محادثة خاصة" },
                    messageCount = inWindow.size,
                    incomingCount = inWindow.count { !it.mine },
                    outgoingCount = inWindow.count { it.mine },
                    points = pointsWithoutQuestions,
                    questions = questions,
                    lastMessageAtMs = inWindow.maxOf { it.atMs },
                    approximate = src.previewOnly
                )
            )
        }

        // Busiest conversation first; ties broken by the most recent
        // message, then by title — always the same order, never random.
        val sorted = entries.sortedWith(
            compareByDescending<DigestRoomEntry> { it.messageCount }
                .thenByDescending { it.lastMessageAtMs }
                .thenBy { it.title }
        )

        return DailyDigest(
            dayKey = window.dayKey,
            windowStartMs = window.startMs,
            windowEndMs = window.endMs,
            rooms = sorted,
            totalMessages = totalMessages,
            period = period
        )
    }
}
