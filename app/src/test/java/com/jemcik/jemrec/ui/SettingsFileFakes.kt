package com.jemcik.jemrec.ui

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.ContactsContract
import android.provider.OpenableColumns
import androidx.core.content.edit
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.calls.VoipApps
import com.jemcik.jemrec.ui.theme.Looks
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.AudioDeviceInfoBuilder
import org.robolectric.shadows.SensorBuilder
import java.io.File

/**
 * The contacts provider with what the settings file asks of it: a number's
 * contacts, a contact's numbers, its name, and the lookup links CallRules
 * keeps. Numbers match by their last nine digits, near enough to Android's
 * own way for these tests; Android's own is the emulator check's
 * (settings_file).
 */
class FakeAddressBook : ContentProvider() {

    /** [numbers]: as typed, to the form with a country code, null for one
     *  that has none. */
    class Contact(val id: Long, val key: String, val name: String?, val numbers: List<Pair<String, String?>>)

    val contacts = mutableListOf<Contact>()

    /** Links of contacts since joined with another, to that one's id. */
    val joined = mutableMapOf<String, Long>()

    /** [second] joined into [first], as Android's own Link contacts does: one
     *  contact, which both their links find. */
    fun join(first: Long, second: Long) {
        val gone = contacts.single { it.id == second }
        val kept = contacts.single { it.id == first }
        contacts -= setOf(gone, kept)
        contacts += Contact(first, kept.key, kept.name, kept.numbers + gone.numbers)
        joined[gone.key] = first
    }

    /** Answers this many more questions, then none. */
    var answers = Int.MAX_VALUE

    /** What happens before each answer. */
    var asked: () -> Unit = {}

    fun add(id: Long, name: String?, vararg numbers: Pair<String, String?>) {
        contacts += Contact(id, "key$id-${name.orEmpty().replace(' ', '_')}", name, numbers.toList())
    }

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? {
        asked()
        if (answers-- <= 0) return null
        val path = uri.pathSegments
        val columns = checkNotNull(projection) { "no columns asked for: $uri" }
        val cursor = MatrixCursor(columns)
        fun rows(of: List<Contact>) = of.forEach { contact ->
            cursor.addRow(
                columns.map<String, Any?> {
                    when (it) {
                        ContactsContract.Contacts._ID -> contact.id
                        ContactsContract.Contacts.LOOKUP_KEY -> contact.key
                        ContactsContract.Contacts.DISPLAY_NAME -> contact.name
                        ContactsContract.Contacts.STARRED -> 0
                        else -> null
                    }
                }.toTypedArray(),
            )
        }
        when {
            path[0] == "phone_lookup" -> rows(contacts.filter { c -> c.numbers.any { same(it.second ?: it.first, path[1]) } })
            path.take(2) == listOf("contacts", "lookup") -> rows(contacts.filter { it.key == path[2] || it.id == joined[path[2]] })
            path[0] == "contacts" -> rows(contacts.filter { it.id == path[1].toLong() })
            path == listOf("data", "phones") -> contacts.filter { it.id == args!!.single().toLong() }.flatMap { it.numbers }.forEach { (typed, full) ->
                cursor.addRow(columns.map { if (it == ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER) full else typed }.toTypedArray())
            }
            else -> error("not asked before: $uri")
        }
        return cursor
    }

    private fun same(a: String, b: String): Boolean {
        fun digits(s: String) = s.filter(Char::isDigit)
        return if (digits(b).length < 7) digits(a) == digits(b) else digits(a).takeLast(9) == digits(b).takeLast(9)
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        fun install(): FakeAddressBook = Robolectric.setupContentProvider(FakeAddressBook::class.java, ContactsContract.AUTHORITY)
    }
}

/** A documents app with the one [file] the picker answered with. */
class FakeDocument : ContentProvider() {
    val file: File = File.createTempFile("settings", ".json").apply { deleteOnExit() }

    /** What opening it does first: throw, or wait. */
    var opening: (mode: String) -> Unit = {}

    /** Opened, and not a byte of it taken: a storage that is full. */
    var full = false
    var deleted = false

    override fun onCreate() = true
    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
        opening(mode)
        val how = if (full) ParcelFileDescriptor.MODE_READ_ONLY else ParcelFileDescriptor.parseMode(mode)
        return AssetFileDescriptor(ParcelFileDescriptor.open(file, how), 0, AssetFileDescriptor.UNKNOWN_LENGTH)
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method == "android:deleteDocument") deleted = true
        return null
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor =
        MatrixCursor(arrayOf(OpenableColumns.SIZE)).apply { addRow(arrayOf(file.length())) }

    override fun getType(uri: Uri) = "application/json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        private const val AUTHORITY = "com.jemcik.test.settings"
        val uri: Uri = Uri.parse("content://$AUTHORITY/document/settings.json")
        fun install(): FakeDocument = Robolectric.setupContentProvider(FakeDocument::class.java, AUTHORITY)
    }
}

/** A phone under these tests: what it can do, and its preferences. */
internal object SettingsPhone {

    /** An earpiece, or only a loudspeaker, as a tablet has. */
    fun earpiece(app: Application, has: Boolean) {
        val type = if (has) android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE else android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        shadowOf(app.getSystemService(android.media.AudioManager::class.java))
            .setOutputDevices(listOf(AudioDeviceInfoBuilder.newBuilder().setType(type).build()))
    }

    /** Every choice there is: an earpiece, a proximity sensor, Honor's
     *  Phone app, messenger calls and the permissions. */
    fun able(app: Application) {
        earpiece(app, has = true)
        shadowOf(app.getSystemService(android.hardware.SensorManager::class.java))
            .addSensor(SensorBuilder.newBuilder().setType(android.hardware.Sensor.TYPE_PROXIMITY).build())
        shadowOf(app.getSystemService(android.os.PowerManager::class.java))
            .setIsWakeLockLevelSupported(android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, true)
        shadowOf(app.packageManager).installPackage(
            android.content.pm.PackageInfo().apply {
                packageName = "com.hihonor.contacts"
                applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "com.hihonor.contacts" }
            },
        )
        messengers(true)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS)
    }

    /** Whether Android lets the shell record messenger calls (VoipApps
     *  keeps the answer for the process: put back to unasked with null). */
    fun messengers(supported: Boolean?) =
        VoipApps::class.java.getDeclaredField("supportedHere").apply { isAccessible = true }.set(VoipApps, supported)

    /** Another phone: a fresh install, the look read anew. */
    fun fresh(context: Context) {
        Prefs.of(context).edit { clear() }
        Looks::class.java.getDeclaredField("flow").apply { isAccessible = true }.set(Looks, null)
    }
}
