package app.ishara

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager

/**
 * Shows the air pointer above whatever app is open. Needs "display over other apps"; without it
 * the pointer still works inside Ishara's own screen.
 */
internal class CursorOverlay(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val manager by lazy { context.getSystemService(WindowManager::class.java) }
    private var view: CursorView? = null
    private var attached = false

    fun show(service: MediaTrackingService) {
        if (attached) return
        main.post {
            if (attached) return@post
            val cursor = CursorView(
                context,
                onClick = { x, y -> TouchAccessibility.current?.tap(x, y) },
                onLongPress = { x, y -> TouchAccessibility.current?.longPress(x, y) },
                onDrag = { fromX, fromY, lift -> TouchAccessibility.current?.drag(fromX, fromY, fromX, fromY, lift) }
            )
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START }
            try {
                manager.addView(cursor, params)
                view = cursor
                attached = true
            } catch (_: RuntimeException) {
                view = null
                attached = false
            }
        }
    }

    fun move(x: Double, y: Double, pressed: Boolean) {
        main.post {
            val cursor = view ?: return@post
            val metrics = context.resources.displayMetrics
            cursor.move((x * metrics.widthPixels).toFloat(), (y * metrics.heightPixels).toFloat(), pressed)
        }
    }

    fun hide() {
        main.post {
            val cursor = view ?: return@post
            try { manager.removeView(cursor) } catch (_: RuntimeException) {
            }
            view = null
            attached = false
        }
    }
}
