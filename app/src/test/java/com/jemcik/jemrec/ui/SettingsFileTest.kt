package com.jemcik.jemrec.ui

import androidx.core.content.edit
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.contract.Repo
import com.jemcik.jemrec.ui.SettingsFile.Read
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * The settings file itself: what is in it and never in it, and what of a
 * file is believed. What an import does is SettingsImportTest's.
 */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [36])
class SettingsFileTest {

    private val context = RuntimeEnvironment.getApplication()

    @Before fun aPhone() {
        SettingsPhone.fresh(context)
        SettingsPhone.able(context)
    }

    @After fun noPhone() {
        SettingsPhone.messengers(null)
        SettingsPhone.fresh(context)
    }

    private val travels = SettingsFile.SETTINGS.map { it.name } + SettingsFile.RULES

    private fun written(people: List<List<String>>? = emptyList()) = JSONObject(SettingsFile.write(context, "1.23", people))

    private fun ours(text: String) = (SettingsFile.read(text) as Read.Ours).contents

    /** A file with [settings] changed by the test, as one edited by hand. */
    private fun edited(change: (JSONObject) -> Unit): String =
        written().apply { change(getJSONObject("settings")) }.toString()

    /** A new preference is sorted as it is made: a setting the user chose
     *  goes into SettingsFile, anything else into [STAYS] with its reason. */
    @Test fun everyPreferenceTravelsOrStays() {
        val declared = Regex("""const val \w*KEY\w* = "([^"]+)"""").findAll(Repo.app).map { it.groupValues[1] }.toSortedSet()
        assertEquals(declared, (travels + STAYS).toSortedSet())
        assertEquals("on both lists", emptySet<String>(), travels.toSet() intersect STAYS.toSet())
    }

    /** The emulator's check moves every one that travels, but the messenger
     *  apps and the chosen people, which it has of its own: a setting it did
     *  not know failed it only there, hours into a run (2027-01-01). */
    @Test fun theEmulatorsCheckMovesEveryOne() {
        val table = Repo.text("tools/emulator_checks.py").substringAfter("\nMOVED_SETTINGS = {\n").substringBefore("\n}\n")
        val moved = Regex(""""(\w+)": """).findAll(table).map { it.groupValues[1] }.toSortedSet()
        assertEquals((travels - setOf("voip_apps", "rules_chosen")).toSortedSet(), moved)
    }

    /** Nothing but the list is written, whatever the preferences hold. */
    @Test fun nothingElseIsInTheFile() {
        Prefs.of(context).edit { STAYS.forEach { if (it !in TYPED) putString(it, "SECRET-$it") } }
        val text = SettingsFile.write(context, "1.23", emptyList())
        assertFalse(text, "SECRET" in text)
        val file = JSONObject(text)
        assertEquals(setOf("app", "format", "version", "settings", "by_hand"), file.keys().asSequence().toSet())
        assertEquals((travels - "rules_chosen").toSet(), file.getJSONObject("settings").keys().asSequence().toSet())
    }

    /** The people are in it only while the rules ask for them. */
    @Test fun thePeopleAreInItOnlyWhenTheRulesNameThem() {
        val people = listOf(listOf("+380501234567", "+380441112233"), listOf("103"))
        for (contacts in com.jemcik.jemrec.calls.CallRules.Contacts.entries) {
            com.jemcik.jemrec.calls.CallRules.setContacts(context, contacts)
            val named = SettingsFile.needsPeople(contacts)
            assertEquals("$contacts", named, written(people).getJSONObject("settings").has("rules_chosen"))
            assertEquals("$contacts", if (named) people else null, ours(SettingsFile.write(context, "1.23", people)).rules!!.people)
            // And not read is not "none".
            assertNull(ours(SettingsFile.write(context, "1.23", null)).rules!!.people)
        }
    }

    @Test fun whatIsNotOursIsSaidToBe() {
        val brackets = "[".repeat(200_000)
        for (text in listOf(
            "", "   ", "a letter", "[]", "null", "{}", """{"app":"JemRec"}""", """{"app":"CallVault","format":1,"settings":{}}""",
            """{"app":"JemRec","format":1}""", """{"app":"JemRec","format":"1","settings":{}}""",
            """{"app":"JemRec","format":0,"settings":{}}""", """{"app":"JemRec","format":1,"settings":[]}""",
            written().toString().dropLast(20), brackets, """{"app":$brackets""",
        )) assertEquals(text.take(60), Read.NotOurs, SettingsFile.read(text))
    }

    /** One of a later format is a newer JemRec's, whatever else is in it. */
    @Test fun aLaterFormatIsANewerJemRecs() {
        assertEquals(Read.Newer, SettingsFile.read(written().put("format", SettingsFile.FORMAT + 1).toString()))
        assertEquals(Read.Newer, SettingsFile.read("""{"app":"JemRec","format":99}"""))
    }

    /** Each setting refuses what is not its own, and the rest go on. */
    @Test fun aValueThatIsNotOneIsLeftOutAlone() {
        val wrong = listOf("", "NOT_A_CHOICE", 7, -1, 1.5, true, JSONObject.NULL, JSONObject(), JSONArray(listOf(1)))
        for (setting in SettingsFile.SETTINGS) for (value in wrong) {
            val file = ours(edited { it.put(setting.name, value) })
            assertEquals(0, file.unknown)
            val held = file.values.getValue(setting.name)
            // true is a switch's own; nothing else here is anyone's.
            val outcome = setting.outcome(context, held)
            val fits = value == true && written().getJSONObject("settings").get(setting.name) is Boolean
            assertEquals("${setting.name} = $value: $outcome", !fits, outcome == SettingsFile.Outcome.Unusable)
        }
    }

    @Test fun aSettingOfANewerJemRecIsCounted() {
        val file = ours(edited { it.put("sharper_sound", true).put("daemon_token", "x") })
        assertEquals(2, file.unknown)
        assertEquals((travels - SettingsFile.RULES.toSet()).toSet(), file.values.keys)
    }

    /** Rules in part, or not known, are no rules: half of them can come to
     *  recording nobody. */
    @Test fun rulesInPartAreNoRules() {
        for (change in listOf<(JSONObject) -> Unit>(
            { it.remove("rules_contacts") }, { it.remove("rules_other_numbers") }, { it.put("rules_contacts", "SOME") },
            { it.put("rules_other_numbers", "false") },
        )) {
            val file = ours(edited(change))
            assertNull(file.rules)
            assertEquals(1, file.unknown)
        }
        val none = ours(edited { s -> SettingsFile.RULES.forEach { s.remove(it) } })
        assertNull(none.rules)
        assertEquals("a file with no rules at all is short of nothing", 0, none.unknown)
    }

    /** A person who is not a list of numbers is left out, and counted: each
     *  number goes to the contacts' lookup, and only a number. */
    @Test fun aPersonWhoIsNoListOfNumbersIsLeftOut() {
        val people = JSONArray(
            listOf(
                JSONArray(listOf("+380501234567")), JSONArray(), JSONArray(listOf("Mum")), JSONArray(listOf(380501234567)),
                "+380501234567", JSONArray(listOf("+1".padEnd(60, '1'))), JSONArray(List(51) { "+38050123456$it" }),
                JSONArray(listOf("*101#", "103")), JSONArray(listOf("+380501234567", "../1")),
            ),
        )
        val file = ours(edited { it.put("rules_contacts", "ONLY").put("rules_chosen", people) })
        // The last has a number and something else: the number is used.
        assertEquals(listOf(listOf("+380501234567"), listOf("*101#", "103"), listOf("+380501234567")), file.rules!!.people)
        assertEquals(6, file.unknown)
        // And no list at all is the rules without their people.
        val none = ours(edited { it.put("rules_contacts", "ONLY").put("rules_chosen", "Mum") })
        assertNull(none.rules!!.people)
        assertEquals(1, none.unknown)
    }

    /** A comma too many, in each of the file's lists: Android's reader takes
     *  it, with a Java null in its place, and JemRec stopped on it (1.23's
     *  review). */
    @Test fun aCommaTooManyIsNoEntry() {
        val text = """{"app":"JemRec","format":1,"settings":{"voip_apps":["com.whatsapp",,],"rules_contacts":"ONLY",
            "rules_other_numbers":true,"rules_chosen":[["+380501234567",],,["+380671234567"],]},"by_hand":["mono",]}"""
        val file = ours(text)
        assertEquals(setOf(ByHand.MONO), file.byHand)
        assertEquals(listOf(listOf("+380501234567"), listOf("+380671234567")), file.rules!!.people)
        assertTrue("${file.unknown}", file.unknown >= 1)
        // And on to what it would change, where the messengers are read.
        SettingsPlan.of(context, file)
    }

    /** As many people as anyone picks one by one, and no more: each is
     *  looked for among the contacts. */
    @Test fun morePeopleThanAnyonePicksAreNoList() {
        fun of(people: Int) = ours(edited { s -> s.put("rules_contacts", "ONLY").put("rules_chosen", JSONArray(List(people) { JSONArray(listOf("$it")) })) })
        assertEquals(SettingsFile.MOST_PEOPLE, of(SettingsFile.MOST_PEOPLE).rules!!.people!!.size)
        val more = of(SettingsFile.MOST_PEOPLE + 1)
        assertNull(more.rules!!.people)
        assertEquals(1, more.unknown)
    }

    /** Not to be read, the chosen people are counted, for the other phone to
     *  say how many there were. */
    @Test fun peopleWhoCouldNotBeReadAreCounted() {
        Prefs.of(context).edit { putStringSet("rules_chosen", setOf("content://a", "content://b")).putString("rules_contacts", "ONLY") }
        val file = ours(written(people = null).toString())
        assertNull(file.rules!!.people)
        assertEquals(2, file.rules!!.leftOut)
        assertEquals(0, ours(written().toString()).rules!!.leftOut)
    }

    /** What the user has to do by hand again, by the word for it; words not
     *  known are passed over. */
    @Test fun whatIsDoneByHandIsNamed() {
        assertEquals(0, written().getJSONArray("by_hand").length())
        com.jemcik.jemrec.recorder.StartWithoutWifi.setEnabled(context, true)
        com.jemcik.jemrec.recordings.MonoCallsSetting.set(context, true)
        com.jemcik.jemrec.answering.AnsweringMachine.setEnabled(context, true)
        com.jemcik.jemrec.calls.CallButton.setEnabled(context, true)
        com.jemcik.jemrec.calls.VoipCallNotes.setEnabled(context, true)
        Prefs.of(context).edit { putString("recordings_tree_uri", "content://com.android.externalstorage.documents/tree/primary%3ACalls") }
        val text = SettingsFile.write(context, "1.23", emptyList())
        assertEquals(ByHand.entries.toSet(), ours(text).byHand)
        assertFalse("where the folder is stays here", "Calls\"" in text || "externalstorage" in text)
        assertEquals(setOf(ByHand.MONO), ours(written().put("by_hand", JSONArray(listOf("mono", "tea", 3))).toString()).byHand)
    }

    private companion object {
        /** Of [STAYS], those read back as another type than text while the file
         *  is written. */
        val TYPED = setOf(
            "answer_on", "call_button", "voip_names", "start_without_wifi", "phone_calls_mono", "recordings_tree_uri",
        )

        /**
         * Not the file's to carry: asked of Android on each phone, this
         * phone's own, or JemRec's state and secrets.
         */
        val STAYS = listOf(
            // Done by hand on each phone, and named in the file (ByHand).
            "answer_on", "call_button", "phone_calls_mono", "recordings_tree_uri", "start_without_wifi", "voip_names",
            // This phone's: its SIMs, its recordings and calls, its pairing.
            "answer_sim", "answer_sim_count", "answer_default_sim", "answer_route", "answer_routes_by_path", "answer_mixer_", "answer_messages_",
            "answer_result_", "answer_stage_one", "answer_test", "answer_volte_cleared", "answer_cleared_by_update", "call_button_place",
            "keep_paired_asked", "keep_paired_refused", "keep_paired_wish", "hide_debug_notification",
            "kept_recordings", "message_recordings", "part_recordings", "names", "name_callers", "name_directions", "name_starts", "voip_call_notes",
            "call_ledger", "call_parts", "tracked_calls", "calls_covered_since", "coverage_history", "missed_seen_until", "not_recorded_for", "lost_messages",
            // Off or on is what the user does to JemRec, not a setting: a
            // file does not switch it.
            "recorder_enabled",
            // Secrets and connections.
            "adb_private_key.der", "daemon_token", "link_token", "pairing_code", "prompt_ticket", "own_port", "own_port_armed_boot",
            "port_close_failed_boot", "port_failed_boot", "port_opened_boot", "heartbeat_port", "heartbeat_version", "adb_refused_in_a_row",
            // Where setup, warnings and repairs stand.
            "auto_delete_last_run", "background_kill_warned_ms", "battery_restricted_dismissed_words", "battery_restricted_told",
            "cable_stopped_adbd", "caller_banner_dismissed", "debug_notification_snoozed", "debug_off_pending", "debug_switched_off",
            "developer_options_left_off",
            "emergency_call_at", "emergency_resumed_at", "folder_lost_told", "notifications_off_dismissed", "old_pages_done_in", "qs_tile_added",
            "recorder_down_alerted", "recorder_down_cause", "recorder_down_since", "save_failing", "save_journal", "save_write_failed",
            "select_hint_seen", "setup_background_asked", "setup_complete", "setup_dev_options_confirmed", "setup_paired",
            "usb_default_dismissed", "usb_default_functions", "usb_default_set_from", "usb_default_told_words",
            "wireless_debugging_jemrecs", "wireless_debugging_off_losses", "wireless_debugging_refused_on",
            "wireless_debugging_switched_on", "wireless_debugging_taken_over",
        )
    }
}
