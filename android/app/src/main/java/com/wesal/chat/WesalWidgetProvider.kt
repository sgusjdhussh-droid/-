package com.wesal.chat

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

/**
 * Home-screen widget (v1.62): the 3 most recent chats with unread
 * badges, straight from the local store — no network. Tapping a row
 * opens that chat; tapping anywhere else opens Wesal. When the app
 * lock is enabled, previews are hidden so nothing private leaks onto
 * the home screen. Refreshed by the system every 30 min and pushed
 * immediately whenever the home list or the background poll sees new
 * data ([refresh]).
 */
class WesalWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { updateWidget(context, manager, it) }
    }

    companion object {

        fun refresh(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context) ?: return
                val name = ComponentName(context, WesalWidgetProvider::class.java)
                manager.getAppWidgetIds(name).forEach { updateWidget(context, manager, it) }
            } catch (_: Throwable) {
            }
        }

        private fun badgeText(count: Int): String = if (count > 99) "99+" else count.toString()

        private fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_wesal)
            try {
                val store = LocalStore(context)
                val visible = store.getRooms().filter { !it.archived }
                val top = visible.take(3)
                val totalUnread = visible.sumOf { it.unreadCount }
                val lockOn = store.isAppLockEnabled()

                views.setTextViewText(
                    R.id.widgetHeaderSub,
                    when {
                        totalUnread > 0 -> "عندك $totalUnread رسالة غير مقروءة"
                        visible.isEmpty() -> "ابدأ أول محادثة لك"
                        else -> "أحدث المحادثات"
                    }
                )
                if (totalUnread > 0) {
                    views.setViewVisibility(R.id.widgetUnreadBadge, View.VISIBLE)
                    views.setTextViewText(R.id.widgetUnreadBadge, badgeText(totalUnread))
                } else {
                    views.setViewVisibility(R.id.widgetUnreadBadge, View.GONE)
                }
                views.setViewVisibility(
                    R.id.widgetEmpty,
                    if (top.isEmpty()) View.VISIBLE else View.GONE
                )

                val rowIds = listOf(R.id.widgetRow1, R.id.widgetRow2, R.id.widgetRow3)
                val letterIds = listOf(R.id.widgetLetter1, R.id.widgetLetter2, R.id.widgetLetter3)
                val titleIds = listOf(R.id.widgetTitle1, R.id.widgetTitle2, R.id.widgetTitle3)
                val previewIds = listOf(R.id.widgetPreview1, R.id.widgetPreview2, R.id.widgetPreview3)
                val timeIds = listOf(R.id.widgetTime1, R.id.widgetTime2, R.id.widgetTime3)
                val badgeIds = listOf(R.id.widgetBadge1, R.id.widgetBadge2, R.id.widgetBadge3)

                for (i in 0..2) {
                    val room = top.getOrNull(i)
                    if (room == null) {
                        views.setViewVisibility(rowIds[i], View.GONE)
                        continue
                    }
                    views.setViewVisibility(rowIds[i], View.VISIBLE)
                    views.setTextViewText(letterIds[i], room.avatarLetter())
                    views.setTextViewText(titleIds[i], room.effectiveTitle())
                    views.setTextViewText(
                        previewIds[i],
                        when {
                            lockOn -> "🔒 افتح وصال لعرض الرسائل"
                            // A chat that is locked with its own PIN
                            // keeps its content to itself — the widget
                            // is outside the chat.
                            store.isChatLocked(room.roomHash) -> store.lockedChatPreview()
                            room.lastPreview.isNotBlank() ->
                                (if (room.lastMsgMine) "أنت: " else "") + room.lastPreview
                            else -> "…"
                        }
                    )
                    views.setTextViewText(
                        timeIds[i],
                        if (room.lastMessageAt > 0L) {
                            TimeFormatter.formatRoomListTime(room.lastMessageAt)
                        } else {
                            ""
                        }
                    )
                    if (room.unreadCount > 0) {
                        views.setViewVisibility(badgeIds[i], View.VISIBLE)
                        views.setTextViewText(badgeIds[i], badgeText(room.unreadCount))
                    } else {
                        views.setViewVisibility(badgeIds[i], View.GONE)
                    }
                    val chatIntent = Intent(context, ChatActivity::class.java).apply {
                        putExtra(ChatActivity.EXTRA_ROOM_HASH, room.roomHash)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    }
                    val chatPi = PendingIntent.getActivity(
                        context, 100 + i, chatIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                    views.setOnClickPendingIntent(rowIds[i], chatPi)
                }

                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val openPi = PendingIntent.getActivity(
                    context, 99, openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val aiPi = PendingIntent.getActivity(
                    context, 97,
                    Intent(context, AiChatActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widgetBtnAi, aiPi)
                val searchPi = PendingIntent.getActivity(
                    context, 98,
                    Intent(context, GlobalSearchActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widgetBtnSearch, searchPi)
                views.setOnClickPendingIntent(R.id.widgetRoot, openPi)
                views.setOnClickPendingIntent(R.id.widgetHeader, openPi)
                views.setOnClickPendingIntent(R.id.widgetEmpty, openPi)
            } catch (_: Throwable) {
            }
            manager.updateAppWidget(widgetId, views)
        }
    }
}
