package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The checks of the statuses tab:
 *  - your own status is ALWAYS the first row (that was the bug: it
 *    used to be a thin strip under the chat list, so it was the
 *    easiest thing in the app to miss),
 *  - the friends you have not watched come first,
 *  - the red badge inside the app counts the unread messages AND the
 *    friend requests,
 *  - the badge on the «الحالة» tab counts only what is unwatched.
 */
class StatusesTabTest {

    private fun owner(hash: String, mine: Boolean = false, items: Int = 1, name: String = "صديق", statusId: Long = 1L) =
        OwnerStatuses(
            ownerHash = hash,
            ownerName = name,
            mine = mine,
            items = List(items) { StatusBundle(post().copy(id = statusId), content()) }
        )

    private fun post() = StatusPost(
        id = 1L,
        ownerHash = "h",
        ownerName = "صديق",
        ownerPhoneDisplay = "",
        ownerPubSpki = "",
        payloadEnc = "",
        wrappedKeyEnc = "",
        keySalt = "",
        mine = false,
        createdAtMs = 0L,
        expiresAtMs = 0L
    )

    private fun content() = StatusContent(kind = "text", text = "hi")

    @Test
    fun yourOwnStatusIsAlwaysTheFirstRow() {
        val rows = StatusFeed.rows(
            myHash = "me",
            owners = listOf(owner("a"), owner("me", mine = true)),
            isSeen = { _, _ -> false }
        )
        assertEquals("me", rows.first().ownerHash)
        assertTrue("the first row is yours", rows.first().mine)
        assertEquals("حالتك", rows.first().ownerName)
    }

    @Test
    fun yourOwnRowIsThereEvenWhenYouPostedNothing() {
        val rows = StatusFeed.rows(
            myHash = "me",
            owners = listOf(owner("a")),
            isSeen = { _, _ -> false }
        )
        assertEquals(2, rows.size)
        assertEquals("me", rows[0].ownerHash)
        assertFalse("no status yet", rows[0].hasStatus)
        assertTrue("so the «+» is shown", rows[0].mine)
    }

    @Test
    fun theUnwatchedFriendsComeFirst() {
        val rows = StatusFeed.rows(
            myHash = "me",
            owners = listOf(owner("seen"), owner("fresh")),
            isSeen = { hash, _ -> hash == "seen" }
        )
        assertEquals("me", rows[0].ownerHash)
        assertEquals("fresh", rows[1].ownerHash)
        assertEquals("seen", rows[2].ownerHash)
        assertFalse(rows[1].seen)
        assertTrue(rows[2].seen)
    }

    @Test
    fun aNewStatusAfterViewingThePreviousOneIsUnseenAgain() {
        val owners = listOf(owner("friend", statusId = 8L))
        val rows = StatusFeed.rows("me", owners) { _, newestId -> newestId <= 7L }
        assertTrue("new post must restore the colored ring", !rows.last().seen)
        val alreadyViewed = StatusFeed.rows("me", owners) { _, newestId -> newestId <= 8L }
        assertTrue("viewed post uses the grey ring", alreadyViewed.last().seen)
    }

    @Test
    fun theTabBadgeCountsOnlyWhatYouDidNotWatch() {
        val owners = listOf(owner("me", mine = true), owner("a"), owner("b"), owner("c"))
        val unseen = StatusFeed.unseenCount("me", owners) { hash, _ -> hash == "a" }
        // "b" and "c" were never watched; your own status never counts.
        assertEquals(2, unseen)
    }

    @Test
    fun theRedBadgeCountsTheMessagesAndTheFriendRequests() {
        val rooms = listOf(
            SavedRoom(roomHash = "a", displayCode = "1", normalizedSecret = "s", unreadCount = 3),
            SavedRoom(roomHash = "b", displayCode = "2", normalizedSecret = "s", unreadCount = 0)
        )
        assertEquals(3, HomeRooms.inAppBadgeCount(rooms, 0))
        assertEquals(5, HomeRooms.inAppBadgeCount(rooms, 2))
        assertEquals(0, HomeRooms.inAppBadgeCount(emptyList(), 0))
    }

    @Test
    fun theRedBadgeNeverCountsNegative() {
        val rooms = listOf(
            SavedRoom(roomHash = "a", displayCode = "1", normalizedSecret = "s", unreadCount = -5)
        )
        // A negative number (a broken counter) never shows up: the
        // badge counts zero, not a minus.
        assertEquals(0, HomeRooms.inAppBadgeCount(rooms, 0))
        assertEquals(0, HomeRooms.inAppBadgeCount(rooms, -2))
        assertEquals(0, HomeRooms.unreadBadgeCount(rooms))
    }
}
