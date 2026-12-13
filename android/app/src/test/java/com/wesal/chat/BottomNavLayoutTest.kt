package com.wesal.chat

import java.io.File

/**
 * The bottom bar has to keep the shape the user asked for: ONE button
 * in the middle (the chats), THREE on the right and THREE on the left.
 * The AI lives in the bar too.
 *
 * The check reads the real layout file, so a change that breaks the
 * arrangement fails the test instead of the phone.
 */
class BottomNavLayoutTest {

    private fun layoutPath(): String {
        // The test runs from the module folder.
        val candidates = listOf(
            "src/main/res/layout/view_bottom_nav.xml",
            "app/src/main/res/layout/view_bottom_nav.xml",
            "../src/main/res/layout/view_bottom_nav.xml"
        )
        for (c in candidates) {
            val f = File(c)
            if (f.exists()) return f.absolutePath
        }
        throw AssertionError("the bottom nav layout was not found")
    }

    private fun assertTrue(cond: Boolean, msg: String) {
        if (!cond) throw AssertionError(msg)
    }

    fun runAll() {
        val xml = File(layoutPath()).readText()

        // Every button of the bar.
        for (id in listOf(
            "navStatus", "navDiscover", "navGroups", "navChats",
            "navFriends", "navAi", "navNewChat"
        )) {
            assertTrue(xml.contains("android:id=\"@+id/$id\""), "the bar must have $id")
        }

        // The order (RTL): the right side, then the middle, then the
        // left side.
        val order = listOf(
            "navStatus", "navDiscover", "navGroups", "navChats",
            "navFriends", "navAi", "navNewChat"
        ).map { xml.indexOf("android:id=\"@+id/$it\"") }
        for (i in order.indices) {
            assertTrue(order[i] >= 0, "every button must be in the layout")
            if (i > 0) {
                assertTrue(order[i] > order[i - 1], "the buttons are in the wrong order")
            }
        }

        // The chats are the middle one (the fourth of the seven) and
        // they are the highlighted one.
        val chatsAt = order.indexOf(xml.indexOf("android:id=\"@+id/navChats\""))
        assertTrue(chatsAt == 3, "the chats must be the middle button (index 3), not $chatsAt")
        val chatsBlock = xml.substring(
            xml.indexOf("android:id=\"@+id/navChats\""),
            xml.indexOf("android:id=\"@+id/navFriends\"")
        )
        assertTrue(chatsBlock.contains("bg_nav_active"), "the chats must be the highlighted button")

        // The AI is in the bar, not in the top bar any more.
        val main = File(layoutPath().replace("view_bottom_nav.xml", "activity_main.xml"))
        val mainXml = if (main.exists()) main.readText() else ""
        assertTrue(!mainXml.contains("android:id=\"@+id/btnAi\""), "the AI must leave the top bar")

        // The other screens show the same bar.
        for (screen in listOf(
            "activity_groups.xml", "activity_statuses.xml", "activity_people.xml"
        )) {
            val f = File(layoutPath().replace("view_bottom_nav.xml", screen))
            assertTrue(f.exists(), "$screen was not found")
            val body = f.readText()
            assertTrue(
                body.contains("@layout/view_bottom_nav"),
                "$screen must show the bottom bar from the first moment"
            )
        }

        println("ALL ${BottomNavLayoutTest::class.java.simpleName} TESTS PASSED")
    }
}

fun main() {
    BottomNavLayoutTest().runAll()
}
