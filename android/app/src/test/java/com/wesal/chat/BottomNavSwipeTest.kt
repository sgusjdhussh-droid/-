package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BottomNavSwipeTest {
    @Test
    fun ltrSwipesMoveForwardAndBackwardAcrossSections() {
        assertEquals("groups", SectionSwipeTarget.target("chats", -100f, rtl = false))
        assertEquals("chats", SectionSwipeTarget.target("groups", 100f, rtl = false))
    }

    @Test
    fun rtlSwipesReverseThePhysicalDirection() {
        assertEquals("groups", SectionSwipeTarget.target("chats", 100f, rtl = true))
        assertEquals("chats", SectionSwipeTarget.target("groups", -100f, rtl = true))
    }

    @Test
    fun sectionEndsAndUnknownSectionsDoNotNavigate() {
        assertNull(SectionSwipeTarget.target("chats", 100f, rtl = false))
        assertNull(SectionSwipeTarget.target("discover", -100f, rtl = false))
        assertNull(SectionSwipeTarget.target("missing", -100f, rtl = false))
        assertNull(SectionSwipeTarget.target("chats", 0f, rtl = false))
    }
}
