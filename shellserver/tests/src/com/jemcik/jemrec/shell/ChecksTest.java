package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Test;

public class ChecksTest {

    /** SHA-256's own test values (FIPS 180-2: "abc", and nothing at all),
     *  their first eight digits; a file not there has none. The app's
     *  FormatsTest holds its sumOf to the same. */
    @Test
    public void aFilesSumIsTheStartOfItsSha256() throws IOException {
        File file = File.createTempFile("sum", null);
        try {
            assertEquals("e3b0c442", Checks.sumOf(file));
            Files.write(file.toPath(), "abc".getBytes(StandardCharsets.US_ASCII));
            assertEquals("ba7816bf", Checks.sumOf(file));
        } finally {
            assertTrue(file.delete());
        }
        assertNull(Checks.sumOf(file));
    }

    @Test
    public void aPhoneCallPlayedThroughTheMixerIsRecordedAsAMessengerCall() {
        // Wi-Fi Calling on a Galaxy S23: the call in communication mode.
        assertTrue(Checks.phoneCallInMixer(Checks.MODE_IN_COMMUNICATION, 36));
        // Every other phone call measured: the modem's voice path, as always.
        assertFalse(Checks.phoneCallInMixer(Checks.MODE_IN_CALL, 36));
        // Before Android 14 the shell may not copy a call's audio.
        assertFalse(Checks.phoneCallInMixer(Checks.MODE_IN_COMMUNICATION, 33));
        assertTrue(Checks.phoneCallInMixer(Checks.MODE_IN_COMMUNICATION, Checks.SDK_VOICE_COPY));
        // A mode that does not say a call is up decides nothing.
        assertFalse(Checks.phoneCallInMixer(0, 36));
        assertFalse(Checks.phoneCallInMixer(1, 36));
    }

    @Test
    public void aModeChangeDuringTheCallMovesItBetweenTheTwoCaptures() {
        int inCall = Checks.MODE_IN_CALL;
        int comms = Checks.MODE_IN_COMMUNICATION;
        // A call whose mode turned "communication" after the off-hook goes to
        // the mixer (issue #37's Galaxy M34, one of the ways it can happen).
        assertTrue(Checks.mixerAfterModeChange(false, false, comms, 36, true, false));
        // Telecom could not be asked: the mode is taken at its word.
        assertTrue(Checks.mixerAfterModeChange(false, false, comms, 36, null, false));
        // Handed back to the modem: the call capture again - a call that
        // began on the mixer too, which 0.23 left there with nothing in it.
        assertFalse(Checks.mixerAfterModeChange(true, false, inCall, 36, true, false));
        assertFalse(Checks.mixerAfterModeChange(true, true, inCall, 36, true, false));
        assertFalse(Checks.mixerAfterModeChange(false, false, inCall, 36, true, false));
        // Before Android 14 the shell may not copy a call's audio.
        assertFalse(Checks.mixerAfterModeChange(false, false, comms, 33, true, false));
    }

    @Test
    public void whereAnAppsCallCannotBeToldTheCallStaysWhereItIs() {
        int inCall = Checks.MODE_IN_CALL;
        int comms = Checks.MODE_IN_COMMUNICATION;
        // On the mixer by a change mid-call, a look that cannot tell keeps it
        // there, to look again a second later: one failed read of Telecom's
        // list sent a Samsung Wi-Fi call to the silent call capture for the
        // rest of it (review round 1 of 1.13.4).
        assertTrue(Checks.mixerAfterModeChange(true, false, comms, 36, true, null));
        assertTrue(Checks.mixerAfterModeChange(true, false, comms, 36, null, null));
        // Off the mixer it stays off, as 0.23 recorded the call.
        assertFalse(Checks.mixerAfterModeChange(false, false, comms, 36, true, null));
        // The modem's voice path still takes it off, whatever is told.
        assertFalse(Checks.mixerAfterModeChange(true, false, inCall, 36, true, null));
        // And a call that began on the mixer stays there.
        assertTrue(Checks.mixerAfterModeChange(true, true, comms, 36, true, null));
        // No phone call left in Telecom - ending into an app's call - takes
        // it off whatever is told, as 1.13.3 did (review round 2).
        assertFalse(Checks.mixerAfterModeChange(true, false, comms, 36, false, null));
    }

    @Test
    public void aCallKeptOffTheMixerForWantOfAnAnswerIsLookedAtAgain() {
        int inCall = Checks.MODE_IN_CALL;
        int comms = Checks.MODE_IN_COMMUNICATION;
        // Off the mixer, communication, nothing told: asked again.
        assertTrue(Checks.lookAgainUntold(null, true, false, false, comms, 36));
        // Told, either way: the decision stands.
        assertFalse(Checks.lookAgainUntold(true, true, false, false, comms, 36));
        assertFalse(Checks.lookAgainUntold(false, true, false, false, comms, 36));
        // On the mixer it is looked at again anyway (CallPath.recheck);
        // begun there, never asked; in call, or before 14, no mixer to want.
        assertFalse(Checks.lookAgainUntold(null, true, true, false, comms, 36));
        assertFalse(Checks.lookAgainUntold(null, true, false, true, comms, 36));
        assertFalse(Checks.lookAgainUntold(null, true, false, false, inCall, 36));
        assertFalse(Checks.lookAgainUntold(null, true, false, false, comms, 33));
        // No phone call left in Telecom: nothing to look again for.
        assertFalse(Checks.lookAgainUntold(null, false, false, false, comms, 36));
        // Telecom not asked about its phone call: looked again as told.
        assertTrue(Checks.lookAgainUntold(null, null, false, false, comms, 36));
    }

    @Test
    public void anotherAppsCallInFrontIsNeverRecordedThroughThePhoneCall() {
        int comms = Checks.MODE_IN_COMMUNICATION;
        // A phone call on hold behind Google Meet's: Telecom gives Meet's call
        // "communication" too, and the mixer would record it.
        assertFalse(Checks.mixerAfterModeChange(false, false, comms, 36, true, true));
        // Asked again while on the mixer: back to the call capture.
        assertFalse(Checks.mixerAfterModeChange(true, false, comms, 36, true, true));
        // The phone call gone from Telecom, ending into an app's call.
        assertFalse(Checks.mixerAfterModeChange(false, false, comms, 36, false, false));
        assertFalse(Checks.mixerAfterModeChange(true, false, comms, 36, false, false));
    }

    @Test
    public void aCallThatBeganOnTheMixerStaysThereAs023KeptIt() {
        int comms = Checks.MODE_IN_COMMUNICATION;
        // The S23's Wi-Fi calls: whatever else is up, the mode still saying
        // "communication" keeps them on the mixer - after a flicker, and back
        // from a stretch on the modem.
        assertTrue(Checks.mixerAfterModeChange(true, true, comms, 36, true, true));
        assertTrue(Checks.mixerAfterModeChange(true, true, comms, 36, false, false));
        assertTrue(Checks.mixerAfterModeChange(false, true, comms, 36, true, true));
        assertTrue(Checks.mixerAfterModeChange(true, true, 1, 36, true, true));
    }

    @Test
    public void aModeThatSaysNoCallChangesNothing() {
        for (int mode : new int[] {0, 1, 4, 5, 6}) {
            assertTrue("mode " + mode, Checks.mixerAfterModeChange(true, false, mode, 36, true, false));
            assertFalse("mode " + mode, Checks.mixerAfterModeChange(false, false, mode, 36, true, false));
        }
    }

    @Test
    public void aCallIsOneAppPlayingCallAudioAndCapturing() {
        // Android 13 and later name the owners: the emulator check's
        // stand-in, as the shell, plays and captures.
        assertTrue(Checks.someoneInCall(new int[] {2000}, new int[] {2000}, new int[] {7}));
        // A player of call audio with no call (Samsung's Routines on the S23)
        // and someone else's capture are no call.
        assertFalse(Checks.someoneInCall(new int[] {10041}, new int[] {10150}, new int[] {1}));
        // Nothing playing call audio: no call, whatever captures.
        assertFalse(Checks.someoneInCall(new int[0], new int[] {-1}, new int[] {7}));
        assertFalse(Checks.someoneInCall(new int[] {10041}, new int[0], new int[0]));
    }

    @Test
    public void whereAndroid12HidesTheOwnersACallsKindOfAudioIsEnough() {
        // What the Android 12 AVD gave the shell during the stand-in call.
        assertTrue(Checks.someoneInCall(new int[] {-1}, new int[] {-1}, new int[] {7}));
        assertTrue(Checks.someoneInCall(new int[] {-1}, new int[] {-1}, new int[] {1}));
        // Only one side hidden: the same.
        assertTrue(Checks.someoneInCall(new int[] {10041}, new int[] {-1}, new int[] {7}));
        assertTrue(Checks.someoneInCall(new int[] {-1}, new int[] {10150}, new int[] {7}));
        // A hotword's listening is no call's capture.
        assertFalse(Checks.someoneInCall(new int[] {-1}, new int[] {-1}, new int[] {1999}));
    }

    @Test
    public void aReportSaysWhatKindOfCallItIsAbout() {
        assertEquals("a phone call, incoming", Checks.callInWords(true, null, null, false));
        assertEquals("a phone call, outgoing", Checks.callInWords(false, null, null, false));
        assertEquals("a phone call, incoming, answered by the answering machine",
                Checks.callInWords(true, null, null, true));
        assertEquals("a call in com.whatsapp", Checks.callInWords(false, "com.whatsapp", null, false));
        assertEquals("a call in com.google.android.apps.tachyon, incoming",
                Checks.callInWords(true, "com.google.android.apps.tachyon", true, false));
    }

    @Test
    public void theUidsOwnLineDecides() {
        // As Reads.joined joins it, and as the device prints it.
        assertTrue(Checks.uidAllowed("Uid mode: MANAGE_ONGOING_CALLS: allow | MANAGE_ONGOING_CALLS: allow; time=+1m"));
        assertTrue(Checks.uidAllowed("Uid mode: MANAGE_ONGOING_CALLS: allow\nMANAGE_ONGOING_CALLS: default"));
        // The package allowed, the uid not: not enough - measured on an Honor.
        assertFalse(Checks.uidAllowed("MANAGE_ONGOING_CALLS: allow; time=+24m15s663ms ago"));
        assertFalse(Checks.uidAllowed("Uid mode: MANAGE_ONGOING_CALLS: default | MANAGE_ONGOING_CALLS: allow"));
        assertFalse(Checks.uidAllowed("No operations."));
        assertFalse(Checks.uidAllowed(null));
    }

    @Test
    public void theShieldPutsUsbDebuggingBackOnlyOnAValueRead() {
        assertTrue(Checks.usbDebuggingToPutBack("0", false));
        assertTrue(Checks.usbDebuggingToPutBack("null", false));
        assertFalse(Checks.usbDebuggingToPutBack("1", false));
        // Unread (Reads): skipped, the next look 10 s on. Until 1.16.1 the
        // error came here as the value, and was written over at every look.
        assertFalse(Checks.usbDebuggingToPutBack(null, false));
        // The user switching debugging off: not undone.
        assertFalse(Checks.usbDebuggingToPutBack("0", true));
    }

    @Test
    public void trackingIsAllowedAgainOnlyOnAReadThatSaysWithdrawn() {
        assertTrue(Checks.trackingToAllowAgain(true, "Uid mode: MANAGE_ONGOING_CALLS: default"));
        assertTrue(Checks.trackingToAllowAgain(true, "No operations."));
        assertFalse(Checks.trackingToAllowAgain(true, "Uid mode: MANAGE_ONGOING_CALLS: allow"));
        // Unread: two writes would fail as the read did.
        assertFalse(Checks.trackingToAllowAgain(true, null));
        assertFalse(Checks.trackingToAllowAgain(false, "Uid mode: MANAGE_ONGOING_CALLS: default"));
    }

    @Test
    public void aDumpOfAServiceThatIsGoneTellsNothing() {
        // dumpsys exits 0 for a missing service, saying so on stderr, which
        // Shell.dump keeps in what it reads (the Android 12 and 17
        // emulators, 2026-12-07, the framework stopped): every parser reads
        // that as "cannot tell", never as an answer.
        assertNull(Checks.backgroundKillStamp("Can't find service: activity", () -> true));
        assertFalse(Checks.packageStopped("Can't find service: package"));
        assertNull(Checks.appCallInFront("Can't find service: telecom"));
        assertEquals(-1, Checks.callOnWifi("Can't find service: telecom"));
        assertEquals(-1, Checks.inCallMusic("Can't find service: media.audio_policy"));
        assertEquals(-1, Checks.trackOutput("Can't find service: media.audio_flinger", 4242));
    }

    @Test
    public void displayingOverOtherAppsIsThePackagesLineUnlessTheUidHasOne() {
        // As `cmd appops get <package> SYSTEM_ALERT_WINDOW` printed it on the
        // Android 12 and 16 emulators (2026-11-24), allowed and not.
        assertTrue(Checks.overlayAllowed("SYSTEM_ALERT_WINDOW: allow; rejectTime=+1s957ms ago"));
        assertTrue(Checks.overlayAllowed("SYSTEM_ALERT_WINDOW: allow; time=+2m1s305ms ago; rejectTime=+1s850ms ago; duration=+9s636ms"));
        assertTrue(Checks.overlayAllowed("SYSTEM_ALERT_WINDOW: allow"));
        assertFalse(Checks.overlayAllowed("SYSTEM_ALERT_WINDOW: default; rejectTime=+1s ago"));
        assertFalse(Checks.overlayAllowed("SYSTEM_ALERT_WINDOW: deny"));
        assertFalse(Checks.overlayAllowed("No operations. | Default mode: default"));
        assertFalse(Checks.overlayAllowed(""));
        // Another op's allow is not this one's, nor a word that starts with it.
        assertFalse(Checks.overlayAllowed("MANAGE_ONGOING_CALLS: allow"));
        assertFalse(Checks.overlayAllowed("SYSTEM_ALERT_WINDOW: allowed"));
        // A uid's own mode counts before the package's, whichever comes first.
        assertFalse(Checks.overlayAllowed("Uid mode: SYSTEM_ALERT_WINDOW: ignore | SYSTEM_ALERT_WINDOW: allow"));
        assertTrue(Checks.overlayAllowed("SYSTEM_ALERT_WINDOW: default\nUid mode: SYSTEM_ALERT_WINDOW: allow"));
        // A uid left at its default has no say.
        assertTrue(Checks.overlayAllowed("Uid mode: SYSTEM_ALERT_WINDOW: default | SYSTEM_ALERT_WINDOW: allow"));
    }

    @Test
    public void thePairingTimeoutIsRecordedOnlyWhenItIsOn() {
        // As `settings get global adb_allowed_connection_time` prints it:
        // "null" where nobody set it (the Honor, 2026-11-15), or a number.
        assertEquals("null", Checks.pairingTimeoutToRecord("null"));
        assertEquals("604800000", Checks.pairingTimeoutToRecord("604800000"));
        assertEquals("86400000", Checks.pairingTimeoutToRecord("86400000"));
        // Off already - an earlier keep of ours, whose record stands, or the
        // user's own - and unreadable or not a value: nothing recorded.
        assertNull(Checks.pairingTimeoutToRecord("0"));
        assertNull(Checks.pairingTimeoutToRecord(null));
        assertNull(Checks.pairingTimeoutToRecord(""));
        assertNull(Checks.pairingTimeoutToRecord("Exception occurred"));
    }

    @Test
    public void thePairingTimeoutIsPutBackOnlyWhileItIsStillOff() {
        assertEquals("null", Checks.pairingTimeoutToGiveBack("null", "0"));
        assertEquals("604800000", Checks.pairingTimeoutToGiveBack("604800000", "0"));
        // Changed since by someone else - theirs stands - or unread: nothing.
        assertNull(Checks.pairingTimeoutToGiveBack("null", "86400000"));
        assertNull(Checks.pairingTimeoutToGiveBack("null", "null"));
        assertNull(Checks.pairingTimeoutToGiveBack("604800000", null));
        // No record, an off recorded, or a record that is not a value.
        assertNull(Checks.pairingTimeoutToGiveBack(null, "0"));
        assertNull(Checks.pairingTimeoutToGiveBack("0", "0"));
        assertNull(Checks.pairingTimeoutToGiveBack("", "0"));
        assertNull(Checks.pairingTimeoutToGiveBack("60480000O", "0"));
    }

    @Test
    public void theAppsListenerIsAllowedWhenAndroidListsIt() {
        String jemrec = "com.jemcik.jemrec/com.jemcik.jemrec.capture.DebugNotificationCleaner";
        // As `settings get secure enabled_notification_listeners` printed it
        // on the Honor, 2026-11-12: full names, ':' between.
        assertTrue(Checks.listenerAllowed("com.google.android.as/com.google.android.as.Listener:" + jemrec, jemrec));
        assertTrue(Checks.listenerAllowed(jemrec, jemrec));
        assertTrue(Checks.listenerAllowed(jemrec + "\n", jemrec));
        // The short form names the same component.
        assertTrue(Checks.listenerAllowed("com.jemcik.jemrec/.capture.DebugNotificationCleaner", jemrec));
        // Another app's, another of the app's, a longer name, nothing, or
        // unreadable: not allowed.
        assertFalse(Checks.listenerAllowed("com.other/com.other.Listener", jemrec));
        assertFalse(Checks.listenerAllowed("com.jemcik.jemrec/com.jemcik.jemrec.capture.Other", jemrec));
        assertFalse(Checks.listenerAllowed(jemrec + "2", jemrec));
        assertFalse(Checks.listenerAllowed("com.jemcik.jemrec", jemrec));
        // Cut short after the package, or no package: no class to write out.
        assertFalse(Checks.listenerAllowed("com.jemcik.jemrec/", jemrec));
        assertFalse(Checks.listenerAllowed("/.capture.DebugNotificationCleaner", jemrec));
        assertFalse(Checks.listenerAllowed("", jemrec));
        assertFalse(Checks.listenerAllowed("null", jemrec));
        assertFalse(Checks.listenerAllowed(null, jemrec));
    }

    @Test
    public void aCableIsAnyPortModeButNone() {
        // Measured on the Honor: a computer, a wall charger, nothing.
        assertTrue(Checks.cableIn(1));
        assertTrue(Checks.cableIn(8));
        assertFalse(Checks.cableIn(0));
        // A port that could not be read is not a cable.
        assertFalse(Checks.cableIn(-1));
    }

    @Test
    public void anyPortWithACableInIsACableIn() {
        assertEquals(1, Checks.portsReading(0, 1));
        assertEquals(8, Checks.portsReading(8, -1));
        assertEquals(0, Checks.portsReading(0, 0));
        // A port that could not be read says nothing; none read, nothing known.
        assertEquals(0, Checks.portsReading(-1, 0));
        assertEquals(-1, Checks.portsReading(-1, -1));
        assertEquals(-1, Checks.portsReading());
    }

    @Test
    public void onlyAChangeOfCableWakesTheApp() {
        // The first reading is how things are.
        assertEquals(null, Checks.cableChange(null, true));
        assertEquals(null, Checks.cableChange(null, false));
        assertEquals(null, Checks.cableChange(true, true));
        assertEquals(null, Checks.cableChange(false, false));
        assertEquals("unplugged", Checks.cableChange(true, false));
        assertEquals("plugged in", Checks.cableChange(false, true));
    }

    @Test
    public void usbDebuggingIsTheAdbFunctionItself() {
        // The Honor plugged into a computer, then unplugged or on a charger.
        assertTrue(Checks.usbAdb("hisuite,mtp,mass_storage,adb"));
        assertFalse(Checks.usbAdb("hisuite,mtp,mass_storage"));
        assertTrue(Checks.usbAdb("adb"));
        assertTrue(Checks.usbAdb("mtp,adb"));
        // Honor's HiSuite bridge, and anything else with the letters in it.
        assertFalse(Checks.usbAdb("hisuite,hdb"));
        assertFalse(Checks.usbAdb("adbx"));
        assertFalse(Checks.usbAdb(""));
        assertFalse(Checks.usbAdb(null));
    }

    @Test
    public void onlyJemRecAndTheShellAreLetIn() {
        int app = 10083;
        assertTrue(Checks.callerAllowed(app, app));
        assertTrue(Checks.callerAllowed(Checks.SHELL_UID, app));
        assertTrue(Checks.callerAllowed(0, app));
        assertFalse(Checks.callerAllowed(10200, app));
        // Unknown either side: the handshake decides, as before.
        assertTrue(Checks.callerAllowed(-1, app));
        assertTrue(Checks.callerAllowed(10200, -1));
    }

    @Test
    public void aClientGoneMidSessionIsItsEndNotTheRecordersError() {
        // JemRec killed mid-transfer, or before it read its reply; or silent.
        assertTrue(Checks.clientGone(new java.net.SocketException("Connection reset")));
        assertTrue(Checks.clientGone(new java.net.SocketException("Broken pipe")));
        assertTrue(Checks.clientGone(new java.net.SocketTimeoutException("Read timed out")));
        // A request cut short arrives whole or not at all, so it is a fault;
        // and the recorder's own errors are its own.
        assertFalse(Checks.clientGone(new java.io.EOFException()));
        assertFalse(Checks.clientGone(new java.io.IOException("No space left on device")));
        assertFalse(Checks.clientGone(new IllegalStateException("no call")));
    }

    @Test
    public void aRefusedClientWhoseSocketIsClosedIsNotCalledRoot() {
        // Its owner there: the row's uid, whatever the state.
        assertEquals("uid 10305", Checks.peerOf("01", 10305));
        assertEquals("uid 10305", Checks.peerOf("05", 10305));
        assertEquals("uid 2000", Checks.peerOf("01", Checks.SHELL_UID));
        // Root with its socket open is root; so is the other side's close.
        assertEquals("uid 0", Checks.peerOf("01", 0));
        assertEquals("uid 0", Checks.peerOf("08", 0));
        // Closed by its owner: Linux says 0, and no owner is left.
        for (String closing : new String[]{"04", "05", "06", "07", "09", "0B", "0b"}) {
            assertEquals(closing, "a client already gone (its socket closed)", Checks.peerOf(closing, 0));
        }
        // No row: unknown, as before.
        assertEquals("uid -1", Checks.peerOf(null, -1));
    }

    /** Cut from the Honor's dump (Snapdragon SM8850, Android 17). */
    private static final String HONOR_POLICY = String.join("\n",
            " Available output devices (3):",
            "  1. Port ID: 1; \"earpiece\"; {AUDIO_DEVICE_OUT_EARPIECE, @:}",
            "  3. Port ID: 3; \"telephony_tx\"; {AUDIO_DEVICE_OUT_TELEPHONY_TX, @:}",
            " Available input devices (6):",
            "  2. Port ID: 5; \"telephony_rx\"; {AUDIO_DEVICE_IN_TELEPHONY_RX, @:}",
            "      9. \"in_call_music\"; 0x10000 (AUDIO_OUTPUT_FLAG_INCALL_MUSIC)",
            "       - Supported devices (1):",
            "        1. Port ID: 3; \"telephony_tx\"; {AUDIO_DEVICE_OUT_TELEPHONY_TX, @:}");

    /** Cut from the Android 17 emulator's: the devices, no in-call music output. */
    private static final String EMULATOR_POLICY = String.join("\n",
            " Available output devices (2):",
            "  1. Port ID: 2; \"Speaker\"; {AUDIO_DEVICE_OUT_SPEAKER, @:}",
            "  2. Port ID: 5; \"Telephony Tx\"; {AUDIO_DEVICE_OUT_TELEPHONY_TX, @:}",
            " Available input devices (4):",
            "      2. \"telephony_tx\"; 0x0000 (AUDIO_OUTPUT_FLAG_NONE)");

    @Test
    public void inCallMusicNeedsTheOutputAndTheDevice() {
        assertEquals(1, Checks.inCallMusic(HONOR_POLICY));
        assertEquals(0, Checks.inCallMusic(EMULATOR_POLICY));
        // The flag declared, but the uplink device not available now.
        assertEquals(0, Checks.inCallMusic(HONOR_POLICY.replace(
                "  3. Port ID: 3; \"telephony_tx\"; {AUDIO_DEVICE_OUT_TELEPHONY_TX, @:}\n", "")));
        // A dump that failed, or reads like no other: not a "no", which
        // would block the answering machine as certain.
        assertEquals(-1, Checks.inCallMusic(""));
        assertEquals(-1, Checks.inCallMusic("Can't find service: media.audio_policy"));
        assertEquals(-1, Checks.inCallMusic(null));
    }

    /** The Honor's audio dump mid-greeting: the probe's pid 31494 on the
     *  in-call music output, and an earlier track of it in a log. */
    private static final String FLINGER = String.join("\n",
            "Output thread 0xb400006e5db29040, name AudioOut_25, tid 3282, type 0 (MIXER):",
            "  AudioStreamOut: 0xb400006fdda12550 flags 0 (AUDIO_OUTPUT_FLAG_NONE)",
            "    Type     Id Active Client(pid/uid) Session Port Id S  Flags",
            "            184     no   31494/   2000    1097     196 T  0x000",
            "Output thread 0xb400006e5dbe9060, name AudioOut_35, tid 3286, type 0 (MIXER):",
            "  AudioStreamOut: 0xb400006fdda148f0 flags 0x10000 (AUDIO_OUTPUT_FLAG_INCALL_MUSIC)",
            "  1 Tracks of which 1 are active",
            "    Type     Id Active Client(pid/uid) Session Port Id S  Flags",
            "            185    yes   31494/   2000    1097     197 A  0x000",
            "  Local log:",
            "   10-22 12:40:51.186 AT::add       (0xb400006e0da13370)         185     no   77777/   2000");

    @Test
    public void theGreetingMustBeActiveOnTheInCallMusicOutput() {
        assertEquals(1, Checks.trackOutput(FLINGER, 31494));
        // Active, but on the plain uplink output the caller never hears.
        assertEquals(0, Checks.trackOutput(
                FLINGER.replace("185    yes", "185     no").replace("184     no", "184    yes"), 31494));
    }

    @Test
    public void aTrackNotFoundProvesNothing() {
        // Someone else's track; a pid only in the log; no dump at all; a
        // table this cannot read: none of them says the greeting went astray.
        assertEquals(-1, Checks.trackOutput(FLINGER, 12345));
        assertEquals(-1, Checks.trackOutput(FLINGER, 77777));
        assertEquals(-1, Checks.trackOutput(null, 31494));
        assertEquals(-1, Checks.trackOutput("", 31494));
        assertEquals(-1, Checks.trackOutput(FLINGER.replace("31494/   2000", "31494"), 31494));
    }

    /** A Wi-Fi Calling call as a Galaxy S23 on Android 17 writes it in
     *  `dumpsys telecom` (2026-11-12): its own line from the dump's history,
     *  where it was logged as it ended - here as it was while under way,
     *  ACTIVE, its list of capabilities and the vendor's tail after the state
     *  cut short, and another number. */
    private static final String S23_CALL = "[Call id=TC@27, state=ACTIVE, tpac=ComponentInfo{com.android.phone/"
            + "com.android.services.telephony.TelephonyConnectionService}, 1, UserHandle{0}, cmgr=ComponentInfo{"
            + "com.android.phone/com.android.services.telephony.TelephonyConnectionService}, 1, UserHandle{0},"
            + " handle=tel:5551234, vidst=A, childs(0), has_parent(false), cap=[ hld sup_hld mutdis_cnf !v2a"
            + " spd_aud], prop=[ HD wifi]], voip=falsecaps=[Capabilities: CAPABILITY_HOLD CAPABILITY_SUPPORT_HOLD"
            + " CAPABILITY_MUTE], props=[Properties: PROPERTY_HIGH_DEF_AUDIO PROPERTY_WIFI], conf(false),"
            + " had_child(false), ACTIVE";

    /** That phone's dump as it begins, its list of the calls there are now
     *  holding [calls], and an earlier Wi-Fi call further down, as history. */
    private static String telecom(String... calls) {
        StringBuilder dump = new StringBuilder("telecom: samsung/dm1qxeea/dm1q:17/CP2A.260605.016/"
                + "S911BXXUAGZIF:user/release-keys, 17\n"
                + "Init Path: On legacy\n"
                + "TelecomUI package: com.android.server.telecomui\n"
                + "CallsManager: \n"
                + "  mCalls: \n");
        for (String call : calls) {
            dump.append("    ").append(call).append('\n');
        }
        return dump.append("  mCallAudioManager:\n"
                + "    All calls:\n"
                + "    Ringing calls:\n"
                + "\n"
                + "    CallTC@25 [12 Nov 2026 19:32:06](MT - incoming)(User=UserHandle{0})\n"
                + "      19:32:40.901 - LOG_DISCONNECTED_CALL (" + S23_CALL.replace("TC@27", "TC@25")
                        .replace("ACTIVE", "DISCONNECTED") + "):CSW.sDc(cap)@fK0\n").toString();
    }

    @Test
    public void aCallTelecomHasOnWifiIsOnWifi() {
        assertEquals(1, Checks.callOnWifi(telecom(S23_CALL)));
        assertEquals(1, Checks.callOnWifi(telecom(S23_CALL.replace("prop=[ HD wifi]", "prop=[ wifi]"))));
        // Another call held beside it, not on Wi-Fi: the active one is.
        assertEquals(1, Checks.callOnWifi(telecom(
                S23_CALL.replace("state=ACTIVE", "state=ON_HOLD").replace("prop=[ HD wifi]", "prop=[ HD]"), S23_CALL)));
    }

    @Test
    public void aCallWithoutTheMarkIsNotOnWifi() {
        // As the S23's first test call was while it rang, and after: no
        // mark, or none at all.
        assertEquals(0, Checks.callOnWifi(telecom(S23_CALL.replace("prop=[ HD wifi]", "prop=[ HD]"))));
        assertEquals(0, Checks.callOnWifi(telecom(S23_CALL.replace("prop=[ HD wifi]", "prop=[]"))));
        // A word with wifi in it is not the mark.
        assertEquals(0, Checks.callOnWifi(telecom(S23_CALL.replace("prop=[ HD wifi]", "prop=[ HD nowifi]"))));
        // A call ringing or held beside the active one is another call: its
        // Wi-Fi is not the active one's.
        String active = S23_CALL.replace("prop=[ HD wifi]", "prop=[ HD]");
        assertEquals(0, Checks.callOnWifi(telecom(active, S23_CALL.replace("state=ACTIVE", "state=RINGING"))));
        assertEquals(0, Checks.callOnWifi(telecom(S23_CALL.replace("state=ACTIVE", "state=ON_HOLD"), active)));
    }

    /** The Android 17 emulator's dump as it begins, mid-call (2026-11-12):
     *  its modem's call, no marks at all, listed again under the audio
     *  manager's "Foreground call:". */
    private static final String AVD_37 = "Init Path: On mainline\n"
            + "TelecomUI package: com.google.android.telecomui\n"
            + "CallsManager: \n"
            + "  mCalls: \n"
            + "    [Call id=TC@1, tId=1158, state=ACTIVE, tpac=ComponentInfo{com.android.phone/"
            + "com.android.services.telephony.TelephonyConnectionService}, 1, UserHandle{0}, cmgr=ComponentInfo{"
            + "com.android.phone/com.android.services.telephony.TelephonyConnectionService}, 1, UserHandle{0},"
            + " handle=tel:*****21, vidst=A, childs(0), has_parent(false), cap=[ hld sup_hld mutsep_cnfdis_cnf !v2a"
            + " spd_aud], prop=[]], voip=false\n"
            + "  mCallAudioManager:\n"
            + "    All calls:\n"
            + "      TC@1\n"
            + "    Active dialing, or connecting calls:\n"
            + "      TC@1\n"
            + "    Ringing calls:\n"
            + "    Holding calls:\n"
            + "    Foreground call:\n"
            + "    [Call id=TC@1, tId=1158, state=ACTIVE, prop=[]], voip=false\n"
            + "    CallAudioModeStateMachine:\n";

    @Test
    public void aCallScreeningTrackGoesWhenTheModeLeavesItsFamily() {
        // AOSP's CallInjectionModeChangedListener: a phone call's track (in
        // call 2, screening 4, redirect 5) lives in those; one through the
        // mixer (communication 3, its redirect 6) in those.
        assertTrue(Checks.modeLeftTrack(2, 0));
        // The S23's move: in call, then normal, then communication.
        assertTrue(Checks.modeLeftTrack(2, 3));
        assertTrue(Checks.modeLeftTrack(3, 0));
        assertTrue(Checks.modeLeftTrack(3, 2));
        assertTrue(Checks.modeLeftTrack(4, -1));
        assertFalse(Checks.modeLeftTrack(2, 2));
        assertFalse(Checks.modeLeftTrack(2, 4));
        assertFalse(Checks.modeLeftTrack(5, 2));
        assertFalse(Checks.modeLeftTrack(3, 6));
        assertFalse(Checks.modeLeftTrack(6, 3));
        // Made outside a call's modes, or the mode not read: no such track.
        assertFalse(Checks.modeLeftTrack(0, 3));
        assertFalse(Checks.modeLeftTrack(1, 0));
        assertFalse(Checks.modeLeftTrack(-1, 0));
    }

    @Test
    public void theWayACallTakesFollowsItsMode() {
        // In call, call screening, call redirect: the voice path.
        assertEquals(Checks.PATH_VOICE, Checks.callPath(2));
        assertEquals(Checks.PATH_VOICE, Checks.callPath(4));
        assertEquals(Checks.PATH_VOICE, Checks.callPath(5));
        // Communication and its redirect: the mixer.
        assertEquals(Checks.PATH_MIXER, Checks.callPath(3));
        assertEquals(Checks.PATH_MIXER, Checks.callPath(6));
        // Normal, ringtone, a mode not read or not known: none.
        assertEquals(Checks.PATH_NONE, Checks.callPath(0));
        assertEquals(Checks.PATH_NONE, Checks.callPath(1));
        assertEquals(Checks.PATH_NONE, Checks.callPath(-1));
        assertEquals(Checks.PATH_NONE, Checks.callPath(7));
    }

    @Test
    public void aPhoneCallsWayIsInCallOrTheMixerWhereOneGoesThroughIt() {
        assertEquals(Checks.PATH_VOICE, Checks.phoneCallPath(2, 37));
        assertEquals(Checks.PATH_MIXER, Checks.phoneCallPath(3, Checks.SDK_VOICE_COPY));
        // Before Android 14 a phone call is never had through the mixer.
        assertEquals(Checks.PATH_NONE, Checks.phoneCallPath(3, Checks.SDK_VOICE_COPY - 1));
        // Call screening, the redirects, normal, ringtone: no phone call's audio up.
        for (int mode : new int[]{-1, 0, 1, 4, 5, 6}) {
            assertEquals("mode " + mode, Checks.PATH_NONE, Checks.phoneCallPath(mode, 37));
        }
    }

    @Test
    public void theEmulatorsCallIsNotOnWifi() {
        assertEquals(0, Checks.callOnWifi(AVD_37));
        // Only the list is read. Further down, only the foreground call's
        // repeat was seen; a call line there on Wi-Fi - written so on no
        // phone yet - is not the list's call.
        String below = "    [Call id=TC@0, state=ACTIVE, prop=[ wifi]], voip=false\n";
        assertEquals(0, Checks.callOnWifi(AVD_37 + below));
        assertEquals(-1, Checks.callOnWifi(AVD_37.replaceFirst("    \\[Call id=TC@1[^\n]*\n", "") + below));
    }

    @Test
    public void noCallListedSaysNothing() {
        // No call now: the earlier Wi-Fi call further down is history.
        assertEquals(-1, Checks.callOnWifi(telecom()));
        assertEquals(-1, Checks.callOnWifi(null));
        assertEquals(-1, Checks.callOnWifi(""));
        // A dump without the list, and a call written without the short
        // marks - the long ones ("props=") are not read for them.
        assertEquals(-1, Checks.callOnWifi(telecom(S23_CALL).replace("mCalls:", "calls:")));
        assertEquals(-1, Checks.callOnWifi(telecom(S23_CALL.replace("prop=[ HD wifi]", "flags=[ HD wifi]"))));
        assertEquals(-1, Checks.callOnWifi(telecom("CallTC@27 [ACTIVE]")));
        // No call active or disconnecting: one ringing only, or one on
        // another device; and a line in the list that is no call's.
        assertEquals(-1, Checks.callOnWifi(telecom(S23_CALL.replace("state=ACTIVE", "state=RINGING"))));
        assertEquals(-1, Checks.callOnWifi(telecom(S23_CALL.replace("prop=[ HD wifi]", "prop=[ HD wifi xtrnl]"))));
        assertEquals(-1, Checks.callOnWifi(telecom(S23_CALL.replace("[Call id=", "Call id="))));
    }

    @Test
    public void theListEndsWhereItsIndentationDoes() {
        // At the dump's very end, with nothing after it.
        assertEquals(1, Checks.callOnWifi("CallsManager: \n  mCalls: \n    " + S23_CALL));
        // A blank line closes it: a call after that is not the list's.
        assertEquals(0, Checks.callOnWifi("CallsManager: \n  mCalls: \n    "
                + S23_CALL.replace("prop=[ HD wifi]", "prop=[ HD]") + "\n\n    " + S23_CALL + "\n"));
    }

    @Test
    public void aCallThisPhoneIsHangingUpIsReadWhenNoneIsActive() {
        // A test whose greeting failed is hung up by the machine before its
        // mid-greeting check, as the S23's at 20:09 was: Telecom lists it as
        // disconnecting until it is gone.
        String hangingUp = S23_CALL.replace("state=ACTIVE", "state=DISCONNECTING");
        assertEquals(1, Checks.callOnWifi(telecom(hangingUp)));
        assertEquals(0, Checks.callOnWifi(telecom(hangingUp.replace("prop=[ HD wifi]", "prop=[ HD]"))));
        // Beside an active call, the active one is the call under way.
        assertEquals(0, Checks.callOnWifi(telecom(S23_CALL.replace("prop=[ HD wifi]", "prop=[ HD]"), hangingUp)));
        assertEquals(1, Checks.callOnWifi(telecom(hangingUp.replace("prop=[ HD wifi]", "prop=[ HD]"), S23_CALL)));
    }

    private static short[] stereo(int frames, double hzLeft, double hzRight, double amplitude) {
        short[] pcm = new short[frames * 2];
        for (int i = 0; i < frames; i++) {
            pcm[2 * i] = (short) (amplitude * Math.sin(2 * Math.PI * hzLeft * i / 48000));
            pcm[2 * i + 1] = (short) (amplitude * Math.sin(2 * Math.PI * hzRight * i / 48000));
        }
        return pcm;
    }

    @Test
    public void theCheckToneIsFoundOnItsChannelOnly() {
        short[] pcm = stereo(1024, 1400, 300, 8000);
        assertTrue(Checks.toneShare(pcm, 2, 0, 1024, 1400, 48000) > 0.8);
        assertTrue(Checks.toneShare(pcm, 2, 1, 1024, 1400, 48000) < 0.1);
        // The 1000 Hz beep is not the check tone.
        assertTrue(Checks.toneShare(stereo(1024, 1000, 0, 8000), 2, 0, 1024, 1400, 48000) < 0.1);
        assertEquals(0, Checks.toneShare(new short[2048], 2, 0, 1024, 1400, 48000), 0);
    }

    @Test
    public void aMessageIsNamedWithItsStart() {
        assertEquals("jemrec_rec_1792661198533_msg8120_in.dat",
                Checks.messageRecfile("jemrec_rec_1792661198533_in.dat", 1_000_008_120L, 1_000_000_000L, false, false, false));
        assertEquals("jemrec_rec_1792661198533_msgnone_in.dat",
                Checks.messageRecfile("jemrec_rec_1792661198533_in.dat", 0, 1_000_000_000L, true, false, false));
        // A start before the capture's first sample is the first sample.
        assertEquals("jemrec_rec_5_msg0_out.dat", Checks.messageRecfile("jemrec_rec_5_out.dat", 900, 1_000, false, false, false));
        // The direction tag the app reads is still where it was.
        assertTrue(Checks.messageRecfile("jemrec_rec_5_in.dat", 2_000, 1_000, false, false, false).contains("_in."));
    }

    @Test
    public void aMessageTheUserHungUpIsNamedSo() {
        // Read by the app, which posts no Missed call for it (1.16): ahead of
        // the message's own tag, so every reader of "_msg<start>_in" still
        // reads it.
        assertEquals("jemrec_rec_5_byuser_msgnone_in.dat",
                Checks.messageRecfile("jemrec_rec_5_in.dat", 0, 1_000, true, false, true));
        assertEquals("jemrec_rec_5_early9000_byuser_msg7400_in.dat", Checks.messageRecfile(
                Checks.earlyRecfile("jemrec_rec_5_in.dat", 9_000), 8_400, 1_000, false, false, true));
    }

    @Test
    public void aGreetingThatCouldNotPlayIsSaidSo() {
        // Not "nothing left": the app tells the user the greeting failed.
        assertEquals("jemrec_rec_5_msgfail_in.dat", Checks.messageRecfile("jemrec_rec_5_in.dat", 0, 1_000, false, true, false));
    }

    @Test
    public void aCallWithNoKnownStartIsKeptWhole() {
        // Taken over before anyone spoke, or the greeting never played: not
        // "nothing left" - the whole recording is the call.
        assertEquals("jemrec_rec_5_msg0_in.dat", Checks.messageRecfile("jemrec_rec_5_in.dat", 0, 1_000, false, false, false));
    }

    @Test
    public void theGreetingsOwnLoudBlocks() {
        int block = 960;
        byte[] pcm = new byte[block * 2 * 4];
        // Block 2 holds a tone at about -18 dBFS; the rest is silence.
        for (int i = 2 * block; i < 3 * block; i++) {
            short v = (short) (4000 * Math.sin(2 * Math.PI * 1000 * i / 48000.0));
            pcm[2 * i] = (byte) v;
            pcm[2 * i + 1] = (byte) (v >> 8);
        }
        boolean[] loud = Checks.loudBlocks(pcm, block, 32768 * Math.pow(10, -45 / 20.0));
        assertArrayEquals(new boolean[]{false, false, true, false}, loud);
        assertTrue(Checks.loudAround(loud, 0, 2));
        assertFalse(Checks.loudAround(loud, 0, 1));
        // Past the end of what was written, nothing plays.
        assertFalse(Checks.loudAround(loud, 40, 15));
        assertFalse(Checks.loudAround(new boolean[0], 0, 15));
    }

    @Test
    public void rmsCoversEveryChannel() {
        short[] pcm = {1000, -1000, 1000, -1000};
        assertEquals(1000, Checks.rms(pcm, 2, 2), 1e-9);
        assertEquals(0, Checks.rms(new short[0], 2, 0), 0);
    }

    @Test
    public void aChannelsLevelIsItsOwn() {
        // Left the phone's own side, silent while muted; right the caller.
        short[] pcm = {0, 1000, 0, -1000, 0, 1000};
        assertEquals(0, Checks.channelRms(pcm, 2, 0, 3), 0);
        assertEquals(1000, Checks.channelRms(pcm, 2, 1, 3), 1e-9);
        assertEquals(0, Checks.channelRms(new short[0], 2, 1, 0), 0);
    }

    @Test
    public void ownSideLeftTheCopyMadeMonoRight() {
        // The microphone, and the call's copy in stereo: the copy's two
        // channels averaged, each frame's own side first.
        short[] mine = {100, -200};
        short[] theirs = {1000, 3000, -1000, -3001};
        java.nio.ByteBuffer out = java.nio.ByteBuffer.allocate(8);
        Checks.stereo(mine, theirs, 2, out);
        out.flip();
        assertEquals(java.nio.ByteOrder.nativeOrder(), out.order());
        short[] pcm = new short[4];
        out.asShortBuffer().get(pcm);
        assertArrayEquals(new short[] {100, 2000, -200, -2000}, pcm);
    }

    @Test
    public void aMessengerCallGoesOnThroughAPhoneRing() {
        // In communication: the call, as ever.
        assertTrue(Checks.messengerCallGoesOn(Checks.MODE_IN_COMMUNICATION, false));
        // A phone call ringing over it took the mode (1, the ringtone's),
        // and the app still talks: it goes on - the Telegram recording that
        // was cut in two at the ring.
        assertTrue(Checks.messengerCallGoesOn(1, true));
        // Over: the mode gone and the app silent.
        assertFalse(Checks.messengerCallGoesOn(0, false));
        // A phone call actually up: it is the call now, whatever the app does.
        assertFalse(Checks.messengerCallGoesOn(Checks.MODE_IN_CALL, true));
    }

    @Test
    public void aTakenOverCallIsNamedWithItsStart() {
        assertEquals("jemrec_rec_5_from7400_in.dat", Checks.takenRecfile("jemrec_rec_5_in.dat", 8_400, 1_000));
        assertEquals("jemrec_rec_5_from0_out.dat", Checks.takenRecfile("jemrec_rec_5_out.dat", 0, 1_000));
    }

    /** The answering machine's test call, kept for the app to note and
     *  delete: "_test" and its length just after the start (1.16.1). */
    @Test
    public void aTestCallsRecordingIsNamedSoWithItsLength() {
        assertEquals("jemrec_rec_5_test41250_in.dat", Checks.testRecfile("jemrec_rec_5_in.dat", 41_250));
        assertEquals("jemrec_rec_5_test0_out.dat", Checks.testRecfile("jemrec_rec_5_out.dat", -3));
    }

    /** A recording that ended before its call: "_early" and the ms just
     *  after the start, in a phone call's and a messenger's names alike, and
     *  ahead of a message's tag, which still finds its own place after. */
    @Test
    public void aRecordingThatEndedEarlyIsNamedSo() {
        assertEquals("jemrec_rec_5_early41250_in.dat", Checks.earlyRecfile("jemrec_rec_5_in.dat", 41_250));
        assertEquals("jemrec_rec_5_early0_out.dat", Checks.earlyRecfile("jemrec_rec_5_out.dat", -3));
        assertEquals("jemrec_rec_5_early9000_in_voip-org.telegram.messenger.dat",
                Checks.earlyRecfile("jemrec_rec_5_in_voip-org.telegram.messenger.dat", 9_000));
        assertEquals("jemrec_rec_5_early9000_voip-com.whatsapp.dat",
                Checks.earlyRecfile("jemrec_rec_5_voip-com.whatsapp.dat", 9_000));
        assertEquals("jemrec_rec_5_early9000_msg7400_in.dat", Checks.messageRecfile(
                Checks.earlyRecfile("jemrec_rec_5_in.dat", 9_000), 8_400, 1_000, false, false, false));
    }

    @Test
    public void theBeepIsAGentleDingDong() {
        int rate = 48000;
        short[] s = chimeSamples(rate);
        assertEquals((int) (0.85 * rate), s.length);
        int peak = 0;
        for (short v : s) {
            peak = Math.max(peak, Math.abs(v));
        }
        // As loud as the old beep at its loudest, and no louder.
        assertEquals(4000, peak);
        // No click at either end.
        assertTrue(Math.abs(s[0]) < 50 && Math.abs(s[s.length - 1]) < 50);
        // E first, then C: a falling third.
        int head = rate / 5;
        assertTrue(Checks.toneShare(s, 1, 0, head, 659.25, rate) > Checks.toneShare(s, 1, 0, head, 523.25, rate));
        short[] tail = java.util.Arrays.copyOfRange(s, rate / 2, s.length);
        assertTrue(Checks.toneShare(tail, 1, 0, tail.length, 523.25, rate) > Checks.toneShare(tail, 1, 0, tail.length, 659.25, rate));
    }

    private static final java.util.function.BooleanSupplier RUNNING = () -> false;
    private static final java.util.function.BooleanSupplier STOPPED = () -> true;

    // A background system kill (reason 13), as the Honor reported it, the
    // newest record - at importance 125, a foreground service running; the
    // older USER_REQUESTED exit below it is no kill.
    private static final String EXIT_INFO_SYSTEM_KILL =
            "  Historical Process Exit for com.jemcik.jemrec: | "
                + "    ApplicationExitInfo #0: | "
                + "      timestamp=2026-10-25 13:52:29.117 pid=21597 realUid=10240 | "
                + "      process=com.jemcik.jemrec reason=13 (OTHER KILLS BY SYSTEM) subreason=0 status=0 | "
                + "      importance=125 pss=0.00 rss=313MB state=empty trace=null | "
                + "      description=iAwareR[SmartClean] -1ms(fg-service) | "
                + "    ApplicationExitInfo #1: | "
                + "      timestamp=2026-10-24 23:35:35.912 pid=7605 realUid=10240 | "
                + "      process=com.jemcik.jemrec reason=10 (USER REQUESTED) subreason=22 status=0 | "
                + "      importance=100 pss=0.00 rss=0.00 state=empty trace=null";

    // Android's routine clean-up of an idle app, as the Honor printed it for
    // 601 others on 2026-10-25.
    private static final String IDLE_KILL =
            "    ApplicationExitInfo #0: | "
                + "      timestamp=2026-10-25 18:00:00.000 pid=3 | "
                + "      process=com.jemcik.jemrec reason=13 (OTHER KILLS BY SYSTEM) subreason=3 (TOO MANY EMPTY PROCS) status=0 | "
                + "      importance=400 pss=0.00 rss=90MB state=empty trace=null | "
                + "      description=too many empty | ";

    @Test
    public void aKillWhileWorkingIsReportedWithItsTimestamp() {
        assertEquals("2026-10-25 13:52:29.117", Checks.backgroundKillStamp(EXIT_INFO_SYSTEM_KILL, RUNNING));
    }

    @Test
    public void anIdleAppCleanedUpIsNotAStopToTellAbout() {
        assertNull(Checks.backgroundKillStamp(IDLE_KILL, RUNNING));
        // ...and an older stop that was one is still the one found.
        assertEquals("2026-10-25 13:52:29.117",
                Checks.backgroundKillStamp(IDLE_KILL + EXIT_INFO_SYSTEM_KILL.replace("#0", "#1"), RUNNING));
    }

    @Test
    public void anIdleKillThatLeftTheAppStoppedIsOne() {
        // As the Honor's iAwareR left four idle apps: stopped, so no job and
        // no boot broadcast would bring a recorder back.
        assertEquals("2026-10-25 18:00:00.000", Checks.backgroundKillStamp(IDLE_KILL, STOPPED));
    }

    @Test
    public void stoppedIsAskedOnlyAboutAnIdleNewestKill() {
        java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.BooleanSupplier counting = () -> {
            asked.incrementAndGet();
            return true;
        };
        Checks.backgroundKillStamp(EXIT_INFO_SYSTEM_KILL, counting);
        assertEquals("not for a kill that counts anyway", 0, asked.get());
        Checks.backgroundKillStamp(IDLE_KILL, counting);
        assertEquals(1, asked.get());
    }

    @Test
    public void theUsersForceStopDoesNotLendItsStoppedToAnOlderIdleKill() {
        // Force stop leaves the app stopped too; the idle kill under it is
        // still routine.
        String forceStopOverIdle =
                "    ApplicationExitInfo #0: | "
                    + "      timestamp=2026-10-25 19:00:00.000 pid=4 | "
                    + "      process=com.jemcik.jemrec reason=10 (USER REQUESTED) subreason=22 status=0 | "
                    + "      importance=100 | "
                    + IDLE_KILL.replace("#0", "#1");
        assertNull(Checks.backgroundKillStamp(forceStopOverIdle, STOPPED));
    }

    @Test
    public void theUsersOwnForceStopIsNotABackgroundKill() {
        String forceStopOnly =
                "    ApplicationExitInfo #0: | "
                    + "      timestamp=2026-10-25 14:00:00.000 pid=1 | "
                    + "      process=com.jemcik.jemrec reason=10 (USER REQUESTED) subreason=22 status=0 | "
                    + "      importance=100";
        assertNull(Checks.backgroundKillStamp(forceStopOnly, STOPPED));
    }

    @Test
    public void aKillBehindALaterExitIsStillFound() {
        // Killed at 13:52, then swiped away before the daemon's next look:
        // the kill is still the one to report, as the app's own check sees it.
        String killThenSwipe =
                "    ApplicationExitInfo #0: | "
                    + "      timestamp=2026-10-25 14:00:00.000 pid=1 | "
                    + "      process=com.jemcik.jemrec reason=10 (USER REQUESTED) subreason=22 status=0 | "
                    + "    ApplicationExitInfo #1: | "
                    + "      timestamp=2026-10-25 13:52:29.117 pid=2 | "
                    + "      process=com.jemcik.jemrec reason=13 (OTHER KILLS BY SYSTEM) status=0 | "
                    + "      importance=125";
        assertEquals("2026-10-25 13:52:29.117", Checks.backgroundKillStamp(killThenSwipe, RUNNING));
    }

    @Test
    public void aSubreasonIsNotReadAsTheReason() {
        // subreason printed first, as another build might: reason=10 is the
        // reason, and subreason=13 must not pass for a system kill.
        String subreasonFirst = "    ApplicationExitInfo #0: | "
                + "      timestamp=2026-10-25 14:00:00.000 pid=1 | "
                + "      process=com.jemcik.jemrec subreason=13 (UNKNOWN) reason=10 (USER REQUESTED) status=0";
        assertNull(Checks.backgroundKillStamp(subreasonFirst, STOPPED));
    }

    @Test
    public void aFreezerKillWhileWorkingCounts() {
        String freezer = "    ApplicationExitInfo #0: | "
                + "      timestamp=2026-10-25 09:00:00.500 pid=9 | "
                + "      process=com.jemcik.jemrec reason=14 (FREEZER) status=0 | "
                + "      importance=300";
        assertEquals("2026-10-25 09:00:00.500", Checks.backgroundKillStamp(freezer, RUNNING));
    }

    @Test
    public void aKillWithNoImportancePrintedStillCounts() {
        String unprinted = "    ApplicationExitInfo #0: | "
                + "      timestamp=2026-10-25 09:00:00.500 pid=9 | "
                + "      process=com.jemcik.jemrec reason=13 (OTHER KILLS BY SYSTEM) status=0";
        assertEquals("2026-10-25 09:00:00.500", Checks.backgroundKillStamp(unprinted, RUNNING));
    }

    @Test
    public void noExitRecordsIsNull() {
        assertNull(Checks.backgroundKillStamp("  Historical Process Exit for com.jemcik.jemrec: (none)", STOPPED));
        assertNull(Checks.backgroundKillStamp(null, STOPPED));
    }

    @Test
    public void aStopIsToldOnceEvenWhenTheNewestFallsBackToAnOlderOne() {
        java.util.Set<String> told = new java.util.HashSet<>();
        // The baseline: the 13:52 kill, from before the watch began.
        assertTrue(Checks.newStop(told, "2026-10-25 13:52:29.117"));
        // An idle kill that left the app stopped: new, told.
        assertTrue(Checks.newStop(told, "2026-10-25 19:30:00.000"));
        // The wake started the app, so that kill no longer counts and the
        // newest that does is 13:52 again: not new.
        assertFalse(Checks.newStop(told, "2026-10-25 13:52:29.117"));
        assertFalse(Checks.newStop(told, "2026-10-25 19:30:00.000"));
        assertFalse(Checks.newStop(told, null));
    }

    @Test
    public void stoppedIsReadFromUserZerosLineNotHonorsOwnFlag() {
        // The Honor's line, 2026-10-25, joined as Reads.joined joins lines.
        String line = "  Package [com.jemcik.jemrec] (abc): | "
                + "    User 0: ceDataInode=284428 installed=true hidden=false suspended=false "
                + "distractionFlags=0 stopped=%s iAwareStopped=%s notLaunched=false enabled=0 | "
                + "    User 0: ";
        assertFalse(Checks.packageStopped(String.format(line, "false", "true")));
        assertTrue(Checks.packageStopped(String.format(line, "true", "false")));
        assertFalse(Checks.packageStopped(null));
    }

    // EDGES THE TESTS ABOVE DID NOT PIN - each one a change PIT made to the
    // code that no test noticed (./gradlew :daemon-tests:pitest).

    @Test
    public void aDumpThatBeginsWithItsFirstRecordIsReadFromTheStart() {
        String atZero = "ApplicationExitInfo #0: | timestamp=2026-10-25 13:52:29.117 pid=1 | "
                + "process=com.jemcik.jemrec reason=13 (OTHER KILLS BY SYSTEM) status=0 | importance=125";
        assertEquals("2026-10-25 13:52:29.117", Checks.backgroundKillStamp(atZero, RUNNING));
    }

    @Test
    public void anAppUidOfZeroLetsNoOneElseIn() {
        // Only a NEGATIVE app uid means "not known yet, let the handshake
        // decide"; 0 is root's, and is no wildcard.
        assertFalse(Checks.callerAllowed(10200, 0));
    }

    @Test
    public void aPolicyDumpThatBeginsWithItsOutputsIsRead() {
        // The Honor's cut with its leading space gone: the outputs' heading at 0.
        assertEquals(1, Checks.inCallMusic(HONOR_POLICY.trim()));
    }

    private static byte[] pcm16(int frames, int amplitude) {
        byte[] pcm = new byte[2 * frames];
        for (int i = 0; i < frames; i++) {
            pcm[2 * i] = (byte) amplitude;
            pcm[2 * i + 1] = (byte) (amplitude >> 8);
        }
        return pcm;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    @Test
    public void aBlockExactlyAtTheThresholdIsLoud() {
        // "At or above", so a constant 1000 against a 1000 threshold counts.
        assertArrayEquals(new boolean[]{true}, Checks.loudBlocks(pcm16(100, 1000), 100, 1000));
    }

    @Test
    public void eachBlockIsMeasuredOverItsOwnFrames() {
        // The second block, as loud as the first, must not read quieter for
        // where it starts; and a quiet block stays quiet.
        byte[] loudLoud = concat(pcm16(100, 1000), pcm16(100, 1000));
        assertArrayEquals(new boolean[]{true, true}, Checks.loudBlocks(loudLoud, 100, 1000));
        assertArrayEquals(new boolean[]{false}, Checks.loudBlocks(pcm16(100, 10), 100, 1000));
    }

    @Test
    public void loudnessReachesBackAsFarAsForward() {
        boolean[] loud = new boolean[10];
        loud[3] = true;
        // Block 5 with a margin of 2 looks at 3..7.
        assertTrue(Checks.loudAround(loud, 5, 2));
    }

    @Test
    public void aTakeOverBeforeAnyCaptureStartsAtZero() {
        // No capture start known (0): the call is kept from its first sample.
        assertEquals("jemrec_rec_1_from0_in.dat", Checks.takenRecfile("jemrec_rec_1_in.dat", 5000, 0));
    }

    @Test
    public void rmsCountsEveryChannelOfEveryFrame() {
        // Two stereo frames, one sample loud: the root mean square of four.
        assertEquals(500, Checks.rms(new short[]{1000, 0, 0, 0}, 2, 2), 1e-9);
    }

    @Test
    public void aCleanToneIsAllOneTone() {
        short[] pcm = stereo(4800, 1400, 0, 8000);
        double share = Checks.toneShare(pcm, 2, 0, 4800, 1400, 48000);
        assertEquals(1.0, share, 0.05);
    }

    private static short[] chimeSamples(int rate) {
        return samples(Checks.chime(rate, 4000));
    }

    /** PCM16 little-endian, as the player writes it, back to samples. */
    private static short[] samples(byte[] pcm) {
        short[] s = new short[pcm.length / 2];
        for (int i = 0; i < s.length; i++) {
            s[i] = (short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8));
        }
        return s;
    }

    @Test
    public void theCheckToneIsWhatTheTestCallListensFor() {
        int rate = 48000;
        short[] s = samples(Checks.tone(rate, 1400, rate, 4000));
        int ms = rate / 1000;
        assertEquals(rate, s.length);
        // Heard as the check tone in a chunk the size the daemon listens in,
        // and not as either of the chime's notes.
        short[] chunk = java.util.Arrays.copyOfRange(s, 400 * ms, 400 * ms + 1024);
        assertTrue(Checks.toneShare(chunk, 1, 0, 1024, 1400, rate) > 0.8);
        assertTrue(Checks.toneShare(chunk, 1, 0, 1024, 659.25, rate) < 0.1);
        assertTrue(Checks.toneShare(chunk, 1, 0, 1024, 523.25, rate) < 0.1);
        // Full level from 10 ms in to 10 ms before the end...
        double full = windowRms(s, 10 * ms, 990 * ms);
        assertEquals(4000 / Math.sqrt(2), full, 30);
        // ...and faded over those 10 ms at each end, so it never clicks.
        assertEquals(0, s[0]);
        assertEquals(0, s[s.length - 1]);
        assertTrue(windowRms(s, 0, ms) < 0.1 * full);
        assertTrue(windowRms(s, 999 * ms, 1000 * ms) < 0.1 * full);
        assertTrue(windowRms(s, 4 * ms, 6 * ms) > 0.3 * full);
    }

    private static double windowRms(short[] s, int from, int to) {
        double sum = 0;
        for (int i = from; i < to; i++) {
            sum += (double) s[i] * s[i];
        }
        return Math.sqrt(sum / (to - from));
    }

    @Test
    public void theChimesFirstNoteStrikesThenDecays() {
        int rate = 16000;
        short[] s = chimeSamples(rate);
        int ms = rate / 1000;
        // A 5 ms attack: the first millisecond is far quieter than the
        // strike just after it...
        assertTrue(windowRms(s, 0, ms) < 0.5 * windowRms(s, 6 * ms, 20 * ms));
        // ...then a bell's decay, before the second note comes in at 220 ms.
        assertTrue(windowRms(s, 150 * ms, 210 * ms) < 0.7 * windowRms(s, 10 * ms, 70 * ms));
        // It is the first note's E, and no C has started yet.
        short[] early = java.util.Arrays.copyOfRange(s, 10 * ms, 200 * ms);
        assertTrue(Checks.toneShare(early, 1, 0, early.length, 659.25, rate) > 0.6);
        assertTrue(Checks.toneShare(early, 1, 0, early.length, 523.25, rate) < 0.05);
    }

    @Test
    public void theChimesLastNoteFadesOutAndRingsWithItsOctave() {
        int rate = 16000;
        short[] s = chimeSamples(rate);
        int ms = rate / 1000;
        // The C runs 220 to 820 ms and fades over its last 20 ms, so it
        // never ends on a click: its last 5 ms are far quieter than the
        // 40 ms before the fade.
        assertTrue(windowRms(s, 815 * ms, 820 * ms) < 0.4 * windowRms(s, 760 * ms, 800 * ms));
        // Each note carries its octave at a quarter of its strength - a bell,
        // not a sine: about 6% of the E's energy.
        short[] early = java.util.Arrays.copyOfRange(s, 10 * ms, 200 * ms);
        double octave = Checks.toneShare(early, 1, 0, early.length, 2 * 659.25, rate);
        assertTrue(octave > 0.03 && octave < 0.12);
    }

    @Test
    public void theLastNoteRingsOnUntilItsLastTwentyMilliseconds() {
        // Only the last 20 ms fade: until then the C dies away as a bell does,
        // by its own time constant (0.22 s), not by a fade spread over the
        // note. Both windows lie past the E (which ends at 450 ms) and before
        // the fade (800 to 820 ms), 260 ms apart.
        int rate = 16000;
        short[] s = chimeSamples(rate);
        int ms = rate / 1000;
        double ratio = windowRms(s, 760 * ms, 800 * ms) / windowRms(s, 500 * ms, 540 * ms);
        assertEquals(Math.exp(-0.26 / 0.22), ratio, 0.03);
    }

    @Test
    public void localLogsAndInputThreadsNeverCountEvenFirstInTheDump() {
        // What AudioFlinger lists under "Local log:" are past tracks, and an
        // input thread holds no output: neither says a greeting is playing
        // now, wherever in the dump it stands.
        String track = "\n   2 yes 31494/   2000 AUDIO_OUTPUT_FLAG_INCALL_MUSIC\n";
        assertEquals(-1, Checks.trackOutput("Local log:" + track, 31494));
        assertEquals(-1, Checks.trackOutput("\nInput thread 0x7a:" + track, 31494));
    }

    @Test
    public void aRecfileSaysWhichWayAnAppsCallWentOnlyWhereTelecomSaid() {
        assertEquals("_in", Checks.recfileTag(true, null, null, false));
        assertEquals("_out", Checks.recfileTag(false, null, null, false));
        // WhatsApp: not through Telecom, the way left to its notification.
        assertEquals("_voip-com.whatsapp", Checks.recfileTag(false, "com.whatsapp", null, false));
        // Google Meet, through Telecom.
        assertEquals("_in_voip-com.google.android.apps.tachyon",
                Checks.recfileTag(true, "com.google.android.apps.tachyon", true, false));
        assertEquals("_out_voip-com.google.android.apps.tachyon",
                Checks.recfileTag(false, "com.google.android.apps.tachyon", false, false));
    }

    /** A LIST reply's last line: how many it sent - no recording's name. */
    @Test
    public void aListEndsWithHowManyItSent() {
        assertEquals("end 3", Checks.listEnd(3));
        assertFalse(Checks.listEnd(0).startsWith("jemrec_rec_"));
    }

    @Test
    public void theFileBeingWrittenIsListedOpenAndCounted() {
        // 1.16.1: left out until then, its call read "Not recorded".
        assertEquals(java.util.List.of("jemrec_rec_1_in.dat", "open jemrec_rec_2_in.dat", "end 2"),
                Checks.listReply(java.util.List.of("jemrec_rec_1_in.dat", "jemrec_rec_2_in.dat"), "jemrec_rec_2_in.dat"));
        assertEquals(java.util.List.of("open jemrec_rec_2_in.dat", "end 1"),
                Checks.listReply(java.util.List.of("jemrec_rec_2_in.dat"), "jemrec_rec_2_in.dat"));
        // No recording: none open.
        assertEquals(java.util.List.of("jemrec_rec_1_in.dat", "end 1"),
                Checks.listReply(java.util.List.of("jemrec_rec_1_in.dat"), null));
        assertEquals(java.util.List.of("end 0"), Checks.listReply(java.util.List.of(), null));
        // An active name whose file is not in the folder: nothing is said
        // open for it.
        assertEquals(java.util.List.of("end 0"), Checks.listReply(java.util.List.of(), "jemrec_rec_2_in.dat"));
        assertFalse(Checks.LIST_OPEN.startsWith("jemrec_rec_"));
    }

    /** A phone call joined mid-call: "_joined" ahead of the guessed way,
     *  where the app reads the tags (DaemonFile); an early end's tag goes
     *  after the start, ahead of it (review round 10). A messenger's call
     *  is never joined. */
    @Test
    public void aCallJoinedMidCallIsNamedSo() {
        String name = "jemrec_rec_1792661198533" + Checks.recfileTag(false, null, null, true) + ".dat";
        assertEquals("jemrec_rec_1792661198533_joined_out.dat", name);
        assertEquals("jemrec_rec_1792661198533_early4100_joined_out.dat", Checks.earlyRecfile(name, 4100));
        assertEquals("_voip-com.whatsapp", Checks.recfileTag(false, "com.whatsapp", null, true));
    }
}

