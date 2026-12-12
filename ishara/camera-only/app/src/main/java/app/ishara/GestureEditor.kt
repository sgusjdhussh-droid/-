package app.ishara

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView

/** Dialog where the user picks which command each hand gesture runs, then saves it. */
internal object GestureEditor {
    fun show(activity: Activity, current: CommandMap, onSave: (CommandMap) -> Unit) {
        val density = activity.resources.displayMetrics.density
        fun dp(n: Int) = (density * n).toInt()
        val purple = Color.rgb(105, 70, 232)
        val rows = Gesture.entries.toTypedArray()
        val pickers = mutableMapOf<Gesture, Spinner>()
        val duplicates = TextView(activity).apply {
            textSize = 12f; setTextColor(Color.rgb(160, 40, 40)); gravity = Gravity.CENTER
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(8), dp(18), dp(4))
        }
        body.addView(TextView(activity).apply {
            text = "اختار لكل حركة الأمر اللي تنفذه، وبعدين اضغط حفظ."
            textSize = 13f; setTextColor(Color.rgb(70, 66, 90)); gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        })
        for (gesture in rows) {
            body.addView(TextView(activity).apply {
                text = gesture.title
                textSize = 15f; setTextColor(Color.rgb(35, 33, 54)); gravity = Gravity.RIGHT
                setPadding(0, dp(8), 0, dp(2))
            })
            val spinner = Spinner(activity).apply {
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item,
                    Gesture.CHOICES.map { Gesture.label(it) })
                setSelection(Gesture.CHOICES.indexOf(current.command(gesture)).coerceAtLeast(0))
            }
            pickers[gesture] = spinner
            body.addView(spinner, LinearLayout.LayoutParams(-1, dp(46)))
        }
        fun chosen() = pickers.entries.fold(current) { map, (gesture, spinner) ->
            val command = Gesture.CHOICES[spinner.selectedItemPosition.coerceIn(0, Gesture.CHOICES.lastIndex)]
            map.assign(gesture, command)
        }
        fun warn(map: CommandMap) {
            val repeats = Gesture.CHOICES.mapNotNull { command ->
                val used = map.duplicate(command)
                if (used.size > 1) "${Gesture.label(command)}: ${used.joinToString(" و ") { it.title }}" else null
            }
            duplicates.text = if (repeats.isEmpty()) "" else "نفس الأمر على أكتر من حركة (مسموح):\n" + repeats.joinToString("\n")
        }
        warn(current)
        pickers.values.forEach { spinner ->
            spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = warn(chosen())
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            }
        }
        body.addView(duplicates)
        val scroll = ScrollView(activity).apply { addView(body) }
        val dialog = AlertDialog.Builder(activity)
            .setTitle("تخصيص الحركات")
            .setView(scroll)
            .setNegativeButton("إلغاء", null)
            .setNeutralButton("الافتراضي", null)
            .setPositiveButton("حفظ", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(purple)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("حفظ")
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setText("الافتراضي")
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                onSave(chosen())
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                Gesture.entries.forEach { gesture ->
                    pickers[gesture]?.setSelection(Gesture.CHOICES.indexOf(Gesture.DEFAULT.getValue(gesture)))
                }
            }
        }
        dialog.show()
    }
}
