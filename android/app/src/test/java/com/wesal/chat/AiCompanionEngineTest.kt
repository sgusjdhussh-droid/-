package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The contract of the AI companion, in pure Kotlin.
 *
 * Three rules, and every one of them was a real bug:
 *
 *  1. THE REPLY IS AN ORDINARY CHAT MESSAGE. Not a local note, not a
 *     system bubble: a message with its own id, its own client id and
 *     the normal payload — so it travels the encrypted path and every
 *     member of the conversation sees it.
 *
 *  2. THE COMPANION NEVER ANSWERS ITSELF. An AI message is not a
 *     trigger, or the companion would talk to itself forever.
 *
 *  3. THE REPLY IS NOT THE HUMAN. It must not move the human's "last
 *     seen" and must not mark the chat as read: the companion answers
 *     in the background, in conversations the human is not looking at.
 */
class AiCompanionEngineTest {

    private fun humanMessage(id: Long = 7L, text: String = "سلام") = ChatMessage(
        id = id,
        rev = id,
        clientMsgId = "human-$id",
        senderDeviceId = "and_partner",
        msgType = "text",
        text = text,
        createdAtMs = 1_000L
    )

    private fun aiMessage(text: String = "أنا وصال AI") = ChatMessage(
        id = 9L,
        rev = 9L,
        clientMsgId = "ai-9",
        senderDeviceId = "and_me",
        msgType = "text",
        text = text,
        isAi = true,
        createdAtMs = 2_000L
    )

    @Test
    fun theReplyIsAnOrdinaryChatMessage() {
        val reply = AiCompanionEngine.buildReplyMessage("الإجابة", "and_me", nowMs = 123L)

        // It is a message like any other: it has the shape the server
        // and the other phones expect.
        assertEquals("text", reply.msgType)
        assertEquals("الإجابة", reply.text)
        assertEquals("and_me", reply.senderDeviceId)
        assertEquals(123L, reply.createdAtMs)
        assertTrue("the client id must exist", reply.clientMsgId.isNotBlank())
        assertEquals(SendState.SENDING, reply.sendState)

        // ... and it is marked as the third party, so nobody mistakes
        // it for a human.
        assertTrue("the reply must be marked as AI", reply.isAi)

        // The payload carries the mark, so the OTHER phone (which sees
        // only the encrypted blob) knows it is the companion talking.
        val payload = reply.toPayloadJson()
        assertTrue("the payload must carry the AI mark", payload.contains("\"ai\":1"))
    }

    @Test
    fun everyReplyGetsItsOwnIdentity() {
        val first = AiCompanionEngine.buildReplyMessage("واحد", "and_me")
        val second = AiCompanionEngine.buildReplyMessage("اتنين", "and_me")
        assertNotEquals(
            "two replies must not share a client id",
            first.clientMsgId,
            second.clientMsgId
        )
    }

    @Test
    fun theCompanionNeverAnswersItself() {
        assertFalse(
            "an AI message must never wake the companion",
            AiCompanionEngine.isEligibleTrigger(aiMessage())
        )
        assertTrue(
            "a human message must wake the companion",
            AiCompanionEngine.isEligibleTrigger(humanMessage())
        )
        assertFalse(
            "a deleted message is not a trigger",
            AiCompanionEngine.isEligibleTrigger(humanMessage().copy(isDeleted = true))
        )
        assertFalse(
            "a system event is not a trigger",
            AiCompanionEngine.isEligibleTrigger(humanMessage().copy(systemEvent = "screenshot"))
        )
    }

    @Test
    fun theReplyIsNotTheHuman() {
        assertTrue(
            "a human message carries the presence",
            AiCompanionEngine.carriesHumanPresence(humanMessage())
        )
        assertFalse(
            "the reply of the companion must NOT claim the presence of the human",
            AiCompanionEngine.carriesHumanPresence(aiMessage())
        )
        assertFalse(
            "the reply the companion builds must not carry the presence",
            AiCompanionEngine.carriesHumanPresence(
                AiCompanionEngine.buildReplyMessage("الإجابة", "and_me")
            )
        )
    }
}
