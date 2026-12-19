package com.wesal.chat

/**
 * The home screen is split in two places: the private chats (the list
 * under the search bar) and the groups (their own screen). The
 * statuses have their own tab in the bottom bar.
 *
 * The rules live here — pure, so they can be tested without a phone.
 */
object HomeRooms {

    /** The private (direct) chats of the home list. */
    fun privateChats(rooms: List<SavedRoom>): List<SavedRoom> =
        rooms.filter { !it.isGroup }

    /** The group chats (their own screen). */
    fun groupChats(rooms: List<SavedRoom>): List<SavedRoom> =
        rooms.filter { it.isGroup }

    /**
     * The number on the launcher icon: every message that is still
     * waiting, over all the chats.
     */
    fun unreadBadgeCount(rooms: List<SavedRoom>): Int =
        rooms.sumOf { it.unreadCount.coerceAtLeast(0) }

    /**
     * The little red badge INSIDE the app (the bell in the top bar).
     *
     * It counts everything that waits for the user: the messages
     * nobody read yet AND the friend requests that were not answered.
     * The bell opens the screen that lists exactly these things, so
     * the number is never a mystery.
     */
    fun inAppBadgeCount(rooms: List<SavedRoom>, pendingFriendRequests: Int): Int =
        unreadBadgeCount(rooms) + pendingFriendRequests.coerceAtLeast(0)
}
