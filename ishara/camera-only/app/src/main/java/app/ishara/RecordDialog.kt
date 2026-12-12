package app.ishara

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * "Record my own movement" flow: pick the command, perform the movement in front of the camera,
 * and the app stores the path as a template bound to that command.
 */
internal object RecordDialog {
    fun show(activity: Activity, service: MediaTrackingService) {
        val density = activity.resources.displayMetrics.density
        fun dp(n: Int) = (density * n).toInt()
        val color = Color.rgb(35, 33, 54)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(10), dp(20), dp(6))
        }
        body.addView(TextView(activity).apply {
            text = "اختار الأمر، وبعدين اعمل حركتك قدّام الكاميرا. التطبيق هيسجل مسار إيدك ويحفظه، وبعد كده نفس الحركة تنفّذ الأمر."
            textSize = 13f; setTextColor(Color.rgb(70, 66, 90)); gravity = Gravity.CENTER
        })
        val status = TextView(activity).apply {
            textSize = 15f; setTextColor(color); gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0)
        }
        val handler = Handler(Looper.getMainLooper())
        fun tick() {
            val learned = service.learnedCommands()
            status.text = if (learned.isEmpty()) "لسه مفيش حركات متسجلة."
            else "متسجل: " + learned.joinToString("، ") { Gesture.label(it) }
            handler.postDelayed({ if (activity.isFinishing) Unit else tick() }, 700)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("سجّل حركتك")
            .setView(body)
            .setNegativeButton("قفل", null)
            .create()
        Gesture.CHOICES.forEach { command ->
            body.addView(android.widget.Button(activity).apply {
                text = "سجّل حركة لـ: ${Gesture.label(command)}"
                textSize = 14f
                setOnClickListener {
                    status.text = "استعد… ابدأ الحركة دلوقتي (٣ ثواني)"
                    service.startRecording(command)
                    handler.postDelayed({
                        status.text = "خلص الوقت. شوف السطر تحت."
                    }, 3200)
                }
            }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(4) })
        }
        body.addView(status)
        body.addView(TextView(activity).apply {
            text = "سجّل حركة واحدة لكل أمر. الحركة الجديدة بتحل محل القديمة لنفس الأمر. لازم الكاميرا شغّالة والأوامر مفعّلة أثناء التسجيل."
            textSize = 11f; setTextColor(Color.rgb(120, 115, 140)); gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0)
        })
        dialog.setOnDismissListener {
            handler.removeCallbacksAndMessages(null)
            service.cancelRecording()
        }
        dialog.show()
        tick()
    }
}
