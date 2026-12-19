package com.wesal.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The shape of the settings sheet (v1.122.0).
 *
 * The sheet used to be ONE long list: the account, the colours, the
 * notifications, the privacy, the backup and the connection tools were
 * all in the same scroll, so nobody could find anything.
 *
 * It is now a strip of six sections above ONE panel. The six panels are
 * SIBLINGS, not nested: exactly one of them is open at a time.
 *
 * Two things must not break, and both are checked here:
 *
 *  1. NOTHING IS LOST. Every control of the old flat list is still in
 *     the sheet — the list of ids below is the old sheet, taken
 *     literally, so a control that quietly disappears fails the build.
 *
 *  2. THE SHEET IS STILL ONE SHEET. The panels are siblings inside one
 *     holder, the strip sits ABOVE the holder, and exactly one panel
 *     is visible when the sheet opens.
 *
 * The behaviour on a real screen is in `docs/TESTING.md`; this test is
 * what CI can prove on its own.
 */
class SettingsSectionsTest {

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"

        val SECTIONS = listOf(
            "sectionAccount", "sectionAppearance", "sectionNotifications",
            "sectionChat", "sectionPrivacy", "sectionTools"
        )

        val TABS = listOf(
            "tabAccount", "tabAppearance", "tabNotifications",
            "tabChat", "tabPrivacy", "tabTools"
        )

        /** Every control of the old, flat sheet (v1.121.0). */
        val OLD_CONTROLS = listOf(
            "accentRow", "btnAppLock", "btnBackupExport", "btnBackupImport", "btnChangeAvatar",
            "btnClearDigest", "btnClearMood", "btnCopyMyPhone", "btnDayCycle",
            "btnDeviceCheck", "btnDigestHour", "btnDigestWeekday", "btnFileSettings",
            "btnGroupPulse", "btnLogoutPhone", "btnPermissions", "btnSaveSettings",
            "btnSettingsNearby", "etAbout", "etDisplayName", "etSettingsPin",
            "imgSettingsAvatar", "phoneBadgeBox", "swAwayMode", "swBlockScreenCapture",
            "swDailyDigest", "swDarkMode", "swDataSaver", "swGhostMode", "swHideLastSeen",
            "swHideTyping", "swLiveBg", "swMood", "swPressHaptics", "swPrivateAccount",
            "swPrivateAccountHiddenAnchor", "swReducedMotion", "swSendSound", "swThreadBadges",
            "swWeeklyDigest", "tilSettingsPin", "tvDeviceInfo", "tvSettingsAvatarLetter",
            "tvSettingsPhone"
        )

        /** What belongs to each section. */
        val SECTION_CONTROLS = mapOf(
            "sectionAccount" to listOf(
                "tvSettingsAvatarLetter", "imgSettingsAvatar", "btnChangeAvatar",
                "phoneBadgeBox", "tvSettingsPhone", "btnCopyMyPhone", "etDisplayName",
                "etAbout", "tilSettingsPin", "etSettingsPin", "btnSettingsNearby",
                "btnLogoutPhone"
            ),
            "sectionAppearance" to listOf(
                "swDarkMode", "accentRow", "swPrivateAccountHiddenAnchor",
                "swReducedMotion", "swPressHaptics", "btnDayCycle"
            ),
            "sectionNotifications" to listOf(
                "swLiveBg", "swSendSound", "swDailyDigest", "btnDigestHour",
                "swWeeklyDigest", "btnDigestWeekday", "btnClearDigest"
            ),
            "sectionChat" to listOf("swThreadBadges", "swMood", "btnClearMood", "swAwayMode"),
            "sectionPrivacy" to listOf(
                "swHideLastSeen", "swPrivateAccount", "swGhostMode",
                "swBlockScreenCapture", "swHideTyping"
            ),
            "sectionTools" to listOf(
                "swDataSaver", "btnGroupPulse", "btnFileSettings", "btnBackupExport",
                "btnBackupImport", "btnAppLock", "btnPermissions", "btnDeviceCheck",
                "tvDeviceInfo"
            )
        )
    }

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

    private fun sheet(): Element {
        val file = moduleFile("src/main/res/layout/sheet_settings.xml")
        assertTrue("missing file: ${file.absolutePath}", file.exists())
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        val doc = factory.newDocumentBuilder().parse(file)
        return doc.documentElement
    }

    private fun idOf(node: Node): String? {
        if (node !is Element) return null
        val raw = node.getAttributeNS(ANDROID, "id")
        if (raw.isBlank()) return null
        return raw.substringAfterLast('/')
    }

    private fun visibilityOf(node: Node): String? =
        (node as? Element)?.getAttributeNS(ANDROID, "visibility")?.takeIf { it.isNotBlank() }

    /** Every element of the tree that carries the given id. */
    private fun allWithId(root: Element, id: String): List<Element> {
        val found = ArrayList<Element>()
        collect(root, id, found)
        return found
    }

    private fun collect(node: Node, id: String, into: MutableList<Element>) {
        if (node is Element && idOf(node) == id) into.add(node)
        val kids = node.childNodes
        for (i in 0 until kids.length) collect(kids.item(i), id, into)
    }

    private fun descendantsWithIds(root: Element): Set<String> {
        val out = HashSet<String>()
        gather(root, out)
        return out
    }

    private fun gather(node: Node, into: MutableSet<String>) {
        if (node is Element) idOf(node)?.let { into.add(it) }
        val kids = node.childNodes
        for (i in 0 until kids.length) gather(kids.item(i), into)
    }

    @Test
    fun theSixSectionsAreSiblingsInOneHolder() {
        val root = sheet()
        val holders = allWithId(root, "settingsPanels")
        assertEquals("the sheet must have exactly one holder for the panels", 1, holders.size)
        val holder = holders[0]

        val children = holder.childNodes
            .let { n -> (0 until n.length).map { n.item(it) } }
            .filterIsInstance<Element>()
        val panelIds = children.mapNotNull { idOf(it) }
        assertEquals(
            "the six panels must be DIRECT children of the holder, side by side",
            SECTIONS.sorted(), panelIds.sorted()
        )
    }

    @Test
    fun exactlyOneSectionIsOpenWhenTheSheetOpens() {
        val root = sheet()
        val visible = SECTIONS.filter { section ->
            val panel = allWithId(root, section).firstOrNull()
            assertNotNull("the section $section is missing", panel)
            visibilityOf(panel!!) != "gone"
        }
        assertEquals("only one section may be open at a time", 1, visible.size)
        assertEquals("the account section is the one that opens", "sectionAccount", visible[0])
    }

    @Test
    fun theStripOfSectionsSitsAboveThePanels() {
        val root = sheet()
        val strips = allWithId(root, "sectionTabs")
        assertEquals("the strip of sections is missing", 1, strips.size)
        val strip = strips[0]
        val holder = allWithId(root, "settingsPanels")[0]

        // The strip is NOT inside the holder: the holder holds the six
        // panels and nothing else.
        val insideHolder = descendantsWithIds(holder)
        assertTrue(
            "the strip of sections must sit above the panels, not inside them",
            !insideHolder.contains("sectionTabs")
        )

        val stripIds = descendantsWithIds(strip)
        for (tab in TABS) {
            assertTrue("the tab $tab is missing from the strip", stripIds.contains(tab))
            val chip = allWithId(root, tab).firstOrNull()
            assertNotNull("the tab $tab is missing", chip)
            assertEquals(
                "the tab $tab must be a chip that can be marked",
                "true",
                chip!!.getAttributeNS(ANDROID, "checkable")
            )
        }
    }

    @Test
    fun everyControlOfTheOldSheetIsStillHere() {
        val root = sheet()
        val present = descendantsWithIds(root)
        val missing = OLD_CONTROLS.filter { !present.contains(it) }
        assertTrue("controls disappeared from the settings sheet: $missing", missing.isEmpty())
    }

    @Test
    fun eachSectionKeepsItsOwnControls() {
        val root = sheet()
        for ((section, controls) in SECTION_CONTROLS) {
            val panel = allWithId(root, section).firstOrNull()
            assertNotNull("the section $section is missing", panel)
            val inside = descendantsWithIds(panel!!)
            for (control in controls) {
                assertTrue(
                    "the control $control belongs to $section and is not there",
                    inside.contains(control)
                )
            }
        }
    }

    @Test
    fun theSaveButtonIsOutsideThePanelsSoItIsAlwaysReachable() {
        val root = sheet()
        val holder = allWithId(root, "settingsPanels")[0]
        val inside = descendantsWithIds(holder)
        assertTrue(
            "the save button must not disappear with a section",
            !inside.contains("btnSaveSettings")
        )
        assertTrue(
            "the save button must still exist",
            descendantsWithIds(root).contains("btnSaveSettings")
        )
    }

    @Test
    fun theSheetSwitchesTheSectionsOneAtATime() {
        val file = moduleFile("src/main/java/com/wesal/chat/MainActivity.kt")
        assertTrue("missing file: ${file.absolutePath}", file.exists())
        val code = file.readText()
        for (section in SECTIONS) {
            assertTrue(
                "the sheet must know the panel $section",
                code.contains("sb.$section")
            )
        }
        for (tab in TABS) {
            assertTrue("the sheet must know the tab $tab", code.contains("sb.$tab"))
        }
        // The panels are shown one at a time: the others are hidden.
        assertTrue(
            "the sheet must hide the panel it does not show",
            code.contains("View.GONE")
        )
        assertTrue(
            "the sheet must open one of the sections",
            code.contains("showSection(sb.tabAccount.id)")
        )
    }
}
