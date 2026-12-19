package com.wesal.chat

/**
 * The heartbeat of the instant-delivery socket — the two decisions it
 * makes, in one place, free of Android and of JSON so they can be
 * exercised by a JVM test.
 *
 * WHY THIS EXISTS
 *
 * The heartbeat used to go to the bare "phoenix" topic, and the answer
 * was expected there too. The Realtime server swallows a heartbeat on
 * the "phoenix" topic WITHOUT an answer — it only answers a heartbeat
 * on a CHANNEL topic. So the answer never came, the app never got a
 * proof that the fast path was alive, and after about a minute it
 * declared "التوصيل الفوري مش متاح" and fell back to the slow path —
 * while the socket was open and the messages were arriving in less
 * than a second.
 *
 * The second half of the bug: the answer to a JOIN is a "phx_reply"
 * too. Counting it as a heartbeat proved nothing after the first
 * join, so the answer has to be matched by its REF.
 */
object RealtimeHeartbeat {

    /**
     * The topic the heartbeat is sent on.
     *
     * One of the joined channel topics — that is the one the server
     * really answers on. With no joined topic at all the bare
     * "phoenix" topic is the only thing left.
     */
    fun topicFor(joinedTopics: Collection<String>): String {
        val joined = joinedTopics.firstOrNull { it.isNotBlank() }
        return if (joined.isNullOrBlank()) "phoenix" else "realtime:$joined"
    }

    /**
     * Is this frame the answer to OUR heartbeat?
     *
     * @param topic the topic of the frame.
     * @param event the event of the frame ("phx_reply" for an answer).
     * @param ref the ref of the frame — the ref of the message it
     *        answers.
     * @param heartbeatRef the ref of the heartbeat that is waiting.
     */
    fun isHeartbeatReply(
        topic: String,
        event: String,
        ref: String,
        heartbeatRef: String
    ): Boolean {
        if (event != "phx_reply") return false
        // The answer to the heartbeat carries its ref.
        if (heartbeatRef.isNotBlank() && ref == heartbeatRef) return true
        // The old way: the answer came on the "phoenix" topic.
        return topic == "phoenix"
    }
}
