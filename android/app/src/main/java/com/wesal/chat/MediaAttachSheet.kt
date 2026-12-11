package com.wesal.chat

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/** Compact two-row attachment menu; media browsing starts only after Gallery is tapped. */
object MediaAttachSheet {
    data class Action(val label: String, val icon: Int, val onClick: () -> Unit)

    fun show(activity: AppCompatActivity, actions: List<Action>, onCamera: () -> Unit) {
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        val sheet = BottomSheetDialog(activity)
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(18))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(ContextCompat.getColor(activity, R.color.bg_surface_elevated))
                cornerRadii = floatArrayOf(dp(28).toFloat(), dp(28).toFloat(), dp(28).toFloat(), dp(28).toFloat(), 0f, 0f, 0f, 0f)
            }
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        root.addView(View(activity).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(ContextCompat.getColor(activity, R.color.text_secondary))
            }
        }, LinearLayout.LayoutParams(dp(56), dp(5)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
            bottomMargin = dp(24)
        })

        val items = listOf(Action("الكاميرا", R.drawable.ic_camera_white, onCamera)) + actions
        items.chunked(4).forEach { rowItems ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            rowItems.forEach { action ->
                val tile = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, dp(154), 1f)
                    setPadding(dp(2), dp(4), dp(2), dp(6))
                    isClickable = true
                    isFocusable = true
                    Motion.pressable(this)
                    setOnClickListener {
                        sheet.dismiss()
                        action.onClick()
                    }
                }
                val icon = ImageView(activity).apply {
                    setImageResource(action.icon)
                    setColorFilter(0xFFFFFFFF.toInt())
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(ContextCompat.getColor(activity, R.color.brand_primary_dark))
                        setStroke(dp(2), ContextCompat.getColor(activity, R.color.bg_surface))
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(68), dp(68))
                    setPadding(dp(17), dp(17), dp(17), dp(17))
                    contentDescription = action.label
                }
                tile.addView(icon)
                tile.addView(TextView(activity).apply {
                    text = action.label
                    textSize = 14.5f
                    gravity = Gravity.CENTER
                    maxLines = 1
                    setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
                    setPadding(0, dp(10), 0, 0)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                row.addView(tile)
            }
            root.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(154)))
        }

        sheet.setContentView(root)
        sheet.setOnShowListener {
            sheet.behavior?.apply {
                state = BottomSheetBehavior.STATE_EXPANDED
                skipCollapsed = true
                isDraggable = true
            }
        }
        sheet.show()
    }
}
