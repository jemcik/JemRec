package com.jemcik.jemrec

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.Intent
import com.jemcik.jemrec.calls.AfterCall
import com.jemcik.jemrec.calls.RecordPrompt
import com.jemcik.jemrec.contract.Repo
import com.jemcik.jemrec.recorder.RecorderSwitch
import com.jemcik.jemrec.setup.Setup
import com.jemcik.jemrec.system.BatteryHealth
import com.jemcik.jemrec.system.UsbDefault
import com.jemcik.jemrec.text.Words
import com.jemcik.jemrec.text.words
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** What JemRec said before its language changed, said again in the new one. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class LanguageChangeTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)

    @Before fun english() {
        RuntimeEnvironment.setQualifiers("+en-rUS")
        LanguageChange.started()
    }

    private fun toUkrainian() = RuntimeEnvironment.setQualifiers("+uk-rUA")

    private fun names() = manager.notificationChannels.associate { it.id to it.name.toString() }

    @Test fun theChannelsThereAreTakeTheirNewNames() {
        AfterCall.ensureChannels(app)
        RecordPrompt.ensureChannel(app)
        val before = names()
        toUkrainian()
        LanguageChange.renameChannels(app)
        assertEquals("none made, none gone", before.keys, names().keys)
        for ((id, name) in names()) assertEquals("$id is still $name", true, name != before[id])
        assertEquals(words(R.string.calls_channel_messages), names()[AfterCall.MESSAGE_CHANNEL_ID])
        assertEquals(
            words(R.string.calls_channel_messages_text),
            manager.getNotificationChannel(AfterCall.MESSAGE_CHANNEL_ID).description,
        )
    }

    /** Asked lower than it is, Android would lower one the user has changed
     *  nothing on: the Messages channel taken over from the old one as
     *  urgent (AfterCall.messageChannelToMake). */
    @Test fun aRenamedChannelKeepsItsImportance() {
        manager.createNotificationChannel(
            NotificationChannel(AfterCall.MESSAGE_CHANNEL_ID, "Messages", NotificationManager.IMPORTANCE_HIGH),
        )
        toUkrainian()
        LanguageChange.renameChannels(app)
        val now = manager.getNotificationChannel(AfterCall.MESSAGE_CHANNEL_ID)
        assertEquals(words(R.string.calls_channel_messages), now.name)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, now.importance)
    }

    /** The configuration changes for a turn and for dark too: only another
     *  language does anything, and once - told of it again, as Android tells
     *  each window of the app's, it is no news. */
    @Test fun onlyAnotherLanguageIsFollowed() {
        manager.createNotificationChannel(
            NotificationChannel(AfterCall.PROBLEM_CHANNEL_ID, "as it was", NotificationManager.IMPORTANCE_DEFAULT),
        )
        RuntimeEnvironment.setQualifiers("+night")
        LanguageChange.configured(app)
        followed()
        assertEquals("as it was", names()[AfterCall.PROBLEM_CHANNEL_ID])
        toUkrainian()
        LanguageChange.configured(app)
        followed()
        assertEquals(words(R.string.calls_channel_problems), names()[AfterCall.PROBLEM_CHANNEL_ID])
        manager.createNotificationChannel(
            NotificationChannel(AfterCall.PROBLEM_CHANNEL_ID, "as it was", NotificationManager.IMPORTANCE_DEFAULT),
        )
        LanguageChange.configured(app)
        followed()
        assertEquals("as it was", names()[AfterCall.PROBLEM_CHANNEL_ID])
    }

    /** Battery Restricted's notification and the Default USB configuration's
     *  stand until something is done about them: said again where they are. */
    @Test fun theNoticesThatStandAreSaidAgain() {
        Setup.markComplete(app)
        RecorderSwitch.set(app, true)
        shadowOf(app.getSystemService(ActivityManager::class.java)).setBackgroundRestricted(true)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        BatteryHealth.tellIfRestricted(app)
        UsbDefault.keep(app, UsbDefault.FUNCTION_MTP)
        UsbDefault.tellIfAtRisk(app)
        fun said() = shadowOf(manager).allNotifications.map { it.extras.getCharSequence("android.title").toString() }.toSet()
        fun titles() = setOf(words(R.string.phone_battery_title), words(R.string.phone_usb_title))
        val english = titles()
        assertEquals(english, said())
        toUkrainian()
        LanguageChange.follow(app)
        assertEquals(titles(), said())
        assertEquals("not one word the same", emptySet<String>(), english intersect said())
    }

    /** The phone's menus are named again by either way of hearing of a change
     *  - of the phone's second language alone too, JemRec's staying. */
    @Test fun thePhonesLanguagesAreAskedForAgain() {
        val here = Words.here()
        var asked = 0
        Words.source = object : Words.Source by here {
            override fun phoneChanged() {
                asked++
            }
        }
        LanguageChange.configured(app)
        assertEquals("the configuration", 1, asked)
        LanguageChange.follow(app)
        assertEquals("the broadcast", 2, asked)
    }

    /** The app not running: Android's broadcast, and no other. */
    @Test fun theBroadcastRenamesThem() {
        manager.createNotificationChannel(
            NotificationChannel(AfterCall.PROBLEM_CHANNEL_ID, "as it was", NotificationManager.IMPORTANCE_DEFAULT),
        )
        toUkrainian()
        app.registerReceiver(
            LanguageReceiver(),
            android.content.IntentFilter(Intent.ACTION_LOCALE_CHANGED).apply { addAction("another") },
            android.content.Context.RECEIVER_NOT_EXPORTED,
        )
        app.sendBroadcast(Intent("another"))
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        followed()
        assertEquals("as it was", names()[AfterCall.PROBLEM_CHANNEL_ID])
        app.sendBroadcast(Intent(Intent.ACTION_LOCALE_CHANGED))
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        followed()
        assertEquals(words(R.string.calls_channel_problems), names()[AfterCall.PROBLEM_CHANNEL_ID])
    }

    /** Every channel the code has a name for is renamed: one more made and
     *  not listed would keep the old language for good. */
    @Test fun everyChannelIsListed() {
        val made = Regex("""const val (\w*CHANNEL_ID) = "([^"]+)"""").findAll(Repo.app)
            .filterNot { it.groupValues[1].startsWith("LEGACY") }.map { it.groupValues[2] }.toSet()
        assertTrue("the channels in the code: $made", made.size >= 9)
        // Each made with a name no language has; one not listed keeps it.
        made.forEach { manager.createNotificationChannel(NotificationChannel(it, "?", NotificationManager.IMPORTANCE_LOW)) }
        LanguageChange.renameChannels(app)
        assertEquals(emptyMap<String, String>(), names().filterValues { it == "?" })
    }

    private fun followed() {
        Thread.getAllStackTraces().keys.filter { it.name == "jemrec-language" }.forEach { it.join(5_000) }
    }
}
