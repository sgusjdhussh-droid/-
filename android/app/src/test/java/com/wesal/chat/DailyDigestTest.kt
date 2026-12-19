package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * «ملخص اللي فاتك امبارح» — the daily summary.
 *
 * Two promises are tested here, and they are the whole point of the
 * feature:
 *
 *  1. The summary covers exactly one local calendar day, with clean
 *     edges — a message at midnight belongs to one day only, never to
 *     two, and a daylight-saving shift does not move the boundary.
 *  2. The summary is local. It is built from what the phone already
 *     holds and it says so — it never claims to be a server answer.
 */
class DailyDigestTest {

    private val cairo = TimeZone.getTimeZone("Africa/Cairo")

    private fun at(
        year: Int,
        month: Int,
        day: Int,
        hour: Int = 12,
        minute: Int = 0,
        second: Int = 0,
        zone: TimeZone = cairo
    ): Long = Calendar.getInstance(zone).apply {
        clear()
        set(year, month, day, hour, minute, second)
    }.timeInMillis

    private fun room(
        hash: String,
        title: String,
        messages: List<DigestMessageSource>
    ) = DigestRoomSource(hash, title, messages)

    private fun msg(
        text: String,
        atMs: Long,
        mine: Boolean = false,
        readable: Boolean = true
    ) = DigestMessageSource(text, atMs, mine, readable)

    // ---------------- window boundaries ----------------

    @Test
    fun theWindowCoversExactlyOneLocalDay() {
        val now = at(2026, Calendar.DECEMBER, 5, 9, 0, 0)
        val window = DigestWindows.previousDay(now, cairo)

        assertEquals(
            "the window must start at local midnight",
            at(2026, Calendar.DECEMBER, 4, 0, 0, 0),
            window.startMs
        )
        assertEquals(
            "the window must end at the next local midnight",
            at(2026, Calendar.DECEMBER, 5, 0, 0, 0),
            window.endMs
        )
        assertEquals("2026-12-04", window.dayKey)
    }

    @Test
    fun theWindowIsHalfOpenSoMidnightBelongsToOneDayOnly() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)

        assertTrue("the first millisecond belongs to the day", window.contains(window.startMs))
        assertFalse("the last millisecond belongs to the next day", window.contains(window.endMs))
        assertFalse("the day before is out", window.contains(window.startMs - 1))
        assertFalse("the day after is out", window.contains(window.endMs + 1))
    }

    @Test
    fun twoConsecutiveWindowsNeverShareAMessage() {
        val first = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val second = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 6, 9), cairo)

        assertEquals("yesterday's end must be today's start", first.endMs, second.startMs)
        assertNotEquals("the days must be different", first.dayKey, second.dayKey)
        assertFalse("a message must never be in two days", first.contains(second.startMs) && second.contains(second.startMs))
    }

    @Test
    fun theWindowFollowsTheDeviceTimezoneNotUtc() {
        val utc = TimeZone.getTimeZone("UTC")
        val now = at(2026, Calendar.DECEMBER, 5, 9, 0, 0, utc)
        val window = DigestWindows.previousDay(now, utc)

        assertEquals("2026-12-04", window.dayKey)
        assertEquals(at(2026, Calendar.DECEMBER, 4, 0, 0, 0, utc), window.startMs)
    }

    @Test
    fun theWindowSurvivesADaylightSavingShift() {
        // Cairo switches back to standard time in late October: that day
        // is 25 hours long, the spring day is 23 hours long. The window
        // must still hug local midnight on both sides.
        val beforeShift = at(2026, Calendar.OCTOBER, 30, 12)
        val window = DigestWindows.previousDay(beforeShift, cairo)

        assertEquals(at(2026, Calendar.OCTOBER, 29, 0, 0, 0), window.startMs)
        assertEquals(at(2026, Calendar.OCTOBER, 30, 0, 0, 0), window.endMs)
        val hours = (window.endMs - window.startMs) / 3_600_000.0
        assertTrue("a 23/25-hour day must still be a whole day, got $hours", hours == 23.0 || hours == 24.0 || hours == 25.0)
    }

    @Test
    fun theDayKeyIsStableAndSortable() {
        val ms = at(2026, Calendar.DECEMBER, 4, 23, 59, 59)
        assertEquals("2026-12-04", DigestWindows.dayKeyOf(ms, cairo))
        assertTrue(
            "day keys must sort chronologically",
            "2026-12-04" < "2026-12-05" && "2026-12-09" < "2026-12-10"
        )
    }

    @Test
    fun theNextHourIsAlwaysInTheFuture() {
        val now = at(2026, Calendar.DECEMBER, 5, 9, 30, 0)
        // 9:00 already passed today, so the next 9:00 is tomorrow.
        val tomorrow = DigestWindows.msUntilNextHour(now, 9, cairo)
        assertTrue("must wait for the next 9:00, got $tomorrow", tomorrow > 0)
        assertEquals(23L * 3_600_000L + 30L * 60_000L, tomorrow)

        val next = DigestWindows.msUntilNextHour(now, 10, cairo)
        assertEquals(30 * 60 * 1000L, next)
    }

    // ---------------- duplicate suppression ----------------

    @Test
    fun oneSummaryPerDayOnly() {
        val now = at(2026, Calendar.DECEMBER, 5, 9)

        assertTrue(
            "the first summary of the day must run",
            DigestWindows.shouldProduce(DigestPeriod.DAY, "", now, cairo)
        )
        assertFalse(
            "a second summary on the same day must not",
            DigestWindows.shouldProduce(DigestPeriod.DAY, "2026-12-05", now, cairo)
        )
        val tomorrow = at(2026, Calendar.DECEMBER, 6, 9)
        assertTrue(
            "the next day must produce again",
            DigestWindows.shouldProduce(DigestPeriod.DAY, "2026-12-05", tomorrow, cairo)
        )
    }

    @Test
    fun lookingAtTheSummaryDoesNotCancelTheNotification() {
        // The guard is about the day the summary was PRODUCED on, not the
        // day it covers — so a summary built by hand never counts as the
        // scheduled one.
        val now = at(2026, Calendar.DECEMBER, 5, 9)
        val window = DigestWindows.previousDay(now, cairo)

        assertEquals(
            "the covered day is yesterday",
            "2026-12-04",
            window.dayKey
        )
        assertTrue(
            "yesterday's key must not look like today's production day",
            DigestWindows.shouldProduce(DigestPeriod.DAY, window.dayKey, now, cairo)
        )
    }

    // ---------------- longer periods ----------------

    @Test
    fun theLastSevenDaysCoverExactlySevenLocalDays() {
        val now = at(2026, Calendar.DECEMBER, 5, 9)
        val window = DigestWindows.previousDays(now, 7, cairo)

        assertEquals("the window starts seven local days back", at(2026, Calendar.NOVEMBER, 28, 0, 0, 0), window.startMs)
        assertEquals("the window ends at today's midnight", at(2026, Calendar.DECEMBER, 5, 0, 0, 0), window.endMs)
        assertEquals("seven days are covered", 7, window.days)
        assertEquals("the key names the first day", "2026-11-28", window.dayKey)

        // Every local midnight inside the window belongs to it, and the
        // two edges do not.
        assertTrue(window.contains(at(2026, Calendar.NOVEMBER, 28, 0, 0, 0)))
        assertTrue(window.contains(at(2026, Calendar.DECEMBER, 4, 23, 59, 59)))
        assertFalse(window.contains(window.startMs - 1))
        assertFalse(window.contains(window.endMs))
    }

    @Test
    fun theLastThirtyDaysCoverExactlyThirtyLocalDays() {
        val now = at(2026, Calendar.DECEMBER, 5, 9)
        val window = DigestWindows.previousDays(now, 30, cairo)

        assertEquals("the window starts thirty local days back", at(2026, Calendar.NOVEMBER, 5, 0, 0, 0), window.startMs)
        assertEquals("the window ends at today's midnight", at(2026, Calendar.DECEMBER, 5, 0, 0, 0), window.endMs)
        assertEquals("thirty days are covered", 30, window.days)
    }

    @Test
    fun aLongPeriodStillHugsLocalMidnightAcrossADaylightSavingShift() {
        // The week that contains the end of daylight saving time: the
        // window is an hour longer, but both edges are still local
        // midnight.
        val now = at(2026, Calendar.NOVEMBER, 1, 9)
        val window = DigestWindows.previousDays(now, 7, cairo)

        assertEquals(at(2026, Calendar.OCTOBER, 25, 0, 0, 0), window.startMs)
        assertEquals(at(2026, Calendar.NOVEMBER, 1, 0, 0, 0), window.endMs)
        val hours = (window.endMs - window.startMs) / 3_600_000.0
        // Clocks going back makes the week an hour longer, going forward
        // an hour shorter — but never more than that.
        assertTrue("a week may be 167, 168 or 169 hours long, got $hours", hours >= 167.0 && hours <= 169.0)
    }

    @Test
    fun oneSummaryPerWeekOnly() {
        val now = at(2026, Calendar.DECEMBER, 5, 9)

        assertTrue(
            "the first weekly summary must run",
            DigestWindows.shouldProduce(DigestPeriod.WEEK, "", now, cairo)
        )
        assertFalse(
            "a second weekly summary in the same week must not",
            DigestWindows.shouldProduce(DigestPeriod.WEEK, "2026-12-04", now, cairo)
        )
        // Six days later the week is not over yet.
        val sixDaysLater = at(2026, Calendar.DECEMBER, 10, 9)
        assertFalse(
            "six days later the weekly summary must still wait",
            DigestWindows.shouldProduce(DigestPeriod.WEEK, "2026-12-04", sixDaysLater, cairo)
        )
        // A full week later it may run again.
        val aWeekLater = at(2026, Calendar.DECEMBER, 11, 9)
        assertTrue(
            "a week later the weekly summary must run again",
            DigestWindows.shouldProduce(DigestPeriod.WEEK, "2026-12-04", aWeekLater, cairo)
        )
    }

    @Test
    fun theWeeklyDeliveryLandsOnTheChosenWeekday() {
        // Wednesday 2026-12-02, 10:00 → the next Monday 09:00.
        val now = at(2026, Calendar.DECEMBER, 2, 10)
        val wait = DigestWindows.msUntilNextWeekdayHour(now, 2, 9, cairo)
        val target = at(2026, Calendar.DECEMBER, 7, 9)
        assertEquals("the weekly summary must wait for the chosen weekday", target - now, wait)

        // Monday 2026-12-07, 08:00 → the same day at 09:00.
        val mondayMorning = at(2026, Calendar.DECEMBER, 7, 8)
        assertEquals(
            3_600_000L,
            DigestWindows.msUntilNextWeekdayHour(mondayMorning, 2, 9, cairo)
        )

        // Monday 09:30 → next Monday, not the same morning.
        val mondayLater = at(2026, Calendar.DECEMBER, 7, 9, 30)
        assertEquals(
            7L * 24 * 3_600_000L - 30 * 60 * 1000L,
            DigestWindows.msUntilNextWeekdayHour(mondayLater, 2, 9, cairo)
        )
    }

    // ---------------- what the summary covers ----------------

    @Test
    fun onlyMessagesOfTheDayAreSummarized() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val inside = at(2026, Calendar.DECEMBER, 4, 10, 0, 0)
        val before = at(2026, Calendar.DECEMBER, 3, 23, 59, 0)
        val after = at(2026, Calendar.DECEMBER, 5, 0, 1, 0)

        val digest = DailyDigestBuilder.build(
            listOf(
                room(
                    "r1", "سارة",
                    listOf(
                        msg("رسالة جوا اليوم ده", inside),
                        msg("رسالة قديمة قبل اليوم", before),
                        msg("رسالة بعد بداية النهارده", after)
                    )
                )
            ),
            window
        )

        assertEquals("only the message of the day counts", 1, digest.totalMessages)
        assertEquals(1, digest.rooms.size)
        val points = digest.rooms.first().points.joinToString("|")
        assertTrue("the summary must keep the day's message: $points", points.contains("رسالة جوا اليوم"))
        assertFalse("the summary must drop the old message: $points", points.contains("قبل اليوم"))
        assertFalse("the summary must drop tomorrow's message: $points", points.contains("بعد بداية"))
    }

    @Test
    fun conversationsWithoutMessagesOfTheDayAreLeftOut() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val oldDay = at(2026, Calendar.DECEMBER, 2, 10, 0, 0)

        val digest = DailyDigestBuilder.build(
            listOf(
                room("r1", "سارة", listOf(msg("كلام قديم", oldDay))),
                room("r2", "أحمد", listOf(msg("كلام امبارح", at(2026, Calendar.DECEMBER, 4, 15))))
            ),
            window
        )

        assertEquals("only the conversation with today's traffic", 1, digest.rooms.size)
        assertEquals("أحمد", digest.rooms.first().title)
    }

    @Test
    fun theBusiestConversationComesFirst() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val at4 = at(2026, Calendar.DECEMBER, 4, 10)

        val digest = DailyDigestBuilder.build(
            listOf(
                room("quiet", "هادي", listOf(msg("رسالة واحدة بس", at4))),
                room("busy", "صاخب", listOf(
                    msg("الرسالة الأولى", at4),
                    msg("الرسالة التانية", at4 + 1000),
                    msg("الرسالة التالتة", at4 + 2000)
                ))
            ),
            window
        )

        assertEquals("صاخب", digest.rooms.first().title)
        assertEquals(2, digest.rooms.size)
    }

    @Test
    fun theSummaryIsTheSameEveryTimeItIsBuilt() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val at4 = at(2026, Calendar.DECEMBER, 4, 10)
        val sources = listOf(
            room("r1", "سارة", listOf(msg("شكراً ليك جداً على المساعدة", at4), msg("العفو يا باشا", at4 + 1000))),
            room("r2", "أحمد", listOf(msg("الاجتماع يوم الأحد الساعة عشرة", at4 + 2000)))
        )

        val first = DailyDigestBuilder.build(sources, window)
        val second = DailyDigestBuilder.build(sources, window)

        assertEquals(first.fullText(), second.fullText())
        assertEquals(first.rooms.map { it.roomHash }, second.rooms.map { it.roomHash })
    }

    @Test
    fun openQuestionsFromOtherPeopleArePulledOut() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val at4 = at(2026, Calendar.DECEMBER, 4, 10)

        val digest = DailyDigestBuilder.build(
            listOf(
                room(
                    "r1", "سارة",
                    listOf(
                        msg("ممكن تبعتلي الملف بكره؟", at4),
                        msg("أيوه هبعتلك الملف بكره", at4 + 1000, mine = true),
                        msg("والموعد النهائي إمتى؟", at4 + 2000)
                    )
                )
            ),
            window
        )

        val questions = digest.rooms.first().questions.joinToString("|")
        assertTrue("the open question must be listed: $questions", questions.contains("ممكن تبعتلي الملف"))
        assertTrue("the second question must be listed: $questions", questions.contains("الموعد النهائي"))
        assertFalse("my own message is not a question for me: $questions", questions.contains("هبعتلك"))
    }

    @Test
    fun theSummaryCountsWhatCameInAndWhatWentOut() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val at4 = at(2026, Calendar.DECEMBER, 4, 10)

        val digest = DailyDigestBuilder.build(
            listOf(
                room(
                    "r1", "سارة",
                    listOf(
                        msg("رسالة منك", at4),
                        msg("رد مني", at4 + 1000, mine = true),
                        msg("رد تاني مني", at4 + 2000, mine = true)
                    )
                )
            ),
            window
        )

        val entry = digest.rooms.first()
        assertEquals(3, entry.messageCount)
        assertEquals(1, entry.incomingCount)
        assertEquals(2, entry.outgoingCount)
    }

    // ---------------- the promise: local, honest ----------------

    @Test
    fun theSummarySaysItIsLocalAndNeverClaimsAServer() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val digest = DailyDigestBuilder.build(
            listOf(room("r1", "سارة", listOf(msg("رسالة عادية من امبارح", at(2026, Calendar.DECEMBER, 4, 10))))),
            window
        )

        val text = digest.fullText()
        assertTrue("the summary must say it is local: $text", text.contains("ملخص محلي على جهازك"))
        assertFalse("the summary must not mention a server: $text", text.contains("السيرفر"))
        assertFalse("the summary must not mention a model: $text", text.contains("gemini"))
        assertFalse("the summary must not mention a model: $text", text.lowercase(Locale.US).contains("model"))
    }

    @Test
    fun theNotificationLineIsShortAndCountsTheDay() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val at4 = at(2026, Calendar.DECEMBER, 4, 10)
        val digest = DailyDigestBuilder.build(
            listOf(
                room("r1", "سارة", listOf(msg("رسالة", at4), msg("ورسالة", at4 + 1000))),
                room("r2", "أحمد", listOf(msg("ورسالة", at4 + 2000)))
            ),
            window
        )

        val line = digest.notificationText()
        assertTrue("the notification must count the messages: $line", line.contains("3 رسالة"))
        assertTrue("the notification must count the conversations: $line", line.contains("2 محادثة"))
        assertTrue("a notification line must stay short: $line", line.length < 120)
    }

    @Test
    fun anEmptyDayIsReportedAsEmptyInsteadOfInventedContent() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val digest = DailyDigestBuilder.build(emptyList(), window)

        assertTrue("an empty day must be empty", digest.isEmpty)
        assertEquals(0, digest.totalMessages)
        assertTrue("the empty summary must say so", digest.fullText().contains("مفيش رسايل"))
    }

    @Test
    fun aRoomKnownOnlyByItsLastMessageIsCountedAsAFloorNotATotal() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val at4 = at(2026, Calendar.DECEMBER, 4, 10)

        // The room was never opened here, so only its last known message
        // is available — the summary must admit that the count is a floor.
        val digest = DailyDigestBuilder.build(
            listOf(
                DigestRoomSource(
                    roomHash = "r1",
                    title = "سارة",
                    messages = listOf(msg("آخر رسالة عندك", at4)),
                    previewOnly = true
                )
            ),
            window
        )

        val entry = digest.rooms.first()
        assertTrue("the room must be marked as a floor", entry.approximate)
        assertTrue("the summary must show the floor: ${digest.fullText()}", digest.fullText().contains("+"))
        assertTrue(
            "the summary must explain the floor: ${digest.fullText()}",
            digest.fullText().contains("آخر رسالة متسجّلة")
        )
    }

    @Test
    fun aFullyCachedRoomIsNotMarkedAsAFloor() {
        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val at4 = at(2026, Calendar.DECEMBER, 4, 10)

        val digest = DailyDigestBuilder.build(
            listOf(
                room("r1", "سارة", listOf(msg("رسالة من امبارح", at4), msg("ورسالة تانية", at4 + 1000)))
            ),
            window
        )

        assertFalse("a cached room is exact", digest.rooms.first().approximate)
        assertFalse("no floor marker: ${digest.fullText()}", digest.fullText().contains("+ رسالة"))
    }

    @Test
    fun theSummaryIsTitledAfterItsPeriod() {
        val now = at(2026, Calendar.DECEMBER, 5, 9)
        val week = DigestWindows.previousDays(now, 7, cairo)
        val digest = DailyDigestBuilder.build(
            listOf(room("r1", "سارة", listOf(msg("رسالة من آخر الأسبوع", at(2026, Calendar.DECEMBER, 4, 10))))),
            week,
            period = DigestPeriod.WEEK
        )

        assertEquals("the summary knows its period", DigestPeriod.WEEK, digest.period)
        assertTrue("the title names the period: ${digest.fullText()}", digest.fullText().contains("ملخص آخر ٧ أيام"))
        assertFalse("a weekly summary must not call itself yesterday: ${digest.fullText()}", digest.fullText().contains("ملخص الأمس"))

        val day = DailyDigestBuilder.build(
            listOf(room("r1", "سارة", listOf(msg("رسالة من امبارح", at(2026, Calendar.DECEMBER, 4, 10))))),
            DigestWindows.previousDay(now, cairo),
            period = DigestPeriod.DAY
        )
        assertTrue("the daily summary keeps its own title: ${day.fullText()}", day.fullText().contains("ملخص الأمس"))
    }

    @Test
    fun theStoredSummaryKeepsItsPeriod() {
        val now = at(2026, Calendar.DECEMBER, 5, 9)
        val digest = DailyDigestBuilder.build(
            listOf(room("r1", "سارة", listOf(msg("رسالة", at(2026, Calendar.DECEMBER, 4, 10))))),
            DigestWindows.previousDays(now, 30, cairo),
            period = DigestPeriod.MONTH
        )

        val restored = DailyDigest.fromJson(digest.toJson())
        assertTrue("the summary must survive being stored", restored != null)
        assertEquals("the period must survive too", DigestPeriod.MONTH, restored!!.period)
        assertEquals(30, restored.period.days)
    }

    @Test
    fun theStoredSummarySurvivesTheRoundTrip() {        val window = DigestWindows.previousDay(at(2026, Calendar.DECEMBER, 5, 9), cairo)
        val digest = DailyDigestBuilder.build(
            listOf(
                room(
                    "r1", "سارة",
                    listOf(
                        msg("رسالة مهمة جدا عن الشغل", at(2026, Calendar.DECEMBER, 4, 10)),
                        msg("هل ممكن تبعتلي الملف بكره؟", at(2026, Calendar.DECEMBER, 4, 11))
                    )
                )
            ),
            window
        )

        val restored = DailyDigest.fromJson(digest.toJson())
        assertTrue("the summary must survive being stored", restored != null)
        assertEquals(digest.dayKey, restored!!.dayKey)
        assertEquals(digest.totalMessages, restored.totalMessages)
        assertEquals(digest.rooms.first().title, restored.rooms.first().title)
        assertEquals(digest.rooms.first().points, restored.rooms.first().points)
        assertEquals(digest.rooms.first().questions, restored.rooms.first().questions)
    }
}
