package com.jemcik.jemrec

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.StringRes
import com.jemcik.jemrec.calls.AfterCall
import com.jemcik.jemrec.calls.RecordPrompt
import com.jemcik.jemrec.capture.CallMonitorService
import com.jemcik.jemrec.capture.PlaybackService
import com.jemcik.jemrec.setup.PairingNotification
import com.jemcik.jemrec.system.BatteryHealth
import com.jemcik.jemrec.system.UsbDefault
import com.jemcik.jemrec.text.Words
import com.jemcik.jemrec.text.words
import java.util.concurrent.atomic.AtomicReference

/**
 * JemRec's language changed - the phone's, or on Android 13 and later JemRec's
 * own on Android's page for it: what JemRec said before and still stands is
 * said again in the new one.
 *
 * - The names of its notification channels, which Android keeps as they were
 *   given: the notifications guide has an app give them again at
 *   ACTION_LOCALE_CHANGED
 *   (developer.android.com/develop/ui/views/notifications/channels).
 * - Battery Restricted's notification and the Default USB configuration's, if
 *   up, quietly in place.
 * - The one up during a call, by its service (CallMonitorService).
 *
 * Others in the shade keep their language until they go, as they tell of
 * something past. Screens are drawn anew by Android and read their texts
 * again (Reading); what they cannot read again is put away
 * (MainViewModel.screenShown). Everything else reads its text as it says it
 * (Words).
 *
 * Told in two ways. The process running, by its configuration
 * ([configured]), which changes before anything is called, so the text is
 * the new one. Not running, by the broadcast ([LanguageReceiver]), which
 * starts it. Android sends that one to the app for both changes: the phone's
 * to everyone, the app's own to it alone (AOSP
 * LocaleManagerService.notifyAppWhoseLocaleChanged, Android 16).
 */
object LanguageChange {
    /** The language what stands was last said in. */
    private val said = AtomicReference<String?>()

    /** From the process's start: what it says from here on is in this one. */
    fun started() = said.set(Words.language)

    /** The process's configuration changed - turned, dark, or its language:
     *  one text read to tell, on the main thread, and the rest off it. */
    fun configured(context: Context) {
        Words.phoneChanged()
        val now = Words.language
        if (said.getAndSet(now) == now) return
        Log.i(TAG, "language: $now")
        Thread({ follow(context) }, "jemrec-language").start()
    }

    /** Said again in the language JemRec is in. Off the main thread: binder
     *  calls. */
    fun follow(context: Context) {
        Words.phoneChanged()
        runCatching { renameChannels(context) }.onFailure { Log.w(TAG, "language: channels not renamed", it) }
        runCatching { BatteryHealth.refresh(context) }.onFailure { Log.w(TAG, "language: the battery notice not said again", it) }
        runCatching { UsbDefault.refresh(context) }.onFailure { Log.w(TAG, "language: the USB notice not said again", it) }
    }

    /** Every channel JemRec makes, by its name and what it is for. */
    private class Named(val id: String, @param:StringRes val name: Int, @param:StringRes val text: Int? = null)

    private val channels = listOf(
        Named(AfterCall.CHANNEL_ID, R.string.calls_channel_after, R.string.calls_channel_after_text),
        Named(AfterCall.MESSAGE_CHANNEL_ID, R.string.calls_channel_messages, R.string.calls_channel_messages_text),
        Named(AfterCall.OLD_MESSAGE_CHANNEL_ID, R.string.calls_channel_messages_old, R.string.calls_channel_messages_old_text),
        Named(AfterCall.MISSED_CHANNEL_ID, R.string.calls_channel_missed, R.string.calls_channel_missed_text),
        Named(AfterCall.PROBLEM_CHANNEL_ID, R.string.calls_channel_problems, R.string.calls_channel_problems_text),
        Named(RecordPrompt.CHANNEL_ID, R.string.calls_channel_ask, R.string.calls_channel_ask_text),
        Named(CallMonitorService.CHANNEL_ID, R.string.calls_channel_now),
        Named(PairingNotification.CHANNEL_ID, R.string.setup_pairing_channel),
        Named(PlaybackService.CHANNEL_ID, R.string.playback_channel),
    )

    /**
     * Each channel there is, by its name in this language. Made again with
     * the importance it has: asked lower, Android would lower it while the
     * user has changed nothing on it (AOSP
     * PreferencesHelper.createNotificationChannel), and that is all making
     * one again can change besides its words.
     *
     * Under AfterCall's lock: its ensureChannels, on the start thread of a
     * process the change started, may delete the old Messages channel between
     * the look here and the rename, which would bring it back.
     */
    fun renameChannels(context: Context) = synchronized(AfterCall) {
        val manager = context.getSystemService(NotificationManager::class.java)
        for (named in channels) {
            val there = manager.getNotificationChannel(named.id) ?: continue
            val name = words(named.name)
            val text = named.text?.let { words(it) }
            if (there.name?.toString() == name && there.description == text) continue
            manager.createNotificationChannel(NotificationChannel(named.id, name, there.importance).apply { description = text })
        }
    }

    private const val TAG = "JemRec"
}

/** Android's ACTION_LOCALE_CHANGED, for a language changed while JemRec was
 *  not running ([LanguageChange]). One of the implicit broadcasts an app may
 *  still declare: "Only sent when the locale changes, which is not frequent"
 *  (developer.android.com/develop/background-work/background-tasks/broadcasts/broadcast-exceptions). */
class LanguageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_LOCALE_CHANGED) return
        val app = context.applicationContext
        val pending = goAsync()
        Thread({
            try {
                LanguageChange.follow(app)
            } finally {
                pending.finish()
            }
        }, "jemrec-language").start()
    }
}
