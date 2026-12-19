package com.wesal.chat

/**
 * The relationship score must RISE with the volume of the conversation
 * — that is what the user asked for — and it must stay in its range.
 */
class RelationshipScoreTest {

    private fun assertTrue(cond: Boolean, msg: String) {
        if (!cond) throw AssertionError(msg)
    }

    private fun assertTrue(cond: Boolean, msg: String, extra: String = "") {
        if (!cond) throw AssertionError(msg + (if (extra.isEmpty()) "" else " — $extra"))
    }

    fun runAll() {
        val now = 1_700_000_000_000L
        val day = 86_400_000L

        // --- an empty conversation has no score -------------------
        val empty = RelationshipScore.compute(emptyList(), now)
        assertTrue(empty.score == 0, "an empty conversation has no score")
        assertTrue(empty.messages == 0, "an empty conversation has no messages")

        // --- the score rises with the volume ----------------------
        fun convo(count: Int, spanDays: Int = 30, idleDays: Int = 0, mineEvery: Int = 2): List<RelationshipScore.Message> {
            val out = ArrayList<RelationshipScore.Message>(count)
            for (i in 0 until count) {
                out.add(
                    RelationshipScore.Message(
                        mine = (i % mineEvery) == 0,
                        at = now - idleDays * day - (spanDays - i.coerceAtMost(spanDays)) * day
                    )
                )
            }
            return out
        }

        val s1 = RelationshipScore.compute(convo(1), now).score
        val s10 = RelationshipScore.compute(convo(10), now).score
        val s50 = RelationshipScore.compute(convo(50), now).score
        val s200 = RelationshipScore.compute(convo(200), now).score
        val s1000 = RelationshipScore.compute(convo(1000), now).score

        assertTrue(s1 < s10, "10 messages must beat 1 message", "$s1 vs $s10")
        assertTrue(s10 < s50, "50 messages must beat 10 messages", "$s10 vs $s50")
        assertTrue(s50 < s200, "200 messages must beat 50 messages", "$s50 vs $s200")
        assertTrue(s200 <= s1000, "1000 messages must not be worse than 200", "$s200 vs $s1000")

        // --- the score stays in its range ------------------------
        for (count in listOf(0, 1, 5, 50, 500, 5000, 50000)) {
            val r = RelationshipScore.compute(convo(count.coerceAtMost(2000)), now)
            assertTrue(r.score in RelationshipScore.MIN..RelationshipScore.MAX, "the score must stay in range")
        }

        // --- a long-dead conversation is weaker than a live one ---
        val live = RelationshipScore.compute(convo(100, idleDays = 0), now).score
        val dead = RelationshipScore.compute(convo(100, idleDays = 800), now).score
        assertTrue(live > dead, "a live conversation must beat a dead one", "$live vs $dead")

        // --- the balance: a two-way conversation is the strongest ---
        val twoWay = RelationshipScore.compute(convo(100, mineEvery = 2), now).balance
        val oneWay = RelationshipScore.compute(convo(100, mineEvery = 100), now).balance
        assertTrue(twoWay > oneWay, "a two-way conversation must have a better balance")

        // --- the days of the relationship count --------------------
        val short = RelationshipScore.compute(convo(100, spanDays = 1), now).days
        val long = RelationshipScore.compute(convo(100, spanDays = 200), now).days
        assertTrue(long > short, "a long relationship has more days")

        // --- the label is Arabic and never empty -------------------
        for (count in listOf(0, 3, 30, 300, 3000)) {
            val label = RelationshipScore.compute(convo(count.coerceAtMost(2000)), now).label()
            assertTrue(label.isNotBlank(), "the label must not be empty")
        }

        println("ALL ${RelationshipScoreTest::class.java.simpleName} TESTS PASSED")
    }
}

fun main() {
    RelationshipScoreTest().runAll()
}
