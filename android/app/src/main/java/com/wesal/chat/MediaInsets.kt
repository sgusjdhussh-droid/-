package com.wesal.chat

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import androidx.core.view.WindowCompat

/**
 * The rule of the full-screen media surfaces (the status viewer, the
 * status editor, the picture viewer and the camera).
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
     * How far the controls move away from the sides.
     *
     * In landscape the notch sits on the left or the right edge, so
     * the controls that span the width have to step aside from it.
     */
    fun sideOffset(cutoutLeft: Int, cutoutRight: Int): Int =
        maxOf(cutoutLeft, cutoutRight)

    /**
     * The margin of a floating control: its own margin plus the
     * distance it has to keep from the system bar.
     */
    fun controlMargin(baseMargin: Int, offset: Int): Int = baseMargin + offset

    /**
     * How far the bottom controls lift above the bottom of the screen.
     *
     * While the keyboard is open the keyboard is the reference — the
     * controls ride on it. While it is closed the gesture bar is.
     */
    fun bottomLift(keyboard: Int, navigationBar: Int): Int =
        if (keyboard > 0) keyboard else navigationBar

    /**
     * Lets the screen draw behind the status bar and the gesture bar.
     *
     * Android 15 does that on its own, but on the older versions the
     * window would stop at the system bars and the picture would get a
     * black frame — so the same behaviour is asked for everywhere.
     *
     * @param canvas the colour of the surface behind the content. The
     * window paints it before the layout arrives, so the screen never
     * flashes a light frame before the dark canvas shows up.
     */
    fun edgeToEdge(activity: Activity, canvas: Int = Color.BLACK) {
        val window = activity.window
        window.setBackgroundDrawable(ColorDrawable(canvas))
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // The picture may go into the notch as well, so the media is
        // never framed by a black band there either. On Android 15 the
        // platform already reads every mode as ALWAYS for an app that
        // targets the SDK 35.
        if (Build.VERSION.SDK_INT >= 28) {
            val params = window.attributes
            params.layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams
                    .LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = params
        }
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) {
            // No grey scrim over the picture behind the gesture bar.
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.TRANSPARENT
            window.isNavigationBarContrastEnforced = false
        } else {
            // Older three-button navigation needs its own shade, or
            // the buttons float over the picture with no contrast.
            @Suppress("DEPRECATION")
            window.navigationBarColor = 0x80000000.toInt()
        }
        // The decor view is the window itself, so the clock and the
        // gesture handle keep their colour on every Android version.
        WindowCompat.getInsetsController(window, window.decorView).apply {
            // The clock sits over a photo: it has to stay white.
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }
}
