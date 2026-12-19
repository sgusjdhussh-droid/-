package com.wesal.chat

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * The net under the whole app.
 *
 * Before, any exception that escaped a click killed the app the way a
 * crash always does: the screen goes away and the user is left with
 * nothing — no word, no trace, no way to report it.
 *
 * NOW:
 *  - the crash is written down (what happened, where, on which thread),
 *  - the user gets a calm message instead of a dead app,
 *  - and the last crash shows up in the in-app check ("فحص الجهاز") so
 *    a bug report carries the real stack instead of a guess.
 */
object CrashGuard {

    private const val FILE_NAME = "last_crash.txt"

    /** Installed once, from the Application. */
    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(app, thread, error) }
            val activity = WesalApp.currentActivity
            if (activity != null && !activity.isFinishing) {
                // The screen that threw may still be there: tell the user
                // what happened instead of letting the app die silently.
                show(activity, error)
            } else {
                // Nothing to show it on: the process has to go, but the
                // trace is already saved.
                previous?.uncaughtException(thread, error)
            }
        }
    }

    /** The last crash, as plain text — or an empty string. */
    fun lastCrash(context: Context): String {
        return try {
            File(context.filesDir, FILE_NAME).readText()
        } catch (_: Throwable) {
            ""
        }
    }

    /** Forgets the last crash (after it was reported). */
    fun clear(context: Context) {
        runCatching { File(context.filesDir, FILE_NAME).delete() }
    }

    private fun write(context: Context, thread: Thread, error: Throwable) {
        runCatching {
            val sw = java.io.StringWriter()
            error.printStackTrace(java.io.PrintWriter(sw))
            val text = buildString {
                appendLine("الوقت: ${java.util.Date()}")
                appendLine("التطبيق: ${context.packageName}")
                appendLine("الإصدار: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("الخيط: ${thread.name}")
                appendLine("الخطأ: ${error.javaClass.name}: ${error.message}")
                appendLine()
                append(sw.toString())
            }
            File(context.filesDir, FILE_NAME).writeText(text)
        }
    }

    private fun show(activity: Activity, error: Throwable) {
        runCatching {
            activity.runOnUiThread {
                runCatching {
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
                        .setTitle("حصل خطأ صغير 😅")
                        .setMessage(
                            "التطبيق اتمسك الخطأ ده بدل ما يقفل. " +
                                "ممكن تكمل عادي — ولو تفضل، ابعتلنا تفاصيله " +
                                "من «فحص الجهاز» عشان نشوفه."
                        )
                        .setPositiveButton("تمام") { _, _ -> }
                        .setCancelable(false)
                        .show()
                }
            }
        }
    }

    /** The crash as ONE line, for the diagnostics report. */
    fun lastCrashLine(context: Context): String {
        val raw = lastCrash(context)
        if (raw.isBlank()) return "مفيش أخطاء مسجّلة ✅"
        val errorLine = raw.lineSequence().firstOrNull { it.startsWith("الخطأ:") } ?: ""
        val timeLine = raw.lineSequence().firstOrNull { it.startsWith("الوقت:") } ?: ""
        return listOf(timeLine, errorLine).filter { it.isNotBlank() }.joinToString(" | ")
            .ifBlank { "فيه خطأ مسجّل — شوف التفاصيل في السجل" }
    }

    /** The whole crash, for the report the user copies. */
    fun lastCrashReport(context: Context): String {
        val raw = lastCrash(context)
        if (raw.isBlank()) return "مفيش أخطاء مسجّلة ✅"
        return raw.take(4000)
    }
}
