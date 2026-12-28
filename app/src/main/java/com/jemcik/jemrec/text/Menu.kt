package com.jemcik.jemrec.text

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import android.text.TextUtils
import android.view.View
import androidx.annotation.StringRes
import com.jemcik.jemrec.R

/**
 * Android's own menus and switches that JemRec's text sends the user to. The
 * text names one as a token, "{wireless_debugging}", never in words, so it is
 * always the name the phone shows: a wrong one stops setup.
 *
 * [own] is Android's official name for it (AOSP, SettingsLib and Settings),
 * said where the phone gives none: in the phone's language too ([phoneName]).
 * [ids] are its labels in the phone's Settings app, looked at in order. Makers
 * rename menus: on the Honor (Android 17, 2026-12-23) «Номер збірки» where
 * Android has «Номер складання». The row that opens Developer options has a
 * label of the maker's own there, and so has Do Not Disturb: that phone's copy
 * of Android's label for it says "Interruptions", and its screen says Do Not
 * Disturb (2026-12-28). The maker's stand before Android's here.
 */
enum class Menu(@param:StringRes internal val own: Int, internal vararg val ids: String) {
    WIRELESS_DEBUGGING(R.string.menu_wireless_debugging, "enable_adb_wireless"),
    USB_DEBUGGING(R.string.menu_usb_debugging, "enable_adb"),
    DEVELOPER_OPTIONS(R.string.menu_developer_options, "hw_development_settings_title", "development_settings_title"),
    PAIR_WITH_CODE(R.string.menu_pair_with_code, "adb_pair_method_code_title"),
    DEFAULT_USB(R.string.menu_default_usb, "usb_default_label"),
    NO_DATA_TRANSFER(R.string.menu_no_data_transfer, "usb_use_charging_only"),
    FILE_TRANSFER(R.string.menu_file_transfer, "usb_use_file_transfers"),
    USB_TETHERING(R.string.menu_usb_tethering, "usb_use_tethering"),
    WEBCAM(R.string.menu_webcam, "usb_use_uvc_webcam"),
    ADB_TIMEOUT(R.string.menu_adb_timeout, "adb_authorization_timeout_title"),
    SYSTEM(R.string.menu_system, "header_category_system"),
    APP_INFO(R.string.menu_app_info, "application_info_label"),
    BUILD_NUMBER(R.string.menu_build_number, "build_number"),
    ABOUT_PHONE(R.string.menu_about_phone, "about_settings"),
    PERMISSIONS(R.string.menu_permissions, "permissions_label"),
    RESTRICTED(R.string.menu_restricted, "manager_battery_usage_restricted_title"),
    DO_NOT_DISTURB(R.string.menu_do_not_disturb, "enable_disturbing_settings", "zen_mode_settings_title"),
    ;

    /** As the text names it: "{wireless_debugging}". */
    internal val token: String get() = "{${name.lowercase(java.util.Locale.ROOT)}}"

    companion object {
        /** [text] with each menu's token as its name. */
        internal fun fill(text: String): String {
            if ('{' !in text) return text
            return entries.fold(text) { t, menu -> if (menu.token in t) t.replace(menu.token, whole(menu.shown())) else t }
        }
    }

    /** Its name: the phone's own, but JemRec's words in English, where every
     *  text was written with them and nothing is to change. */
    fun shown(): String {
        val source = Words.here()
        return (if (Words.language == "en") null else source.menu(this)) ?: source.phoneName(own)
    }
}

/**
 * The names from the phone's Settings app, in the language the phone itself is
 * in - the one its menus are read in - rather than JemRec's, where the two
 * differ (Android 13 and later).
 *
 * No permission, and no <queries> entry: Android lets every app see the
 * Settings app. Measured on the 12, 13, 16 and 17 AVDs and on the Honor
 * (2026-12-23), on each with a test app that asked for neither.
 */
internal class PhoneMenus(private val context: Context) {
    private class Read(val languages: LocaleList, val names: Map<Menu, String>, val own: Resources)

    /** Read once for a language: a screen asks at every drawing. */
    @Volatile
    private var read: Read? = null

    /** The phone's, until it says they changed: asking is a call to Android's
     *  system, once for each name drawn. Asked and kept in one step, or a
     *  change told in between would leave the old ones. */
    private var languages: LocaleList? = null

    @Synchronized
    fun phoneChanged() {
        languages = null
    }

    @Synchronized
    private fun languages(): LocaleList = languages ?: phonesLanguages().also { languages = it }

    /** Whether the phone's first language is written from right to left. */
    fun rightToLeft(): Boolean =
        languages().let { !it.isEmpty && TextUtils.getLayoutDirectionFromLocale(it[0]) == View.LAYOUT_DIRECTION_RTL }

    fun name(menu: Menu): String? = now().names[menu]

    /** JemRec's own words [id], in the phone's language: English where the
     *  phone is in none JemRec has. */
    fun own(@StringRes id: Int): String = now().own.getString(id)

    private fun now(): Read {
        val languages = languages()
        return read?.takeIf { it.languages == languages }
            ?: Read(languages, readAll(languages), context.inLanguages(languages).resources).also { read = it }
    }

    /** Android 12's from its own resources: the app's configuration has the
     *  language JemRec is in first there, whatever the phone's order
     *  (ResourcesImpl.updateConfigurationImpl) - [pl, uk] is [uk, pl]. */
    private fun phonesLanguages(): LocaleList =
        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) context.getSystemService(LocaleManager::class.java)?.systemLocales else null)
            ?: Resources.getSystem().configuration.locales

    private fun readAll(languages: LocaleList): Map<Menu, String> = runCatching {
        val settings = context.createPackageContext(SETTINGS, 0).inLanguages(languages).resources
        Menu.entries.mapNotNull { menu ->
            menu.ids.firstNotNullOfOrNull { id ->
                @Suppress("DiscouragedApi") // Another app's resource: its name is all there is.
                val found = settings.getIdentifier(id, "string", SETTINGS)
                if (found == 0) null else runCatching { settings.getString(found) }.getOrNull()?.trim()?.ifEmpty { null }
            }?.let { menu to it }
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun Context.inLanguages(languages: LocaleList): Context =
        createConfigurationContext(Configuration(context.resources.configuration).apply { setLocales(languages) })

    private companion object {
        const val SETTINGS = "com.android.settings"
    }
}
