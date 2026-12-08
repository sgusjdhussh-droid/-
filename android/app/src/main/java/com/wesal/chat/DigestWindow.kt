package com.wesal.chat

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * The period a summary covers: a stretch of completed local days, from
 * the first midnight to the last.
 *
 * The window is half-open — [startMs] belongs to the period, [endMs]
 * does not — so a message that lands exactly at midnight counts once,
 * never twice, and two consecutive windows can never share a message.
 *
 * [dayKey] is the key of the **first** day in the window, so it names
 * the window exactly: yesterday's key for a one-day window, the key of
 * seven days ago for a one-week window.
 */
data class DigestWindow(
    val startMs: Long,
    val endMs: Long,
    val dayKey: String,
    val days: Int = 1
) {
    fun contains(atMs: Long): Boolean = atMs >= startMs && atMs < endMs
}

/**
 * The periods the summary can cover.
 *
 * Each one is a number of completed local days — never a slice of the
 * server's history, always the days the phone itself lived through.
 */
enum class DigestPeriod(
    val id: String,
    val days: Int,
    val title: String,
    val emptyText: String,
    val notificationTitle: String,
    /** Its own notification id, so two periods never overwrite each other. */
    val notificationId: Int
) {
    /** The day that just ended. */
    DAY(
        "day", 1,
        "ملخص الأمس",
        "مفيش رسايل تستاهل تتلخّص امبارح 🌙",
        "📋 ملخص اللي فاتك امبارح",
        9500
    ),

    /** The last seven completed days. */
    WEEK(
        "week", 7,
        "ملخص آخر ٧ أيام",
        "مفيش رسايل تستاهل تتلخّص في آخر ٧ أيام 🌙",
        "📋 ملخص آخر ٧ أيام",
        9501
    ),

    /** The last thirty completed days. */
    MONTH(
        "month", 30,
        "ملخص آخر ٣٠ يوم",
        "مفيش رسايل تستاهل تتلخّص في آخر ٣٠ يوم 🌙",
        "📋 ملخص آخر ٣٠ يوم",
        9502
    );

    companion object {
        fun fromId(id: String?): DigestPeriod =
            entries.firstOrNull { it.id == id } ?: DAY
    }
}

/**
 * Digest windows, computed on the device with the phone's own clock.
 *
 * Everything here is pure and offline: no network, no server, no clock
 * of its own — the caller passes "now" in, so the result is the same on
 * every device and reproducible in a unit test.
 */
object DigestWindows {

    /**
     * The previous local calendar day relative to [nowMs].
     *
     * "Yesterday" means the user's own yesterday: the day that just ended
     * where the user is standing, not a UTC slice. Daylight-saving shifts
     * are handled by the calendar itself, so the day can be 23 or 25 hours
     * long and the window still hugs midnight on both sides.
     */
    fun previousDay(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): DigestWindow =
        previousDays(nowMs, 1, zone)

    /**
     * The last [days] completed local days relative to [nowMs].
     *
     * The window always ends at today's local midnight and starts at the
     * local midnight [days] days earlier, so it holds exactly the days
     * that are already over — yesterday alone, or the last week, or the
     * last month. A daylight-saving shift inside the period makes it an
     * hour longer or shorter, but its edges stay on local midnight.
     */
    fun previousDays(
        nowMs: Long,
        days: Int,
        zone: TimeZone = TimeZone.getDefault()
    ): DigestWindow {
        val span = days.coerceAtLeast(1)
        val cal = Calendar.getInstance(zone).apply { timeInMillis = nowMs }
        val end = startOfDay(cal)
        val startCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -span) }
        val start = startOfDay(startCal)
        return DigestWindow(start, end, dayKeyOf(start, zone), span)
    }

    /**
     * The window of a whole period, chosen by the summary that needs it.
     */
    fun windowFor(
        period: DigestPeriod,
        nowMs: Long,
        zone: TimeZone = TimeZone.getDefault()
    ): DigestWindow = previousDays(nowMs, period.days, zone)

    /**
     * Milliseconds until the next [hour]:00 local time.
     *
     * Used to place the daily summary at a fixed hour (morning by
     * default) instead of "some time in the next 24 hours".
     */
    fun msUntilNextHour(nowMs: Long, hour: Int, zone: TimeZone = TimeZone.getDefault()): Long {
        val safeHour = hour.coerceIn(0, 23)
        val cal = Calendar.getInstance(zone).apply { timeInMillis = nowMs }
        cal.set(Calendar.HOUR_OF_DAY, safeHour)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis <= nowMs) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis - nowMs
    }

    /**
     * Milliseconds until the next [weekday] (1 = Sunday … 7 = Saturday)
     * at [hour]:00 local time.
     *
     * Used for the weekly summary, so it lands on the day the user
     * picked instead of drifting with the phone's wake-up times.
     */
    fun msUntilNextWeekdayHour(
        nowMs: Long,
        weekday: Int,
        hour: Int,
        zone: TimeZone = TimeZone.getDefault()
    ): Long {
        val safeWeekday = weekday.coerceIn(1, 7)
        val safeHour = hour.coerceIn(0, 23)
        val cal = Calendar.getInstance(zone).apply { timeInMillis = nowMs }
        cal.set(Calendar.HOUR_OF_DAY, safeHour)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        var guard = 0
        while (cal.get(Calendar.DAY_OF_WEEK) != safeWeekday || cal.timeInMillis <= nowMs) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
            cal.set(Calendar.HOUR_OF_DAY, safeHour)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            guard++
            if (guard > 8) break
        }
        return cal.timeInMillis - nowMs
    }

    private fun startOfDay(cal: Calendar): Long {
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** Stable, sortable key for a day ("2026-12-04"). */
    fun dayKeyOf(ms: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val cal = Calendar.getInstance(zone).apply { timeInMillis = ms }
        return String.format(
            Locale.US,
            "%04d-%02d-%02d",
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    /** The local midnight of a "YYYY-MM-DD" key, or null when it is not one. */
    fun millisOfDayKey(dayKey: String, zone: TimeZone = TimeZone.getDefault()): Long? {
        val parts = dayKey.split("-")
        if (parts.size != 3) return null
        val year = parts[0].toIntOrNull() ?: return null
        val month = parts[1].toIntOrNull() ?: return null
        val day = parts[2].toIntOrNull() ?: return null
        return Calendar.getInstance(zone).apply {
            clear()
            set(year, month - 1, day, 0, 0, 0)
        }.timeInMillis
    }

    /** Whole local days between two moments (calendar days, not hours). */
    fun daysBetween(fromMs: Long, toMs: Long, zone: TimeZone = TimeZone.getDefault()): Int {
        val from = startOfDay(Calendar.getInstance(zone).apply { timeInMillis = fromMs })
        val to = startOfDay(Calendar.getInstance(zone).apply { timeInMillis = toMs })
        return Math.round((to - from) / 86_400_000.0).toInt()
    }

    /**
     * The duplicate guard: a summary is produced once per period.
     *
     * [lastKey] is what was produced last for that period (empty when
     * there was none). The answer is pure — the worker, the manual
     * refresh and the tests all ask the same question.
     *
     * A day is identified by its key, so the same day is never covered
     * twice. A week is a rolling window, so its guard is a distance in
     * time: one summary per seven days, whichever day it lands on.
     */
    fun shouldProduce(
        period: DigestPeriod,
        lastKey: String,
        window: DigestWindow,
        nowMs: Long,
        zone: TimeZone = TimeZone.getDefault()
    ): Boolean {
        if (lastKey.isBlank()) return true
        return when (period) {
            DigestPeriod.DAY -> lastKey != window.dayKey
            DigestPeriod.WEEK -> {
                val last = millisOfDayKey(lastKey, zone) ?: return true
                daysBetween(last, nowMs, zone) >= period.days
            }
            DigestPeriod.MONTH -> lastKey != window.dayKey
        }
    }
}
