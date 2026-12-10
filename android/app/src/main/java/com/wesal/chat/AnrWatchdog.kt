package com.wesal.chat

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Catches the app while it is frozen — the «isn't responding» dialog.
 *
 * A daemon thread pings the main thread every half second. When a ping
 * does not come back for four seconds, the main thread's stack at that
 * exact moment is written to a file: the place the app is stuck, with
 * the screen that was on top. فحص الجهاز shows it, so a bug report
 * carries the real freeze location instead of a guess.
 *
 * Android also keeps its own record of every ANR the process ever
 * died from (ApplicationExitInfo, API 30+); [historicalTrace] reads
 * that too — between the two, a freeze cannot happen without leaving
 * a trail.
 */
object AnrWatchdog {

    private const val FILE_NAME = "last_anr.txt"
    private const val BEAT_MS = 500L
    private const val STALL_MS = 4_000L
    private const val DUMP_COOLDOWN_MS = 60_000L

    @Volatile private var lastBeatAt = 0L
    @Volatile private var lastDumpAt = 0L
    @Volatile private var installed = false
    @Volatile private var currentScreen = "-"

    /** Installed once, from the Application. */
    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        lastBeatAt = SystemClock.uptimeMillis()

        val handler = Handler(Looper.getMainLooper())
        val beat = object : Runnable {
            override fun run() {
                lastBeatAt = SystemClock.uptimeMillis()
                handler.postDelayed(this, BEAT_MS)
            }
        }
        handler.postDelayed(beat, BEAT_MS)

        Thread({
            while (true) {
                try {
                    Thread.sleep(1_000L)
                    val now = SystemClock.uptimeMillis()
                    val stalledFor = now - lastBeatAt
                    if (stalledFor >= STALL_MS && now - lastDumpAt >= DUMP_COOLDOWN_MS) {
                        lastDumpAt = now
                        val main = Looper.getMainLooper().thread
                        val stack = try {
                            main.stackTrace.joinToString("\n")
                        } catch (t: Throwable) {
                            "stack unavailable: $t"
                        }
                        val at = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                        val text = buildString {
                            appendLine("الوقت: $at")
                            appendLine("الشاشة: $currentScreen")
                            appendLine("التجمّد من: $stalledFor مللي")
                            appendLine()
                            appendLine(stack)
                        }
                        runCatching { File(app.filesDir, FILE_NAME).writeText(text) }
                        // A long stall is dumped again only after the
                        // cooldown — one file per episode, not per second.
                        lastBeatAt = now
                    }
                } catch (_: Throwable) {
                }
            }
        }, "anr-watchdog").apply {
            isDaemon = true
            start()
        }
    }

    /** Called from the activity lifecycle: which screen is on top. */
    fun noteActivity(activity: Activity) {
        currentScreen = activity.javaClass.simpleName
    }

    /** The watchdog's own record — the exact frozen stack, or "". */
    fun lastReport(context: Context): String = try {
        val f = File(context.applicationContext.filesDir, FILE_NAME)
        if (f.exists()) f.readText() else ""
    } catch (_: Throwable) {
        ""
    }

    /** One line for the device-check list. */
    fun lastLine(context: Context): String {
        val report = lastReport(context)
        if (report.isBlank()) return "مفيش تجمّد مسجّل ✅"
        val time = report.lineSequence().firstOrNull { it.startsWith("الوقت:") }.orEmpty()
        val screen = report.lineSequence().firstOrNull { it.startsWith("الشاشة:") }.orEmpty()
        return listOf(time, screen).filter { it.isNotBlank() }.joinToString(" • ")
            .ifBlank { "فيه تجمّد مسجّل — شوف التفاصيل" }
    }

    /**
     * The system's own record: the latest ANR this process ever died
     * from, with the trace Android saved for it (API 30+; "" otherwise).
     */
    fun historicalTrace(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return ""
        return try {
            val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return ""
            val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 8)
            val anr = exits?.firstOrNull {
                it.reason == android.app.ApplicationExitInfo.REASON_ANR
            } ?: return ""
            val at = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(anr.timestamp))
            val trace = try {
                anr.traceInputStream?.bufferedReader()?.use { it.readText() }.orEmpty()
            } catch (_: Throwable) {
                ""
            }
            "الوقت: $at\n$trace"
        } catch (_: Throwable) {
            ""
        }
    }

    /** One line for the device-check list: the system's ANR record. */
    fun systemSummary(context: Context): String {
        val trace = historicalTrace(context)
        if (trace.isBlank()) return ""
        val time = trace.lineSequence().firstOrNull()?.orEmpty() ?: return ""
        return if (time.startsWith("الوقت:")) "النظام سجّل تجمّد — $time" else ""
    }
}
