package com.jemcik.jemrec.calls

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.content.edit
import androidx.core.net.toUri
import com.jemcik.jemrec.DeepLink
import com.jemcik.jemrec.Prefs
import com.jemcik.jemrec.R
import com.jemcik.jemrec.capture.AfterCallReceiver
import com.jemcik.jemrec.capture.AudioCheck
import com.jemcik.jemrec.minutesSeconds
import com.jemcik.jemrec.recordings.DeleteResult
import com.jemcik.jemrec.recordings.FileNames
import com.jemcik.jemrec.recordings.MonoCallsSetting
import com.jemcik.jemrec.recordings.PlacesAnswered
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.RecordingLibrary
import com.jemcik.jemrec.recordings.RecordingLocation
import com.jemcik.jemrec.recordings.RecordingMarks
import com.jemcik.jemrec.recordings.RecordingSaver
import com.jemcik.jemrec.recordings.Recordings
import com.jemcik.jemrec.recordings.Retention
import com.jemcik.jemrec.recordings.StoppedEarly
import com.jemcik.jemrec.recordings.Trash
import com.jemcik.jemrec.recordings.WaveformCache
import com.jemcik.jemrec.recordings.Waveforms
import com.jemcik.jemrec.text.counted
import com.jemcik.jemrec.text.sentences
import com.jemcik.jemrec.text.titled
import com.jemcik.jemrec.text.words
import kotlin.math.abs

/**
 * What the user sees the moment a call has been saved.
 *
 * THE RECORDING, WHERE THEY ALREADY ARE
 *
 * The question people ask of a call recorder right after hanging up is "did
 * it get that?", and before this the only way to answer it was to open the
 * app and look. Google Phone keeps its own recordings in a database of its
 * own and has no way in for another app's - checked in its APK: the screen
 * that plays them and the call history behind it are not exported - so this
 * is the next best place: one silent notification with the call's name and
 * length, and Play, Share and Delete on it. It copies what Google's own
 * recorder does with the player it shows for the last call. (Honor's Phone
 * app is the exception, and has its own file names - see FileNames.)
 *
 * Visible but silent: DEFAULT importance, so it puts an icon in the status bar
 * and sits with the other notifications, with its sound and vibration taken
 * away, no banner and no badge. It was LOW first, and on MagicOS LOW means
 * folded into "Muted" at the foot of the shade with no status-bar icon - the
 * first real call on the developer's phone produced it and nobody saw it.
 * One at a time - the newest call replaces the last, so a day of calls is one
 * notification, not a stack of them. It goes away on its own after
 * [TIMEOUT_MS]. It can be turned off in Settings, and like any channel in
 * Android's own settings too. A message the answering machine took is the
 * exception: one each, on a channel of its own, kept until dismissed - so
 * each one's buttons name their own recording (see [open]).
 *
 * AND THE BAD NEWS, LOUDER
 *
 * When the recording turns out to hold nothing - see [AudioCheck] - this is
 * where the user hears about it, on the problems channel, with a sound and
 * whether or not they wanted the everyday notification. A silent recording is
 * the failure people otherwise discover months later, on the day they need it.
 *
 * Every button goes to this app only: Play and Share open JemRec at that
 * recording, through a guarded link (see DeepLink), and Delete and Undo go to
 * a receiver that is not exported. Delete moves the recording to Recently
 * deleted in one tap, and the notice turns into Undo ([delete]): a stray tap
 * in the shade costs one more tap, not a recording.
 */
internal object AfterCall {

    private const val TAG = "JemRec"
    /** v2: v1 was LOW, and a channel's importance cannot be changed once the
     *  user has it - only replaced. See ensureChannels. */
    internal const val CHANNEL_ID = "jemrec.aftercall.v2"
    private const val LEGACY_CHANNEL_ID = "jemrec.aftercall.v1"
    const val PROBLEM_CHANNEL_ID = "jemrec.problem.v1"
    /** Messages the answering machine took: news, so a sound, and one
     *  notification each - two left while away must not replace each other.
     *  v2 (1.16): the light on, which Android sets only as a channel is made
     *  (NotificationChannel.enableLights); v1 kept while a message is left on
     *  it (retireOldMessages). */
    internal const val MESSAGE_CHANNEL_ID = "jemrec.messages.v2"
    internal const val OLD_MESSAGE_CHANNEL_ID = "jemrec.messages.v1"

    /** A call the answering machine took, the caller gone during the
     *  greeting (MissedCallNotice): as a dialer's missed calls, a sound and
     *  the light. */
    const val MISSED_CHANNEL_ID = "jemrec.missedcalls.v1"
    private const val NOTIFICATION_ID = 33
    private const val MESSAGE_ID_BASE = 3400

    /**
     * A silent recording's warning, apart from the everyday notice (1.14),
     * so the next call's everyday notice does not replace it: at
     * [NOTIFICATION_ID] it took the warning down before the user had seen
     * it (1.14's review round 1, B #1). One id, no notify tag: a newer silent
     * call's warning replaces an older one's, and an earlier call's does
     * not take a newer call's place here (show). The other
     * recorders keep a failure apart the same way: ShizuCallRecorder's error
     * notice and its after-call one have ids of their own (2 and 3,
     * RecordingNotificationHelper, 3a29c2a), CallVault one per kind of failure
     * (SilentFailureNotifier, 1561721); BCR gives every notice a new id
     * (Preferences.nextNotificationId, addb730).
     */
    private const val SILENT_ID = 40

    /** The group that keeps a call's notice that stopped early from making
     *  a sound of its own (silenced). */
    private const val EARLY_GROUP = "jemrec.aftercall.early"
    private const val KEY_ENABLED = "after_call_notice"

    /** Long enough to come back to after the call; short enough not to sit in
     *  the shade from one day into the next. */
    private const val TIMEOUT_MS = 12L * 60 * 60 * 1000

    /** The least a note about copies in Recently deleted stays ([keptFor]). */
    private const val MINUTE_MS = 60_000L

    /** A recording the reconcile saved long after its call is history by
     *  then, not news - the list is where it belongs; unless it is silent. */
    private const val FRESH_MS = 30L * 60 * 1000

    const val ACTION_DELETE = "com.jemcik.jemrec.aftercall.DELETE"
    const val ACTION_UNDO = "com.jemcik.jemrec.aftercall.UNDO"

    /** On Undo's intent: the names its Delete moved ([undo], [movedOn]). */
    const val EXTRA_MOVED_NAMES = "com.jemcik.jemrec.aftercall.MOVED_NAMES"

    /** On Undo's intent, beside the names: each one's expiry in Recently
     *  deleted, in seconds, [UNKNOWN] where not sure ([pin]). */
    private const val EXTRA_MOVED_EXPIRIES = "com.jemcik.jemrec.aftercall.MOVED_EXPIRIES"

    private const val UNKNOWN = Long.MIN_VALUE

    /** On the notice Delete leaves ([moved]), and on a note saying a
     *  recording is in Recently deleted ([note]): the tags of the names it
     *  speaks of, so a restore or a delete for good of one finds it
     *  ([settle]). */
    private const val EXTRA_MOVED = "com.jemcik.jemrec.aftercall.MOVED"

    /** On those too: the tags of the very copies it moved, name and expiry
     *  - any copy by the name, for a note - so it goes once none of them is
     *  left ([settle]). */
    private const val EXTRA_MOVED_COPIES = "com.jemcik.jemrec.aftercall.MOVED_COPIES"

    /** On the notice Delete leaves ([moved]) alone, beside [EXTRA_MOVED]'s
     *  tags and in their order: each copy's pinned expiry in seconds,
     *  [UNKNOWN] where not sure. A Delete sent again while it is up adds to
     *  its Undo ([undoUp]). No name: a notification listener reads these,
     *  and the names ride on the Undo's intent, which no other app reads. */
    private const val EXTRA_MOVED_PINS = "com.jemcik.jemrec.aftercall.MOVED_PINS"

    /** The group that keeps the notices Delete and Undo leave from making a
     *  sound ([moved], [note]). */
    private const val MOVED_GROUP = "jemrec.aftercall.moved"

    /** One Delete, Undo, or move in or out of Recently deleted elsewhere,
     *  at a time ([delete], [oneAtATime]). */
    private val acting = Any()

    /** One copy a Delete moved: its name, and its expiry in Recently
     *  deleted in seconds, as every place keeps it - null where it was not
     *  read, and then any copy by the name is it ([pinned]). */
    data class Moved(val name: String, val expiresSeconds: Long?) {
        /** Whether [copy], one in Recently deleted by this name, is this. */
        internal fun isCopy(copy: Recording): Boolean =
            expiresSeconds == null || copy.expiresAtMillis?.div(1000) == expiresSeconds
    }

    /** What Undo's [intent] says its Delete moved ([moved]). */
    fun movedOn(intent: Intent): List<Moved> {
        val names = intent.getStringArrayListExtra(EXTRA_MOVED_NAMES).orEmpty()
        val expiries = intent.getLongArrayExtra(EXTRA_MOVED_EXPIRIES)?.takeIf { it.size == names.size }
        return names.mapIndexed { i, name -> Moved(name, expiries?.get(i)?.takeIf { it != UNKNOWN }) }
    }

    /** [block] apart from any Delete or Undo of the after-call notice: each
     *  move in or out of Recently deleted (Trash), and the settling of its
     *  notices ([settle]). The app's Restore under way while an Undo looks
     *  and restores would leave the Undo a copy gone from where it was
     *  looked for - in a chosen folder its rename fails, and "Could not
     *  bring it back" is said of a recording back in the list - or take
     *  down the notice the Undo is about to replace in place, which then
     *  sounds anew (1.19's round 1); a trash beside a Delete gave a moved
     *  row a new expiry (1.19.1's review). Reentrant: Delete trashes inside
     *  it. */
    internal fun <T> oneAtATime(block: () -> T): T = synchronized(acting) { block() }

    /** On unless switched off: it is what most people want after a call. */
    fun enabled(context: Context): Boolean = Prefs.of(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, on: Boolean) {
        Prefs.of(context).edit { putBoolean(KEY_ENABLED, on) }
        if (!on) cancel(context)
    }

    /** The everyday notification. Not a silent recording's warning, which
     *  does not depend on the switch: it is at [SILENT_ID] since 1.14, and
     *  none from before can be at this id - an update cancels every
     *  notification of the app (AOSP android14-release,
     *  NotificationManagerService's package receiver: ACTION_PACKAGE_ADDED
     *  and a replacing REMOVED both cancel; 1.14's review round 2). */
    private fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    /** One saved call, as much as the notification and its buttons need. */
    data class Call(
        val name: String,
        val uri: Uri,
        val filePath: String?,
        val seconds: Double,
        val incoming: Boolean,
        val startMillis: Long,
        val caller: String?,
        val verdict: AudioCheck.Verdict,
        /** A message the answering machine took. */
        val message: Boolean = false,
        /** The call's recordings, by when each began, when a recorder lost
         *  mid-call left it in parts - the first of them [name], [uri] and
         *  [filePath]; empty for a call in one. Play opens the first, as the
         *  Calls tab does; Delete takes them all; and there is no Share - one
         *  part shared is half the call (1.4: the longest part was told
         *  alone, its length the call's, Play, Share and Delete on it). */
        val parts: List<Part> = emptyList(),
        /** Seconds between the parts, not recorded. */
        val between: Double = 0.0,
        /** How much of the call's end was not recorded, in ms - its recording
         *  stopped early (StoppedEarly) - or null. */
        val missedMs: Long? = null,
        /** Not the last call: saved over [FRESH_MS] after it, or older than
         *  a call a notice shows ([newerShown]). Only a problem is told of
         *  it, never in the last call's place. */
        val earlier: Boolean = false,
    ) {
        data class Part(val name: String, val uri: Uri, val filePath: String?)

        fun into(intent: Intent): Intent = intent.putExtras(
            Bundle().apply {
                putString("name", name)
                putString("uri", uri.toString())
                putString("path", filePath)
                putDouble("seconds", seconds)
                putBoolean("incoming", incoming)
                putLong("start", startMillis)
                putString("caller", caller)
                putString("verdict", verdict.name)
                putBoolean("message", message)
                putStringArrayList("partNames", ArrayList(parts.map { it.name }))
                putStringArrayList("partUris", ArrayList(parts.map { it.uri.toString() }))
                putStringArrayList("partPaths", ArrayList(parts.map { it.filePath.orEmpty() }))
                putDouble("between", between)
                putLong("missed", missedMs ?: -1L)
                putBoolean("earlier", earlier)
            },
        )

        companion object {
            fun from(intent: Intent): Call? = runCatching {
                Call(
                    name = intent.getStringExtra("name")!!,
                    uri = intent.getStringExtra("uri")!!.toUri(),
                    filePath = intent.getStringExtra("path"),
                    seconds = intent.getDoubleExtra("seconds", 0.0),
                    incoming = intent.getBooleanExtra("incoming", false),
                    startMillis = intent.getLongExtra("start", 0L),
                    caller = intent.getStringExtra("caller"),
                    verdict = AudioCheck.Verdict.valueOf(intent.getStringExtra("verdict")!!),
                    message = intent.getBooleanExtra("message", false),
                    parts = partsOf(intent),
                    between = intent.getDoubleExtra("between", 0.0),
                    missedMs = intent.getLongExtra("missed", -1L).takeIf { it >= 0 },
                    earlier = intent.getBooleanExtra("earlier", false),
                )
            }.getOrNull()

            private fun partsOf(intent: Intent): List<Part> {
                val names = intent.getStringArrayListExtra("partNames").orEmpty()
                val uris = intent.getStringArrayListExtra("partUris").orEmpty()
                val paths = intent.getStringArrayListExtra("partPaths").orEmpty()
                return names.indices.map { i -> Part(names[i], uris[i].toUri(), paths[i].ifEmpty { null }) }
            }
        }
    }

    /**
     * A call has just been saved: check what is in it and say so. Blocking -
     * it decodes the file - so callers are on a background thread. [call]:
     * every recording of the call saved, [saved] - the one it is told by -
     * among them; more than one when a recorder lost mid-call left it in
     * parts, all said in one notice (Call.parts).
     */
    fun saved(
        context: Context,
        saved: RecordingSaver.Outcome.Saved,
        incoming: Boolean,
        startMillis: Long,
        call: List<RecordingSaver.Outcome.Saved> = listOf(saved),
    ) {
        // Both save paths come through here, so this is where a call under
        // the user's short-call rule is caught: to the trash, and not a word.
        if (Retention.dropIfTooShort(context, saved)) return
        val parts = call.sortedBy { it.startMillis }
        val endedAt = parts.maxOf { it.startMillis + (it.seconds * 1000).toLong() }
        // Silent only if every part long enough to judge is (AudioCheck).
        val verdict = AudioCheck.ofCall(parts.map { AudioCheck.check(context, it.uri) })
        // A message is news whenever it turns up: the user did not hear it.
        // Any other recording saved long after its call is history by then,
        // told only if silent: until 1.14 one was not checked, and a silent
        // one never said (1.4's found (c)).
        val late = !saved.message && System.currentTimeMillis() - endedAt > FRESH_MS
        if (late && verdict != AudioCheck.Verdict.SILENT) {
            Log.i(TAG, "aftercall: ${FileNames.forLog(saved.name)} is from a while ago, not announcing it")
            // Not announced, but drawn: its waveform as any saved call's, or
            // it waited for the list's fill-in - the app open, its row on
            // screen.
            parts.forEach { Waveforms.levels(context, it.name, it.uri) }
            return
        }
        val caller = runCatching { callerFor(context, saved, incoming) }.getOrNull()
        val first = parts.first()
        val at = if (parts.size > 1) first.startMillis else startMillis
        // What is shown read and the notice posted under one lock: two saves
        // told at once each read the other's notice as not there yet (1.14's
        // review round 1, B nit). It orders JemRec's own reads and posts, not
        // Android's listing: a post is listed (getAppActiveNotifications reads
        // the enqueued ones too) only once the notification service's handler
        // has run it (AOSP android14-release, NotificationManagerService:
        // enqueueNotificationInternal posts to mHandler, and
        // EnqueueNotificationRunnable adds the record to the enqueued list),
        // so two saves within that moment can still miss each other (round 2).
        synchronized(this) {
            val told = Call(
                first.name, first.uri, first.filePath, parts.sumOf { it.seconds }, incoming,
                at, caller, verdict, saved.message,
                parts = if (parts.size > 1) parts.map { Call.Part(it.name, it.uri, it.filePath) } else emptyList(),
                between = between(parts),
                // The last part's: an earlier one that stopped is carried on.
                missedMs = parts.lastOrNull { it.earlyMissedMs != null }?.earlyMissedMs,
                // Not its own notices: a joined part that stopped early
                // has the early notice tagged with that part's later start
                // (StoppedEarly), which made the call earlier than itself
                // (1.14's review round 2, B L3).
                earlier = late || newerShown(context, at, mine = parts.mapTo(HashSet()) { tag(it.name) }),
            )
            if (show(context, told)) tookThePlaceOfOthers(context, told)
        }
        // Its waveform worked out now, the notification up and nobody waiting:
        // the player then draws it at once. A 30-minute call's takes about
        // 2.5 s (the Honor, 2026-10-23, Waveforms).
        parts.forEach { Waveforms.levels(context, it.name, it.uri) }
    }

    /**
     * What this call's notice, just posted for the first time, makes old:
     * a message cut short says so itself, and the early notice its save
     * posted goes; a call that stopped early has its notice at the early
     * id, and a silent one at its own (since 1.14), and the last call's
     * everyday notice goes, as a newer call's always replaces it (not a
     * silent recording's warning, a problem kept; 1.14's review round 2) - not
     * an earlier call's: one collected late, within [FRESH_MS], took a
     * newer call's notice down (1.4's review round 3, #1). Here, not in
     * [show]: Undo shows a notice again, and a newer call's notice by then
     * would have gone with it (review round 2 of 1.4, then Keep).
     */
    private fun tookThePlaceOfOthers(context: Context, call: Call) {
        when {
            call.message && call.missedMs != null -> cancelEarlyNoticeOf(context, call)
            (early(call) || silent(call)) && !call.earlier -> cancel(context)
        }
    }

    /**
     * The early notice (StoppedEarly) unless it is listed as another call's:
     * it is at one id for every call, and the message's own one may not have
     * been posted - its post threw - leaving an older call's up (1.4's
     * review round 3, #2). One not listed yet is cancelled all the same:
     * Android takes a post and a cancel in turn, and the post a moment ago
     * may not be listed (NotificationManagerService enqueues it; review round
     * 18). One untagged is taken as this call's and cancelled: none can be
     * up, an update cancelling every notification of the app (AOSP
     * android14-release, NotificationManagerService's package receiver),
     * and 1.14 tags its own.
     */
    private fun cancelEarlyNoticeOf(context: Context, call: Call) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            val mine = ownTags(call)
            val another = manager.activeNotifications.any {
                it.id == StoppedEarly.NOTIFICATION_ID && tagOf(it.notification).let { t -> t != null && t !in mine }
            }
            if (!another) manager.cancel(StoppedEarly.NOTIFICATION_ID)
        }
    }

    /**
     * Whether a call's notice - the everyday one, the early one or a silent
     * recording's - shows a call begun after [start]: one begun at [start]
     * is then an earlier call (Call.earlier). All three: until 1.14's review
     * round 1 (B #4) only the everyday one was read, and with a newer call
     * told as stopped early, or the everyday notice switched off, an older
     * call was told as the last. Compared on the clock since boot
     * ([sinceBoot]): a clock set back between two calls - a phone booted
     * with a wrong date, then set by the network - made the newer call the
     * older (1.14's review round 1, B #5; round 2 found its first rule, "not
     * one dated after now", held only for a set-back longer than the time
     * since the newer call); a date moved forward after the newer call's
     * start, or back after the older's, before that start is turned and
     * not in the other's, by more than the time between the two starts,
     * still reads the two the wrong way round ([sinceBoot]; 1.14's fifth
     * review of fixes, A n2). Never this call's own notices, [mine].
     */
    internal fun newerShown(
        context: Context,
        start: Long,
        ids: Set<Int> = setOf(NOTIFICATION_ID, StoppedEarly.NOTIFICATION_ID, SILENT_ID),
        mine: Set<String> = emptySet(),
    ): Boolean = runCatching {
        val from = sinceBoot(start)
        context.getSystemService(NotificationManager::class.java).activeNotifications.any {
            it.id in ids && tagOf(it.notification) !in mine &&
                it.notification.extras.getLong(EXTRA_CALL_AT, Long.MIN_VALUE) > from
        }
    }.getOrDefault(false)

    /** The tags of [call]'s own recordings: its notices are not another's. */
    private fun ownTags(call: Call): Set<String> = (call.parts.map { it.name } + call.name).mapTo(HashSet(), ::tag)

    /**
     * A call's start, [wallAt], on the clock since boot, which no setting of
     * the date moves: read against the wall clock as it is now, the one the
     * call's start was read on - unless the date was set between that read
     * and this one. Moved by more than the time between two calls' starts,
     * from one call's start until its start is turned here and not in the
     * other's - forward in the newer call's, or back in the older's - the
     * two read the wrong way round, whichever is turned second: the newer
     * call's notice withheld, or the older's, collected late, in the newer
     * call's place (ARCHITECTURE, After a call; left so by the user's
     * decision, 2026-12-03, the same cause).
     * Notices never span two boots: a restart takes them, and so does an
     * update (AOSP android14-release, NotificationManagerService's package
     * receiver).
     */
    internal fun sinceBoot(
        wallAt: Long,
        wallNow: Long = System.currentTimeMillis(),
        bootNow: Long = SystemClock.elapsedRealtime(),
    ): Long = bootNow - (wallNow - wallAt)

    /** Seconds between a call's parts ([parts] by start) not recorded. */
    internal fun between(parts: List<RecordingSaver.Outcome.Saved>): Double =
        parts.zipWithNext { a, b -> (b.startMillis - a.startMillis) / 1000.0 - a.seconds }.sumOf { maxOf(0.0, it) }

    /** Who, the way the list would say it: the call log for a phone call,
     *  the name or the notes for a messenger call ("Viber call" at least). */
    private fun callerFor(context: Context, saved: RecordingSaver.Outcome.Saved, incoming: Boolean): String? {
        // Matched by its start, which no zone moves, and a joined part by
        // its call's (review round 14), as the list matches it.
        val probe = Recording(
            saved.name, saved.uri, "", incoming, "", "",
            startUtc = saved.startMillis, callAt = saved.callAt.takeIf { it >= 0 },
        )
        return RecordingMarks.withCallers(context, listOf(probe)).firstOrNull()?.caller
    }

    /** Posts it, unless the user has the everyday one switched off. Whether
     *  it posted. */
    fun show(context: Context, call: Call): Boolean {
        // Only silence. A one-sided verdict is not a missing voice on every
        // phone - see AudioCheck - and a false alarm after a call teaches
        // people to ignore the true one. Nor in a message: the user's side is
        // muted, and a caller who says nothing after the beep is a silent
        // message, not a recording gone wrong.
        val problem = silent(call) || early(call)
        // A message is something the user did not hear: posted whether or not
        // they want the everyday after-call notice.
        if (!problem && !call.message && !enabled(context)) return false
        // Earlier as the save found it, or since: Undo shows a call's notice
        // again, and a newer call's may have come meanwhile (1.14's review
        // of round 2's fixes - Keep's re-post, before Undo, took the newer
        // call's place).
        val mine = ownTags(call)
        val earlier = call.earlier || (!call.message && newerShown(context, call.startMillis, mine = mine))
        // An earlier call's everyday notice would take the last call's place:
        // the list has it.
        if (earlier && !problem && !call.message) {
            Log.i(TAG, "aftercall: ${FileNames.forLog(call.name)} is an earlier call's; the last call's notice kept")
            return false
        }
        // Nor does an earlier call's silent recording, or one that stopped
        // early, replace a newer call's warning at its id: that one says the
        // same of a call nearer now (the early id: 1.14's review of round 2's
        // fixes - an older call collected late took a newer call's place).
        if ((silent(call) || early(call)) && earlier && newerShown(context, call.startMillis, setOf(idFor(call)), mine)) {
            Log.i(TAG, "aftercall: ${FileNames.forLog(call.name)} has a problem; a newer call's warning kept")
            return false
        }
        ensureChannels(context)

        val who = who(call)
        val length = length(call.seconds)
        val parts = call.parts.size
        val channel = channelFor(call)
        val builder = Notification.Builder(context, channel)
            .setSmallIcon(if (problem) R.drawable.ic_notify_warning else R.drawable.ic_notify_mic)
            .setWhen(call.startMillis)
            .setShowWhen(true)
            .setContentIntent(open(context, DeepLink.Kind.PLAY, call, request = 0))
            .setAutoCancel(true)
            // Also what keeps a call that stopped early to the one sound: its
            // notice replaces the early one posted at its save (idFor).
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(timeoutOf(call))
            .addExtras(recordingOf(call))
            // A caller's name is not for the lock screen. The public version
            // says only that a call was recorded.
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(
                Notification.Builder(context, channel)
                    .setSmallIcon(R.drawable.ic_notify_mic)
                    .setContentTitle(
                        when {
                            problem -> words(R.string.calls_locked_problem)
                            call.message -> words(R.string.calls_message_title)
                            else -> words(R.string.calls_locked_saved)
                        },
                    )
                    .build(),
            )

        // What it is, for Do Not Disturb and the shade's order, as every other
        // problem says it (problem()): "an error in background operation".
        if (problem) builder.setCategory(Notification.CATEGORY_ERROR)

        // The message first: one the caller left in silence is a message
        // still, not a recording gone wrong (see problem).
        when {
            call.message -> {
                // Kept until dismissed: a message is not stale after half a day.
                val text = call.missedMs?.let { words(R.string.calls_message_cut_short, length, StoppedEarly.seconds(it)) }
                    ?: words(R.string.calls_message_text, length)
                builder.setContentTitle(
                    call.caller?.let { words(R.string.calls_message_title_from, it) } ?: words(R.string.calls_message_title),
                )
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .addAction(action(words(R.string.calls_action_play), R.drawable.ic_notify_play, open(context, DeepLink.Kind.PLAY, call, request = 1)))
                    .addAction(action(words(R.string.calls_action_share), R.drawable.ic_notify_share, open(context, DeepLink.Kind.SHARE, call, request = 2)))
                    .addAction(action(words(R.string.calls_action_delete), R.drawable.ic_notify_delete, receiver(context, ACTION_DELETE, call), unlocked = true))
            }
            // The early end first: what went wrong, and the one to act on -
            // a short remnant's silence is no sign of a muted phone.
            early(call) -> {
                val missed = StoppedEarly.seconds(call.missedMs!!)
                val stopped = if (parts > 1) counted(R.plurals.calls_early_text_parts, parts, who, length, parts, missed)
                else words(R.string.calls_early_text, who, length, missed)
                val text = sentences(stopped, if (silent(call)) words(R.string.calls_early_silent) else null)
                builder.setContentTitle(words(R.string.calls_early_title))
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    // The early notice its save posted made the sound: this
                    // one takes its place, in place while it is up
                    // (setOnlyAlertOnce), and silent once dismissed, when
                    // Android would post it as new, sound and all (1.4's
                    // review round 1, #6; "Update a notification",
                    // developer.android.com).
                    .silenced(EARLY_GROUP)
                    .addAction(action(words(R.string.calls_action_play), R.drawable.ic_notify_play, open(context, DeepLink.Kind.PLAY, call, request = 1)))
                if (call.parts.isEmpty()) builder.addAction(action(words(R.string.calls_action_share), R.drawable.ic_notify_share, open(context, DeepLink.Kind.SHARE, call, request = 2)))
                builder.addAction(action(words(R.string.calls_action_delete), R.drawable.ic_notify_delete, receiver(context, ACTION_DELETE, call), unlocked = true))
            }
            problem -> {
                // What brought the sound back on some phones (#145; BCR #214
                // and #530: a silent Xiaomi capture fixed by 16 kHz),
                // named where it is off. "May": on a Sony it was mono that
                // came out silent (BCR #943); and no word on why. A phone
                // call's only: the setting is the form of the call capture
                // alone (the recorder's CallForm), and a messenger call is
                // taken another way (Voip.newCapture; B #2).
                // Nor Wi-Fi calling's part for a messenger call, which never
                // goes over it (1.14's review round 2, B L5). Not the app's
                // Settings line either (VoipApps.App.note): each names
                // another failure - not recorded, or one side - not silence.
                val phoneCall = FileNames.parse(call.name)?.app == null
                val what = if (parts > 1) counted(R.plurals.calls_silent_text_parts, parts, who, length, parts)
                else words(R.string.calls_silent_text, who, length)
                val why = when {
                    !phoneCall -> null
                    MonoCallsSetting.of(context) -> words(R.string.calls_silent_why)
                    else -> words(R.string.calls_silent_why_mono)
                }
                val text = sentences(what, why, words(R.string.calls_silent_self_test))
                // One title, the last call or an earlier one: who is in the
                // text and the call's time beside it (setWhen), and a "Last
                // call" would go stale under a newer call's notice.
                builder.setContentTitle(words(R.string.calls_silent_title))
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .addAction(action(words(R.string.calls_action_play), R.drawable.ic_notify_play, open(context, DeepLink.Kind.PLAY, call, request = 1)))
                    .addAction(action(words(R.string.calls_action_self_test), R.drawable.ic_notify_build, open(context, DeepLink.Kind.SELF_TEST, null, request = 3)))
                    .addAction(action(words(R.string.calls_action_delete), R.drawable.ic_notify_delete, receiver(context, ACTION_DELETE, call), unlocked = true))
            }
            else -> {
                val gap = Math.round(call.between)
                val text = when {
                    parts < 2 -> words(R.string.calls_saved_text, length)
                    gap > 0 -> counted(R.plurals.calls_saved_text_gap, parts, parts, length, gap)
                    else -> counted(R.plurals.calls_saved_text_parts, parts, parts, length)
                }
                builder.setContentTitle(titled(who)).setContentText(text)
                // Whole when expanded: Android cuts the text to one line, and
                // the parts' clause was past it (review round 2 of 1.4).
                if (call.parts.isNotEmpty()) builder.setStyle(Notification.BigTextStyle().bigText(text))
                builder.addAction(action(words(R.string.calls_action_play), R.drawable.ic_notify_play, open(context, DeepLink.Kind.PLAY, call, request = 1)))
                if (call.parts.isEmpty()) builder.addAction(action(words(R.string.calls_action_share), R.drawable.ic_notify_share, open(context, DeepLink.Kind.SHARE, call, request = 2)))
                builder.addAction(action(words(R.string.calls_action_delete), R.drawable.ic_notify_delete, receiver(context, ACTION_DELETE, call), unlocked = true))
            }
        }
        post(context, builder.build(), idFor(call))
        Log.i(
            TAG,
            "aftercall: posted for ${FileNames.forLog(call.name)} (${call.verdict}${if (call.message) ", message" else ""}" +
                (if (call.parts.size > 1) ", ${call.parts.size} parts" else "") +
                (if (call.missedMs != null) ", stopped early" else "") + ")",
        )
        return true
    }

    private fun silent(call: Call) = call.verdict == AudioCheck.Verdict.SILENT && !call.message

    /** A call - not a message - whose recording stopped early: told in the
     *  early notice's place (StoppedEarly.NOTIFICATION_ID). */
    private fun early(call: Call) = call.missedMs != null && !call.message

    /** Kept until dismissed: a message, and a call that stopped early, as
     *  StoppedEarly's own notice was; the everyday one, half a day. */
    private fun timeoutOf(call: Call) = if (call.message || early(call)) 0L else TIMEOUT_MS

    /** How long a notice in [call]'s notice's place, saying its recording
     *  is in Recently deleted, is kept ([moved], [note]): as long as that
     *  one, and no longer than Recently deleted keeps a recording - a
     *  message's and an early-ended call's have no timeout, and one
     *  outliving the recording would offer nothing (round 2's review). */
    private fun keptFor(call: Call) = timeoutOf(call).takeIf { it > 0 }?.coerceAtMost(Trash.KEEP_MS) ?: Trash.KEEP_MS

    /** The same for a note about [copies] already in Recently deleted: no
     *  later than the last of them goes from there, where each says when -
     *  until 1.19.1 counted from the note, a copy trashed days before outlived
     *  by it (1.19's lows, E4). A minute at least, so the answer to the tap
     *  is seen. */
    private fun keptFor(call: Call, copies: List<Recording>): Long {
        val whole = keptFor(call)
        val last = copies.map { it.expiresAtMillis ?: return whole }.maxOrNull() ?: return whole
        return (last - System.currentTimeMillis()).coerceIn(minOf(MINUTE_MS, whole), whole)
    }

    /** A call's channel, for the notification and for all that takes its
     *  place: with one channel switched off in Android, a question or a note
     *  on it would not be shown, and its button would seem to do nothing. */
    private fun channelFor(call: Call) = when {
        silent(call) || early(call) -> PROBLEM_CHANNEL_ID
        call.message -> MESSAGE_CHANNEL_ID
        else -> CHANNEL_ID
    }

    /** One notification for the last call; one for each message; for a
     *  call that stopped early, the early notice's own, replaced in place -
     *  posted at its save, it stays if the process dies before this one; and
     *  one for a silent recording ([SILENT_ID]). */
    private fun idFor(call: Call): Int = when {
        call.message -> messageId(call.name)
        early(call) -> StoppedEarly.NOTIFICATION_ID
        silent(call) -> SILENT_ID
        else -> NOTIFICATION_ID
    }

    private fun messageId(name: String) = MESSAGE_ID_BASE + (name.hashCode() and 0xffff)

    /** What ties a notification to its recording: see [gone]. */
    private const val EXTRA_RECORDING = "com.jemcik.jemrec.aftercall.RECORDING"

    /** When the call a notice is about began, on the clock since boot
     *  ([sinceBoot]): see [newerShown]. */
    private const val EXTRA_CALL_AT = "com.jemcik.jemrec.aftercall.CALL_SINCE_BOOT"

    private fun recordingOf(call: Call) = recordingTag(call.name, call.startMillis)

    /** What ties a notice to the recording [name] - the early one a save
     *  posts too (StoppedEarly): [gone] takes it down with the recording, as
     *  the short-call rule's trash does (1.4's review round 3, #3), and the
     *  message's own notice only its own ([cancelEarlyNoticeOf]). */
    internal fun recordingTag(name: String) = Bundle().apply { putString(EXTRA_RECORDING, tag(name)) }

    /** [recordingTag], and when its call began, [callAt] on the wall clock,
     *  kept on the clock since boot for [newerShown]: the early notice a
     *  save posts (StoppedEarly). */
    internal fun recordingTag(name: String, callAt: Long) = recordingTag(name).apply { putLong(EXTRA_CALL_AT, sinceBoot(callAt)) }

    /** Silent as AndroidX's NotificationCompat.setSilent makes one (core
     *  1.19.0, NotificationCompatBuilder): in a [group] whose summary alone
     *  may alert - there is none - as the platform builder has no such
     *  switch (Notification.suppressAlertingDueToGrouping). */
    internal fun Notification.Builder.silenced(group: String): Notification.Builder =
        setGroup(group).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)

    /** The name's hash: extras are open to any notification listener the user
     *  allowed, and a file name can hold a caller's number. */
    internal fun tag(name: String) = WaveformCache.hashOf(name)

    private fun tagOf(notification: Notification) = notification.extras.getString(EXTRA_RECORDING)

    /**
     * The recording [name] has left the list: its notification goes with it,
     * if one is up. A message's has no timeout, and one deleted from the list
     * stayed, with Play, Share and Delete on nothing (the Honor, 2026-11-06).
     * The everyday one is shared by each last call, so it goes only if it is
     * this recording's. A notification failing is no reason to fail a delete.
     * Where a notice a Delete left names it, the library is looked at once
     * ([settle]): off the main thread, but for a consent's answer and a Play
     * that finds its recording gone, which reach no such notice - its own
     * notice is the one the Moved one replaced.
     */
    fun gone(context: Context, name: String) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.activeNotifications
                // The notice a Delete left goes by what it moved ([settle]),
                // not by its call's name: a call in parts with its first part
                // deleted for good keeps the Undo for the second. A note
                // saying a recording is in Recently deleted, the same way.
                .filter { it.notification.extras.getStringArrayList(EXTRA_MOVED) == null }
                .filter {
                    // One posted before they said whose they are is known by
                    // its id alone. Only that one: ids are 16 bits of a hash,
                    // and two messages can share one.
                    val whose = tagOf(it.notification)
                    whose == tag(name) || (whose == null && it.id == messageId(name))
                }
                .forEach { manager.cancel(it.id) }
            settle(context, name)
        }
    }

    /**
     * Delete, one tap (1.19, #165, #212): every recording of [call] still
     * listed goes to Recently deleted, and its notice turns into [moved]'s,
     * with Undo. Until 1.19 it asked first - Delete, then Delete or Keep - a
     * question from when a delete was final. With Recently deleted (0.11) a
     * stray tap costs one more tap instead: Material asks no confirmation
     * for what can be undone, and acknowledges it with an undo (M2,
     * Confirmation & acknowledgement, read 2026-12-17), and CallVault's
     * after-call notice does the same ("Moved to trash" and Undo,
     * AfterCallNotifier, bcfab70). Delete still needs the phone unlocked
     * (Notification.Action's setAuthenticationRequired): a tap on a locked
     * phone, by whoever holds it, would otherwise move the call. Android
     * closes the shade after such a button, locked or not
     * (StatusBarRemoteInputCallback.handleRemoteViewClick, AOSP main, read
     * 2026-12-17), so the Undo waits there.
     *
     * Only what is still listed: a part trashed from the list before is
     * done, not a failure to say, and the one tap sent twice - two taps
     * before the shade closed - finds nothing left the second time, and
     * leaves the Undo the first one posted. Moved
     * again, a chosen folder's rename of what it had moved already throws,
     * and "Could not delete" would take the Undo's place. What it moved is
     * pinned, each copy by its expiry ([pinned]): Undo brings back those and
     * no other. One Delete or Undo
     * at a time ([acting]): two, each looking before the other moved, would
     * both move. Where it is, by name, from one look at every place, no file
     * opened for its length (RecordingLibrary.whereabouts): the list's own
     * read opens each file it has no length of yet - a chosen folder's every
     * one, the first time - in a broadcast's time.
     */
    fun delete(context: Context, call: Call) {
        synchronized(acting) {
            val where = RecordingLibrary.whereabouts(context)
            val each = recordingsOf(call).filter { it.name in where.listed }
            // The Undo a Delete of this notice left, up still: this one is
            // the tap sent twice, or Delete tapped again from the shade. What
            // it moves is added to that Undo, and what it cannot move is
            // said beside it - until 1.19.1 its own result took that Undo's
            // place, and the part moved first had no way back (1.19's lows,
            // G1).
            val before = undoUp(context, call)
            if (each.isEmpty() && before.isNotEmpty()) {
                Log.i(TAG, "aftercall: delete ${FileNames.forLog(call.name)}: nothing more to move; its Undo kept")
                return
            }
            if (each.isEmpty()) {
                // In Recently deleted already: the tap sent twice, its Undo
                // left as it is; or another app's trash since, which leaves
                // the notice up, maybe after a part trashed from the list.
                // This Delete moved nothing, so it offers nothing to undo:
                // an Undo would bring back what was trashed on purpose
                // (round 2's review). The tap sent twice finds the first
                // tap's Undo listed once NotificationManagerService has
                // enqueued it, one hop on its handler after notify returns
                // (getAppActiveNotifications reads mEnqueuedNotifications
                // too, AOSP main, read 2026-12-17); this tap reads the
                // library before it looks. Should it look before that hop,
                // this note takes the Undo's place: the recording is safe
                // in Recently deleted, where the note's tap opens. In neither place, its
                // own is out of reach - a chosen folder's access lost - and
                // it was not moved.
                val names = recordingsOf(call).map { it.name }
                if (recordingsOf(call).all { where.answered(placeOf(it)) } && names.all { !where.trashed[it].isNullOrEmpty() }) {
                    Log.i(TAG, "aftercall: delete ${FileNames.forLog(call.name)}: in Recently deleted already")
                    if (!toldInTrash(context, call)) {
                        note(context, words(R.string.calls_note_in_trash_already), call, inTrash = names.flatMap { where.trashed[it].orEmpty() })
                    }
                } else {
                    Log.w(TAG, "aftercall: delete ${FileNames.forLog(call.name)}: not listed")
                    note(context, words(R.string.calls_note_not_deleted), call)
                }
                return
            }
            val results = each.map { part ->
                Trash.trash(context, part.uri, part.filePath, part.name).also { result ->
                    Log.i(TAG, "aftercall: delete ${FileNames.forLog(part.name)} -> ${result.said}")
                    // Its notification has gone with it (Trash.trash): by id here
                    // would take a newer call's.
                    if (result is DeleteResult.Deleted) RecordingLibrary.announce(part.name)
                }
            }
            // MediaStore wants the user to confirm in a system dialog, which
            // only an activity can show. The list can.
            val asks = results.any { it is DeleteResult.NeedsConsent }
            val went = each.zip(results).filter { (_, result) -> result is DeleteResult.Deleted }.map { (part, _) -> part.name }
            // A call in parts with one part moved and another not: the Undo
            // for the one moved, and why the rest is still in the list.
            // Until 1.19's last review a note said "Could not delete" of the
            // whole call, the moved part in Recently deleted with nothing
            // offered to bring it back. Counted, not "the rest": that may
            // hold a part trashed from the list before; and the notice's tap
            // opens Recently deleted, so where to go for the one MediaStore
            // asks about is said (review of the fixes).
            val asked = results.count { it is DeleteResult.NeedsConsent }
            val failed = results.count { it is DeleteResult.Failed }
            val rest = sentences(
                if (asked > 0) counted(R.plurals.calls_delete_needs_yes, asked) else null,
                if (failed > 0) counted(R.plurals.calls_delete_failed, failed) else null,
            ).ifEmpty { null }
            when {
                // Nothing more moved: the Undo up stays, with why.
                went.isEmpty() && before.isNotEmpty() -> moved(context, call, before, rest = rest)
                went.isEmpty() && asks -> note(context, words(R.string.calls_note_open_to_delete), call)
                went.isEmpty() -> note(context, words(R.string.calls_note_not_deleted), call)
                // A copy moved again - restored in the app since - is pinned
                // anew.
                else -> moved(context, call, before.filterNot { it.name in went } + pinned(context, went), rest = rest)
            }
        }
    }

    /**
     * What a Delete moved, pinned: each of [names] with the expiry of its
     * copy in Recently deleted that a move made now would have ([pin]), read
     * just after the move and under Delete's lock - the one just moved; any
     * other copy went there before. Undo brings back that copy and no other: one restored
     * in the app and trashed again from the list has a new expiry, and stays
     * where the user put it, as CallVault's Undo restores "exactly [keys]"
     * (AfterCallNotifier, bcfab70).
     */
    private fun pinned(context: Context, names: List<String>): List<Moved> {
        val where = RecordingLibrary.whereabouts(context)
        return names.map { name -> Moved(name, pin(where.trashed[name].orEmpty())) }
    }

    /** The expiry, in seconds, of the copy just moved among [copies], those
     *  of its name in Recently deleted: the one nearest to [expected], what
     *  a move now gives (Trash.KEEP_MS, MediaStore's own 30 days alike) -
     *  the newest, unless the clock was set back since an older copy went
     *  there, which then goes later than this one (1.19's last review).
     *  Null where that is not sure - none found, or one that does not say
     *  when it goes (TrashNames.inFolder: a provider that hides it), which
     *  may be the one moved. Undo then takes the newest copy by the name,
     *  as before the pinning, and the Moved notice stays while any copy by
     *  the name is there (review of the fixes, 2026-12-17). */
    internal fun pin(copies: List<Recording>, expected: Long = System.currentTimeMillis() + Trash.KEEP_MS): Long? =
        if (copies.isEmpty() || copies.any { it.expiresAtMillis == null }) null
        else copies.minBy { abs(it.expiresAtMillis!! - expected) }.expiresAtMillis!! / 1000

    /**
     * [call]'s notice once Delete has moved [pinned] to Recently deleted: what
     * happened, and Undo ([undo]). Kept as long as the notice it replaces
     * ([timeoutOf]) and no longer than Recently deleted keeps them, on that
     * one's channel; private on the lock screen, as that one is. Silenced:
     * Trash.trash has taken that notice down (Trash.left), and posted anew,
     * a message's or a problem's would sound again. Not over another call's
     * notice put at its id meanwhile. Undo needs no unlock: bringing a
     * recording back loses nothing (CallVault's Undo has none either), and
     * without it the notice changes in place, the shade left open. A tap
     * opens Recently deleted, where they are: every notification is to
     * answer a tap ("Create a notification", developer.android.com, read
     * 2026-12-17). Counted against the call's parts: where fewer moved -
     * one trashed from the list before, or [rest], why the others did not -
     * "1 of 2 parts", never "Both parts" of a call in three.
     */
    private fun moved(context: Context, call: Call, pinned: List<Moved>, rest: String? = null) {
        synchronized(this) {
            if (runCatching { heldByAnother(context, call) }.getOrDefault(false)) {
                Log.i(TAG, "aftercall: ${FileNames.forLog(call.name)} moved; a newer call's notice kept")
                return
            }
            ensureChannels(context)
            // "Moved to Recently deleted" whole in the source: the emulator
            // check waits for it in the shade (ScreenWordsTest).
            val of = recordingsOf(call).size
            val moved = when {
                pinned.size < of -> counted(R.plurals.calls_moved_some, pinned.size, pinned.size, of, Trash.DAYS)
                of == 1 -> words(R.string.calls_moved_one, Trash.DAYS)
                of == 2 -> words(R.string.calls_moved_both, Trash.DAYS)
                else -> counted(R.plurals.calls_moved_all, of, of, Trash.DAYS)
            }
            val text = sentences(moved, rest)
            val undo = receiver(context, ACTION_UNDO, call) {
                putStringArrayListExtra(EXTRA_MOVED_NAMES, ArrayList(pinned.map { it.name }))
                putExtra(EXTRA_MOVED_EXPIRIES, LongArray(pinned.size) { pinned[it].expiresSeconds ?: UNKNOWN })
            }
            val notification = Notification.Builder(context, channelFor(call))
                .setSmallIcon(R.drawable.ic_notify_delete)
                .setContentTitle(titled(who(call)))
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setWhen(call.startMillis)
                .setShowWhen(true)
                .setOnlyAlertOnce(true)
                .silenced(MOVED_GROUP)
                .addExtras(
                    recordingOf(call).apply {
                        putStringArrayList(EXTRA_MOVED, ArrayList(pinned.map { tag(it.name) }))
                        putStringArrayList(EXTRA_MOVED_COPIES, ArrayList(pinned.map { copyTag(it.name, it.expiresSeconds) }))
                        putLongArray(EXTRA_MOVED_PINS, LongArray(pinned.size) { pinned[it].expiresSeconds ?: UNKNOWN })
                    },
                )
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setTimeoutAfter(keptFor(call))
                .setContentIntent(open(context, DeepLink.Kind.TRASH, call.name, request = 4))
                .setAutoCancel(true)
                .addAction(action(words(R.string.calls_action_undo), R.drawable.ic_notify_undo, undo))
                .build()
            post(context, notification, idFor(call))
            Log.i(TAG, "aftercall: ${FileNames.forLog(call.name)} moved to Recently deleted (${pinned.size}), Undo posted")
        }
    }

    /**
     * Undo, on the notice Delete left ([moved]): [moved], the very copies
     * that Delete moved ([pinned]), back from Recently deleted, and [call]'s
     * notice back as it was - in the Undo's place, so a message's does not
     * sound again - or away, where the recording its Play opens is not
     * listed now, or [show] refuses it: the switch turned off, or a newer
     * call's notice up. Only what that Delete moved: a part
     * trashed from the list before stays there, as CallVault's Undo restores
     * only what its Delete made (AfterCallNotifier, bcfab70). One listed
     * already, restored in the app since, is back; one with only other
     * copies in Recently deleted was moved again since, and stays where the
     * user put it; one in neither place was deleted for good - where its own
     * place answered (RecordingLibrary.Whereabouts.answered): a chosen
     * folder that did not answer holds what it held, and a copy not found
     * where its place did not is said to be out of reach - not taken for
     * moved again, the notice gone with nothing said (1.19's last review);
     * a copy in the standard folder is not, for a chosen folder lost
     * (1.19.1). The app's
     * Restore and delete for good wait for it, and it for them
     * ([oneAtATime]).
     */
    fun undo(context: Context, call: Call, moved: List<Moved>) {
        synchronized(acting) {
            val where = RecordingLibrary.whereabouts(context)
            val away = moved.filterNot { it.name in where.listed }
            val found = away.map { m ->
                m to where.trashed[m.name].orEmpty().filter(m::isCopy).maxByOrNull { it.expiresAtMillis ?: Long.MIN_VALUE }
            }
            val copies = found.mapNotNull { it.second }
            val missing = found.filter { (_, copy) -> copy == null }
            val nowhere = missing.filter { (m, _) -> where.trashed[m.name].isNullOrEmpty() }
            val results = copies.map { recording ->
                Trash.restoreQuietly(context, recording).also { result ->
                    Log.i(TAG, "aftercall: undo ${FileNames.forLog(recording.name)} -> ${result.said}")
                    if (result is DeleteResult.Deleted) RecordingLibrary.announce(recording.name)
                }
            }
            val back = where.listed + copies.zip(results).filter { (_, r) -> r is DeleteResult.Deleted }.map { (c, _) -> c.name }
            // Those still in Recently deleted, and whether any of what it
            // moved is back - by this Undo, or by the app's Restore before
            // it: a call in parts with one part back is not "Could not
            // bring it back" (1.19's last review, and the review of its
            // fixes).
            val stayed = copies.zip(results).filter { (_, r) -> r !is DeleteResult.Deleted }.map { (c, _) -> c }
            val some = moved.any { it.name in back }
            // Read before anything is posted in its place: whether the
            // notice whose Undo this is, or a note an Undo sent before left
            // in its place, is still up - by what it is about alone, which
            // 1.19's notices say too; up, where the list cannot be read, as
            // before 1.19.1 (1.19.1's review: by pins, a failed read and an
            // Undo sent twice after a partial one left a notice wrong).
            val movedUp = toldInTrash(context, call, unread = true)
            when {
                missing.any { (m, _) -> !where.answered(placeOf(call, m.name)) } ->
                    note(context, words(R.string.calls_note_folder_unreachable), call)
                // By what is gone, not by what was moved: both parts gone is
                // not "part of it" (review of the fixes). Part gone and part
                // still in Recently deleted says both, and opens it there -
                // until 1.19.1 the part left there went unsaid (1.19's lows,
                // G5).
                // Not for an Undo that names nothing: none of nothing is
                // gone (1.19.1's gates; 0 == 0 said "deleted for good").
                nowhere.isNotEmpty() && nowhere.size == moved.size ->
                    note(context, words(R.string.calls_note_gone), call)
                nowhere.isNotEmpty() && stayed.isNotEmpty() -> note(
                    context,
                    words(R.string.calls_note_part_gone_rest_in_trash),
                    call, inTrash = stayed,
                )
                nowhere.isNotEmpty() -> note(context, words(R.string.calls_note_part_gone), call)
                results.any { it is DeleteResult.NeedsConsent } -> note(
                    context,
                    if (some) words(R.string.calls_note_open_for_rest)
                    else words(R.string.calls_note_open_for_it),
                    call, inTrash = stayed,
                )
                results.any { it is DeleteResult.Failed } -> note(
                    context,
                    if (some) words(R.string.calls_note_rest_still_in_trash)
                    else words(R.string.calls_note_still_in_trash),
                    call, inTrash = stayed,
                )
                // The call's notice back only where the recording its Play
                // opens is listed: one moved again since - a part restored
                // and trashed from the list, or all of it in the moment
                // before [settle] took this notice down - stays where the
                // user put it, and Play would open nothing.
                call.name !in back -> {
                    Log.i(TAG, "aftercall: undo ${FileNames.forLog(call.name)}: not listed, its notice not put back")
                    cancel(context, call)
                }
                // Back by the app's Restore, which took the Moved notice down
                // before this Undo ran (settle): posted now, the call's
                // notice would come as new, and a message's would sound
                // again (1.19's lows, D). It stays away, as a restore in the
                // app leaves it.
                !movedUp -> Log.i(TAG, "aftercall: undo ${FileNames.forLog(call.name)}: back already, its notice not put back")
                else -> synchronized(this) { if (!show(context, call)) cancel(context, call) }
            }
        }
    }

    /**
     * [name] is back from Recently deleted by the app's Restore or Restore
     * all (Trash.restore), or a copy of it was deleted for good while
     * another by its name is listed (Trash.leftUnlessListed): the notice
     * Delete left for it ([moved]) goes, as it says the recording is in
     * Recently deleted - once nothing it moved is left there: a call in
     * parts with one part restored keeps its Undo for the other. Undo's own
     * restore does not come this way (Trash.restoreQuietly): it puts the
     * call's notice in that one's place ([settle] keeps apart from it).
     */
    fun settled(context: Context, name: String) {
        runCatching { settle(context, name) }
    }

    /** The notices a Delete left ([moved]) that name [name], and the notes
     *  saying it is in Recently deleted ([note]), each taken down once none
     *  of the copies it speaks of is left in Recently deleted: [name]
     *  restored in the app ([settled]), trashed again since with a new
     *  expiry, or deleted for good ([gone], [settled]). Its Undo then has
     *  nothing to bring back. A place that does not answer counts as holding
     *  none: a chosen folder lost for good would otherwise hold every Moved
     *  notice up, a restore in the app taking none down (review of the
     *  fixes, 2026-12-17); and what such a place holds is still in Recently
     *  deleted, its Undo the list's Restore.
     *
     *  Apart from any Delete or Undo ([oneAtATime]): it cancels by id, and
     *  an Undo that put the call's notice at that id after the read here
     *  would lose it. Taken only once a notice names [name], the first read
     *  being one call: a Play that finds its recording gone comes here from
     *  the main thread, and waits on nothing then. Until 1.19.1 a delete for
     *  good, Android's yes and auto-delete came here unlocked
     *  (1.19.1's review). */
    private fun settle(context: Context, name: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        fun named() = manager.activeNotifications
            .filter { it.notification.extras.getStringArrayList(EXTRA_MOVED)?.contains(tag(name)) == true }
        if (named().isEmpty()) return
        oneAtATime { settleNamed(context, named(), manager) }
    }

    private fun settleNamed(context: Context, notices: List<StatusBarNotification>, manager: NotificationManager) {
        if (notices.isEmpty()) return
        val where = RecordingLibrary.whereabouts(context)
        val left = HashSet<String>()
        where.trashed.forEach { (each, copies) ->
            left += copyTag(each, null)
            copies.forEach { left += copyTag(each, it.expiresAtMillis?.div(1000)) }
        }
        notices
            .filter { notice -> notice.notification.extras.getStringArrayList(EXTRA_MOVED_COPIES).orEmpty().none { it in left } }
            .forEach { manager.cancel(it.id) }
    }

    /** A copy's tag ([Moved]): its name and expiry, hashed as [tag] hashes a
     *  name. Null, any copy by the name. */
    private fun copyTag(name: String, expiresSeconds: Long?) = tag("$name\n${expiresSeconds ?: "any"}")

    /** Every recording of [call]: its parts, or the one. */
    private fun recordingsOf(call: Call): List<Call.Part> =
        call.parts.ifEmpty { listOf(Call.Part(call.name, call.uri, call.filePath)) }

    /** Which place [part] lives in: its kind is all that is asked of it
     *  (RecordingLibrary.Whereabouts.answered), and a move keeps that - a
     *  trashed copy is in the place it was listed in. */
    private fun placeOf(part: Call.Part): RecordingLocation = RecordingLocation.of(part.uri, part.filePath)

    /** The place of [call]'s part named [name]; the call's own, should no
     *  part be named so. */
    private fun placeOf(call: Call, name: String): RecordingLocation =
        placeOf(recordingsOf(call).firstOrNull { it.name == name } ?: Call.Part(call.name, call.uri, call.filePath))

    /** Who a notice is about: the caller, or which way the call went. */
    private fun who(call: Call) = call.caller ?: words(if (call.incoming) R.string.calls_who_incoming else R.string.calls_who_outgoing)

    /**
     * [call]'s notice taken down - Undo, where show() refuses it again - but
     * not another call's put in its place since ([heldByAnother]). One not
     * listed yet is cancelled all the same.
     */
    fun cancel(context: Context, call: Call) {
        runCatching {
            if (!heldByAnother(context, call)) context.getSystemService(NotificationManager::class.java).cancel(idFor(call))
        }
    }

    /** What the Undo up in [call]'s notice's place brings back ([moved]):
     *  the copies its tags and pins say, named by the call's own parts. Empty
     *  where none is up - a note ([note]) says what it is about as the Undo
     *  does, but has no button - or the list cannot be read. One posted by
     *  1.19 has no pins: each copy unknown then, the newest by its name
     *  (1.19.1's review: it was read as no Undo at all). */
    private fun undoUp(context: Context, call: Call): List<Moved> = runCatching {
        val notice = context.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull {
            it.id == idFor(call) && tagOf(it.notification) == tag(call.name)
        }?.notification
        val tags = notice?.extras?.getStringArrayList(EXTRA_MOVED)
        if (tags == null || notice.actions.isNullOrEmpty()) {
            emptyList()
        } else {
            val pins = notice.extras.getLongArray(EXTRA_MOVED_PINS)?.takeIf { it.size == tags.size }
            val names = recordingsOf(call).associate { tag(it.name) to it.name }
            tags.mapIndexedNotNull { i, t -> names[t]?.let { Moved(it, pins?.get(i)?.takeIf { pin -> pin != UNKNOWN }) } }
        }
    }.getOrDefault(emptyList())

    /** Whether a notice saying [call]'s recording is in Recently deleted is
     *  up in its notice's place: the Undo its Delete left ([moved]), or a
     *  note that says so ([note]). Read as [unread] where the list cannot be
     *  read, never thrown: in the receiver's coroutine, it would end the app
     *  (1.19's last review). */
    private fun toldInTrash(context: Context, call: Call, unread: Boolean = false): Boolean = runCatching {
        context.getSystemService(NotificationManager::class.java).activeNotifications.any {
            it.id == idFor(call) && tagOf(it.notification) == tag(call.name) &&
                it.notification.extras.getStringArrayList(EXTRA_MOVED) != null
        }
    }.getOrDefault(unread)

    /**
     * Whether [call]'s id shows another call's notice: a newer silent call's
     * warning is at the same id (1.14's review round 2, B n3), as a newer
     * call's everyday notice is. One untagged is taken as this call's, as
     * in [cancelEarlyNoticeOf].
     */
    private fun heldByAnother(context: Context, call: Call): Boolean {
        val id = idFor(call)
        val mine = ownTags(call)
        return context.getSystemService(NotificationManager::class.java).activeNotifications.any {
            it.id == id && tagOf(it.notification).let { t -> t != null && t !in mine }
        }
    }

    /** [text] in place of [call]'s notification: what became of its button,
     *  kept as long as that notice. [inTrash]: the names it says are in
     *  Recently deleted - a tap opens it there, it goes no later than
     *  Recently deleted lets the recording go ([keptFor]), and once none of
     *  them is left there - restored in the app or deleted for good - it
     *  goes, as the Moved notice does ([settle]): until 1.19's last review
     *  one stayed, saying so of a recording back in the list. Any other
     *  opens the app. Silenced, as [moved] is: posted where the trash took
     *  the notice down - a call in parts whose second part failed - a
     *  message's would sound again. Not over another call's notice put at
     *  its id meanwhile ([heldByAnother]), as [moved] is not. */
    private fun note(context: Context, text: String, call: Call, inTrash: List<Recording> = emptyList()) {
        val toTrash = inTrash.isNotEmpty()
        val names = inTrash.map { it.name }.distinct()
        if (runCatching { heldByAnother(context, call) }.getOrDefault(false)) {
            Log.i(TAG, "aftercall: ${FileNames.forLog(call.name)} noted; a newer call's notice kept")
            return
        }
        ensureChannels(context)
        post(
            context,
            Notification.Builder(context, channelFor(call))
                .setSmallIcon(R.drawable.ic_notify_mic)
                .setContentTitle("JemRec")
                .setContentText(text)
                .addExtras(
                    recordingOf(call).apply {
                        if (toTrash) {
                            putStringArrayList(EXTRA_MOVED, ArrayList(names.map(::tag)))
                            putStringArrayList(EXTRA_MOVED_COPIES, ArrayList(names.map { copyTag(it, null) }))
                        }
                    },
                )
                .setOnlyAlertOnce(true)
                .silenced(MOVED_GROUP)
                .setTimeoutAfter(if (toTrash) keptFor(call, inTrash) else timeoutOf(call))
                .setContentIntent(
                    if (toTrash) {
                        open(context, DeepLink.Kind.TRASH, call.name, request = 4)
                    } else {
                        PendingIntent.getActivity(context, 0, DeepLink.home(context), PendingIntent.FLAG_IMMUTABLE)
                    },
                )
                .setAutoCancel(true)
                .build(),
            idFor(call),
        )
    }

    private fun post(context: Context, notification: Notification, id: Int = NOTIFICATION_ID) {
        runCatching {
            context.getSystemService(NotificationManager::class.java).notify(id, notification)
        }.onFailure { Log.w(TAG, "aftercall: could not post", it) }
    }

    /** "3:21", or "45 s" for a call under a minute. */
    internal fun length(seconds: Double): String {
        val total = seconds.toLong()
        return if (total < 60) words(R.string.calls_length_seconds, total) else minutesSeconds(total)
    }

    /**
     * A notification action's icon, as the deprecated int form of
     * Notification.Action.Builder made it (AOSP Notification.java): the
     * posting app's own drawable. Android 7 and later show actions without
     * their icons, but Wear OS draws them, so every action of JemRec's carries
     * one ("your app must still provide an icon": developer.android.com, the
     * notifications design guide, read 2026-12-06).
     */
    internal fun actionIcon(id: Int): Icon = Icon.createWithResource("", id)

    private fun action(label: String, icon: Int, intent: PendingIntent, unlocked: Boolean = false): Notification.Action =
        Notification.Action.Builder(actionIcon(icon), label, intent).setAuthenticationRequired(unlocked).build()

    /**
     * A notification on the "Recording problems" channel, in the shape every
     * one of them shares - the recorder down (RecorderHealth), a call not
     * recorded (postNotRecorded), calls missed (MissedCalls), the phone
     * stopping JemRec (BackgroundKill), a recording that stopped early
     * (StoppedEarly), one saved elsewhere (FolderAccess), Battery Restricted
     * (BatteryHealth) - ProblemButtonsTest reads them all: the error icon, [title], [text] shown
     * whole when expanded, a tap that opens [open] - JemRec, where the
     * problem is shown - and clears it, and at most one button, [button]: its
     * label and the fix itself, somewhere the tap does not go. Android's
     * guide: "Don't include text actions that duplicate the behavior of
     * tapping on the notification body", and a tap "must display UI that
     * relates directly to that notification" (developer.android.com,
     * Notifications); until 1.2's reviews every button went where the tap
     * did. [collapsed] is the
     * one folded line when that is not simply the start of [text], as for a
     * list of missed calls. Callers add only what is theirs - quiet updates, a
     * delete intent, a lock-screen version - and post with [notifyProblem].
     *
     * One recipe, so a change to how problems look is made once: four copies
     * of it had grown by 0.9, the same in all but the details.
     */
    internal fun problem(
        context: Context,
        title: String,
        text: String,
        open: PendingIntent,
        button: Pair<String, PendingIntent>? = null,
        collapsed: String = text,
    ): Notification.Builder {
        ensureChannels(context)
        val builder = Notification.Builder(context, PROBLEM_CHANNEL_ID)
            // What it is, for Do Not Disturb and the shade's order: "an error
            // in background operation" (Notification.CATEGORY_ERROR).
            .setCategory(Notification.CATEGORY_ERROR)
            .setSmallIcon(R.drawable.ic_notify_warning)
            .setContentTitle(title)
            .setContentText(collapsed)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
        // The wrench, as the app's Diagnostics: whatever the fix offered.
        if (button != null) builder.addAction(action(button.first, R.drawable.ic_notify_build, button.second))
        return builder
    }

    /** Posts a [problem] notification as [id], logging as [what] if it
     *  cannot. True if it can be seen: Android drops a post without a word
     *  while JemRec's notifications, or the problems' channel, are off - and
     *  one said "once" was then never said (review, 2026-11-18). */
    internal fun notifyProblem(context: Context, id: Int, notification: Notification, what: String): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        val posted = runCatching { manager.notify(id, notification) }
            .onFailure { Log.w(TAG, "$what: could not post", it) }
            .isSuccess
        val shown = manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(PROBLEM_CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
        return posted && shown
    }

    /** "Call not recorded" - the hang-up's save, or a collection that found
     *  out later. */
    private const val NOT_RECORDED_ID = 31

    /** Why an answered call kept nothing: the greeting would not play. */
    val GREETING_FAILED: String get() = words(R.string.calls_not_recorded_greeting_failed)

    /** Why a saved call kept nothing: no call audio in it. */
    val NO_AUDIO: String get() = words(R.string.calls_not_recorded_no_audio)

    /** The title of a part's failure, told at the call's end
     *  (CallMonitorService.saveCall; AfterSave.Collector.PART). */
    val PART_NOT_SAVED: String get() = words(R.string.calls_not_recorded_part_title)

    /** The recorder's files the failure up is about (postNotRecorded). */
    private const val KEY_NOT_RECORDED_FOR = "not_recorded_for"

    /** A failure about to be told is about [recfile] (AfterSave.react; a
     *  row that tells): [retried], one kept to try again, joins the files
     *  the alert up is about - a fresh list once the alert is gone, swiped
     *  or tapped; one never to be saved (no audio, a greeting that failed)
     *  empties it, as the alert now says what no save will mend. The list
     *  kept every file and never shrank but by a save: one empty call
     *  swiped away held every later alert up (review round 17). [upAlready]:
     *  posted a moment ago by the same call's reaction, which Android may
     *  not list yet - NMS enqueues a post on its own handler
     *  (enqueueNotificationInternal; read, not produced: review round 18). */
    @Synchronized
    fun notRecordedAbout(context: Context, recfile: String, retried: Boolean, upAlready: Boolean = false) {
        val prefs = com.jemcik.jemrec.Prefs.of(context)
        val up = upAlready || runCatching {
            context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == NOT_RECORDED_ID }
        }.getOrDefault(false)
        val now = if (up) prefs.getStringSet(KEY_NOT_RECORDED_FOR, emptySet()).orEmpty() else emptySet()
        prefs.edit { putStringSet(KEY_NOT_RECORDED_FOR, if (retried) now + recfile else emptySet()) }
    }

    /** [recfile] saved after all: once every file the failure up is about
     *  is, it goes - a later collection saved it, and "Call not recorded"
     *  stayed up (review round 15); one file of several saved left the
     *  others' alert up (round 16). */
    @Synchronized
    fun savedAfterAll(context: Context, recfile: String) {
        val prefs = com.jemcik.jemrec.Prefs.of(context)
        val now = prefs.getStringSet(KEY_NOT_RECORDED_FOR, emptySet()).orEmpty()
        if (recfile !in now) return
        val left = now - recfile
        prefs.edit { if (left.isEmpty()) remove(KEY_NOT_RECORDED_FOR) else putStringSet(KEY_NOT_RECORDED_FOR, left) }
        if (left.isEmpty()) cancelProblem(context, NOT_RECORDED_ID)
    }

    /** [recfile] will never be saved: given up after a week of failing
     *  (RecordingSaver.failedAgain, review round 18), or dropped - empty,
     *  left out, never answered, hung up during the greeting (AfterSave.react,
     *  round 19). No save would take it out of the files the alert is about,
     *  which then stayed up after the one it shows was saved. It leaves them;
     *  the alert stays - still true of it. */
    @Synchronized
    fun neverSaved(context: Context, recfile: String) {
        val prefs = com.jemcik.jemrec.Prefs.of(context)
        val now = prefs.getStringSet(KEY_NOT_RECORDED_FOR, emptySet()).orEmpty()
        if (recfile in now) prefs.edit { putStringSet(KEY_NOT_RECORDED_FOR, now - recfile) }
    }

    /** "Call not recorded", with [reason]: from the call service at a hang-up,
     *  or from a collection that found out later (RecordingSaver.reconcile);
     *  [title] another, a part's (PART_NOT_SAVED). */
    fun postNotRecorded(context: Context, reason: String, title: String = words(R.string.calls_not_recorded_title)) {
        runCatching {
            // A collection can get here before the call service ever ran:
            // problem makes sure the channel exists.
            val tap = PendingIntent.getActivity(
                context, 0, DeepLink.home(context),
                PendingIntent.FLAG_IMMUTABLE,
            )
            notifyProblem(context, NOT_RECORDED_ID, problem(context, title, reason, tap).build(), "monitor")
        }.onFailure { Log.w(TAG, "monitor: could not report the failure", it) }
    }

    /** Takes down the [problem] notification posted as [id]; never throws. */
    internal fun cancelProblem(context: Context, id: Int) {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(id) }
    }

    /**
     * The recording rides in the intent's identifier as well as its extras.
     * Android tells PendingIntents apart by the intent without its extras, so
     * with the name only in those, every notification's Play was one and the
     * same - updated to the newest call's - and with two messages up, the
     * older one's Delete deleted the newer one.
     */
    private fun open(context: Context, kind: DeepLink.Kind, name: String?, request: Int, place: String? = null): PendingIntent =
        PendingIntent.getActivity(
            context,
            REQUEST_BASE + request,
            DeepLink.intent(context, kind, name, place).setIdentifier(name),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    /** [call]'s recording opened: Play or Share, with the place it was
     *  saved in - its first part's, which is what Play opens. A
     *  PendingIntent's extras are not for a listener to read. */
    private fun open(context: Context, kind: DeepLink.Kind, call: Call, request: Int): PendingIntent =
        open(context, kind, call.name, request, PlacesAnswered.placeOf(call.uri, call.filePath))

    private fun receiver(context: Context, action: String, call: Call, extras: Intent.() -> Unit = {}): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_BASE + action.hashCode(),
            call.into(Intent(context, AfterCallReceiver::class.java).setAction(action).setIdentifier(call.name)).apply(extras),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private const val REQUEST_BASE = 3300

    /** Synchronized: the app's start and the recorder's service both make
     *  them, and one deleting the old Messages channel between the other's
     *  look and its rename would bring it back (1.16's review). */
    @Synchronized
    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteChannelWhenSafe(LEGACY_CHANNEL_ID)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, words(R.string.calls_channel_after), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = words(R.string.calls_channel_after_text)
                // Seen, not heard: the status-bar icon is the point, a chime
                // after every call is not.
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        val old = runCatching { manager.getNotificationChannel(OLD_MESSAGE_CHANNEL_ID) }.getOrNull()
        messageChannelToMake(runCatching { manager.getNotificationChannel(MESSAGE_CHANNEL_ID) }.getOrNull(), old)
            ?.let { manager.createNotificationChannel(it) }
        if (old != null) retireOldMessages(manager, old)
        manager.createNotificationChannel(
            NotificationChannel(MISSED_CHANNEL_ID, words(R.string.calls_channel_missed), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = words(R.string.calls_channel_missed_text)
                enableLights(true)
            },
        )
        // The same channel CallMonitorService creates for "Call not recorded":
        // one place in Android's settings for everything that went wrong.
        manager.createNotificationChannel(
            NotificationChannel(PROBLEM_CHANNEL_ID, words(R.string.calls_channel_problems), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = words(R.string.calls_channel_problems_text)
            },
        )
    }

    /**
     * The Messages channel to make: none while [existing] is there. Made
     * again, its importance would be the default's, and Android lowers an
     * app's channel to what it asks while the user has changed nothing on it
     * (AOSP PreferencesHelper.createNotificationChannel: userLockedFields 0)
     * - one taken over from the old channel as urgent, back to default.
     * Tested here, as well as through ensureChannels.
     */
    internal fun messageChannelToMake(existing: NotificationChannel?, old: NotificationChannel?): NotificationChannel? =
        if (existing != null) null else messageChannel(old)

    /** The Messages channel, with the light on - and, from [old], what the
     *  user chose for it: how it alerts, its sound, vibration and badge.
     *  Not its lock screen or Do Not Disturb override: only the system sets
     *  those (NotificationChannel.setLockscreenVisibility, setBypassDnd),
     *  and a new channel starts from Android's. Only a channel not made yet
     *  takes any of it. */
    private fun messageChannel(old: NotificationChannel?): NotificationChannel =
        NotificationChannel(MESSAGE_CHANNEL_ID, words(R.string.calls_channel_messages), old?.importance ?: NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = words(R.string.calls_channel_messages_text)
            enableLights(true)
            if (old != null) {
                setSound(old.sound, old.audioAttributes)
                enableVibration(old.shouldVibrate())
                old.vibrationPattern?.let { vibrationPattern = it }
                setShowBadge(old.canShowBadge())
            }
        }

    /**
     * The old Messages channel, deleted at a quiet moment: no message left on
     * it, up or snoozed, and nothing else of JemRec's that could be snoozed
     * (deleteChannelWhenSafe), as deleting a channel cancels its
     * notifications and every snoozed one of the app's (AOSP
     * NotificationManagerService.deleteNotificationChannel ->
     * cancelAllNotificationsInt). Its messages are not moved over to the new
     * one: posted again there, each would alert a second time - an update
     * alerts again, and the delete, which does not wait the 200 ms a post
     * waits where a notification assistant runs and cancels by channel, can
     * take the old one down first, so that the new post is a new
     * notification (DELAY_FOR_ASSISTANT_TIME, cancelAllNotificationsByListLocked;
     * read 2026-12-06, 1.16's reviews). Until then it stands beside the new
     * one in Android's settings, named apart (review round 2: two named
     * "Messages").
     */
    private fun retireOldMessages(manager: NotificationManager, old: NotificationChannel) {
        manager.deleteChannelWhenSafe(OLD_MESSAGE_CHANNEL_ID)
        if (runCatching { manager.getNotificationChannel(OLD_MESSAGE_CHANNEL_ID) }.getOrNull() == null) return
        // Its own importance: asked lower, Android would lower it.
        if (old.name != OLD_MESSAGE_NAME) {
            runCatching {
                manager.createNotificationChannel(
                    NotificationChannel(OLD_MESSAGE_CHANNEL_ID, OLD_MESSAGE_NAME, old.importance).apply {
                        description = words(R.string.calls_channel_messages_old_text)
                    },
                )
            }
        }
    }

    /** What the old Messages channel is called while it waits. */
    internal val OLD_MESSAGE_NAME: String get() = words(R.string.calls_channel_messages_old)
}
