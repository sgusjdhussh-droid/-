package app.ishara

import android.content.Context
import android.content.SharedPreferences

/** User-chosen gesture sensitivity, stored so the foreground service reads it without the screen. */
internal object Sensitivity {
    private const val FILE = "ishara_gestures"
    private const val KEY = "level"
    const val DEFAULT = 3
    fun level(context: Context): Int = try {
        prefs(context).getInt(KEY, DEFAULT).coerceIn(Tuning.MIN_LEVEL, Tuning.MAX_LEVEL)
    } catch (_: RuntimeException) {
        DEFAULT
    }
    fun save(context: Context, level: Int) {
        prefs(context).edit().putInt(KEY, level.coerceIn(Tuning.MIN_LEVEL, Tuning.MAX_LEVEL)).apply()
    }
    fun label(level: Int): String = when (level.coerceIn(Tuning.MIN_LEVEL, Tuning.MAX_LEVEL)) {
        1 -> "سريعة جدًا"
        2 -> "سريعة"
        3 -> "متوازنة"
        4 -> "حذرة"
        else -> "حذرة جدًا"
    }
    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
