package app.ishara

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Writes uncaught exceptions to a single small file in the app's own storage so the setup
 * screen can show them. Nothing leaves the phone and no permission is needed.
 */
internal object CrashLog {
    private const val NAME = "last_crash.txt"
    private const val LIMIT = 8000
    private fun file(context: Context) = File(context.filesDir, NAME)
    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { save(context, error) } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, error)
        }
    }
    fun save(context: Context, error: Throwable) {
        val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
        file(context).writeText((error.javaClass.simpleName + ": " + error.message + "\n" + trace).take(LIMIT))
    }
    fun latest(context: Context): String? =
        file(context).takeIf { it.isFile }?.readText()?.lineSequence()?.take(4)?.joinToString("\n")?.takeIf { it.isNotBlank() }
    fun clear(context: Context) {
        file(context).delete()
    }
}
