package com.wesal.chat

import android.app.Activity
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import androidx.recyclerview.widget.RecyclerView
import java.lang.reflect.Proxy
import java.util.WeakHashMap
import kotlin.math.abs

/** Device-local, opt-in drag positioning for identified controls across app screens. */
object LayoutMoveMode {
    private const val PREFS = "wesal_prefs"
    private const val KEY_ENABLED = "move_ui_elements_mode"
    private const val OFFSET_PREFIX = "layout_offset_"
    private val installed = WeakHashMap<Window, Boolean>()
    private val handlers = WeakHashMap<Activity, DragHandler>()

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** Called for every resumed Activity. The Window callback observes gestures without replacing view listeners. */
    fun attach(activity: Activity) {
        val window = activity.window ?: return
        synchronized(installed) {
            if (installed.containsKey(window)) {
                applySavedPositions(activity)
                return
            }
            val original = window.callback ?: return
            val proxy = Proxy.newProxyInstance(
                Window.Callback::class.java.classLoader,
                arrayOf(Window.Callback::class.java)
            ) { _, method, rawArgs ->
                val args = rawArgs ?: emptyArray()
                if (method.name == "dispatchTouchEvent" && args.isNotEmpty() && args[0] is MotionEvent) {
                    val event = args[0] as MotionEvent
                    val handler = activityDragHandler(activity)
                    if (handler.onTouch(event, original)) return@newProxyInstance true
                }
                method.invoke(original, *args)
            } as Window.Callback
            window.callback = proxy
            installed[window] = true
            applySavedPositions(activity)
        }
    }

    fun resetAll(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith(OFFSET_PREFIX) }.forEach { edit.remove(it) }
        edit.apply()
        val activity = WesalApp.currentActivity ?: return
        resetPositionsIn(activity.window.decorView)
    }

    private fun activityDragHandler(activity: Activity): DragHandler =
        synchronized(handlers) { handlers.getOrPut(activity) { DragHandler(activity) } }

    private class DragHandler(private val activity: Activity) {
        private data class Gesture(
            val target: View,
            val downX: Float,
            val downY: Float,
            val downAt: Long,
            val startTx: Float,
            val startTy: Float,
            var dragging: Boolean = false
        )

        private var gesture: Gesture? = null
        private val prefs get() = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        private val touchSlop get() = ViewConfiguration.get(activity).scaledTouchSlop
        private val holdMs get() = ViewConfiguration.getLongPressTimeout().toLong()

        fun onTouch(event: MotionEvent, original: Window.Callback): Boolean {
            if (!isEnabled(activity)) {
                gesture = null
                return false
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val target = findTarget(activity.window.decorView, event.rawX, event.rawY)
                    gesture = target?.let {
                        Gesture(it, event.rawX, event.rawY, event.eventTime, it.translationX, it.translationY)
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val g = gesture ?: return false
                    val dx = event.rawX - g.downX
                    val dy = event.rawY - g.downY
                    if (!g.dragging && event.eventTime - g.downAt >= holdMs &&
                        (abs(dx) > touchSlop || abs(dy) > touchSlop)
                    ) {
                        g.dragging = true
                        g.target.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        ToastOnce.show(activity)
                        val cancel = MotionEvent.obtain(event)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        try {
                            original.dispatchTouchEvent(cancel)
                        } finally {
                            cancel.recycle()
                        }
                    }
                    if (g.dragging) {
                        g.target.translationX = g.startTx + dx
                        g.target.translationY = g.startTy + dy
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val g = gesture
                    gesture = null
                    if (g?.dragging == true) {
                        savePosition(activity, g.target)
                        return true
                    }
                }
            }
            return false
        }
    }

    private fun findTarget(root: View, rawX: Float, rawY: Float): View? {
        if (root !is ViewGroup) return eligible(root, rawX, rawY)
        if (root is RecyclerView || root is EditText || root.visibility != View.VISIBLE) return null
        for (i in root.childCount - 1 downTo 0) {
            val child = root.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            val nested = findTarget(child, rawX, rawY)
            if (nested != null) return nested
        }
        return eligible(root, rawX, rawY)
    }

    private fun eligible(view: View, rawX: Float, rawY: Float): View? {
        if (view.id == View.NO_ID || view.visibility != View.VISIBLE || view.width < 24 || view.height < 24) return null
        if (view is EditText || view is RecyclerView) return null
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val x = rawX - loc[0]
        val y = rawY - loc[1]
        return if (x >= 0 && y >= 0 && x < view.width && y < view.height) view else null
    }

    private fun resourceKey(activity: Activity, view: View): String? {
        if (view.id == View.NO_ID) return null
        val name = runCatching { activity.resources.getResourceEntryName(view.id) }.getOrNull() ?: return null
        return OFFSET_PREFIX + activity.javaClass.name + "_" + name
    }

    private fun savePosition(activity: Activity, view: View) {
        val key = resourceKey(activity, view) ?: return
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat(key + "_x", view.translationX)
            .putFloat(key + "_y", view.translationY)
            .apply()
    }

    private fun applySavedPositions(activity: Activity) {
        val root = activity.window.decorView
        root.post {
            val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            applyTree(activity, root, prefs)
        }
    }

    private fun applyTree(activity: Activity, view: View, prefs: android.content.SharedPreferences) {
        resourceKey(activity, view)?.let { key ->
            if (prefs.contains(key + "_x")) view.translationX = prefs.getFloat(key + "_x", 0f)
            if (prefs.contains(key + "_y")) view.translationY = prefs.getFloat(key + "_y", 0f)
        }
        if (view is ViewGroup && view !is RecyclerView) {
            for (i in 0 until view.childCount) applyTree(activity, view.getChildAt(i), prefs)
        }
    }

    private fun resetPositionsIn(view: View) {
        view.translationX = 0f
        view.translationY = 0f
        if (view is ViewGroup && view !is RecyclerView) {
            for (i in 0 until view.childCount) resetPositionsIn(view.getChildAt(i))
        }
    }

    private object ToastOnce {
        private val shown = WeakHashMap<Activity, Boolean>()
        fun show(activity: Activity) {
            if (shown.put(activity, true) != true) {
                android.widget.Toast.makeText(activity, "اسحب العنصر لموضعه ثم ارفع إصبعك", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

}
