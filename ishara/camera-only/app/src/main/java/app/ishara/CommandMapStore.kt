package app.ishara

import android.content.Context

/** Saves the custom gesture assignments; the foreground service reads them without the screen. */
internal object CommandMapStore {
    private const val FILE = "ishara_gestures"
    private const val PREFIX = "map_"

    fun load(context: Context): CommandMap {
        val prefs = try { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) } catch (_: RuntimeException) { return CommandMap.default() }
        val saved = Gesture.entries.mapNotNull { gesture ->
            val name = try { prefs.getString(PREFIX + gesture.name, null) } catch (_: RuntimeException) { null } ?: return@mapNotNull null
            MediaCommand.entries.firstOrNull { it.name == name }?.let { gesture to it }
        }.toMap()
        return if (saved.isEmpty()) CommandMap.default() else CommandMap.of(saved)
    }

    fun save(context: Context, map: CommandMap) {
        val edit = try { context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit() } catch (_: RuntimeException) { return }
        Gesture.entries.forEach { edit.putString(PREFIX + it.name, map.command(it).name) }
        edit.apply()
    }

    /** Back to the mapping the app ships with. */
    fun reset(context: Context) {
        try {
            val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            val edit = prefs.edit()
            Gesture.entries.forEach { edit.remove(PREFIX + it.name) }
            edit.apply()
        } catch (_: RuntimeException) {
        }
    }
}
