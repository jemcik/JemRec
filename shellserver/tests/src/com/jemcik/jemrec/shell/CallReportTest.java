package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class CallReportTest {

    private long now = 1_000_000L;

    private CallReport report() {
        return new CallReport("a phone call, incoming", "32 kbps", () -> now);
    }

    /** [frames] frames of interleaved stereo, each channel at its own level. */
    private static short[] stereo(int frames, int left, int right) {
        short[] pcm = new short[frames * 2];
        for (int f = 0; f < frames; f++) {
            pcm[2 * f] = (short) ((f % 2 == 0) ? left : -left);
            pcm[2 * f + 1] = (short) ((f % 2 == 0) ? right : -right);
        }
        return pcm;
    }

    @Test
    public void eachWayTheCallWasRecordedHasItsOwnLevels() {
        CallReport r = report();
        r.route(CallReport.Route.CALL_CAPTURE, -1);
        r.chunk(stereo(960, 3277, 3277), 960, 2); // -20 dB both
        now += 4100;
        r.route(CallReport.Route.PHONE_MIXER, 3);
        r.chunk(stereo(960, 1036, 0), 960, 2); // -30 dB, and nothing
        now += 2000;
        r.ended();
        String text = r.text();
        assertTrue(text, text.startsWith("Last call: a phone call, incoming. Recorded for 6.1 s at 32 kbps."));
        assertTrue(text, text.contains("    0.0 s  the call capture (VOICE_CALL)\n"
                + "         left -20.0 dB (peak -20.0 dB); right -20.0 dB (peak -20.0 dB)"));
        assertTrue(text, text.contains("    4.1 s  the mixer: a copy of the call's audio, and the microphone, "
                + "audio mode 3\n"
                + "         left (you, the microphone) -30.0 dB (peak -30.0 dB); "
                + "right (the other side, the copy) silent: every sample zero"));
    }

    @Test
    public void aChannelMostlyOfExactZerosSaysSo() {
        CallReport r = report();
        r.route(CallReport.Route.MESSENGER, -1);
        short[] pcm = stereo(100, 1000, 1000);
        // The copy, on the right, mostly missing: what a far side the copy
        // did not reach looks like.
        for (int f = 0; f < 70; f++) {
            pcm[2 * f + 1] = 0;
        }
        r.chunk(pcm, 100, 2);
        String text = r.text();
        assertTrue(text, text.contains("right (the other side, the copy) -35.5 dB (peak -30.3 dB), 70% of it exact zeros"));
        // The other channel had none: nothing said about zeros.
        assertTrue(text, text.contains("left (you, the microphone) -30.3 dB (peak -30.3 dB); "));
    }

    @Test
    public void aWayThatGotNoSoundSaysSoAndAnUnfinishedCallTooSoFar() {
        CallReport r = report();
        r.route(CallReport.Route.CALL_CAPTURE, -1);
        now += 1500;
        String text = r.text();
        assertTrue(text, text.startsWith("Last call: a phone call, incoming. Still being recorded, 1.5 s at 32 kbps so far."));
        assertTrue(text, text.contains("no sound reached the recording this way"));
        assertFalse(text, text.contains("Along the way"));
        assertFalse(text, text.contains("What was playing"));
    }

    @Test
    public void nothingRecordedAtAll() {
        CallReport r = report();
        r.ended();
        assertTrue(r.text(), r.text().contains("How it was recorded:\n  nothing was recorded"));
    }

    @Test
    public void notesAndLooksAroundAreKeptToAFew() {
        CallReport r = report();
        for (int i = 0; i < CallReport.MAX_NOTES + 3; i++) {
            now += 100;
            r.note("audio mode " + (i % 2 == 0 ? 3 : 2));
        }
        for (int i = 0; i < CallReport.MAX_SCENES + 2; i++) {
            r.scene(3, true, CallReport.NOT_ASKED, Collections.emptyList(), Collections.emptyList());
        }
        String text = r.text();
        assertTrue(text, text.contains("    0.1 s  audio mode 3\n"));
        assertTrue(text, text.contains("         and 3 more"));
        assertEquals(text, CallReport.MAX_SCENES, text.split("the copy armed", -1).length - 1);
    }

    @Test
    public void aLookAroundListsWhatPlaysAndCaptures() {
        CallReport r = report();
        now += 3000;
        r.scene(3, false, CallReport.NOT_ASKED,
                Arrays.asList(CallReport.player(1000, "system", 2, 1, 1, 1, 0, 1),
                        CallReport.player(10192, "com.google.android.apps.tachyon", 2, 1, 3, 13, 0x1800, 2)),
                Collections.singletonList(CallReport.capture(2000, "the shell: this recorder", 1, false, 15, null, null)));
        String text = r.text();
        assertTrue(text, text.contains("What was playing and capturing:\n"
                + "    3.0 s  audio mode 3, the copy not armed\n"
                + "         playing: uid 1000 (system): voice call, speech; any app may capture it; AudioTrack; "
                + "flags 0x0; to earpiece\n"
                + "                  uid 10192 (com.google.android.apps.tachyon): voice call, speech; "
                + "NOTHING may capture it; AAudio; flags 0x1800; to speaker\n"
                + "         capturing: uid 2000 (the shell: this recorder): microphone; not silenced; "
                + "from built-in microphone"));
    }

    @Test
    public void aPlayerWhoseFlagsCouldNotBeReadLeavesThemOut() {
        assertEquals("uid 1000 (system): voice call, speech; only the system may capture it; player type unknown; "
                + "to no device Android named", CallReport.player(1000, "system", 2, 1, 2, -1, -1, -1));
    }

    @Test
    public void whoseUidItIs() {
        assertEquals("the shell: this recorder", CallReport.who(2000, 2000, new String[0]));
        assertEquals("system", CallReport.who(1000, 2000, new String[] {"android", "com.android.settings"}));
        assertEquals("phone", CallReport.who(1001, 2000, new String[0]));
        assertEquals("com.whatsapp", CallReport.who(10150, 2000, new String[] {"com.whatsapp"}));
        assertEquals("com.a and 2 more", CallReport.who(10151, 2000, new String[] {"com.a", "com.b", "com.c"}));
        assertEquals("an app", CallReport.who(10152, 2000, new String[0]));
        assertEquals("a system uid", CallReport.who(1068, 2000, new String[0]));
        // Android 12 hides every owner from the shell.
        assertEquals("not named by Android", CallReport.who(-1, 2000, new String[0]));
    }

    @Test
    public void namesForAndroidsNumbers() {
        assertEquals("voice call", CallReport.usage(2));
        assertEquals("usage 99", CallReport.usage(99));
        assertEquals("voice communication", CallReport.source(7));
        assertEquals("voice call", CallReport.source(4));
        assertEquals("NOTHING may capture it", CallReport.capturePolicy(3));
        assertEquals("AAudio", CallReport.playerType(13));
        assertEquals("telephony", CallReport.device(18));
        assertEquals("device 99", CallReport.device(99));
        assertEquals(-120.0, CallReport.db(0), 0);
        assertEquals(0.0, CallReport.db(32768), 1e-9);
    }

    /** A capture made anew every ten seconds for a long call says the same
     *  line again and again: kept once, with how many more and when the last
     *  came, and the notes' room is not used up (review, 2026-11-18). */
    @Test
    public void aNoteRepeatedInARowIsKeptOnceWithItsCount() {
        CallReport r = report();
        r.note("made anew on the call capture, where the call was");
        for (int i = 0; i < 50; i++) {
            now += 10_000;
            r.note("made anew on the call capture, where the call was");
        }
        r.note("a capture read again");
        r.ended();
        String text = r.text();
        assertTrue(text, text.contains("made anew on the call capture, where the call was (and 50 more, the last at "));
        assertTrue(text, text.contains("a capture read again"));
        assertFalse("nothing left out: no \"and N more\" line", text.contains("\n         and "));
    }

    /** A capture that reads once and dies, made anew each slow try: the
     *  routes listed stop at MAX_SEGMENTS, the rest counted (review round
     *  10: ~360 an hour, unbounded). */
    @Test
    public void routesPastTheListAreCountedNotListed() {
        CallReport r = report();
        short[] chunk = new short[2 * 160];
        java.util.Arrays.fill(chunk, (short) 1000);
        for (int i = 0; i < CallReport.MAX_SEGMENTS + 7; i++) {
            r.route(i % 2 == 0 ? CallReport.Route.CALL_CAPTURE : CallReport.Route.PHONE_MIXER, 2);
            r.chunk(chunk, 160, 2);
        }
        r.ended();
        String text = r.text();
        assertTrue(text, text.contains("and 7 more ways after these, not listed"));
    }

    /** A capture made anew that read nothing yet is the same way on: no new
     *  line of "no sound" for each try. */
    @Test
    public void aRouteWithNothingReadYetIsNotSaidAgain() {
        CallReport r = report();
        r.route(CallReport.Route.CALL_CAPTURE, 2);
        for (int i = 0; i < 30; i++) {
            now += 10_000;
            r.route(CallReport.Route.CALL_CAPTURE, 2);
        }
        r.ended();
        String text = r.text();
        assertEquals(text, 1, text.split("the call capture \\(VOICE_CALL\\)", -1).length - 1);
    }

    /** [frames] of one signal copied into both channels, as a phone that
     *  opened the call capture in mono gives it (issue #145). */
    private static short[] oneSignal(int frames, int level) {
        short[] pcm = new short[frames * 2];
        for (int f = 0; f < frames; f++) {
            short v = (short) (f % 3 == 0 ? 0 : (f % 2 == 0 ? level : -level));
            pcm[2 * f] = v;
            pcm[2 * f + 1] = v;
        }
        return pcm;
    }

    @Test
    public void oneSignalInBothChannelsIsSaidAsSuch() {
        CallReport r = report();
        r.route(CallReport.Route.CALL_CAPTURE, 2);
        r.chunk(oneSignal(960, 2000), 960, 2);
        String text = r.text();
        assertTrue(text, text.contains("\n         one signal in both channels: the same sample in each, 100% of the sound"));
    }

    @Test
    public void twoSidesApartAreNotOneSignal() {
        CallReport r = report();
        r.route(CallReport.Route.CALL_CAPTURE, 2);
        r.chunk(stereo(960, 2000, 1500), 960, 2);
        assertFalse(r.text(), r.text().contains("one signal"));
    }

    @Test
    public void silenceIsNotOneSignal() {
        // Every sample zero on both is "silent", said as such; never also
        // "one signal", though its two channels are the same.
        CallReport r = report();
        r.route(CallReport.Route.CALL_CAPTURE, 2);
        r.chunk(new short[960 * 2], 960, 2);
        String text = r.text();
        assertTrue(text, text.contains("left silent: every sample zero; right silent: every sample zero"));
        assertFalse(text, text.contains("one signal"));
    }

    @Test
    public void oneSignalNeedsNearlyAllOfTheSound() {
        // 98% of the frames with sound the same: below ONE_SIGNAL_SHARE.
        CallReport r = report();
        r.route(CallReport.Route.CALL_CAPTURE, 2);
        short[] pcm = new short[1000 * 2];
        for (int f = 0; f < 1000; f++) {
            pcm[2 * f] = 1000;
            pcm[2 * f + 1] = (short) (f < 20 ? 999 : 1000);
        }
        r.chunk(pcm, 1000, 2);
        assertFalse(r.text(), r.text().contains("one signal"));
        CallReport r2 = report();
        r2.route(CallReport.Route.CALL_CAPTURE, 2);
        for (int f = 0; f < 1000; f++) {
            pcm[2 * f + 1] = (short) (f < 10 ? 999 : 1000);
        }
        r2.chunk(pcm, 1000, 2);
        assertTrue(r2.text(), r2.text().contains("one signal in both channels: the same sample in each, 99% of the sound"));
    }

    @Test
    public void aMonoCallCaptureSaysItsFormAndOneLevel() {
        CallReport r = report();
        r.route(CallReport.Route.callCapture(CallForm.MONO), 2);
        r.chunk(oneSignal(960, 3277), 960, 2);
        String text = r.text();
        assertTrue(text, text.contains("    0.0 s  the call capture in mono (VOICE_CALL, 16 kHz), audio mode 2\n"
                + "         both channels (mono) "));
        // Its two channels are the recorder's own copy: nothing more to say.
        assertFalse(text, text.contains("one signal"));
        assertFalse(text, text.contains("right"));
    }

    @Test
    public void aCaptureSaysTheFormatAndroidOpenedAgainstTheOneAsked() {
        assertEquals("uid 2000 (the shell: this recorder): voice call; not silenced; from telephony; "
                        + "opened 48000 Hz mono, asked 48000 Hz stereo",
                CallReport.capture(2000, "the shell: this recorder", 4, false, 18, new CallReport.Format(48000, 1),
                        new CallReport.Format(48000, 2)));
        // The same both ways: said once.
        assertEquals("uid 10249 (com.whatsapp): voice communication; not silenced; from built-in microphone; "
                        + "opened 16000 Hz mono",
                CallReport.capture(10249, "com.whatsapp", 7, false, 15, new CallReport.Format(16000, 1),
                        new CallReport.Format(16000, 1)));
        // Not named by Android: nothing said of it.
        assertEquals("uid 2000 (shell): voice call; not silenced; from telephony",
                CallReport.capture(2000, "shell", 4, false, 18, null, null));
    }

    @Test
    public void aLookSaysWhereTheCallIsHeard() {
        CallReport r = report();
        r.scene(2, false, 2, Collections.emptyList(), Collections.emptyList());
        r.scene(2, false, -1, Collections.emptyList(), Collections.emptyList());
        r.scene(2, false, CallReport.NOT_ASKED, Collections.emptyList(), Collections.emptyList());
        String text = r.text();
        assertTrue(text, text.contains("audio mode 2, the copy not armed, heard through speaker\n"));
        assertTrue(text, text.contains("audio mode 2, the copy not armed, heard through no device Android named\n"));
        assertTrue(text, text.contains("audio mode 2, the copy not armed\n"));
    }
}
