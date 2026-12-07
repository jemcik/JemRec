package com.jemcik.jemrec.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every notification icon is JemRec's own: a white vector in
 * res/drawable/ic_notify_*.xml. Until 1.16 they were Android's own drawables
 * (android.R.drawable), bitmaps made for older screens: on the Honor's 560 dpi
 * the missed call's, 60 px and in colour, was stretched to a blur (the user,
 * 2026-12-06). Nothing caught it: the tests read the icon's id, not the
 * picture. This holds the code to the app's own drawables and each of them to
 * one white shape, which the status bar and the shade can tint; and every
 * action to an icon, for Wear OS.
 */
class NotificationIconsTest {

    private val dir = Repo.file("app/src/main/res/drawable")
    private val icons = dir.listFiles().orEmpty().filter { it.name.startsWith("ic_notify_") }

    @Test fun theAppUsesNoneOfAndroidsOwnDrawables() {
        assertFalse(Repo.app.contains("android.R.drawable"))
    }

    @Test fun everyIconTheCodeNamesIsThereAndEveryOneIsUsed() {
        val named = Regex("""R\.drawable\.(ic_notify_\w+)""").findAll(Repo.app).map { it.groupValues[1] }.toSet()
        assertEquals(icons.map { it.nameWithoutExtension }.toSet(), named)
    }

    /** Android 7 and later show actions without their icons, but Wear OS
     *  draws them: "your app must still provide an icon" (developer.android.com,
     *  the notifications design guide, read 2026-12-06). Every action is
     *  built with one of the app's own, through AfterCall.actionIcon. */
    @Test fun everyActionCarriesAnIconOfTheAppsOwn() {
        assertFalse(Regex("""null as (android\.graphics\.drawable\.)?Icon\?""").containsMatchIn(Repo.app))
        val built = Regex("""Notification\.Action\.Builder\(\s*([^,]+),""").findAll(Repo.app).map { it.groupValues[1].trim() }.toList()
        assertTrue(built.isNotEmpty())
        built.forEach { assertTrue(it, it.matches(Regex("""(\S+\.)?actionIcon\((R\.drawable\.ic_notify_\w+|icon)\)"""))) }
    }

    @Test fun eachIsOneWhiteShapeOnClear() {
        assertTrue(icons.size >= 11)
        for (icon in icons) {
            val xml = icon.readText()
            assertTrue(icon.name, xml.contains("<vector"))
            assertTrue(icon.name, xml.contains("""android:width="24dp""""))
            val colours = Regex("""android:(fill|stroke)Color="([^"]+)"""").findAll(xml).map { it.groupValues[2] }.toList()
            assertTrue(icon.name, colours.isNotEmpty())
            assertEquals(icon.name, setOf("#FFFFFF"), colours.toSet())
            assertFalse(icon.name, xml.contains("android:tint"))
        }
    }
}
