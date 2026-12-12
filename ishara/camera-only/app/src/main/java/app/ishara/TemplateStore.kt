package app.ishara

import android.content.Context

/** Templates on the device only; no network, no account. */
internal object TemplateStore {
    private const val FILE = "ishara_gestures"
    private const val KEY = "templates"

    fun load(context: Context): List<Template> {
        val text = try {
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)
        } catch (_: RuntimeException) {
            null
        } ?: return emptyList()
        return text.split("\n").mapNotNull { if (it.isBlank()) null else Motion.parse(it) }
    }

    fun save(context: Context, templates: List<Template>) {
        try {
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
                .putString(KEY, templates.joinToString("\n") { Motion.format(it) }).apply()
        } catch (_: RuntimeException) {
        }
    }

    fun add(context: Context, template: Template): List<Template> {
        val all = load(context).filterNot { it.command == template.command } + template
        save(context, all)
        return all
    }

    fun clear(context: Context) {
        try {
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(KEY).apply()
        } catch (_: RuntimeException) {
        }
    }
}
