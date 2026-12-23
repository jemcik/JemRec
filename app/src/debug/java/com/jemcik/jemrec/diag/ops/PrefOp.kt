package com.jemcik.jemrec.diag.ops

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import com.jemcik.jemrec.calls.CallTracking
import com.jemcik.jemrec.capture.PhoneCallsSetting
import com.jemcik.jemrec.capture.RecordingMode
import com.jemcik.jemrec.recorder.RecorderSwitch
import com.jemcik.jemrec.recordings.RecordingStore

// Set one of the app's preferences, for tools/emulator_checks.py:
//   --es op pref --es key file_names --es value DATE_AND_CALLER
//   --es op pref --es key rules_other_numbers --ez bool false
//   --es op pref --es key emergency_call_at --el long 1792680000000
//   --es op pref --es key voip_apps --es set org.telegram.messenger.web
//   --es op pref --es key emergency_call_at   (no value: removed)
// Through the app's own SharedPreferences, because writing the
// file from outside loses to a running app process, which
// writes its own copy back over it (measured on Android 13). A key
// whose own writer does more than write goes through that writer
// first (throughItsWriter).
internal object PrefOp : DiagOp {
    override suspend fun run(appContext: Context, intent: Intent) {
        val key = intent.getStringExtra("key").orEmpty()
        throughItsWriter(appContext, key, intent)
        val edit = com.jemcik.jemrec.Prefs.of(appContext).edit()
        // commit, not apply: the value is on disk before the
        // reply, which the tools act on at once.
        @SuppressLint("ApplySharedPref")
        val text = when {
            key.isEmpty() -> "no key"
            intent.hasExtra("bool") -> {
                edit.putBoolean(key, intent.getBooleanExtra("bool", false)).commit()
                "$key = ${intent.getBooleanExtra("bool", false)}"
            }
            intent.hasExtra("int") -> {
                edit.putInt(key, intent.getIntExtra("int", 0)).commit()
                "$key = ${intent.getIntExtra("int", 0)}"
            }
            intent.hasExtra("long") -> {
                edit.putLong(key, intent.getLongExtra("long", 0L)).commit()
                "$key = ${intent.getLongExtra("long", 0L)}"
            }
            intent.hasExtra("value") -> {
                edit.putString(key, intent.getStringExtra("value")).commit()
                "$key = ${intent.getStringExtra("value")}"
            }
            // A string set, comma-separated.
            intent.hasExtra("set") -> {
                val set = intent.getStringExtra("set").orEmpty().split(',').filter { it.isNotEmpty() }.toSet()
                edit.putStringSet(key, set).commit()
                "$key = ${set.sorted()}"
            }
            else -> {
                edit.remove(key).commit()
                "$key removed"
            }
        }
        report(appContext, "pref", text)
    }

    /**
     * A key whose own writer does more than write, through that writer, so
     * the checks run the app as its own settings leave it. Written raw, a
     * mode changed was never noted where the missed calls, the Calls tab's
     * reasons and the rules read it (MissedCalls.coverageChanged): the
     * checks' calls in Ask first were reported as not recorded once the mode
     * was back, seven times in a full run of 2026-11-30: ask_button's on all
     * four AVDs, answer_takeover_ask_first's on the Android 12, and the run
     * before's battery_restricted's at the 12 and 13 AVDs' first start. Call
     * tracking switched off kept its calls (CallTracking.setEnabled), and a
     * folder let go of kept its grant (RecordingStore.clearTree). The commit
     * after it still has the value on disk before the reply: a commit waits
     * for an apply still writing (SharedPreferences.Editor.apply's docs).
     */
    private fun throughItsWriter(context: Context, key: String, intent: Intent) {
        when (key) {
            "recording_mode" -> intent.getStringExtra("value")
                ?.let { value -> RecordingMode.entries.firstOrNull { it.name == value } }
                ?.let { RecordingMode.set(context, it) }
            // Removed, it is on: noted as an On.
            PhoneCallsSetting.KEY -> PhoneCallsSetting.set(context, intent.getBooleanExtra("bool", true))
            "recorder_enabled" ->
                if (intent.hasExtra("bool")) RecorderSwitch.set(context, intent.getBooleanExtra("bool", true))
            "call_tracking" ->
                if (intent.hasExtra("bool")) CallTracking.setEnabled(context, intent.getBooleanExtra("bool", true))
            "recordings_tree_uri" ->
                if (!intent.hasExtra("value")) RecordingStore.clearTree(context)
        }
    }
}
