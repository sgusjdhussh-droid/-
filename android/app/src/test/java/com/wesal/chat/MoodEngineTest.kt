package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MoodEngineTest {

    private fun msg(sender: String, text: String, at: Long, reactions: Map<String, String> = emptyMap()) =
        ChatMessage(
            id = at,
            rev = 0L,
            clientMsgId = "m$at",
            senderDeviceId = sender,
            msgType = "text",
            text = text,
            reactions = reactions,
            createdAtMs = at
        )

    @Test
    fun warmConversationReadsWarm() {
        val now = System.currentTimeMillis()
        val msgs = ArrayList<ChatMessage>()
        var i = 0L
        repeat(12) {
            msgs.add(msg("a", "صباح الفل يا حبيبي ❤️", now - i * 1000, ))
            msgs.add(msg("b", "وحشتني اوي، عامل ايه 😂", now - i * 1000 - 500))
            i++
        }
        val r = MoodEngine.evaluate(msgs, isGroup = false) { "" }
        assertEquals("دافئ", r.band)
        assertTrue(r.label.contains("جو المحادثة"))
    }

    @Test
    fun onePersonCannotHijackTheMood() {
        val now = System.currentTimeMillis()
        val msgs = ArrayList<ChatMessage>()
        // One sender repeats a heavy word 12 times; the other is silent-neutral.
        repeat(12) { k ->
            msgs.add(msg("a", "تعبان", now - k * 1000L))
            msgs.add(msg("b", "اوك شوفتها", now - k * 1000L - 100))
        }
        val r = MoodEngine.evaluate(msgs, isGroup = false) { "" }
        // Capped per sender: cannot sink the whole chat to "مشحون".
        assertTrue("band was ${r.band}", r.band != "مشحون")
    }

    @Test
    fun tooFewSignalsSaysStillLearning() {
        val now = System.currentTimeMillis()
        val msgs = listOf(msg("a", "تمام", now), msg("b", "اوك", now - 1000))
        val r = MoodEngine.evaluate(msgs, isGroup = false) { "" }
        assertEquals("", r.band)
        assertTrue(r.label.contains("لسه بنتعرّف"))
    }

    @Test
    fun staleChatLabelsItsAge() {
        val old = System.currentTimeMillis() - 70L * 24 * 60 * 60 * 1000
        val msgs = ArrayList<ChatMessage>()
        repeat(12) { k ->
            msgs.add(msg(if (k % 2 == 0) "a" else "b", "ربنا يخليك، مبروك ❤️", old + k * 1000L))
        }
        val r = MoodEngine.evaluate(msgs, isGroup = false) { "" }
        assertTrue(r.label.startsWith("آخر جو للمحادثة"))
    }
}
