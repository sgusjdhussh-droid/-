package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The checks of the event-driven delivery:
 *
 *  - the app stays quiet while the event path is alive, and only falls
 *    back to a real poll when the event path is NOT proven alive,
 *  - the safety nets are long enough to be cheap and short enough to be
 *    a real safety net,
 *  - the conversation listing asks for everything again from time to
 *    time (so "last seen" does not go stale) but not on every event,
 *  - the signal token is 128 bits of randomness, and it is never the
 *    same twice,
 *  - a sync only carries the messages the phone does not have yet.
 */
class DeliveryPolicyTest {

    @Test
    fun aWorkingEventPathLetsTheChatStayQuiet() {
        val fast = DeliveryPolicy.chatIntervalMs(
            fastPathAlive = true,
            partnerTyping = false,
            idleMs = 0L,
            speed = DeliveryPolicy.Speed.BALANCED
        )
        assertTrue("the safety net must not be a poll", fast >= 10_000L)
    }

    @Test
    fun theFastSettingIsTheMostEagerAndTheSaverTheMostCareful() {
        val fast = DeliveryPolicy.chatIntervalMs(true, false, 0L, DeliveryPolicy.Speed.FAST)
        val balanced = DeliveryPolicy.chatIntervalMs(true, false, 0L, DeliveryPolicy.Speed.BALANCED)
        val saver = DeliveryPolicy.chatIntervalMs(true, false, 0L, DeliveryPolicy.Speed.SAVER)
        assertTrue("the fast setting must check sooner", fast < balanced)
        assertTrue("the saver must check later", saver > balanced)
    }

    @Test
    fun theFastSettingStillNoticesADeadEventPathQuickly() {
        // The whole point of the fast setting: when the event path is
        // NOT working, the ordinary sync has to take over at once.
        val degradedFast = DeliveryPolicy.chatIntervalMs(
            fastPathAlive = false,
            partnerTyping = false,
            idleMs = 0L,
            speed = DeliveryPolicy.Speed.FAST
        )
        assertTrue(
            "a dead event path must not wait long",
            degradedFast <= 2_000L
        )
    }

    @Test
    fun everySpeedKeepsTheHomeListQuieterThanAChat() {
        for (speed in DeliveryPolicy.Speed.values()) {
            val home = DeliveryPolicy.homeIntervalMs(dataSaver = false, speed = speed)
            val chat = DeliveryPolicy.chatIntervalMs(true, false, 0L, speed)
            assertTrue(
                "the home list must not poll harder than the open chat ($speed)",
                home >= chat
            )
        }
    }

    @Test
    fun withoutTheEventPathTheChatPollsForReal() {
        val degraded = DeliveryPolicy.chatIntervalMs(
            fastPathAlive = false,
            partnerTyping = false,
            idleMs = 0L
        )
        val healthy = DeliveryPolicy.chatIntervalMs(
            fastPathAlive = true,
            partnerTyping = false,
            idleMs = 0L
        )
        assertTrue("a dead event path needs a real poll", degraded < healthy)
    }

    @Test
    fun aSilentChatWaitsLongerThanABusyOne() {
        val busy = DeliveryPolicy.chatIntervalMs(true, false, 0L)
        val silent = DeliveryPolicy.chatIntervalMs(true, false, 120_000L)
        assertTrue("an untouched chat can wait longer", silent > busy)
    }

    @Test
    fun theDefaultSpeedIsTheFastOne() {
        // The user asked for messages that do not wait for the
        // ordinary sync — so "fast" is what a fresh install gets.
        val default = DeliveryPolicy.chatIntervalMs(true, false, 0L)
        val fast = DeliveryPolicy.chatIntervalMs(true, false, 0L, DeliveryPolicy.Speed.FAST)
        assertEquals("the default must be the fast setting", fast, default)
    }

    @Test
    fun theTypingIndicatorDoesNotBringThePollBack() {
        val typing = DeliveryPolicy.chatIntervalMs(true, true, 0L)
        val quiet = DeliveryPolicy.chatIntervalMs(true, false, 0L)
        assertEquals(
            "the typing event is instant — it must not cost a poll",
            quiet,
            typing
        )
    }

    @Test
    fun theHomeListOnlyChecksByItselfEveryOnceInAWhile() {
        val normal = DeliveryPolicy.homeIntervalMs(dataSaver = false)
        val saver = DeliveryPolicy.homeIntervalMs(dataSaver = true)
        assertTrue("the home list must not be a poll", normal >= 10_000L)
        assertTrue("the data saver has to be slower", saver > normal)
    }

    @Test
    fun theWholeListIsAskedForAgainOnlyFromTimeToTime() {
        val now = 1_700_000_000_000L
        assertTrue("the first listing is always a full one", DeliveryPolicy.needsFullRefresh(0L, now))
        assertFalse(
            "a listing right after the last one only asks for the change",
            DeliveryPolicy.needsFullRefresh(now, now + 60_000L)
        )
        assertTrue(
            "a silent conversation has to be refreshed once in a while",
            DeliveryPolicy.needsFullRefresh(now, now + AppConfig.FULL_REFRESH_MS + 1L)
        )
    }

    @Test
    fun theLastResortSweepIsRare() {
        assertTrue(
            "the fallback must not be a poll",
            DeliveryPolicy.fallbackIntervalMs() >= 15 * 60_000L
        )
    }

    @Test
    fun aSyncCarriesOnlyWhatThePhoneDoesNotHaveYet() {
        assertEquals(
            "a delta stays small",
            AppConfig.SYNC_PAGE_LIMIT,
            DeliveryPolicy.syncPageLimit(afterRev = 900L)
        )
        assertTrue(
            "the very first sync still brings the visible history",
            DeliveryPolicy.syncPageLimit(afterRev = 0L) > AppConfig.SYNC_PAGE_LIMIT
        )
    }

    @Test
    fun theSignalTokenIsRandomAndNeverRepeats() {
        val a = InstantDelivery.randomToken()
        val b = InstantDelivery.randomToken()
        assertEquals("the token is 128 bits, hex encoded", 32, a.length)
        assertTrue("the token must be hex", a.all { it in "0123456789abcdef" })
        assertFalse("two tokens must never be the same", a == b)
    }
}
