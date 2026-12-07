package com.wesal.chat

import android.content.Context

/**
 * User-selectable app accent. The original Wesal identity is the colourful
 * violet; the user can re-skin the app (Material primary + own chat bubbles)
 * from Settings. Applied via [themeRes] before views inflate.
 */
object WesalTheme {

    data class Accent(
        val key: String,
        val label: String,
        val emoji: String,
        val primaryInt: Int,
        val bubbleStart: Int,
        val bubbleEnd: Int
    )

    val ACCENTS: List<Accent> = listOf(
        Accent("violet", "بنفسجي", "💜", 0xFF6D28D9.toInt(), 0xFF7C3AED.toInt(), 0xFF9333EA.toInt()),
        Accent("teal", "تركوازي", "🩵", 0xFF0FA37F.toInt(), 0xFF11A87F.toInt(), 0xFF0E9471.toInt()),
        Accent("blue", "أزرق", "💙", 0xFF2563EB.toInt(), 0xFF2F6BEE.toInt(), 0xFF1D4ED8.toInt()),
        Accent("pink", "وردي", "🩷", 0xFFDB2777.toInt(), 0xFFE1438A.toInt(), 0xFFBE185D.toInt()),
        Accent("orange", "برتقالي", "🧡", 0xFFEA580C.toInt(), 0xFFF06423.toInt(), 0xFFC2410C.toInt()),
        Accent("green", "أخضر", "💚", 0xFF16A34A.toInt(), 0xFF1DB954.toInt(), 0xFF15803D.toInt())
    )

    fun current(store: LocalStore): Accent =
        ACCENTS.firstOrNull { it.key == store.getAccentKey() } ?: ACCENTS[0]

    fun themeRes(context: Context): Int = when (current(LocalStore(context)).key) {
        "teal" -> R.style.Theme_Wesal_Teal
        "blue" -> R.style.Theme_Wesal_Blue
        "pink" -> R.style.Theme_Wesal_Pink
        "orange" -> R.style.Theme_Wesal_Orange
        "green" -> R.style.Theme_Wesal_Green
        else -> R.style.Theme_Wesal
    }
}
