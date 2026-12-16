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
    public void theCutAtItsMostSaysSo() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        speak(level, 8, 328, false); // you at -40 dBFS, raised to -25
        answer(level, 8, 23197); // them at -3 dBFS: 22 dB over you
        String text = r.text();
        assertTrue(text, text.contains("\nTheir side: brought down by up to 18.0 dB to meet yours, "));
        assertTrue(text, text.contains(" dB on average while they spoke, 18 dB at most; their voice came in at -3.0 dB"));
        assertFalse(text, text.contains("never under"));
    }

    @Test
    public void theCutHeldAtMinus31SaysSo() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        speak(level, 8, 58, false); // you at -55 dBFS, raised +18 to -37
        answer(level, 8, 3277); // them at -20 dBFS: brought to -31, not -37
        String text = r.text();
        assertTrue(text, text.contains("\nTheir side: brought down by up to 11.0 dB to meet yours, "));
        assertTrue(text, text.contains(" dB on average while they spoke, never under -31 dB for a voice of yours"
                + " the raise could not bring up; their voice came in at -20.0 dB"));
        assertFalse(text, text.contains("at most"));
    }

    @Test
    public void theirVoiceInYourMicrophoneSaysHowFarItWasBroughtDown() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        speak(level, 8, 328, false); // you at -40 dBFS, raised to -25
        // Them at -15 and -21 by turns of half a second, each block 0, 0.9 or
        // 1.9 dB under that, -17.9 dBFS: cut 7 to meet you. Their voice back
        // in your microphone 6 dB under their copy, rising and falling with
        // it, and 6.9 under the loudest of the copy's block at the delay and
        // those either side (MicLevel's heardDb): brought down by -6.9 + 7 +
        // 14 = 14 dB, to 14 dB under their side in the file.
        // Noise-like, each sample at the block's level with a sign of its
        // own: one sign each sample is a tone, at 24 kHz, and a tone teaches
        // no coupling (MicLevel.TONE_SPREAD).
        short[] mine = new short[960];
        short[] theirs = new short[1920];
        java.util.Random signs = new java.util.Random(7);
        for (int b = 0; b < 400; b++) {
            // A little louder and softer each block, as a voice is: a level
            // held still is a ring's, which teaches nothing (MicLevel.HELD_DB).
            int copy = (b % 50 < 25 ? 5827 : 2920) * (10 - b % 3) / 10;
            for (int i = 0; i < mine.length; i++) {
                int sign = signs.nextBoolean() ? 1 : -1;
                mine[i] = (short) (sign * copy / 2);
                theirs[2 * i] = theirs[2 * i + 1] = (short) (sign * copy);
            }
            level.level(mine, theirs, 960, -120);
            level.balance(theirs, 960);
        }
        String text = r.text();
        assertTrue(text, text.matches("(?s).*\nTheir voice in your microphone: brought down by up to 14\\.\\d dB,"
                + " \\d+\\.\\d dB on average while they spoke; your microphone 6\\.9 dB under the loudest of their"
                + " side while they spoke, rising and falling with it at r 1\\.00 \\(theirs from 0\\.50\\);"
                + " you heard over them for 0\\.0 s(\n.*)?"));
    }

    @Test
    public void aRouteChangeKeepsWhatWasBroughtDownAndLearnsTheRestAgain() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        speak(level, 8, 328, false);
        short[] mine = new short[960];
        short[] theirs = new short[1920];
        java.util.Random signs = new java.util.Random(9);
        for (int b = 0; b < 400; b++) {
            // A little louder and softer each block, as a voice is: a level
            // held still is a ring's, which teaches nothing (MicLevel.HELD_DB).
            int copy = (b % 50 < 25 ? 5827 : 2920) * (10 - b % 3) / 10;
            for (int i = 0; i < mine.length; i++) {
                int sign = signs.nextBoolean() ? 1 : -1;
                mine[i] = (short) (sign * copy / 2);
                theirs[2 * i] = theirs[2 * i + 1] = (short) (sign * copy);
            }
            level.level(mine, theirs, 960, -120);
            level.balance(theirs, 960);
        }
        // To the earpiece: how loud their voice comes back is learnt again,
        // and the old route's is not said beside the new one's.
        level.relearn();
        String text = r.text();
        assertTrue(text, text.matches("(?s).*\nTheir voice in your microphone: brought down by up to 14\\.\\d dB,"
                + " \\d+\\.\\d dB on average while they spoke; you heard over them for 0\\.0 s(\n.*)?"));
    }

    @Test
    public void yourMicrophoneNotFollowingThemIsNotBroughtDown() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        speak(level, 8, 328, false);
        // Your microphone a hiss at -80.8, theirs at -15 and noise-like (one
        // sign each sample is a tone, which teaches no coupling), a little
        // softer in two blocks of three (a level held still teaches none
        // either).
        short[] mine = new short[960];
        short[] theirs = new short[1920];
        java.util.Random signs = new java.util.Random(8);
        for (int b = 0; b < 400; b++) {
            for (int i = 0; i < mine.length; i++) {
                mine[i] = (short) (i % 2 == 0 ? 3 : -3);
                int copy = 5827 * (10 - b % 3) / 10;
                theirs[2 * i] = theirs[2 * i + 1] = (short) (signs.nextBoolean() ? copy : -copy);
            }
            level.level(mine, theirs, 960, -120);
            level.balance(theirs, 960);
        }
        // Their copy rising and falling, your microphone not with it: r under
        // the bar.
        assertTrue(r.text(), r.text().matches("(?s).*\nTheir voice in your microphone: not brought down; your"
                + " microphone 65\\.8 dB under the loudest of their side while they spoke, rising and falling with"
                + " it at r -?0\\.[0-4]\\d \\(theirs from 0\\.50\\); you heard over them for 0\\.0 s(\n.*)?"));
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

    /** [seconds] of a call through [up]: their voice as [copy], back in your
     *  microphone [lagMs] later, upside down, 14 dB under. */
    private static void lineUpCall(EchoLineUp up, double seconds, double lagMs) {
        int n = (int) (seconds * 48_000);
        double[] copy = LagSearchTest.talker(n, -20, 31, 48_000);
        lineUpCall(up, copy, Double.isNaN(lagMs) ? new double[n] : LagSearchTest.echo(copy, lagMs, 14, true, 48_000));
    }

    /** Their [copy] through [up], and in your microphone [back] of it. */
    private static void lineUpCall(EchoLineUp up, double[] copy, double[] back) {
        int n = copy.length;
        double[] mic = LagSearchTest.plus(back, LagSearchTest.noise(n, -60, 32));
        short[] mine = new short[960];
        short[] theirs = new short[1920];
        for (int at = 0; at + 960 <= n; at += 960) {
            for (int i = 0; i < 960; i++) {
                mine[i] = (short) Math.round(mic[at + i]);
                theirs[2 * i] = theirs[2 * i + 1] = (short) Math.round(copy[at + i]);
            }
            up.feed(mine, true, theirs, 960);
            up.apply(mine, theirs, 960);
        }
    }

    @Test
    public void theirSideLinedUpSaysByHowMuchAndWhen() {
        EchoLineUp up = new EchoLineUp(48_000, Runnable::run);
        lineUpCall(up, 14, 73.98);
        String line = CallReport.lineUp(up);
        assertTrue(line, line.matches("Lined up: their side 74\\.0 ms later, onto their voice in your microphone"
                + " \\(upside down\\), first \\d+\\.\\d s into the mixer's capture; found in \\d+ of \\d+ searches, the last at 74\\.0 ms\n"));
    }

    @Test
    public void yourSideLinedUpSaysSo() {
        EchoLineUp up = new EchoLineUp(48_000, Runnable::run);
        lineUpCall(up, 14, -40);
        assertTrue(CallReport.lineUp(up), CallReport.lineUp(up).startsWith(
                "Lined up: your side 40.0 ms later, onto their voice in your microphone (upside down), first "));
    }

    @Test
    public void noEchoSaysNothingWasLinedUp() {
        EchoLineUp up = new EchoLineUp(48_000, Runnable::run);
        lineUpCall(up, 8, Double.NaN);
        assertTrue(CallReport.lineUp(up), CallReport.lineUp(up).matches("Lined up: nothing, their voice not found"
                + " in your microphone 20 ms or more from their side; found in 0 of \\d+ searches; the last search's"
                + " best -?\\d+\\.\\d ms off at -?0\\.\\d\\d, \\d+\\.\\d times the rest, the closest copy"
                + " -?\\d+\\.\\d ms off at 0\\.\\d\\d\n"));
    }

    @Test
    public void anEchoUnderTwentyMsSaysWhereTheClosestCopyWas() {
        // The speaker's 4.4 ms: not moved, and the report says why.
        EchoLineUp up = new EchoLineUp(48_000, Runnable::run);
        lineUpCall(up, 8, 4.4);
        String line = CallReport.lineUp(up);
        assertTrue(line, line.startsWith("Lined up: nothing, their voice not found in your microphone 20 ms or more"));
        assertTrue(line, line.matches("(?s).*, the closest copy 4\\.4 ms off at 0\\.\\d\\d\n"));
    }

    @Test
    public void backToNoneAfterARouteChangeSaysSo() {
        EchoLineUp up = new EchoLineUp(48_000, Runnable::run);
        lineUpCall(up, 14, 73.98);
        up.relearn();
        lineUpCall(up, 3, Double.NaN);
        assertTrue(CallReport.lineUp(up), CallReport.lineUp(up).startsWith("Lined up: nothing now, the two as"
                + " captured since the last change of route or capture, first "));
        assertTrue(CallReport.lineUp(up), CallReport.lineUp(up).contains(", moved 2 times; found in "));
    }

    @Test
    public void aMoveWaitingForQuietSaysWhereItIsGoing() {
        // Their side never quiet: the lag settles, the move waits (10 s).
        double[] copy = hissy(10, 33);
        EchoLineUp up = new EchoLineUp(48_000, Runnable::run);
        lineUpCall(up, copy, LagSearchTest.echo(copy, 73.98, 14, true, 48_000));
        String line = CallReport.lineUp(up);
        assertTrue(line, line.startsWith("Lined up: nothing yet, their side to go 74.0 ms later, waiting for a quiet"
                + " moment; found in "));
    }

    /** [seconds] of their voice over a hiss that is never quiet. */
    private static double[] hissy(double seconds, long seed) {
        int n = (int) (seconds * 48_000);
        return LagSearchTest.plus(LagSearchTest.talker(n, -20, seed, 48_000), LagSearchTest.noise(n, -30, seed + 1));
    }

    @Test
    public void aMoveBackWaitingForQuietSaysWhereItIsAndWhereTo() {
        // Lined up at the ear, then the speaker: back to none once quiet.
        EchoLineUp up = new EchoLineUp(48_000, Runnable::run);
        lineUpCall(up, 14, 73.98);
        up.relearn();
        double[] copy = hissy(1, 36);
        lineUpCall(up, copy, new double[copy.length]);
        String line = CallReport.lineUp(up);
        assertTrue(line, line.startsWith("Lined up: their side 74.0 ms later (upside down), going to none, waiting"
                + " for a quiet moment, first "));
    }

    @Test
    public void aLagSettledAndDroppedBeforeItsMoveSaysSo() {
        // Settled with their side never quiet, then the route changed.
        EchoLineUp up = new EchoLineUp(48_000, Runnable::run);
        double[] copy = hissy(10, 37);
        lineUpCall(up, copy, LagSearchTest.echo(copy, 73.98, 14, true, 48_000));
        assertEquals(74.0, up.targetMs(), 0.05);
        up.relearn();
        double[] more = hissy(1, 39);
        lineUpCall(up, more, new double[more.length]);
        String line = CallReport.lineUp(up);
        assertTrue(line, line.startsWith("Lined up: nothing, a lag found and settled on, then dropped by a change of"
                + " route or capture before a quiet moment; found in "));
    }

    @Test
    public void foundButNeverAtOneLagSaysSo() {
        // Their voice back at another lag every 2 s: found, never settled.
        int n = 14 * 48_000;
        double[] copy = LagSearchTest.talker(n, -20, 35, 48_000);
        double[] back = new double[n];
        double[] lags = {40, 95, 150, 205};
        for (int k = 0; k < lags.length; k++) {
            double[] at = LagSearchTest.echo(copy, lags[k], 14, true, 48_000);
            for (int i = 0; i < n; i++) {
                if ((i / (2 * 48_000)) % lags.length == k) {
                    back[i] = at[i];
                }
            }
        }
        EchoLineUp up = new EchoLineUp(48_000, Runnable::run);
        lineUpCall(up, copy, back);
        String line = CallReport.lineUp(up);
        assertTrue(line, line.startsWith("Lined up: nothing, their voice found in your microphone 20 ms or more"
                + " from their side, but not at one lag in 4 of 5 searches; found in "));
    }

    @Test
    public void aSearchThatFailedFirstSaysSo() {
        EchoLineUp up = new EchoLineUp(48_000, task -> {
            throw new java.util.concurrent.RejectedExecutionException("gone");
        });
        lineUpCall(up, 4, 73.98);
        assertEquals("Lined up: nothing; the search failed, none made after it:"
                + " java.util.concurrent.RejectedExecutionException: gone\n", CallReport.lineUp(up));
    }

    @Test
    public void noSearchSaysNothingOfLiningUp() {
        // Their side never sounded for 2 s: no line, in the report neither.
        assertEquals("", CallReport.lineUp(new EchoLineUp(48_000, Runnable::run)));
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.MESSENGER, -1);
        speak(level, 8, 328, false);
        assertFalse(r.text(), r.text().contains("Lined up"));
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
    public void aCallCaptureNeverLevelledSaysNothingOfYourSide() {
        // One signal in both channels, never fed to the leveller (CallSides):
        // nothing of your side to say. Until 1.18.2 no call capture was
        // levelled; one with its sides apart is now, and says so
        // (aPhoneCallsSidesLevelledOnTheCallCaptureAreSaid).
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.CALL_CAPTURE, -1);
        r.chunk(new short[] {5, 5, -7, -7}, 2, 2);
        assertFalse(r.text(), r.text().contains("Your side"));
        // And none for a call the answering machine answered: no leveller.
        CallReport machine = report();
        machine.route(CallReport.Route.PHONE_MIXER, 3);
        assertFalse(machine.text(), machine.text().contains("Your side"));
    }

    /** [pcm], interleaved stereo, through [loudness] in reads of 1024 frames. */
    private static void raise(Loudness loudness, short[] pcm) {
        short[] block = new short[2048];
        for (int at = 0; at + 2048 <= pcm.length; at += 2048) {
            System.arraycopy(pcm, at, block, 0, 2048);
            loudness.process(block, 1024);
        }
    }

    @Test
    public void aQuietCallRaisedSaysByHowMuchAndWhereItCameAndWent() {
        CallReport r = report();
        Loudness loudness = new Loudness(48_000);
        r.raised(loudness);
        r.route(CallReport.Route.MESSENGER, -1);
        raise(loudness, LoudnessTest.call(40, 4, -21, -21, 1));
        String text = r.text();
        assertTrue(text, text.matches("(?s).*\nMade louder: by up to \\+[4-7]\\.\\d dB as a whole, \\+[4-7]\\.\\d dB at the end;"
                + " it came in at -2[3-5]\\.\\d LUFS, saved at -1[89]\\.\\d LUFS, the last 30 s at -1[789]\\.\\d LUFS(; peaks held under -2 dBTP in \\d+\\.\\d% of it)?(\n.*)?"));
    }

    @Test
    public void aLoudCallSaysItWasLoudEnough() {
        CallReport r = report();
        Loudness loudness = new Loudness(48_000);
        r.raised(loudness);
        r.route(CallReport.Route.CALL_CAPTURE, 2);
        raise(loudness, LoudnessTest.call(20, 4, -12, -12, 2));
        assertTrue(r.text(), r.text().matches("(?s).*\nMade louder: no; it came in at -1[45]\\.\\d LUFS, loud enough(\n.*)?"));
    }

    @Test
    public void aCallTooShortToMeasureSaysSo() {
        CallReport r = report();
        Loudness loudness = new Loudness(48_000);
        r.raised(loudness);
        r.route(CallReport.Route.CALL_CAPTURE, 2);
        raise(loudness, LoudnessTest.call(2, 4, -30, -30, 3));
        assertTrue(r.text(), r.text().contains("\nMade louder: no; it came in at -3"));
        assertTrue(r.text(), r.text().endsWith(" LUFS, too little sound to measure"));
        // Nothing read yet: no line at all.
        CallReport empty = report();
        empty.raised(new Loudness(48_000));
        assertFalse(empty.text(), empty.text().contains("Made louder"));
    }

    /** Hiss alone, over -50 already: not raised, and said why. */
    @Test
    public void aNoisyCallSaysItsNoiseHeldIt() {
        CallReport r = report();
        Loudness loudness = new Loudness(48_000);
        r.raised(loudness);
        r.route(CallReport.Route.CALL_CAPTURE, 2);
        short[] l = MicLevelTest.pcm(MicLevelTest.noise(20 * 48_000, -40, 30));
        short[] pcm = new short[2 * l.length];
        for (int i = 0; i < l.length; i++) {
            pcm[2 * i] = l[i];
            pcm[2 * i + 1] = l[i];
        }
        raise(loudness, pcm);
        assertTrue(r.text(), r.text().endsWith(" LUFS, its noise too loud to raise"));
    }

    /** A phone call on the call capture with its sides apart says how they
     *  were levelled, as one through the mixer does; one signal in both
     *  channels, never fed, says nothing of it. */
    @Test
    public void aPhoneCallsSidesLevelledOnTheCallCaptureAreSaid() {
        CallReport r = report();
        MicLevel level = new MicLevel(48_000);
        r.levelled(level);
        r.route(CallReport.Route.CALL_CAPTURE, 2);
        CallSides sides = new CallSides(level, 48_000);
        short[] pcm = LoudnessTest.call(30, 4, -30, -22, 4);
        short[] block = new short[2048];
        for (int at = 0; at + 2048 <= pcm.length; at += 2048) {
            System.arraycopy(pcm, at, block, 0, 2048);
            sides.process(block, 1024);
        }
        String text = r.text();
        assertTrue(text, text.contains("\nYour side: raised by up to +"));
        assertTrue(text, text.contains("\nTheir side: "));

        CallReport one = report();
        one.levelled(new MicLevel(48_000));
        one.route(CallReport.Route.CALL_CAPTURE, 2);
        assertFalse(one.text(), one.text().contains("Your side"));
    }
}
