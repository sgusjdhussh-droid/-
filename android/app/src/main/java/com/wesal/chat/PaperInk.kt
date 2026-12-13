package com.wesal.chat

import android.app.Activity
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import java.util.Calendar

/**
 * «الورق والحبر» — Wesal's own identity layer (v1.71).
 *
 * Not glass, not Material-you: warm paper surfaces and ink. The paper
 * itself breathes with the day — dawn cream, day warm-white, dusk copper,
 * night warm ink-charcoal — unless the user pins it to permanent day.
 * This tints backgrounds only; the user's chosen brand accent is untouched.
 */
object PaperInk {

    enum class Part { DAWN, DAY, DUSK, NIGHT }

    fun partForHour(hour: Int): Part = when (hour) {
        in 6..9 -> Part.DAWN
        in 10..15 -> Part.DAY
        in 16..19 -> Part.DUSK
        else -> Part.NIGHT
    }

    fun currentPart(store: LocalStore): Part {
        if (store.getDayCycleMode() == 1) return Part.DAY
        return partForHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))
    }

    fun partLabel(part: Part): String = when (part) {
        Part.DAWN -> "فجر 🌅"
        Part.DAY -> "نهار ☀️"
        Part.DUSK -> "عصر 🌇"
        Part.NIGHT -> "ليل 🌙"
    }

    /** (top, bottom) paper tones for light mode. */
    fun lightGradient(part: Part): Pair<Int, Int> = when (part) {
        Part.DAWN -> 0xFFFBEEDD.toInt() to 0xFFF5DFC4.toInt()
        Part.DAY -> 0xFFFDF9EF.toInt() to 0xFFF6EFDD.toInt()
        Part.DUSK -> 0xFFF7E3CC.toInt() to 0xFFEECFA9.toInt()
        Part.NIGHT -> 0xFFFDF9EF.toInt() to 0xFFF6EFDD.toInt()
    }

    /** Warm ink-charcoal for dark mode — never cold blue-grey. */
    fun darkGradient(): Pair<Int, Int> = 0xFF211B27.toInt() to 0xFF141019.toInt()

    fun isDark(activity: Activity): Boolean =
        (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    fun gradient(activity: Activity, store: LocalStore): GradientDrawable {
        val (top, bottom) = if (isDark(activity)) {
            darkGradient()
        } else {
            lightGradient(currentPart(store))
        }
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(top, bottom)
        )
    }

    @Volatile
    private var lastAppliedKey: String? = null

    /**
     * Paints the window + the given root view with today's paper.
     * Called from onResume: the paper only ever changes when the app comes
     * back to the foreground — never mid-conversation at a clock boundary —
     * and identical reapplications are skipped entirely.
     */
    fun apply(activity: Activity, store: LocalStore, root: android.view.View? = null) {
        try {
            val key = activity.javaClass.name + "|" + isDark(activity) + "|" +
                currentPart(store).name + "|" + (root?.id ?: 0)
            if (key == lastAppliedKey && root?.background != null) return
            lastAppliedKey = key
            val g = gradient(activity, store)
            val (top, bottom) = if (isDark(activity)) {
                darkGradient()
            } else {
                lightGradient(currentPart(store))
            }
            activity.window.setBackgroundDrawable(g)
            root?.background = gradient(activity, store)
            @Suppress("DEPRECATION")
            activity.window.statusBarColor = top
            @Suppress("DEPRECATION")
            activity.window.navigationBarColor = bottom
        } catch (_: Throwable) {
        }
    }
}
