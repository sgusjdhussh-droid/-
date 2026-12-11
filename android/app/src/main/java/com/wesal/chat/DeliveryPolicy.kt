package com.wesal.chat

/**
 * The rules of the delivery layer, in one place.
 *
 * The app does not poll any more: the server announces that something
 * moved and the app reacts to it. These numbers are only the safety nets
 * underneath that announcement — how long the app may stay quiet before
 * it checks by itself, in case the announcement was lost.
 *
 * The class is deliberately free of Android APIs so the exact same code
 * can be exercised by a JVM test in CI.
 */
object DeliveryPolicy {

    /**
     * How eager the phone is about checking by itself.
     *
     * The user picks this: some people want the message the second it
     * lands (and do not mind the battery), others want the phone to
     * sleep as long as it can. The event path is what really delivers
     * the message — these numbers only decide how fast the safety net
     * notices that the event path is NOT working.
     */
    enum class Speed { FAST, BALANCED, SAVER }

    /** The name of a speed, in the user's own words. */
    fun speedLabel(speed: Speed): String = when (speed) {
        Speed.FAST -> "سريع ⚡"
        Speed.BALANCED -> "متوازن"
        Speed.SAVER -> "موفر 🔋"
    }

    /** The sentence the settings sheet shows under the speed. */
    fun speedHint(speed: Speed): String = when (speed) {
        Speed.FAST -> "سريع — الرسالة بتيجي في أقل من ثانية"
        Speed.BALANCED -> "متوازن — توصيل فوري مع شوية راحة للبطارية"
        Speed.SAVER -> "موفر — الموبايل بينام أكتر والده على حساب السرعة"
    }

    /**
     * How long an open chat waits before it checks by itself.
     *
     * @param fastPathAlive true when the server proved the event path is
     *        really alive (the socket is open AND the server answered
     *        the heartbeat). Only then is it safe to stay quiet.
     * @param partnerTyping true while the partner is typing.
     * @param idleMs how long nobody touched the screen.
     * @param speed how eager the phone should be.
     */
    fun chatIntervalMs(
        fastPathAlive: Boolean,
        partnerTyping: Boolean,
        idleMs: Long,
        speed: Speed = Speed.FAST
    ): Long {
        // Without a working event path this loop is the only thing that
        // brings the messages, so it has to be a real poll.
        if (!fastPathAlive) {
            return when (speed) {
                Speed.FAST -> AppConfig.CHAT_SAFETY_SYNC_MS_DEGRADED_FAST
                Speed.BALANCED -> AppConfig.CHAT_SAFETY_SYNC_MS_DEGRADED
                Speed.SAVER -> AppConfig.CHAT_SAFETY_SYNC_MS_DEGRADED_SAVER
            }
        }
        // The typing indicator has its own event; the read receipt that
        // follows it is worth a quick look.
        if (partnerTyping) {
            return when (speed) {
                Speed.FAST -> AppConfig.CHAT_SAFETY_SYNC_MS_FAST
                Speed.BALANCED -> AppConfig.CHAT_SAFETY_SYNC_MS
                Speed.SAVER -> AppConfig.CHAT_SAFETY_SYNC_MS_SAVER
            }
        }
        if (idleMs < 25_000L) {
            return when (speed) {
                Speed.FAST -> AppConfig.CHAT_SAFETY_SYNC_MS_FAST
                Speed.BALANCED -> AppConfig.CHAT_SAFETY_SYNC_MS
                Speed.SAVER -> AppConfig.CHAT_SAFETY_SYNC_MS_SAVER
            }
        }
        return when (speed) {
            Speed.FAST -> AppConfig.CHAT_IDLE_SAFETY_SYNC_MS_FAST
            Speed.BALANCED -> AppConfig.CHAT_IDLE_SAFETY_SYNC_MS
            Speed.SAVER -> AppConfig.CHAT_IDLE_SAFETY_SYNC_MS_SAVER
        }
    }

    /** How long the home list waits before it checks by itself. */
    fun homeIntervalMs(dataSaver: Boolean, speed: Speed = Speed.FAST): Long = when {
        dataSaver -> when (speed) {
            Speed.FAST -> AppConfig.HOME_SAFETY_SYNC_MS_DATA_SAVER_FAST
            Speed.BALANCED -> AppConfig.HOME_SAFETY_SYNC_MS_DATA_SAVER
            Speed.SAVER -> AppConfig.HOME_SAFETY_SYNC_MS_DATA_SAVER_SAVER
        }
        else -> when (speed) {
            Speed.FAST -> AppConfig.HOME_SAFETY_SYNC_MS_FAST
            Speed.BALANCED -> AppConfig.HOME_SAFETY_SYNC_MS
            Speed.SAVER -> AppConfig.HOME_SAFETY_SYNC_MS_SAVER
        }
    }

    /**
     * Whether the conversation listing has to ask for the whole list
     * again instead of only what changed.
     *
     * The "last seen" of a silent conversation goes stale, so every so
     * often the phone asks for everything once more.
     */
    fun needsFullRefresh(lastFullRefreshAtMs: Long, nowMs: Long): Boolean =
        lastFullRefreshAtMs <= 0L || (nowMs - lastFullRefreshAtMs) > AppConfig.FULL_REFRESH_MS

    /**
     * The interval of the last-resort background sweep.
     *
     * It only matters when the push channel is not available: without a
     * push, a phone that is not running can only find out by asking.
     */
    fun fallbackIntervalMs(): Long = AppConfig.BACKGROUND_FALLBACK_MINUTES * 60_000L

    /**
     * How many messages one sync may bring back.
     *
     * A delta is usually a handful of messages; a first sync of a
     * conversation is the whole visible history.
     */
    fun syncPageLimit(afterRev: Long): Int =
        if (afterRev > 0L) AppConfig.SYNC_PAGE_LIMIT else 150
}
