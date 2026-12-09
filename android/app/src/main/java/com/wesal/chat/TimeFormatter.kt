package com.wesal.chat

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object TimeFormatter {

    private val arabicLocale = Locale("ar", "EG")

    private val isoPatterns = arrayOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSSSSXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'"
    )

    fun parseIsoToMillis(iso: String?): Long = parseIsoToMillisOrNull(iso) ?: System.currentTimeMillis()

    /**
     * The strict variant: null when the timestamp is missing or malformed.
     *
     * [parseIsoToMillis] falls back to the local clock, which is fine for
     * a "last seen" label but wrong for a signal that has to tell "the
     * server said nothing" from "the server said now". The instant typing
     * event needs that difference, so it uses this one.
     */
    fun parseIsoToMillisOrNull(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        // Android's `optString` turns a JSON null into the literal
        // string "null" — and the lenient parser then made a made-up
        // "just now" out of it. The strict parser says: no timestamp.
        val trimmed = iso.trim()
        if (trimmed.equals("null", ignoreCase = true)) return null
        if (trimmed.equals("undefined", ignoreCase = true)) return null
        // Normalize microsecond fractional digits to milliseconds for SimpleDateFormat compatibility on API 24
        val normalized = normalizeIsoFraction(iso.trim())
        for (pattern in isoPatterns) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US)
                sdf.timeZone = TimeZone.getTimeZone("UTC")
                sdf.parse(normalized)?.let { return it.time }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    fun parseIsoMs(iso: String?): Long = parseIsoToMillis(iso)

    private fun normalizeIsoFraction(iso: String): String {
        val dot = iso.indexOf('.')
        if (dot < 0) return iso
        var end = dot + 1
        while (end < iso.length && iso[end].isDigit()) end++
        val frac = iso.substring(dot + 1, end)
        val ms = when {
            frac.length == 3 -> frac
            frac.length > 3 -> frac.substring(0, 3)
            else -> frac.padEnd(3, '0')
        }
        return iso.substring(0, dot + 1) + ms + iso.substring(end)
    }

    fun formatTime(ms: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = ms }
        val hour24 = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val period = if (hour24 < 12) "ص" else "م"
        val hour12 = when {
            hour24 == 0 -> 12
            hour24 > 12 -> hour24 - 12
            else -> hour24
        }
        return String.format(Locale.US, "%d:%02d %s", hour12, minute, period)
    }

    fun formatDayKey(ms: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = ms }
        return "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}"
    }

    fun formatDateHeader(ms: Long): String {
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply { timeInMillis = ms }
        if (isSameDay(now, target)) return "اليوم"
        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        if (isSameDay(yesterday, target)) return "أمس"
        val pattern = if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR)) "d MMMM" else "d MMMM yyyy"
        return SimpleDateFormat(pattern, arabicLocale).format(Date(ms))
    }

    fun formatRoomListTime(ms: Long): String {
        if (ms <= 0L) return ""
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply { timeInMillis = ms }
        if (isSameDay(now, target)) return formatTime(ms)
        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        if (isSameDay(yesterday, target)) return "أمس"
        return SimpleDateFormat("d/M/yyyy", Locale.US).format(Date(ms))
    }

    fun formatLastSeen(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (ms <= 0L) return "غير متصل"
        val diffSec = maxOf(0L, (nowMs - ms) / 1000L)
        return when {
            diffSec < 60 -> "آخر ظهور منذ لحظات"
            diffSec < 120 -> "آخر ظهور منذ دقيقة"
            diffSec < 180 -> "آخر ظهور منذ دقيقتين"
            diffSec < 660 -> "آخر ظهور منذ ${diffSec / 60} دقائق"
            diffSec < 3600 -> "آخر ظهور منذ ${diffSec / 60} دقيقة"
            else -> {
                val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
                val calTarget = Calendar.getInstance().apply { timeInMillis = ms }
                if (isSameDay(calNow, calTarget)) {
                    "آخر ظهور اليوم ${formatTime(ms)}"
                } else {
                    val y = Calendar.getInstance().apply {
                        timeInMillis = nowMs
                        add(Calendar.DAY_OF_YEAR, -1)
                    }
                    if (isSameDay(y, calTarget)) {
                        "آخر ظهور أمس ${formatTime(ms)}"
                    } else {
                        "آخر ظهور ${SimpleDateFormat("d MMM", arabicLocale).format(Date(ms))}"
                    }
                }
            }
        }
    }

    fun formatDuration(seconds: Int): String {
        val safe = maxOf(0, seconds)
        val m = safe / 60
        val s = safe % 60
        return String.format(Locale.US, "%d:%02d", m, s)
    }

    private fun isSameDay(a: Calendar, b: Calendar): Boolean =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}
