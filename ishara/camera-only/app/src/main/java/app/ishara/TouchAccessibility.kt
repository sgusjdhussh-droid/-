package app.ishara

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent

/**
 * Turns the air pointer into real taps anywhere on the phone: the only way an app can send
 * touches into other apps. It reads no screen content, stores nothing, and only acts while the
 * user has started a session and moved a hand in front of the camera.
 */
class TouchAccessibility : AccessibilityService() {
    companion object {
        internal var current: TouchAccessibility? = null
        fun component(context: Context) = ComponentName(context, TouchAccessibility::class.java)
        fun enabled(context: Context): Boolean {
            val list = try {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            } catch (_: RuntimeException) {
                null
            } ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':').apply { setString(list) }
            for (entry in splitter) {
                if (ComponentName.unflattenFromString(entry) == component(context)) return true
            }
            return false
        }
        fun settings(context: Context) = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }

    override fun onServiceConnected() {
        current = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    private fun gesture(path: Path, durationMs: Long, start: Long): Boolean {
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, start, durationMs.coerceAtLeast(16)))
            .build()
        return try {
            dispatchGesture(description, null, null)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    /** A normal tap where the pointer is. */
    fun tap(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        if (!gesture(path, 40, 0)) {
            // Extremely short strokes are rejected on some builds; a slightly longer tap still reads as a click.
            gesture(path, 90, 20)
        }
    }

    /** Press and hold at the pointer position. */
    fun longPress(x: Float, y: Float) {
        gesture(Path().apply { moveTo(x, y) }, 800, 0)
    }

    /** Drag a finger from the pointer to a new point, optionally lifting it at the end. */
    fun drag(fromX: Float, fromY: Float, toX: Float, toY: Float, lift: Boolean) {
        val path = Path().apply {
            moveTo(fromX, fromY)
            lineTo(toX, toY)
        }
        gesture(path, if (lift) 220 else 120, 0)
    }

    fun now() = SystemClock.uptimeMillis()
}
