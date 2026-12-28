package com.jemcik.jemrec.contract

import com.jemcik.jemrec.ui.EarpieceIcons
import com.jemcik.jemrec.ui.SettingsIcons
import org.junit.Assert.assertEquals
import org.junit.Test

/** The icons that point or read a way, turned round where the text is read
 *  from the right, as Material's own Android files have them
 *  (google/material-design-icons, read 2026-12-27). */
class MirroredIconsTest {
    @Test fun aNotificationsAndItsButtons() {
        val mirrored = Repo.file("app/src/main/res/drawable").listFiles().orEmpty()
            .filter { it.extension == "xml" && """android:autoMirrored="true"""" in it.readText() }.map { it.nameWithoutExtension }.sorted()
        assertEquals(listOf("ic_notify_missed_call", "ic_notify_send", "ic_notify_undo"), mirrored)
    }

    @Test fun theScreens() {
        val mirrored = listOf(EarpieceIcons.Loudspeaker, SettingsIcons.Chat, SettingsIcons.CallMerge, SettingsIcons.OpenInNew, SettingsIcons.Sound)
        assertEquals(emptyList<String>(), mirrored.filter { !it.autoMirror }.map { it.name })
        assertEquals("Material's ear is the same both ways", false, EarpieceIcons.Ear.autoMirror)
    }
}
