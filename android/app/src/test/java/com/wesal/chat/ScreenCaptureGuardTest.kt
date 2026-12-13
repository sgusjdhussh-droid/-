package com.wesal.chat

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Wiring check for the screen-capture protection (v1.107.0).
 *
 * The behaviour itself needs a real device (FLAG_SECURE is an Android
 * window feature), so this test does what CI *can* prove: that the
 * setting exists, that it is wired into the settings sheet, and that the
 * chat window actually applies it. The device checks are in
 * `docs/TESTING.md` (rows 21-23).
 */
class ScreenCaptureGuardTest {

    private fun moduleFile(path: String): File {
        var dir: File? = File(".").absoluteFile
        // The Gradle unit test runs with the module directory as the
        // working directory; walk up until the file is found so the test
        // also works when Gradle is invoked from the repository root.
        repeat(4) {
            val candidate = File(dir, path)
            if (candidate.exists()) return candidate
            dir = dir?.parentFile
        }
        return File(dir, path)
    }

    private fun read(path: String): String {
        val file = moduleFile(path)
        assertTrue("missing file: ${file.absolutePath}", file.exists())
        return file.readText()
    }

    @Test
    fun settingsSheetHasTheSwitch() {
        val xml = read("src/main/res/layout/sheet_settings.xml")
        assertTrue("the settings sheet must offer the switch", xml.contains("@+id/swBlockScreenCapture"))
        assertTrue("the switch must be labelled", xml.contains("منع لقطات الشاشة"))
    }

    @Test
    fun theChatWindowAppliesTheProtection() {
        val chat = read("src/main/java/com/wesal/chat/ChatActivity.kt")
        assertTrue("the chat must read the setting", chat.contains("isScreenCaptureBlocked()"))
        assertTrue("the chat must apply FLAG_SECURE", chat.contains("FLAG_SECURE"))
    }

    @Test
    fun theStoreHasTheSetting() {
        val store = read("src/main/java/com/wesal/chat/LocalStore.kt")
        assertTrue("the store must keep the setting", store.contains("isScreenCaptureBlocked"))
        // On by default: the promise of the app is that only the two
        // devices can read the message.
        assertTrue(
            "the protection must default to ON",
            store.contains("prefs.getBoolean(KEY_BLOCK_SCREEN_CAPTURE, true)")
        )
    }

    @Test
    fun theSettingsScreenCanTurnItOff() {
        val main = read("src/main/java/com/wesal/chat/MainActivity.kt")
        assertTrue("the switch must be readable", main.contains("store.isScreenCaptureBlocked()"))
        assertTrue("the switch must be writable", main.contains("store.setScreenCaptureBlocked(checked)"))
    }
}
