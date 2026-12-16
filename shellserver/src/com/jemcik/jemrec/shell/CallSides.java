package com.jemcik.jemrec.shell;

/**
 * A phone call's two sides balanced where the call capture keeps them apart
 * (1.18.2, issue #198): the same leveller as a messenger call's (MicLevel),
 * fed the call capture's left - your side, what the phone sends - and its
 * right - theirs, what it receives. Plain Java, tested (CallSidesTest);
 * CallCapture runs it on each read in stereo.
 *
 * WHY. On the Honor a phone call's capture holds the two sides apart, you on
 * the left (ARCHITECTURE, "Two channels"), and in its 6 latest phone calls
 * your side was 3.6 to 10.2 dB under theirs, 7.8 at the median (ffmpeg
 * ebur128, 2026-12-15): #198's complaint, on phone calls, which no leveller
 * reached - MicLevel ran only on the mixer's captures. BCR records the two
 * sides apart where a phone allows it and leaves the balance to Audacity
 * (BCR #410, #566); CallVault #86 asks for it, unanswered.
 *
 * ONE SIGNAL, LEFT ALONE. A Pixel gives one mix of both sides in both
 * channels (issue #20), and a OnePlus gave only its owner's voice in both
 * (#145): nothing there can be balanced, and levelling one as "yours" and
 * the same as "theirs" would only move the two apart. So nothing is changed
 * until DECIDE_S of sound has come, and then only where it is two sides: by
 * the report's own rule (CallReport.oneSignal) - one signal is the same
 * sample in both channels in nearly every frame with sound, two sides
 * almost never.
 *
 * THE CALL CAPTURE'S OWN. The left is what the phone sends. Whether its
 * own echo canceller has taken their voice out of it was not measured:
 * MicLevel brings down only what rises and falls with their side, and the
 * report says what it found. Both sides come in the same read: none of
 * theirs is ahead (-120 dB). Its
 * reads are 1024 frames, 21.3 ms, where the mixer's are 20 ms: MicLevel's
 * windows are in seconds; its few counts in blocks come 7% longer. No line
 * up (EchoLineUp): the two come from one clock, in step.
 */
final class CallSides {

    /** Sound heard before the two channels are taken for two sides or one
     *  signal, seconds. */
    static final double DECIDE_S = 1;
    /** No other side is waiting to be read: both come in each read. */
    private static final double NOTHING_AHEAD_DB = -120;

    private enum Seen { NOT_YET, APART, ONE_SIGNAL }

    private final MicLevel level;
    private final long decideFrames;
    private long sound;
    private long same;
    private Seen seen = Seen.NOT_YET;
    private short[] mine = new short[0];
    private short[] theirs = new short[0];

    /** For a call capture just started in stereo. The leveller is left as it
     *  is until the two channels are taken for two sides: reset here, on a
     *  move back from the mixer, it lost what the report says of the mixer's
     *  stretch and undid the line-up on the mixer's last read, which the
     *  encoder thread was still in (review, 2026-12-15). */
    CallSides(MicLevel level, int rate) {
        this.level = level;
        this.decideFrames = Math.round(rate * DECIDE_S);
    }

    /** [frames] interleaved stereo frames of [pcm], your side on the left,
     *  theirs on the right: levelled in place where they are apart. */
    void process(short[] pcm, int frames) {
        if (frames <= 0) {
            return;
        }
        if (seen == Seen.NOT_YET) {
            for (int i = 0; i < frames; i++) {
                short left = pcm[2 * i];
                short right = pcm[2 * i + 1];
                if (left != 0 || right != 0) {
                    sound++;
                    if (left == right) {
                        same++;
                    }
                }
            }
            if (sound < decideFrames) {
                return;
            }
            seen = CallReport.oneSignal(sound, same) ? Seen.ONE_SIGNAL : Seen.APART;
            if (seen == Seen.APART) {
                // Your level learnt again, as a capture made anew is (at
                // its first read, Voip.Capture.read); theirs too after the
                // mixer's. Both sides went out as they came until now: the
                // leveller starts from there.
                level.reset(MicLevel.Feed.CALL, true);
            }
        }
        if (seen != Seen.APART) {
            return;
        }
        if (mine.length < frames) {
            mine = new short[frames];
            theirs = new short[2 * frames];
        }
        for (int i = 0; i < frames; i++) {
            mine[i] = pcm[2 * i];
            theirs[2 * i] = pcm[2 * i + 1];
            theirs[2 * i + 1] = pcm[2 * i + 1];
        }
        level.level(mine, theirs, frames, NOTHING_AHEAD_DB);
        level.balance(theirs, frames);
        for (int i = 0; i < frames; i++) {
            pcm[2 * i] = mine[i];
            pcm[2 * i + 1] = theirs[2 * i];
        }
    }

    /** Whether the two channels were taken for two sides; false until said. */
    boolean apart() {
        return seen == Seen.APART;
    }

    /** Whether they were taken for one signal; false until said. */
    boolean oneSignal() {
        return seen == Seen.ONE_SIGNAL;
    }
}
