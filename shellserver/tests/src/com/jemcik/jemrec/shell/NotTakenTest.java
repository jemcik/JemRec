package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/** A call in a switched-on messenger that the recorder did not take: when it
 *  is looked at, and what Copy a report says of it (NotTaken). */
public class NotTakenTest {

    private static final int IMO = 10_101;
    private static final int ZOOM = 10_102;
    private static final int OTHER = 10_103;
    private static final int MEDIA = 1;
    private static final int CALL = NotTaken.USAGE_VOICE_COMMUNICATION;
    private static final int NORMAL = 0;
    private static final int COMMUNICATION = NotTaken.MODE_IN_COMMUNICATION;

    /** imo and Zoom switched on; OTHER is an app that is not. */
    private static final NotTaken.Apps APPS = uid -> uid == IMO ? "com.imo.android.imoim"
            : uid == ZOOM ? "us.zoom.videomeetings" : null;

    private static NotTaken.Player plays(int uid, int usage) {
        return new NotTaken.Player(uid, usage, true, "uid " + uid + " playing usage " + usage);
    }

    /** A player Android lists but that is not playing: idle, paused, stopped. */
    private static NotTaken.Player holds(int uid, int usage) {
        return new NotTaken.Player(uid, usage, false, "uid " + uid + " holding usage " + usage);
    }

    private static NotTaken.Capture captures(int uid) {
        return new NotTaken.Capture(uid, "uid " + uid + " capturing");
    }

    @Test
    public void aCallPlaysAndCaptures() {
        // imo playing its call as media while capturing: a call by the look
        // of it, in any audio mode.
        assertTrue(NotTaken.callLike(List.of(plays(IMO, MEDIA)), List.of(captures(IMO)), APPS));
        // Zoom with Original sound: call audio, captured, normal mode.
        assertTrue(NotTaken.callLike(List.of(plays(ZOOM, CALL)), List.of(captures(ZOOM)), APPS));
    }

    @Test
    public void aVoiceMessageOrADiallingAppIsNoCall() {
        // A voice message played at the ear: playing, nothing captured.
        assertFalse(NotTaken.callLike(List.of(plays(IMO, CALL)), Collections.emptyList(), APPS));
        // One being recorded, or an app dialling in silence: captured, nothing played.
        assertFalse(NotTaken.callLike(Collections.emptyList(), List.of(captures(IMO)), APPS));
        // Playing and capturing, but not the same app.
        assertFalse(NotTaken.callLike(List.of(plays(ZOOM, MEDIA)), List.of(captures(IMO)), APPS));
        // A voice message recorded by an app that holds an idle or paused
        // player: Android lists it, but nothing plays (review round 1).
        assertFalse(NotTaken.callLike(List.of(holds(IMO, MEDIA)), List.of(captures(IMO)), APPS));
        assertEquals(Collections.emptyList(),
                NotTaken.why(COMMUNICATION, List.of(holds(IMO, CALL)), List.of(captures(IMO)), APPS));
    }

    @Test
    public void onlyWhatPlaysIsSaidToPlay() {
        // A held player beside the one that plays is not what it played.
        assertEquals(
                List.of("com.imo.android.imoim captured and played only media, not call audio, "
                        + "which is all the recorder copies"),
                NotTaken.why(COMMUNICATION, Arrays.asList(plays(IMO, MEDIA), holds(IMO, CALL)),
                        List.of(captures(IMO)), APPS));
    }

    @Test
    public void anAppNotSwitchedOnIsNoneOfOurs() {
        assertFalse(NotTaken.callLike(List.of(plays(OTHER, CALL)), List.of(captures(OTHER)), APPS));
        assertEquals(Collections.emptyList(),
                NotTaken.why(COMMUNICATION, List.of(plays(OTHER, CALL)), List.of(captures(OTHER)), APPS));
    }

    @Test
    public void eachMissedPartOfTheRuleIsSaid() {
        // Media in communication mode: imo's Bluetooth route, imo Lite's music stream.
        assertEquals(
                List.of("com.imo.android.imoim captured and played only media, not call audio, "
                        + "which is all the recorder copies"),
                NotTaken.why(COMMUNICATION, List.of(plays(IMO, MEDIA)), List.of(captures(IMO)), APPS));
        // Call audio, captured, but the mode never set: Zoom's Original sound, CallVault's LINE.
        assertEquals(
                List.of("us.zoom.videomeetings played call audio and captured, but the phone was not in a "
                        + "call's audio mode (mode 0), which a call needs"),
                NotTaken.why(NORMAL, List.of(plays(ZOOM, CALL)), List.of(captures(ZOOM)), APPS));
        // Both missed.
        assertEquals(
                List.of("com.imo.android.imoim captured and played only media, not call audio, which is all "
                        + "the recorder copies; the phone was not in a call's audio mode either (mode 0)"),
                NotTaken.why(NORMAL, List.of(plays(IMO, MEDIA)), List.of(captures(IMO)), APPS));
        // Nothing missed: the rule's own case, seen between two ticks.
        assertEquals(
                List.of("com.imo.android.imoim was in a call by the rule, and the recorder did not take it"),
                NotTaken.why(COMMUNICATION, List.of(plays(IMO, CALL)), List.of(captures(IMO)), APPS));
    }

    @Test
    public void callAudioBesideOtherSoundsIsCallAudio() {
        // A ringback as media and the call as call audio, both at once: the
        // mode is what it missed, not the kind of audio.
        assertEquals(
                List.of("us.zoom.videomeetings played call audio and captured, but the phone was not in a "
                        + "call's audio mode (mode 0), which a call needs"),
                NotTaken.why(NORMAL, Arrays.asList(plays(ZOOM, MEDIA), plays(ZOOM, CALL)),
                        List.of(captures(ZOOM)), APPS));
    }

    @Test
    public void twoAppsEachHaveTheirReason() {
        List<String> why = NotTaken.why(NORMAL, Arrays.asList(plays(IMO, MEDIA), plays(ZOOM, CALL)),
                Arrays.asList(captures(IMO), captures(ZOOM)), APPS);
        assertEquals(2, why.size());
        assertTrue(why.get(0).startsWith("com.imo.android.imoim captured and played only media"));
        assertTrue(why.get(1).startsWith("us.zoom.videomeetings played call audio and captured"));
    }

    @Test
    public void theReportSaysWhenWhyAndWhatWasThere() {
        List<NotTaken.Player> players = List.of(plays(IMO, MEDIA));
        List<NotTaken.Capture> captures = List.of(captures(IMO));
        String body = NotTaken.body(COMMUNICATION,
                NotTaken.why(COMMUNICATION, players, captures, APPS), players, captures);
        assertEquals(
                "Last call not recorded: 12 min ago.\n"
                        + "  com.imo.android.imoim captured and played only media, not call audio, "
                        + "which is all the recorder copies\n"
                        + "  audio mode 3\n"
                        + "  playing: uid 10101 playing usage 1\n"
                        + "  capturing: uid 10101 capturing\n",
                NotTaken.text(12 * 60_000L + 5_000L, body));
        // What was not there is said as nothing.
        assertTrue(NotTaken.body(NORMAL, List.of("why"), Collections.emptyList(), Collections.emptyList())
                .contains("  playing: nothing\n  capturing: nothing\n"));
    }

    @Test
    public void howLongAgoInTheCoarsestUnit() {
        assertEquals("0 s ago", NotTaken.ago(-5));
        assertEquals("59 s ago", NotTaken.ago(59_999));
        assertEquals("1 min ago", NotTaken.ago(60_000));
        assertEquals("2 h 5 min ago", NotTaken.ago((2 * 60 + 5) * 60_000L));
        assertEquals("3 days ago", NotTaken.ago(3 * 86_400_000L + 1));
    }
}
