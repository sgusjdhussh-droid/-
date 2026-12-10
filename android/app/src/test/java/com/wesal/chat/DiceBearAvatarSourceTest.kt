package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiceBearAvatarSourceTest {
    @Test
    fun onlyCatalogStylesCanGenerateAvatarUrls() {
        val url = DiceBearAvatarSource.imageUrl("notionists", "seed with spaces")
        assertEquals(
            "https://api.dicebear.com/11.x/notionists/png?seed=seed+with+spaces&size=256",
            url
        )
        assertNull(DiceBearAvatarSource.imageUrl("../../other-host", "seed"))
        assertTrue(DiceBearAvatarSource.styles.size >= 6)
    }
}
