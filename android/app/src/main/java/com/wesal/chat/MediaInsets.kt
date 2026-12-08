package com.wesal.chat

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.view.View
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * The rule of the full-screen media surfaces (the status viewer, the
 * status editor and the voice-status screen).
 *
 * Android 15 draws every app edge to edge, so the picture itself must
 * reach the physical edges of the screen — padding the media would
 * shrink it and put a black frame around every photo.
 *
 * Only the **controls** that float over the picture move: they are
 * pushed below the status bar (and the notch) and above the gesture
 * bar.
 *
 * The numbers live here, away from the views, so they can be checked
 * without a device.
 */
object MediaInsets {

    /** How far the top controls move down. */
    fun topOffset(statusBar: Int, cutout: Int): Int = maxOf(statusBar, cutout)

    /** How far the bottom controls move up. */
    fun bottomOffset(navigationBar: Int, cutout: Int): Int = maxOf(navigationBar, cutout)

    /**
     * The margin of a floating control: its own margin plus the
     * distance it has to keep from the system bar.
     */
    fun controlMargin(baseMargin: Int, offset: Int): Int = baseMargin + offset

    /**
     * Lets the screen draw behind the status bar and the gesture bar.
     *
     * Android 15 does that on its own, but on the older versions the
     * window would stop at the system bars and the picture would get a
     * black frame — so the same behaviour is asked for everywhere.
     */
    fun edgeToEdge(activity: Activity, anchor: View) {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT < 35) {
            // From Android 15 the system bars are always transparent.
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.TRANSPARENT
        }
        if (Build.VERSION.SDK_INT >= 29) {
            // No grey scrim over the picture behind the gesture bar.
            window.isNavigationBarContrastEnforced = false
        }
        WindowInsetsControllerCompat(window, anchor).apply {
            // The clock sits over a photo: it has to stay white.
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }
}
