package com.wesal.chat

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * The calendar day a daily summary covers: the previous local day, from
 * midnight to midnight.
 *
 * The window is half-open — [startMs] belongs to the day, [endMs] does
 * not — so a message that lands exactly at midnight counts once, never
 * twice, and two consecutive digests can never share a message.
 */
data class DigestWindow(
    val startMs: Long,
    val endMs: Long,
    val dayKey: String
) {
    fun contains(atMs: Long): Boolean = atMs >= startMs && atMs < endMs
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
    fun previousDay(nowMs: Long, zone: TimeZone = TimeZone.getDefault()): DigestWindow {
        val cal = Calendar.getInstance(zone).apply { timeInMillis = nowMs }
        val end = startOfDay(cal)
        val startCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        val start = startOfDay(startCal)
        return DigestWindow(start, end, dayKeyOf(start, zone))
    }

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

    /**
     * The duplicate guard: a summary is produced once per day.
     *
     * [lastDayKey] is the day of the summary that was produced last (empty
     * when there was none). The answer is pure — the worker, the manual
     * refresh and the tests all ask the same question.
     */
    fun shouldProduce(lastDayKey: String, window: DigestWindow): Boolean =
        lastDayKey.isBlank() || lastDayKey != window.dayKey
}
