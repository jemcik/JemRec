package com.jemcik.jemrec.playback

import com.jemcik.jemrec.R
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.appCall
import com.jemcik.jemrec.text.ordered
import com.jemcik.jemrec.text.titled
import com.jemcik.jemrec.text.whole
import com.jemcik.jemrec.text.words

/** What the system's media controls call a recording. Apart from
 *  PlaybackRules, which uses nothing of Android: words are read from the
 *  app's resources. */
internal object PlaybackTitles {

    /** What the media controls show while the phone is locked: nothing of
     *  who the call was with. The lock screen is readable by whoever holds
     *  the phone, and on the Honor (MagicOS 11, 2026-10-23) it showed the
     *  caller's name and the controls with Media3's defaults. */
    val LOCKED: String get() = words(R.string.calls_play_locked_title)

    /** [recording] as the player hands it to the session. */
    fun of(recording: Recording): Titles =
        of(recording.caller, recording.app, recording.phoneCall, recording.message, recording.whenLabel)

    /** A recording as the media controls name it: who, then what and when;
     *  with nobody known, what and when. What it was only where JemRec knows:
     *  a file of another app's, played from the chosen folder, goes by its
     *  time, as its row does. */
    fun of(caller: String?, app: String?, phoneCall: Boolean, message: Boolean, whenLabel: String): Titles {
        val kind = when {
            message -> words(R.string.calls_play_message)
            app != null -> appCall(app)
            phoneCall -> words(R.string.calls_play_phone_call)
            else -> null
        }
        // A messenger call with nobody named has "Viber call" for its caller
        // (RecordingMarks.withCallers): said once.
        val who = caller?.takeIf { it != kind }
        return when {
            who != null && kind != null -> Titles(titled(who), ordered("${whole(kind)} · ${whole(whenLabel)}"))
            who != null -> Titles(titled(who), whenLabel)
            kind != null -> Titles(kind, whenLabel)
            else -> Titles(whenLabel, null)
        }
    }

    /** What the controls show now: the user's choice (2026-10-23) - the name
     *  once the phone is unlocked, nothing of it while it is locked. */
    fun shown(unlocked: Titles, locked: Boolean): Titles = if (locked) Titles(LOCKED, null) else unlocked

    data class Titles(val title: String, val subtitle: String?)
}
