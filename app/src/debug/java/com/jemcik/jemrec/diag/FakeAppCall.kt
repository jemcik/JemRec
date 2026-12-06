package com.jemcik.jemrec.diag

import android.content.ComponentName
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.Bundle
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager

/**
 * A stand-in for Google Meet's calls, for tools/emulator_checks.py: a call of
 * this debug build's own, put through Telecom on a self-managed account, as
 * Meet's are (the Honor, 2026-10-26: `dumpsys telecom` lists Meet's account as
 * SelfManaged, and the call state rang and went off-hook for its calls). The
 * check sees the recorder leave it alone, then rings a phone call in over it
 * and has that recorded as a phone call of its own. It asks to be in the call
 * log, as Meet's calls are, so the app's call-log readers meet one too: the
 * Android 12 and 13 emulators log it, the Android 17 one does not (2026-10-26),
 * and the check writes the row there itself. While up it plays voice-call
 * audio, silence, as Meet plays the other side: placed over a phone call
 * being recorded, the recorder must see an app's call in front and keep the
 * phone call off the mixer (app_call_in_front). NOT in a release build.
 *
 * It can also ring as an incoming call, as a WhatsApp or Meet call ringing
 * over a phone call does. Asked to, it refuses its incoming
 * call instead, as an app does that cannot take one: Telecom then fails it
 * (onFailedIncomingCall), which never takes it out of the calls being set up
 * (mSelfManagedCallsBeingSetup) - only removeCall does (CallsManager,
 * android15- and android17-release, read 2026-12-01). From then on Telecom says this app is in a call of
 * its own (isInSelfManagedCall) with nothing in its list, until a restart:
 * the state issue #159's Samsung was most likely in. A connection held back
 * past Telecom's 5 s did the same on the Android 17 AVD, whose watchdog
 * fails it; Android 15's only notes the timeout and waits (2026-12-01).
 *
 *   --es op appcall --es do start
 *   --es op appcall --es do ring [--ez fail true]
 *   --es op appcall --es do end
 *   --es op appcall --es do hide [--ez on false]   (its account kept from call trackers, or not)
 */
object FakeAppCall {

    private const val ACCOUNT = "jemrec-stand-in-app-call"

    @Volatile internal var connection: Connection? = null

    /** The call's audio, while it is up. */
    private var sound: AudioTrack? = null

    /** Silence, looped, as voice-call audio. A sound that will not play is
     *  said, never thrown: Telecom calls this on the app's main thread,
     *  where a throw would end the app and the call with it. */
    @Synchronized
    internal fun soundOn() {
        if (sound != null) return
        runCatching { newSound() }
            .onSuccess { sound = it }
            .onFailure { android.util.Log.w("JemRec", "appcall: no sound: $it") }
    }

    private fun newSound(): AudioTrack {
        val frames = 1600
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(16000)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(frames * 2)
            .build()
            .apply {
                write(ShortArray(frames), 0, frames)
                setLoopPoints(0, frames, -1)
                play()
            }
    }

    @Synchronized
    internal fun soundOff() {
        sound?.run {
            val _ = runCatching { stop() }
            release()
        }
        sound = null
    }

    /** A call was asked of Telecom and has not ended: set before Telecom
     *  creates the connection, so a second start in between is turned away
     *  rather than placing a call end() would never reach. */
    @Volatile internal var placed = false

    /** Whether the next incoming call is refused (ring). */
    @Volatile internal var failNext = false

    /** Whether the account keeps its calls from in-call services, as an app
     *  may (PhoneAccount.EXTRA_ADD_SELF_MANAGED_CALLS_TO_INCALLSERVICE
     *  false): the recorder then reads Telecom's list for it, the call
     *  tracker's picture missing its calls (Platform.hiddenFromTrackers). */
    @Volatile internal var hidden = false

    private fun handle(context: Context) =
        PhoneAccountHandle(ComponentName(context, FakeAppCallService::class.java), ACCOUNT)

    /** The self-managed account, registered (again: Telecom keeps it).
     *  Self-managed, and logged, though Android deprecated both (37 and
     *  36.1) for its transactional calls: Meet's account is self-managed
     *  (the class's note), and a stand-in on the newer API would test
     *  another kind of call than the one it stands in for. */
    @Suppress("DEPRECATION")
    private fun register(context: Context): Pair<TelecomManager, PhoneAccountHandle> {
        val telecom = context.getSystemService(TelecomManager::class.java)
        val handle = handle(context)
        telecom.registerPhoneAccount(
            PhoneAccount.builder(handle, "JemRec stand-in call")
                .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                .setExtras(
                    Bundle().apply {
                        putBoolean(PhoneAccount.EXTRA_LOG_SELF_MANAGED_CALLS, true)
                        putBoolean(PhoneAccount.EXTRA_ADD_SELF_MANAGED_CALLS_TO_INCALLSERVICE, !hidden)
                    },
                )
                .build(),
        )
        return telecom to handle
    }

    /** An incoming call that rings until ended - or, [fail],
     *  is refused as Telecom asks for its connection. */
    fun ring(context: Context, fail: Boolean): String {
        if (placed) return "already up"
        val (telecom, handle) = register(context)
        failNext = fail
        placed = !fail
        try {
            telecom.addNewIncomingCall(handle, Bundle())
        } catch (e: SecurityException) {
            placed = false
            failNext = false
            return "refused: $e"
        }
        return if (fail) "an incoming call through Telecom, self-managed, refused by the app" else
            "ringing through Telecom, self-managed"
    }

    /** The account registered again, kept from in-call services or not. */
    fun hide(context: Context, on: Boolean): String {
        hidden = on
        register(context)
        return if (on) "account hidden from call trackers" else "account shown to call trackers"
    }

    fun start(context: Context): String {
        if (placed) return "already up"
        val (telecom, handle) = register(context)
        placed = true
        // MANAGE_OWN_CALLS is a normal permission, granted at install; a
        // refusal all the same is said, not thrown.
        try {
            telecom.placeCall(
                Uri.fromParts(PhoneAccount.SCHEME_TEL, "5550100", null),
                Bundle().apply { putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle) },
            )
        } catch (e: SecurityException) {
            placed = false
            return "refused: $e"
        }
        return "placed through Telecom, self-managed"
    }

    fun end(): String {
        // None created: Telecom dropped the request, or has yet to answer it.
        // Either way the next start must not be turned away for it.
        val call = connection ?: run {
            placed = false
            return "no call up"
        }
        call.onDisconnect()
        return "ended"
    }
}

/** Telecom's way into the stand-in call. Debug manifest only. */
class FakeAppCallService : ConnectionService() {

    override fun onCreateOutgoingConnection(account: PhoneAccountHandle?, request: ConnectionRequest?): Connection {
        val call = newCall(request)
        call.setActive()
        FakeAppCall.soundOn()
        return call
    }

    override fun onCreateIncomingConnection(account: PhoneAccountHandle?, request: ConnectionRequest?): Connection {
        if (FakeAppCall.failNext) {
            FakeAppCall.failNext = false
            // As an app that cannot take the call: Telecom fails it.
            return Connection.createFailedConnection(DisconnectCause(DisconnectCause.ERROR))
        }
        val call = newCall(request)
        // Rings until ended.
        call.setRinging()
        return call
    }

    private fun newCall(request: ConnectionRequest?): Connection {
        val call = object : Connection() {
            // A phone call answered over it holds it, as Telecom holds Meet's.
            override fun onHold() = setOnHold()

            override fun onUnhold() = setActive()

            override fun onAnswer() {
                setActive()
                FakeAppCall.soundOn()
            }

            override fun onReject() = onDisconnect()

            override fun onDisconnect() {
                FakeAppCall.soundOff()
                setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
                destroy()
                FakeAppCall.connection = null
                FakeAppCall.placed = false
            }

            override fun onAbort() = onDisconnect()
        }
        call.connectionProperties = Connection.PROPERTY_SELF_MANAGED
        call.connectionCapabilities = Connection.CAPABILITY_HOLD or Connection.CAPABILITY_SUPPORT_HOLD
        // Telecom then puts the phone in MODE_IN_COMMUNICATION, as for Meet.
        call.setAudioModeIsVoip(true)
        call.setAddress(request?.address, TelecomManager.PRESENTATION_ALLOWED)
        FakeAppCall.connection = call
        return call
    }

    override fun onCreateOutgoingConnectionFailed(account: PhoneAccountHandle?, request: ConnectionRequest?) {
        FakeAppCall.placed = false
    }

    override fun onCreateIncomingConnectionFailed(account: PhoneAccountHandle?, request: ConnectionRequest?) {
        FakeAppCall.placed = false
    }
}
