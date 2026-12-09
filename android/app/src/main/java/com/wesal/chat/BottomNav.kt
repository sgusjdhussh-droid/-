package com.wesal.chat

import android.content.Intent
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.wesal.chat.databinding.ViewBottomNavBinding

/**
 * The bottom bar of the app — the same one on every screen.
 *
 * The arrangement the user asked for: ONE button in the middle (the
 * chats, the one that is highlighted), THREE on the right and THREE on
 * the left. The AI is one of them: it used to hide in the top bar,
 * where nobody looked for it.
 *
 * Every screen that shows the bar calls [wire] once, and the bar
 * takes the user anywhere from anywhere.
 */
object BottomNav {

    /**
     * Wires the bar of the given activity.
     *
     * @param current the section the screen belongs to ("chats",
     *   "friends", "groups", "discover", "status"): it stays in its
     *   place and does nothing when it is pressed again.
     * @param onNewChat what to do when the new-chat button is pressed.
     */
    fun wire(
        activity: AppCompatActivity,
        nav: ViewBottomNavBinding,
        current: String,
        onNewChat: () -> Unit
    ) {
        Motion.pressable(nav.navChats)
        Motion.pressable(nav.navFriends)
        Motion.pressable(nav.navGroups)
        Motion.pressable(nav.navDiscover)
        Motion.pressable(nav.navStatus)
        Motion.pressable(nav.navAi)
        Motion.pressable(nav.btnNavNewChat)

        // The middle one: the chats.
        nav.navChats.setOnClickListener {
            if (current == "chats") return@setOnClickListener
            activity.startActivity(
                Intent(activity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        nav.navFriends.setOnClickListener {
            if (current == "friends") return@setOnClickListener
            activity.startActivity(PeopleActivity.intent(activity, PeopleActivity.TAB_FRIENDS))
            activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        nav.navDiscover.setOnClickListener {
            if (current == "discover") return@setOnClickListener
            activity.startActivity(PeopleActivity.intent(activity, PeopleActivity.TAB_DISCOVER))
            activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        nav.navGroups.setOnClickListener {
            if (current == "groups") return@setOnClickListener
            activity.startActivity(Intent(activity, GroupsActivity::class.java))
            activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        nav.navStatus.setOnClickListener {
            if (current == "status") return@setOnClickListener
            activity.startActivity(StatusesActivity.intent(activity))
            activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        nav.navAi.setOnClickListener {
            activity.startActivity(Intent(activity, AiChatActivity::class.java))
            activity.overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }

        nav.navNewChat.setOnClickListener { onNewChat() }
        nav.btnNavNewChat.setOnClickListener { onNewChat() }

        // The section the user is in is the highlighted one — the
        // middle button is the chats, and it is the one that shines.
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
        // The labels: the active one is in the brand colour.
        for (item in items) {
            val label = (0 until item.childCount)
                .map { item.getChildAt(it) }
                .filterIsInstance<android.widget.TextView>()
                .firstOrNull { it.text.isNotEmpty() }
            label?.setTextColor(
                androidx.core.content.ContextCompat.getColor(
                    activity,
                    if (item === active) R.color.brand_primary else R.color.text_secondary
                )
            )
            label?.setTypeface(null, if (item === active) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    /** Hides the whole bar (for the screens that need the space). */
    fun hide(nav: ViewBottomNavBinding) {
        nav.root.visibility = View.GONE
    }
}
