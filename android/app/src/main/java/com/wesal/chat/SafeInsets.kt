package com.wesal.chat

import android.graphics.Rect
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.WeakHashMap

/**
 * Safe insets: Android 15 draws every app edge to edge, so a screen
 * that ignores the insets puts its title under the status bar and its
 * buttons under the gesture bar.
 *
 * This helper pads a root view with the real system-bar insets, on
 * top of the padding the layout already has.
 */
object SafeInsets {

    // The padding the layout had before the insets were added.
    private val basePadding = WeakHashMap<View, Rect>()

    /**
     * @param top keep the content out of the status bar.
     * @param bottom keep the content out of the gesture/navigation bar.
     */
    fun apply(root: View, top: Boolean = true, bottom: Boolean = true) {
        if (!basePadding.containsKey(root)) {
            basePadding[root] = Rect(
                root.paddingLeft,
                root.paddingTop,
                root.paddingRight,
                root.paddingBottom
            )
        }
        val base = basePadding[root] ?: Rect(0, 0, 0, 0)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            // The cutout (the notch) counts too: nothing may hide
            // behind it.
            val sys = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(
                base.left,
                base.top + (if (top) sys.top else 0),
                base.right,
                base.bottom + (if (bottom) sys.bottom else 0)
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }
}
