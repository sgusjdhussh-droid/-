package com.wesal.chat

import android.content.Intent
import android.content.res.ColorStateList
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.widget.ImageViewCompat
import androidx.core.content.ContextCompat
import com.wesal.chat.databinding.ViewBottomNavBinding
import java.util.WeakHashMap

/**
 * The bottom bar of the app — the same one on every screen.
 *
 * The requested order is chats, groups, statuses, friends, discover.
 * The AI entry lives in the top bar, and new-chat creation is in Settings.
 *
 * Every screen that shows the bar calls [wire] once, and the bar
 * takes the user anywhere from anywhere.
 */
internal object SectionSwipeTarget {
    private val order = listOf("chats", "groups", "status", "friends", "discover")

    /** Physical horizontal gesture to adjacent section; RTL reverses the flow. */
    fun target(current: String, deltaX: Float, rtl: Boolean): String? {
        val index = order.indexOf(current)
        if (index < 0 || deltaX == 0f) return null
        val forward = if (rtl) deltaX > 0f else deltaX < 0f
        val target = (index + if (forward) 1 else -1).coerceIn(order.indices)
        return order.getOrNull(target)?.takeIf { target != index }
    }
}

object BottomNav {

    private data class SwipeStart(val x: Float, val y: Float)
    private val swipeStarts = WeakHashMap<AppCompatActivity, SwipeStart>()

    /**
     * Called from each primary section's dispatchTouchEvent so child lists
     * and cards can participate without installing listeners on every row.
     * A horizontal swipe advances one section; RTL direction follows the
     * reading direction. Text editing and vertical scrolling are untouched.
     */
    fun handleSwipe(activity: AppCompatActivity, event: MotionEvent, current: String): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> swipeStarts[activity] = SwipeStart(event.rawX, event.rawY)
            MotionEvent.ACTION_CANCEL -> swipeStarts.remove(activity)
            MotionEvent.ACTION_UP -> {
                val start = swipeStarts.remove(activity) ?: return false
                if (activity.currentFocus is EditText) return false
                val dx = event.rawX - start.x
                val dy = event.rawY - start.y
                val threshold = 72f * activity.resources.displayMetrics.density
                if (kotlin.math.abs(dx) < threshold || kotlin.math.abs(dx) < kotlin.math.abs(dy) * 1.35f) {
                    return false
                }
                val rtl = activity.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
                val target = SectionSwipeTarget.target(current, dx, rtl) ?: return false
                openSection(activity, target)
                return true
            }
        }
        return false
    }

    private fun openSection(activity: AppCompatActivity, section: String) {
        val intent = when (section) {
            "chats" -> Intent(activity, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            "groups" -> Intent(activity, GroupsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            "status" -> StatusesActivity.intent(activity)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            "friends" -> PeopleActivity.intent(activity, PeopleActivity.TAB_FRIENDS)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            else -> PeopleActivity.intent(activity, PeopleActivity.TAB_DISCOVER)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        activity.startActivity(intent)
        activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
    }

    /**
     * Wires the bar of the given activity.
     *
     * @param current the section the screen belongs to ("chats",
     *   "friends", "groups", "discover", "status"): it stays in its
     *   place and does nothing when it is pressed again.
     */
    fun wire(
        activity: AppCompatActivity,
        nav: ViewBottomNavBinding,
        current: String
    ) {
        Motion.pressable(nav.navChats)
        Motion.pressable(nav.navFriends)
        Motion.pressable(nav.navGroups)
        Motion.pressable(nav.navDiscover)
        Motion.pressable(nav.navStatus)

        // The middle one: the chats.
        nav.navChats.setOnClickListener {
            if (current == "chats") return@setOnClickListener
            activity.startActivity(
                Intent(activity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        nav.navFriends.setOnClickListener {
            if (current == "friends") return@setOnClickListener
            activity.startActivity(PeopleActivity.intent(activity, PeopleActivity.TAB_FRIENDS)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        nav.navDiscover.setOnClickListener {
            if (current == "discover") return@setOnClickListener
            activity.startActivity(PeopleActivity.intent(activity, PeopleActivity.TAB_DISCOVER)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        nav.navGroups.setOnClickListener {
            if (current == "groups") return@setOnClickListener
            activity.startActivity(Intent(activity, GroupsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        nav.navStatus.setOnClickListener {
            if (current == "status") return@setOnClickListener
            activity.startActivity(StatusesActivity.intent(activity)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        // The current section is highlighted in the reordered five-item bar.
        val active = when (current) {
            "chats" -> nav.navChats
            "friends" -> nav.navFriends
            "groups" -> nav.navGroups
            "discover" -> nav.navDiscover
            "status" -> nav.navStatus
            else -> null
        }
        val items = listOf(nav.navChats, nav.navFriends, nav.navGroups, nav.navDiscover, nav.navStatus)
        for (item in items) {
            val on = item === active
            item.setBackgroundResource(
                if (on) R.drawable.bg_nav_active else R.drawable.bg_nav_item
            )
        }
        // Keep the icon, label, selected state and TalkBack name in sync.
        // Treat each tab as one accessible control instead of announcing the
        // icon and its text as two unrelated focus stops.
        val labels = mapOf(
            nav.navChats to "المحادثات",
            nav.navFriends to "الأصدقاء",
            nav.navGroups to "المجموعات",
            nav.navDiscover to "اكتشف",
            nav.navStatus to "الحالات"
        )
        for (item in items) {
            val selected = item === active
            val label = (0 until item.childCount)
                .map { item.getChildAt(it) }
                .filterIsInstance<TextView>()
                .firstOrNull { it.text.isNotEmpty() }
            val title = labels[item].orEmpty()
            item.isSelected = selected
            item.isFocusable = true
            item.isClickable = true
            item.contentDescription = title
            ViewCompat.setStateDescription(item, if (selected) "محدد" else null)
            item.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES

            label?.setTextColor(
                ContextCompat.getColor(
                    activity,
                    if (selected) R.color.brand_primary else R.color.text_secondary
                )
            )
            label?.setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            label?.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            tintNavigationIcons(
                item,
                ContextCompat.getColor(
                    activity,
                    if (selected) R.color.brand_primary else R.color.text_secondary
                )
            )
        }
        nav.root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        syncStatusBadgeAccessibility(nav)
    }

    /** Keep the count accessible without adding a second focus stop. */
    fun syncStatusBadgeAccessibility(nav: ViewBottomNavBinding) {
        val badge = nav.tvStatusBadge
        badge.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val suffix = if (badge.visibility != View.VISIBLE) {
            ""
        } else {
            val count = badge.text?.toString().orEmpty()
            if (count.isBlank()) "، توجد تحديثات جديدة" else "، $count تحديثات جديدة"
        }
        nav.navStatus.contentDescription = "الحالات$suffix"
    }

    private fun tintNavigationIcons(view: View, color: Int) {
        if (view is ImageView) {
            view.contentDescription = null
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            ImageViewCompat.setImageTintList(view, ColorStateList.valueOf(color))
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                tintNavigationIcons(view.getChildAt(index), color)
            }
        }
    }

    /** Hides the whole bar (for the screens that need the space). */
    fun hide(nav: ViewBottomNavBinding) {
        nav.root.visibility = View.GONE
    }
}
