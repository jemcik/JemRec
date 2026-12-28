package com.jemcik.jemrec.text

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import com.jemcik.jemrec.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.util.ReflectionHelpers
import java.util.Locale
import kotlin.concurrent.thread

/** Android's menus by the names the phone's Settings app has for them. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [33, 36])
class PhoneMenusTest {
    private var opened = 0

    /** A Settings app with [labels], "%s" in one being the language it is read
     *  in: by default one label, and one it has, but empty. */
    private inner class Settings(
        base: Context,
        private val language: String = "?",
        private val labels: Map<String, String> = mapOf("enable_adb" to " USB in %s ", "build_number" to ""),
        private val asked: () -> Unit = {},
    ) : ContextWrapper(base) {
        override fun getSystemService(name: String): Any? {
            if (name == LOCALE_SERVICE) asked()
            return super.getSystemService(name)
        }

        override fun createPackageContext(name: String, flags: Int): Context {
            assertEquals("com.android.settings", name)
            opened++
            return this
        }

        override fun createConfigurationContext(configuration: Configuration) =
            Settings(baseContext, configuration.locales[0].language, labels)

        @Suppress("DEPRECATION") // The one way to a Resources of the test's own.
        override fun getResources(): Resources {
            val real = super.getResources()
            return object : Resources(real.assets, real.displayMetrics, real.configuration) {
                override fun getIdentifier(name: String, type: String?, pkg: String?) = labels.keys.indexOf(name) + 1
                override fun getString(id: Int) = labels.values.elementAt(id - 1).replace("%s", language)
            }
        }
    }

    /** Asked at every drawing: the phone is once, until it says that its
     *  languages changed; and Settings is opened once for a language. */
    @Test fun readOnceUntilThePhoneChanges() {
        RuntimeEnvironment.setQualifiers("+uk-rUA")
        val menus = PhoneMenus(Settings(RuntimeEnvironment.getApplication()))
        assertEquals("USB in uk", menus.name(Menu.USB_DEBUGGING))
        RuntimeEnvironment.setQualifiers("+pl-rPL")
        assertEquals("not told yet", "USB in uk", menus.name(Menu.USB_DEBUGGING))
        assertEquals(1, opened)
        menus.phoneChanged()
        assertEquals("USB in pl", menus.name(Menu.USB_DEBUGGING))
        menus.phoneChanged()
        menus.name(Menu.USB_DEBUGGING)
        assertEquals("the same language again", 2, opened)
    }

    /** Its languages may change while they are read, on another thread: the
     *  ones read are not kept then. */
    @Test fun aChangeWhileReadingIsNotLost() {
        RuntimeEnvironment.setQualifiers("+uk-rUA")
        var told: Thread? = null
        lateinit var menus: PhoneMenus
        menus = PhoneMenus(Settings(RuntimeEnvironment.getApplication(), asked = {
            if (told == null) told = thread { menus.phoneChanged() }.apply { join(300) }
        }))
        assertEquals("USB in uk", menus.name(Menu.USB_DEBUGGING))
        checkNotNull(told) { "the phone was not asked" }.join()
        RuntimeEnvironment.setQualifiers("+pl-rPL")
        assertEquals("USB in pl", menus.name(Menu.USB_DEBUGGING))
    }

    /** Android 12 has no language for one app, and no LocaleManager to ask. */
    @Test fun android12IsReadFromItsOwnResources() {
        RuntimeEnvironment.setQualifiers("+uk-rUA")
        val sdk = Build.VERSION.SDK_INT
        try {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", Build.VERSION_CODES.S)
            val menus = PhoneMenus(Settings(RuntimeEnvironment.getApplication(), asked = { error("no such service on 12") }))
            assertEquals("USB in uk", menus.name(Menu.USB_DEBUGGING))
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
        }
    }

    /** None or an empty one is no name: Android's own is said then. */
    @Test fun aNameThePhoneHasNotIsNone() {
        val menus = PhoneMenus(Settings(RuntimeEnvironment.getApplication()))
        assertNull(menus.name(Menu.BUILD_NUMBER))
        assertNull(menus.name(Menu.WIRELESS_DEBUGGING))
    }

    /** A maker's own label before Android's, which may be a leftover: on the
     *  Honor (Android 17, 2026-12-28) the one Android has for Do Not Disturb
     *  says "Interruptions", and JemRec, in Hebrew there, said so too. An
     *  empty one is none. */
    @Test fun aMakersLabelBeforeAndroids() {
        fun menus(vararg labels: Pair<String, String>) = PhoneMenus(Settings(RuntimeEnvironment.getApplication(), labels = mapOf(*labels)))
        val honor = menus(
            "zen_mode_settings_title" to "Interruptions",
            "enable_disturbing_settings" to "Do Not Disturb",
            "development_settings_title" to "Параметри розробника",
            "hw_development_settings_title" to "Для розробників",
        )
        assertEquals("Do Not Disturb", honor.name(Menu.DO_NOT_DISTURB))
        assertEquals("Для розробників", honor.name(Menu.DEVELOPER_OPTIONS))
        val empty = menus("enable_disturbing_settings" to " ", "zen_mode_settings_title" to "Do not disturb")
        assertEquals("the maker's, empty", "Do not disturb", empty.name(Menu.DO_NOT_DISTURB))
        assertEquals("a phone with Android's alone", "Do not disturb", menus("zen_mode_settings_title" to "Do not disturb").name(Menu.DO_NOT_DISTURB))
    }

    /** A phone whose Settings cannot be opened. */
    @Test fun noSettingsNoNames() = assertNull(PhoneMenus(RuntimeEnvironment.getApplication()).name(Menu.USB_DEBUGGING))

    /** JemRec in [jemRec] on a phone in [phone]: Android 13 and later let the
     *  two differ. */
    @Suppress("DEPRECATION") // The app's own resources alone, as Android changes them for its own language.
    private fun languages(phone: String, jemRec: String) {
        val app = RuntimeEnvironment.getApplication()
        RuntimeEnvironment.setQualifiers("+$phone")
        app.resources.updateConfiguration(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(jemRec)) }, null)
        Words.from(app)
        assertEquals(jemRec, Words.language)
    }

    /** A name no label gives: in the language the phone's own screens are in.
     *  On the Honor in English, with JemRec in Ukrainian, a warning sent the
     *  user to «Запуск додатків», which that phone calls "App launch". */
    @Test fun aMakersMenuIsNamedAsThePhoneIsRead() {
        languages(phone = "en-rGB", jemRec = "uk")
        assertEquals("App launch", phoneName(R.string.phone_menu_app_launch))
        assertEquals("a menu Settings gives no name for", "USB debugging", Menu.USB_DEBUGGING.shown())
        assertEquals("inside a text", "У режимі «Do Not Disturb»", words(R.string.answer_dnd_title))
        assertEquals("JemRec's own text", "Готовий записувати", words(R.string.header_memo_ready))
        languages(phone = "uk-rUA", jemRec = "uk")
        assertEquals("Запуск додатків", phoneName(R.string.phone_menu_app_launch))
        assertEquals("Налагодження USB", Menu.USB_DEBUGGING.shown())
        languages(phone = "pl-rPL", jemRec = "uk")
        assertEquals("a language JemRec has not", "App launch", phoneName(R.string.phone_menu_app_launch))
    }

    /** ...and stands whole in a sentence read the other way. */
    @Test fun aMenuInASentenceReadTheOtherWay() {
        languages(phone = "en-rGB", jemRec = "he")
        assertTrue(words(R.string.answer_dnd_title), "\u2066Do Not Disturb\u2069" in words(R.string.answer_dnd_title))
        languages(phone = "iw-rIL", jemRec = "uk")
        assertTrue(words(R.string.answer_dnd_title), "\u2068נא לא להפריע\u2069" in words(R.string.answer_dnd_title))
    }

    /** In English JemRec's own words, whatever the phone is in. */
    @Test fun inEnglishTheEnglishNames() {
        languages(phone = "uk-rUA", jemRec = "en")
        assertEquals("App launch", phoneName(R.string.phone_menu_app_launch))
        assertEquals("USB debugging", Menu.USB_DEBUGGING.shown())
    }
}
