package com.jemcik.jemrec

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

/**
 * A notification's way into a particular place in the app: share a
 * recording, run the self-test, pair again, allow this Wi-Fi, the phone
 * maker's background settings, choose the folder again, turn JemRec on - its
 * buttons; play
 * this recording - the after-call notification's tap, and its button; and,
 * for a problem's tap, home, the Calls tab or Settings, where the problem is
 * shown. Home is the plain tap too - the tile's, the recording's, the
 * player's.
 *
 * GUARDED, BECAUSE THE DOOR IS OPEN
 *
 * These arrive at MainActivity, and MainActivity is exported - it is the
 * launcher's entry point - so any installed app can start it with any extras
 * it likes. Nothing here is as dangerous as recording a call was (see
 * GHSA-hf4v-7hwh-hx7w), but "open the share sheet on this person's call" or
 * "forget the pairing" are not things another app should be able to make
 * JemRec do; nor is turning JemRec on. So every link carries a per-install
 * secret that only this app's own PendingIntents hold, and a link without it
 * is ignored.
 *
 * Handed to the screen through a flow rather than read from the intent in
 * Compose: the activity sees the intent, the ViewModel acts on it, and a link
 * is consumed once - not again on rotation.
 */
object DeepLink {

    enum class Kind { PLAY, SHARE, SELF_TEST, PAIR_AGAIN, ALLOW_WIFI, BACKGROUND_SETTINGS, BATTERY_SETTINGS, HOME, CALLS, SETTINGS, CHOOSE_FOLDER, USB_DEFAULT_NONE, TRASH, TURN_ON }

    /** [place], for PLAY and SHARE: where the recording was saved
     *  (PlacesAnswered.placeOf), so a list that place did not answer is
     *  told from one it is gone from; null in a link from before 1.19.1. */
    data class Link(val kind: Kind, val name: String?, val place: String? = null)

    const val ACTION = "com.jemcik.jemrec.OPEN"
    private const val EXTRA_KIND = "link"
    private const val EXTRA_NAME = "name"
    private const val EXTRA_PLACE = "place"
    private const val EXTRA_TOKEN = "link_token"
    private const val KEY_TOKEN = "link_token"
    private val random = SecureRandom()

    private val _pending = MutableStateFlow<Link?>(null)
    val pending: StateFlow<Link?> = _pending.asStateFlow()

    fun intent(context: Context, kind: Kind, name: String? = null, place: String? = null): Intent =
        // Into the activity that is already up, if there is one, rather than
        // a second copy stacked on it.
        MainActivity.open(context)
            .setAction(ACTION)
            .putExtra(EXTRA_KIND, kind.name)
            .putExtra(EXTRA_NAME, name)
            .putExtra(EXTRA_PLACE, place)
            .putExtra(EXTRA_TOKEN, token(context))

    /**
     * A plain tap - a notification without a button, the tile, the media
     * notification: the recordings list, nothing narrowing it and nothing
     * selected; until 0.30 each of these opened a window of its own on that
     * list. Its own identity, so its PendingIntent is never one of another
     * link's.
     */
    fun home(context: Context): Intent = intent(context, Kind.HOME).setIdentifier("home")

    /** A link to somewhere of its own - play this call (the after-call
     *  notification's tap and button), the self-test, Recently deleted (the
     *  tap on the notice an after-call Delete leaves) - which never opened a
     *  new window (DeepLink's flags): the
     *  activity does not do what an opening does for it. The taps that open
     *  JemRec where a problem is shown are openings: home's until 1.2, they
     *  went on arming the keep-alive and looking for a background stop
     *  (review round 10). So is Choose again, a button that opens home under
     *  the folder picker, as a cold start for it always did, and Set to No
     *  data transfer, which opens home with its card as it sets it; and Turn
     *  on, whose answer is home's header. */
    fun leadsElsewhere(intent: Intent?): Boolean =
        intent?.action == ACTION &&
            runCatching { Kind.valueOf(intent.getStringExtra(EXTRA_KIND) ?: "") }.getOrNull() !in OPENINGS

    private val OPENINGS = setOf(Kind.HOME, Kind.CALLS, Kind.SETTINGS, Kind.CHOOSE_FOLDER, Kind.USB_DEFAULT_NONE, Kind.TURN_ON)

    /**
     * Called by the activity with every intent it is started or re-entered with.
     *
     * Not one Android starts again from Recents: there it is the task's first
     * intent, not a tap. From Android 14 Back ends a window that the launcher
     * did not open, and its empty task stays in Recents with the link and its
     * secret - so a JemRec turned on from "JemRec is still off", left with
     * Back and turned off again for the bank, came on by itself as it was
     * opened from Recents (the Android 16 emulator, 2026-12-20); Play played
     * its call again, and Pair again would have forgotten the pairing.
     */
    fun offer(context: Context, intent: Intent?) {
        if (intent?.action != ACTION) return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val presented = intent.getStringExtra(EXTRA_TOKEN)
        if (presented.isNullOrEmpty() || presented != token(context)) return
        val kind = runCatching { Kind.valueOf(intent.getStringExtra(EXTRA_KIND) ?: "") }.getOrNull() ?: return
        _pending.value = Link(kind, intent.getStringExtra(EXTRA_NAME), intent.getStringExtra(EXTRA_PLACE))
    }

    /** The screen has acted on it. */
    fun consumed() {
        _pending.value = null
    }

    @Synchronized
    private fun token(context: Context): String {
        val prefs = Prefs.of(context)
        prefs.getString(KEY_TOKEN, null)?.let { return it }
        val fresh = hex(ByteArray(16).also { random.nextBytes(it) })
        prefs.edit { putString(KEY_TOKEN, fresh) }
        return fresh
    }
}
