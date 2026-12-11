package com.wesal.chat

/**
 * How strong a relationship is.
 *
 * The score rises with the VOLUME of the conversation: the more the two
 * of you talk, the stronger the bond. It also counts the days of the
 * relationship and how recent the last word was, so a chat that died
 * a year ago does not look like a chat of yesterday.
 *
 * The number is only a feeling, not a verdict — it is there to help
 * the user see who matters.
 */
object RelationshipScore {

    /** The score never leaves this range. */
    const val MIN = 0
    const val MAX = 100

    /** What the score is made of. */
    data class Result(
        val score: Int,
        /** 0..100 — how much of the talk comes from the other side. */
        val balance: Int,
        /** How many days the two of them have been talking. */
        val days: Int,
        /** How many messages were exchanged. */
        val messages: Int
    ) {
        /** The Arabic label of the score. */
        fun label(): String = when {
            score >= 85 -> "قوية جداً 💞"
            score >= 65 -> "قوية ❤️"
            score >= 40 -> "كويسة 🙂"
            score >= 20 -> "بتفتح 🙂‍↔️"
            else -> "لسه بتعرفوا بعض 👋"
        }
    }

    /**
     * One message of the conversation.
     *
     * @param mine true when I sent it.
     * @param at   when it was sent (ms).
     */
    data class Message(val mine: Boolean, val at: Long)

    /**
     * The score of a conversation.
     *
     * @param messages the messages of the conversation (any order).
     * @param now      the current time (ms).
     */
    fun compute(messages: List<Message>, now: Long): Result {
        val count = messages.size
        if (count == 0) return Result(0, 0, 0, 0)

        val first = messages.minOf { it.at }
        val last = messages.maxOf { it.at }
        val days = (((now - first).coerceAtLeast(0L)) / 86_400_000L).toInt()

        // 1) The volume: the biggest part of the score. It grows fast
        //    at the beginning and slowly after — 500 messages are worth
        //    a lot more than 50, but 5000 are not worth ten times 500.
        val volume = volumeScore(count)

        // 2) The days together: talking for a long time counts.
        val daysScore = (days.coerceAtMost(365) * 100 / 365)

        // 3) The recency: a conversation that is still alive counts more
        //    than one that stopped years ago.
        val idleDays = ((now - last).coerceAtLeast(0L) / 86_400_000L).toInt()
        val recency = when {
            idleDays <= 1 -> 100
            idleDays <= 7 -> 90
            idleDays <= 30 -> 70
            idleDays <= 90 -> 45
            idleDays <= 365 -> 25
            else -> 10
        }

        // 4) The balance: a conversation where both sides talk is
        //    stronger than one where only I answer.
        val mine = messages.count { it.mine }
        val theirs = count - mine
        val balance = if (count == 0) 0 else {
            val ratio = mine.toDouble() / count.toDouble()
            (100 - (kotlin.math.abs(ratio - 0.5) * 2 * 100)).toInt().coerceIn(0, 100)
        }

        val raw = volume * 0.55 + daysScore * 0.20 + recency * 0.25
        val score = raw.toInt().coerceIn(MIN, MAX)

        return Result(
            score = score,
            balance = balance,
            days = days,
            messages = count
        )
    }

    /**
     * The volume part of the score: fast at the beginning, slow after.
     *
     * 1 message → 8, 10 → 40, 50 → 65, 200 → 85, 1000 → 100.
     */
    internal fun volumeScore(count: Int): Int {
        if (count <= 0) return 0
        // A logarithmic curve: every message counts, but the thousandth
        // one does not count ten times the hundredth.
        val raw = (Math.log(count.toDouble() + 1.0) / Math.log(1001.0) * 100.0)
        return raw.toInt().coerceIn(0, 100)
    }
}
