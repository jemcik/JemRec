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

    @Test
    public void whereTheCallIsHeardIsNotedEachTimeItChanges() {
        CallReport r = report();
        r.route(CallReport.Route.MESSENGER, -1);
        now += 1000;
        r.heardThrough(1);
        now += 1000;
        r.heardThrough(1);
        now += 73_600;
        r.heardThrough(2);
        now += 14_400;
        r.heardThrough(1);
        now += 1000;
        r.heardThrough(-1);
        String text = r.text();
        assertTrue(text, text.contains("Along the way:\n"
                + "    1.0 s  heard through earpiece\n"
                + "   75.6 s  heard through speaker\n"
                + "   90.0 s  heard through earpiece\n"
                + "   91.0 s  heard through no device Android named"));
    }

    /** [seconds] of 20 ms blocks into [level]: a square wave at [voiceRms]
     *  for ten blocks, then five of a faint hiss at RMS 3 (-80.8 dBFS); the
     *  other side all zeros, or at RMS 3277 (-20 dBFS) if [theyTalk]. */
    private static void speak(MicLevel level, double seconds, int voiceRms, boolean theyTalk) {
        short[] mine = new short[960];
        short[] theirs = new short[1920];
        if (theyTalk) {
            Arrays.fill(theirs, (short) 3277);
        }
        for (int b = 0; b < seconds * 50; b++) {
            int amplitude = b % 15 < 10 ? voiceRms : 3;
            for (int i = 0; i < mine.length; i++) {
                mine[i] = (short) (i % 2 == 0 ? amplitude : -amplitude);
            }
            level.level(mine, theirs, 960, -120);
        }
    }

    @Test
    public void yourSideRaisedSaysByHowMuchAndHowItCameIn() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        speak(level, 8, 328, false); // -40 dBFS
        String text = r.text();
        assertTrue(text, text.matches("(?s).*\nYour side: raised by up to \\+1[0-8]\\.\\d dB, \\+\\d+\\.\\d dB on average"
                + " while you spoke; your voice came in at -40\\.0 dB, heard alone for \\d+\\.\\d s(\n.*)?"));
        // Their side never sounded: nothing to say of it.
        assertFalse(text, text.contains("Their side"));
        // The other side all zeros: their voice could not be told from yours.
        assertTrue(text, text.contains("         nothing came from the other side, so the raise could not stand"
                + " aside for their voice: any of it your microphone heard, as on speaker, was raised with yours"));
    }

    @Test
    public void yourSideRaisedWithTheOtherSideHeardSaysNothingOfThem() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.PHONE_MIXER, 3);
        speak(level, 1, 328, true);
        speak(level, 8, 328, false);
        String text = r.text();
        assertTrue(text, text.contains("Your side: raised by up to +"));
        assertFalse(text, text.contains("nothing came from the other side"));
    }

    @Test
    public void yourSideAsLoudAsTheTargetIsNotRaised() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        speak(level, 8, 3277, false); // -20 dBFS
        assertTrue(r.text(), r.text().contains("\nYour side: not raised; your voice came in at -20.0 dB"));
        assertFalse(r.text(), r.text().contains("nothing came from the other side"));
    }

    /** [seconds] of the other side talking, a square wave at [theirRms] in
     *  both channels, into [level] as Voip.Capture gives it: your side a
     *  faint hiss, levelled, then theirs balanced. */
    private static void answer(MicLevel level, double seconds, int theirRms) {
        short[] mine = new short[960];
        short[] theirs = new short[1920];
        for (int b = 0; b < seconds * 50; b++) {
            for (int i = 0; i < mine.length; i++) {
                mine[i] = (short) (i % 2 == 0 ? 3 : -3);
                theirs[2 * i] = theirs[2 * i + 1] = (short) (i % 2 == 0 ? theirRms : -theirRms);
            }
            level.level(mine, theirs, 960, -120);
            level.balance(theirs, 960);
        }
    }

    @Test
    public void theirSideBroughtDownSaysByHowMuch() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        speak(level, 8, 328, false); // you at -40 dBFS, raised to -25
        answer(level, 8, 5827); // them at -15 dBFS: 10 dB over -25
        String text = r.text();
        assertTrue(text, text.matches("(?s).*\nYour side: raised by up to \\+1[0-8]\\.\\d dB.*\n"
                + "Their side: brought down by up to 10\\.0 dB to meet yours, \\d\\.\\d dB on average while they spoke;"
                + " their voice came in at -15\\.0 dB, your microphone at -80\\.8 dB while they spoke(\n.*)?"));
    }

    @Test
    public void theirSideAsLoudAsYoursIsNotBroughtDown() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        speak(level, 8, 3277, false); // you at -20 dBFS
        answer(level, 8, 4125); // them at -18 dBFS
        assertTrue(r.text(), r.text().contains("\nTheir side: not brought down; their voice came in at -18.0 dB,"
                + " your microphone at -80.8 dB while they spoke"));
    }

    @Test
    public void theirSideWithNoMicrophoneSaysNothingOfIt() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        short[] theirs = new short[1920];
        for (int b = 0; b < 400; b++) {
            for (int i = 0; i < 960; i++) {
                theirs[2 * i] = theirs[2 * i + 1] = (short) (i % 2 == 0 ? 4125 : -4125);
            }
            level.balance(theirs, 960); // the microphone dropped: only their side read
        }
        String text = r.text();
        assertTrue(text, text.contains("\nTheir side: not brought down; their voice came in at -18.0 dB"));
        assertFalse(text, text.contains("your microphone"));
    }

    @Test
    public void yourSideNeverHeardSaysSo() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        speak(level, 4, 3, false); // a faint hiss, no voice
        assertTrue(r.text(), r.text().contains(
                "\nYour side: not raised; no voice of yours heard with the other side quiet"));
    }

    @Test
    public void aMicrophoneThatGaveNothingSaysNothingOfYourSide() {
        // Given back to the call app from the start, or never opened: the
        // report's other lines say so, and there was nothing to raise.
        CallReport r = report();
        r.levelled(new MicLevel(48_000));
        r.route(CallReport.Route.MESSENGER, -1);
        assertFalse(r.text(), r.text().contains("Your side"));
    }

    @Test
    public void whereTheCallIsHeardTakesSixNotesAtMost() {
        // A Bluetooth link dropping again and again: the failures' notes
        // keep their room.
        CallReport r = report();
        for (int i = 0; i < 10; i++) {
            now += 1000;
            r.heardThrough(i % 2 == 0 ? 7 : 2); // a Bluetooth headset, the speaker
        }
        now += 1000;
        r.note("the microphone's record failed (read -6): opened again");
        String text = r.text();
        assertEquals(text, 6, text.split("heard through", -1).length - 1);
        assertTrue(text, text.contains("  the microphone's record failed (read -6): opened again\n"
                + "         and where it was heard changed 4 times more"));
    }

    @Test
    public void aCallCaptureAloneSaysNothingOfYourSide() {
        // The microphone is not in it: the call capture has both sides.
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.CALL_CAPTURE, -1);
        speak(level, 8, 328, false);
        assertFalse(r.text(), r.text().contains("Your side"));
        // And none for a call the answering machine answered: no leveller.
        CallReport machine = report();
        machine.route(CallReport.Route.PHONE_MIXER, 3);
        assertFalse(machine.text(), machine.text().contains("Your side"));
    }
}
