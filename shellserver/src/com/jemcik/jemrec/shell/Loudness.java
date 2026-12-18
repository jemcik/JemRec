package com.jemcik.jemrec.shell;

/**
 * A whole recording raised to a speech loudness where it comes in quiet
 * (1.18.2, issue #198): the last step before the encoder, on every call -
 * phone, messenger, the answering machine's messages. Plain Java, tested
 * (LoudnessTest); Louder puts it in the recording.
 *
 * WHY. Listened to beside a video on the same Mac at the same volume, every
 * recording sounded quiet (the Honor's owner, 2026-12-15). Measured with
 * ffmpeg's ebur128 (ITU-R BS.1770) on the Honor's 6 latest phone calls and 6
 * latest WhatsApp calls: -15.5 to -22.5 LUFS and -17.4 to -23.9; a Redmi Note
 * 10T's report gave its mono capture at -32.9 dB, pauses included (discussion
 * #74). AES TD1008 (2021) recommends -18 LUFS for speech streams; YouTube
 * turns a louder video down, never up, by a mastering engineer's reading of
 * its Stats for nerds (productionadvice.co.uk), how far it does not say.
 * Other recorders leave it: BCR saves what Android gives and suggests
 * Audacity (BCR #410, #566); ShizuCallRecorder levels each side toward -22.3
 * dBFS, and its "Recorded audio volume / gain is extremely low" (#142) was
 * closed unanswered; CallVault has no gain (its #86 asks for leveling).
 *
 * HOW. The loudness as it comes is measured as BS.1770 does (-5, 2023; its
 * gating unchanged): each channel K-weighted (MicLevel.KWeight), the two
 * powers summed, over 400 ms blocks every 100 ms, gated at -70 LUFS and then
 * 10 LU under the mean - over the last WINDOW_S. Measured over the whole call
 * so far, one loud hello held the gain back for minutes: the P7 ear call
 * (WhatsApp, the Honor, 2026-12-15) measured -16.6 LUFS over its first 5 s,
 * then mostly -23 to -29 (its 3-second loudness after 8 s, the middle 80%,
 * ffmpeg), and came out at -19.7, its gain +1.6 dB at 10 s and +4.8 only at
 * 135; over 30 s it came out at -18.5, and another quiet call at -18.5 for
 * -19.5. Over 10 s, -18.0 and -18.2, but the gain swung 7.5 dB within a call
 * (those before the ceiling and the guard below; with them, over 30 s, -18.7
 * and -18.6). The cost of the window: a call loud as a whole has its quieter
 * half-minutes raised - one at -17.4 LUFS by up to 3.4 dB, coming out at
 * -17.0.
 * - The gain is TARGET_LUFS less it: never under 0 dB - a call loud
 *   enough throughout is saved as it came, sample for sample,
 *   delayFrames() late - and never over MAX_GAIN_DB.
 * - Nothing moves until HEARD_S of the gated blocks are in: a hello or a
 *   ring is not the call's level.
 * - The noise under it is raised to QUIET_LUFS at most, as WebRTC's AGC2
 *   keeps its output's noise under -50 dBFS (LimitGainByNoise): the noise
 *   is the window's quietest FLOOR_S of sound heard RUN_S without a
 *   pause (LONG_S once a quarter of the call is silence, until it is
 *   under SILENT_SHARE_OFF), silence left out - or none at all where
 *   the call's quiet is silence (MUTED_LUFS).
 *   Capped by the whole loudness instead, hiss alone at -38 LUFS was
 *   raised 12 dB (review, 2026-12-15).
 * - The gain never takes the last SHORT_S as they came, ungated (EBU's
 *   short-term), past TARGET_LUFS + SHORT_OVER_LU, as ffmpeg's loudnorm
 *   follows the short-term loudness in its dynamic mode. The window lags the
 *   present: after 40 s of noise a voice came out at -14 to -16 for 20 s
 *   (review, simulated); without it LoudnessTest's voice after noise reached
 *   -13.0 over 3 s, and of two talkers 13 dB apart in one signal the louder
 *   -12.9. Its own measure takes SHORT_S to catch up with a louder sound;
 *   the ceiling holds the peaks meanwhile.
 * - It rises at most RISE_DB_PER_S, as WebRTC's AGC2 does
 *   (max_gain_change_db_per_second), and falls at once, across one read: a
 *   gain left high hands the limiter whole words. The measure moves slowly
 *   enough that it never fell faster than 2 dB a second in the three
 *   Honor calls above (the same with a 6 or 2 dB/s fall: the sharpest
 *   drops were the limiter's).
 * - Where it raises, no true peak goes past CEILING_DBTP - neither channel,
 *   nor the two mixed as JemRec plays both sides in both ears ((L + R) /
 *   sqrt 2, BothEars): EBU Tech 3344 asks for a -2 dBTP limiter before the
 *   encoder, lower at low bitrates, and Android's libopus, built in fixed
 *   point, cuts flat a sample it reconstructs past full scale (no soft
 *   clip: opus_decoder.c). Raised to -1 dBFS by sample and encoded again at
 *   32 kbps, the three calls clipped 36, 1 and 11 samples; at -2 dBTP 2
 *   (clipped as saved already), 0 and 0 (2026-12-15): -2 holds at 32 kbps.
 *   The peaks between samples are read with BS.1770-5 Annex 2's
 *   interpolator; the ceiling is as that meter reads it, which can miss a
 *   peak near the top of the band by a few tenths of a dB (a 16 times
 *   reference: -1.7 dBTP on bursts near 9.8 kHz, review round 2). The
 *   limiter looks LOOK_S ahead and eases the gain down over it, never in a
 *   step; it gives way at 50 dB a second (MicLevel's limiter, after
 *   WebRTC's), and its cut is the signal's, so a raise that falls takes it
 *   down too. A peak that came in over the ceiling is brought to it, but
 *   only where it raises: a call left as it came is not limited.
 *   Android's Opus decoder applies a file's gain with no limiter
 *   (C2SoftOpusDec, OPUS_SET_GAIN), which is why it is done here and not in
 *   the file's header: the quiet calls above already peak within 2.1 dB of
 *   full scale.
 * - A move between the call capture and the mixer (restart): the two give
 *   another level, so the measure starts again. The gain goes up only once
 *   HEARD_S of the new way is in, and down from its first block, by the
 *   target and the guard alone: by the noise too, a move landing on room
 *   noise dropped it to 0 dB from 0.5 to 3.3 s, back only at 6.1 (review,
 *   2026-12-15). On the emulators the
 *   call capture comes at -8 dBFS beside a mixer raised by 13 dB, and held
 *   there it would have left the limiter squeezing the first 3 s of each
 *   move back.
 */
final class Loudness {

    /** Where a recording is brought: AES TD1008's speech loudness. */
    static final double TARGET_LUFS = -18;
    /** The most a recording is raised: a call measured at -33 LUFS still
     *  reaches TARGET_LUFS; under that, the noise beneath a voice is not
     *  brought up by more. */
    static final double MAX_GAIN_DB = 15;
    /** The loudest the noise under a call is raised to: its quietest
     *  FLOOR_S of the window, as WebRTC's AGC2 keeps its output's noise
     *  under -50 dBFS (max_output_noise_level_dbfs). */
    static final double QUIET_LUFS = -50;
    /** The pieces the noise is the quietest of, seconds. */
    static final double FLOOR_S = 0.05;
    /** Silence, left out of the noise: a piece under MUTED_LUFS, or with
     *  MUTED_S in a row of both channels under SILENT, as WebRTC's AGC2
     *  ignores frames "when muted or below the minimum measurable energy",
     *  -84 dBFS (noise_level_estimator.cc), and ShizuCallRecorder takes a
     *  block peaking under 3 for silence (AudioConfig.kt). Counted, a
     *  capture's first reads, a mute, a dropout's zeros, the K-weighting's
     *  tail into them and the bit of hiss at their edges read as noise far
     *  under the hiss around them, and let it be raised for the window's 30
     *  s (review round 2, 2026-12-15). */
    static final double MUTED_LUFS = -84;
    static final double MUTED_S = 0.001;
    static final int SILENT = 3;
    /** Noise is what is heard for a while: only sound that runs RUN_S
     *  without a pause - PAUSE_S or more of silence in a row, counted in
     *  frames, so a dropout's place in a piece does not matter - counts
     *  toward it; shorter silence is bridged, its pieces still left out.
     *  Where silence (MUTED_S or more in a row) is SILENT_SHARE of the
     *  window since its first sound, once SHARE_AFTER_S of that is in,
     *  the call is taken as often silent and the sound must run LONG_S:
     *  its quiet is silence, as speech through a noise suppressor that
     *  gives zeros is, and its shorter runs are words. With no such run
     *  in the window, the call's quiet is silence and the noise is
     *  MUTED_LUFS, holding nothing back.
     *
     *  How it came to this, 2026-12-15. With silence merely left out, a
     *  call whose pauses are digital silence - a microphone Android gives
     *  JemRec silent, their side's pauses zeros - had only its words to
     *  take the noise from, the quietest of them, and was barely raised
     *  (review round 2). With the noise dropped wherever silence was 15%
     *  of the window, loud hiss with a 1 s mute near its start was raised
     *  15 dB, and a quiet call over a loud room 13.8 where 2.1 was due
     *  (round 3). With runs of RUN_S alone, speech whose syllables are
     *  parted by silence under PAUSE_S ran past a second, and its
     *  quietest syllable held it back: two of the Honor's three calls,
     *  one side zeroed and the other gated to zeros 15 to 25 dB under its
     *  speech, came out at -26 to -27 LUFS, as they came in (round 4).
     *  Gated so, they are 46 to 78% silence and run at most 4.9 s between
     *  pauses; ungated, the other person's side of those WhatsApp calls
     *  is already 50 to 54% silence; with this rule all 30 tried were
     *  saved at -17.0 to -19.1. Round 3's hiss and rooms were up to 20%
     *  silence. A pause: speech's brief pauses are under 200 ms (Campione
     *  and Veronis 2002, five languages). LoudnessTest passes with RUN_S
     *  0.5 to 1.45 s (not 0.45: its 0.5 s words, 0.45 s of whole pieces,
     *  held; not 1.5: its hiss in 1.5 s stretches raised), PAUSE_S 110 to
     *  150 ms (not 100: its 100 ms dropouts end runs; not 160: its 150 ms
     *  pauses bridged), LONG_S 6 to 6.5 (not 5.5: its speech in runs of 4
     *  to 6 s held; not 7: hiss under it raised too long), SILENT_SHARE
     *  0.22 to 0.25 (not 0.2: hiss after a 2 s mute raised; not 0.28:
     *  speech near a quarter not taken as often silent), SHARE_AFTER_S 9
     *  to 11 s (not 8: hiss after a 2 s mute raised; not 12: gated speech
     *  not yet raised at 14 s) and SILENT_SHARE_OFF 0.12 to 0.18 (not
     *  0.1: hiss with 12% silence after gated speech raised for good; not
     *  0.2: gated speech near a quarter changing its way again).
     *
     *  What timing cannot tell apart, the cost - each needs both channels
     *  silent between sounds: speech gated to zeros under a quarter
     *  silence is held back; in an often silent call a stretch of LONG_S
     *  without a pause sets the noise for the window, the gain cut at
     *  once to what that run's quietest piece allows, for as long as the
     *  run is in it; hiss broken into stretches under LONG_S by silence
     *  that is a quarter of the call is taken for words and raised, and
     *  after an often silent stretch so is hiss with silence down to
     *  SILENT_SHARE_OFF; loud hiss that starts under such a call is
     *  raised for LONG_S before the noise holds it. Voice detectors were
     *  tried instead and failed (2026-12-15, docs/ARCHITECTURE.md): each
     *  word's edge next to digital silence is rated as no speech, and
     *  becomes the noise. */
    static final double RUN_S = 1;
    static final double PAUSE_S = 0.12;
    static final double LONG_S = 6;
    static final double SILENT_SHARE = 0.25;
    static final double SHARE_AFTER_S = 10;
    /** Once a call is taken as often silent, it stays so until its
     *  silence is under this share; a move between captures keeps the
     *  call's way, the measure starting again under it. With one share
     *  for both ways, speech near a quarter flipped between LONG_S and
     *  RUN_S from read to read, up to 66 times in 120 s of gated speech,
     *  and a flip to RUN_S where a run of RUN_S held a quieter piece cut
     *  the gain at once, 15 to 0 dB within a read for gated speech at -28
     *  dBFS; and a move took a gated call to 0 dB for 6.3 to 6.7 s
     *  (review rounds 5 and 8, simulated). Gated speech, once taken as
     *  often silent, dips to 0.195 at the least on the Honor's three
     *  calls gated 54 ways, to 0.186 on round 5's 32 synthetic calls of
     *  120 s, and to 0.148 on the same made 30 minutes long, where one of
     *  the 32 changes its way three times, 5 s more at 0 dB (reviews 8
     *  and 9). 0.18 is the most at which each 120 s call keeps its way; 8
     *  of the 30-minute ones would not. 0.15 keeps a margin under the
     *  Honor's calls and the 120 s ones and holds all but one 30-minute
     *  call; a lower share keeps more hiss raised (the cost below), and
     *  the tests allow 0.12 at the least. The cost: hiss broken by
     *  silence that is 15% to a quarter of the window, after a call was
     *  often silent, is taken for words and raised to the end, where one
     *  share held it once the speech had left the window (review 8,
     *  simulated). Two thresholds are hysteresis, as Opus's encoder
     *  decides its mode, bandwidth and FEC, each threshold moved by the
     *  last choice (opus_encoder.c, prev_mode, last_fec). Opus centres
     *  its band; this one lies under SILENT_SHARE, as a higher
     *  SILENT_SHARE leaves more gated speech unraised. */
    static final double SILENT_SHARE_OFF = 0.15;
    /** The present's loudness, EBU's short-term (Tech 3341: 3 s,
     *  ungated), and how far over TARGET_LUFS the raise may take it. */
    static final double SHORT_S = 3;
    static final double SHORT_OVER_LU = 2;
    /** Gated sound heard before the gain moves, seconds. */
    static final double HEARD_S = 3;
    static final double RISE_DB_PER_S = 6;
    /** The ceiling for a true peak, dBTP, and as a sample's value: EBU
     *  Tech 3344 asks for a -2 dBTP limiter before the encoder. */
    static final double CEILING_DBTP = -2;
    static final double CEILING = 32768 * Math.pow(10, CEILING_DBTP / 20);
    /** How fast the limiter's cut gives way: MicLevel's. */
    static final double RELEASE_DB_PER_S = MicLevel.RELEASE_DB_PER_S;
    /** BS.1770-5 Annex 2's interpolator: 4 times oversampled, 12 taps a
     *  phase; phase q, tap j, applied to the sample j frames back. */
    static final double[][] OVERSAMPLE = {
        {0.0017089843750, 0.0109863281250, -0.0196533203125, 0.0332031250000, -0.0594482421875, 0.1373291015625,
            0.9721679687500, -0.1022949218750, 0.0476074218750, -0.0266113281250, 0.0148925781250, -0.0083007812500},
        {-0.0291748046875, 0.0292968750000, -0.0517578125000, 0.0891113281250, -0.1665039062500, 0.4650878906250,
            0.7797851562500, -0.2003173828125, 0.1015625000000, -0.0582275390625, 0.0330810546875, -0.0189208984375},
        {-0.0189208984375, 0.0330810546875, -0.0582275390625, 0.1015625000000, -0.2003173828125, 0.7797851562500,
            0.4650878906250, -0.1665039062500, 0.0891113281250, -0.0517578125000, 0.0292968750000, -0.0291748046875},
        {-0.0083007812500, 0.0148925781250, -0.0266113281250, 0.0476074218750, -0.1022949218750, 0.9721679687500,
            0.1373291015625, -0.0594482421875, 0.0332031250000, -0.0196533203125, 0.0109863281250, 0.0017089843750},
    };
    /** Its taps, and how far behind the newest sample its four points fall:
     *  between the samples 6 and 5 frames back (its centre at 23.5 of 48
     *  taps, 5.875 frames). So each frame's peaks on both sides of it are
     *  known TP_DELAY frames on: part of the delay (delayFrames). */
    static final int TAPS = 12;
    static final int TP_DELAY = 6;
    /** How far the limiter looks ahead, seconds: it eases the gain down
     *  over this before a peak, as ffmpeg's alimiter does over its attack
     *  (5 ms by default, af_alimiter.c), instead of stepping it where a
     *  read's first frame needs it - 5.8 dB between two samples on a move
     *  to a call capture at -8 dBFS (review round 2, simulated). Each frame's
     *  cut is held over this ahead of it and then averaged over as much: a
     *  straight ramp that reaches each peak's own cut as the peak goes out,
     *  since every value averaged is at most it. So the recording goes out
     *  TP_DELAY + LOOK_S less a frame late, 5.1 ms at 48 kHz. */
    static final double LOOK_S = 0.005;
    /** One side's share in JemRec's both-ears mix (BothEars.GAIN). */
    static final double BOTH_EARS = 0.70710677;

    /** BS.1770's blocks, their step, and its two gates. */
    static final double BLOCK_S = 0.4;
    static final double STEP_S = 0.1;
    static final double ABSOLUTE_GATE_LUFS = -70;
    static final double RELATIVE_GATE_LU = 10;

    /** How far back the loudness that sets the gain is measured, seconds. */
    static final double WINDOW_S = 30;

    private static final double EPS = 1e-9;

    /**
     * BS.1770's integrated loudness, measured as it goes. The blocks over
     * the absolute gate are kept in 0.1 LU bins, each bin with its blocks'
     * summed power, so the relative gate is applied anew at each look
     * without keeping every block: the gate falls on a bin's middle, within
     * 0.05 LU of the block's own (libebur128 keeps a histogram the same way).
     */
    static final class Meter {
        private static final double BIN_LU = 0.1;
        private static final double TOP_LUFS = 10;
        private static final int BINS = (int) Math.round((TOP_LUFS - ABSOLUTE_GATE_LUFS) / BIN_LU);
        private static final int STEPS = (int) Math.round(BLOCK_S / STEP_S);

        private final MicLevel.KWeight left;
        private final MicLevel.KWeight right;
        private final int stepFrames;
        /** The window's blocks, oldest first from keptHead once full, as
         *  their bins (-1 under the absolute gate), their powers alongside;
         *  none kept for the whole recording. */
        private final int[] keptBin;
        private final double[] keptZ;
        private int kept;
        private int keptHead;
        /** The last STEPS steps' K-weighted sums of squares, both channels. */
        private final double[] steps = new double[STEPS];
        private int stepsSeen;
        private double sum;
        private int frames;
        private final long[] count = new long[BINS];
        private final double[] power = new double[BINS];
        /** The last SHORT_S of steps, their sums; the short-term loudness. */
        private final double[] shortSteps = new double[(int) Math.round(SHORT_S / STEP_S)];
        private int shortSeen;
        /** The window's FLOOR_S pieces, each its mean square, for the
         *  noise; none kept for the whole recording. */
        private final int pieceFrames;
        private final double[] pieces;
        private int piecesSeen;
        private double pieceSum;
        private int pieceN;
        /** Silent frames in a row as they came, and whether the piece under
         *  way has had MUTED_S of them, and PAUSE_S; each piece's pause, and
         *  its frames in silence of MUTED_S or more; the first piece with
         *  sound in it since the start or the last restart(), -1 before
         *  one. */
        private final int mutedFrames;
        private final int pauseFrames;
        private int silentRun;
        private boolean pieceMuted;
        private boolean piecePause;
        private final boolean[] paused;
        private final int runPieces;
        private final int longPieces;
        private final int[] silentIn;
        private int pieceSilent;
        private int firstSound = -1;
        /** The call taken as often silent: SILENT_SHARE_OFF. */
        private boolean oftenSilent;

        /** Over the whole recording. */
        Meter(int rate) {
            this(rate, 0);
        }

        /** Over its last [windowS] seconds; the whole recording for 0. */
        Meter(int rate, double windowS) {
            this(rate, windowS, true);
        }

        /** Over its last [windowS] seconds, its loudness alone: no noise
         *  floor and no way decided (decideSilence) - for a meter read only
         *  for its level and length, which until 1.19.1 did that work every
         *  FLOOR_S unread (#198's N7). */
        static Meter levelOnly(int rate, double windowS) {
            return new Meter(rate, windowS, false);
        }

        private Meter(int rate, double windowS, boolean noise) {
            left = new MicLevel.KWeight(rate);
            right = new MicLevel.KWeight(rate);
            stepFrames = (int) Math.round(rate * STEP_S);
            int blocks = (int) Math.round(windowS / STEP_S);
            keptBin = new int[blocks];
            keptZ = new double[blocks];
            pieceFrames = (int) Math.round(rate * FLOOR_S);
            pieces = new double[noise ? (int) Math.round(windowS / FLOOR_S) : 0];
            mutedFrames = Math.max(1, (int) Math.round(rate * MUTED_S));
            pauseFrames = (int) Math.round(rate * PAUSE_S);
            paused = new boolean[pieces.length];
            runPieces = (int) Math.round(RUN_S / FLOOR_S);
            longPieces = (int) Math.round(LONG_S / FLOOR_S);
            silentIn = new int[pieces.length];
        }

        /** [n] interleaved stereo frames of [pcm], into the measure. */
        void measure(short[] pcm, int n) {
            // Per frame, the two channels K-weighted apart and their powers
            // summed (BS.1770: G = 1 for left and right).
            for (int i = 0; i < n; i++) {
                double l = left.next(pcm[2 * i]);
                double r = right.next(pcm[2 * i + 1]);
                double both = l * l + r * r;
                sum += both;
                if (pieces.length > 0) {
                    pieceSum += both;
                    silentRun = Math.abs(pcm[2 * i]) < SILENT && Math.abs(pcm[2 * i + 1]) < SILENT
                            ? silentRun + 1 : 0;
                    pieceMuted |= silentRun >= mutedFrames;
                    piecePause |= silentRun >= pauseFrames;
                    if (silentRun == mutedFrames) {
                        pieceSilent += mutedFrames;
                    } else if (silentRun > mutedFrames) {
                        pieceSilent++;
                    }
                    if (++pieceN == pieceFrames) {
                        double z = pieceSum / pieceFrames;
                        // NaN: silence, out of the noise.
                        boolean muted = pieceMuted || lufs(z / (32768.0 * 32768.0)) <= MUTED_LUFS;
                        pieces[piecesSeen % pieces.length] = muted ? Double.NaN : z;
                        paused[piecesSeen % pieces.length] = piecePause;
                        silentIn[piecesSeen % pieces.length] = pieceSilent;
                        if (!muted && firstSound < 0) {
                            firstSound = piecesSeen;
                        }
                        piecesSeen++;
                        decideSilence();
                        pieceSum = 0;
                        pieceN = 0;
                        pieceMuted = false;
                        piecePause = false;
                        pieceSilent = 0;
                    }
                }
                if (++frames == stepFrames) {
                    steps[stepsSeen % STEPS] = sum;
                    shortSteps[shortSeen % shortSteps.length] = sum;
                    shortSeen++;
                    stepsSeen++;
                    sum = 0;
                    frames = 0;
                    if (stepsSeen >= STEPS) {
                        double total = 0;
                        for (double s : steps) {
                            total += s;
                        }
                        block(total / (STEPS * (double) stepFrames) / (32768.0 * 32768.0));
                    }
                }
            }
        }

        private void block(double z) {
            double lufs = lufs(z);
            int bin = lufs > ABSOLUTE_GATE_LUFS
                    ? Math.min(BINS - 1, (int) ((lufs - ABSOLUTE_GATE_LUFS) / BIN_LU)) : -1;
            if (keptBin.length > 0) {
                // The oldest block out as this one comes in; one under the
                // absolute gate takes its place too, so the window is time.
                if (kept == keptBin.length) {
                    int old = keptBin[keptHead];
                    if (old >= 0) {
                        count[old]--;
                        power[old] = count[old] == 0 ? 0 : power[old] - keptZ[keptHead];
                    }
                } else {
                    kept++;
                }
                keptBin[keptHead] = bin;
                keptZ[keptHead] = z;
                keptHead = (keptHead + 1) % keptBin.length;
            }
            if (bin >= 0) {
                count[bin]++;
                power[bin] += z;
            }
        }

        /** The loudness of the blocks past both gates so far, LUFS; NaN for none. */
        double integrated() {
            int first = firstPassing();
            long in = 0;
            double p = 0;
            for (int b = first; b < BINS; b++) {
                in += count[b];
                p += power[b];
            }
            return in == 0 ? Double.NaN : lufs(p / in);
        }

        /** How much of it passed both gates, seconds: a block each STEP_S. */
        double gatedSeconds() {
            long in = 0;
            for (int b = firstPassing(); b < BINS; b++) {
                in += count[b];
            }
            return in * STEP_S;
        }

        /** The first bin past the relative gate - 10 LU under the mean of
         *  the blocks past the absolute one - BINS if none is. */
        private int firstPassing() {
            long n = 0;
            double p = 0;
            for (int b = 0; b < BINS; b++) {
                n += count[b];
                p += power[b];
            }
            if (n == 0) {
                return BINS;
            }
            double gate = lufs(p / n) - RELATIVE_GATE_LU;
            int b = 0;
            while (b < BINS && !(ABSOLUTE_GATE_LUFS + (b + 0.5) * BIN_LU > gate)) {
                b++;
            }
            return b;
        }

        /** The time its window holds, seconds: blocks under the gates too. */
        double windowSeconds() {
            return kept * STEP_S;
        }

        /** Whether the call is taken as often silent (decideSilence). */
        boolean oftenSilent() {
            return oftenSilent;
        }

        /** The last SHORT_S, or as much as there is, ungated, LUFS: EBU's
         *  short-term loudness; -Infinity for none or silence. */
        double shortTerm() {
            int n = Math.min(shortSeen, shortSteps.length);
            double total = 0;
            for (int i = 0; i < n; i++) {
                total += shortSteps[i];
            }
            return n == 0 ? Double.NEGATIVE_INFINITY
                    : lufs(total / (n * (double) stepFrames) / (32768.0 * 32768.0));
        }

        /** Whether the call is often silent (SILENT_SHARE, back under
         *  SILENT_SHARE_OFF): its frames in silence of MUTED_S or more since
         *  its first sound in the window, once SHARE_AFTER_S of that is in;
         *  until then the way it was, also across a move. */
        private void decideSilence() {
            if (firstSound < 0) {
                return;
            }
            int from = Math.max(firstSound, piecesSeen - Math.min(piecesSeen, pieces.length));
            int span = piecesSeen - from;
            if (span < SHARE_AFTER_S / FLOOR_S - EPS) {
                return;
            }
            long silent = 0;
            for (int k = from; k < piecesSeen; k++) {
                silent += silentIn[k % pieces.length];
            }
            if (silent >= SILENT_SHARE * span * pieceFrames) {
                oftenSilent = true;
            } else if (silent < SILENT_SHARE_OFF * span * pieceFrames) {
                oftenSilent = false;
            }
        }

        /** The window's quietest FLOOR_S, LUFS, of its runs of RUN_S or
         *  more - LONG_S where the call is often silent (decideSilence):
         *  its noise, silence left out; MUTED_LUFS where there is none. A
         *  run is from its first sound to its last, ended by a pause;
         *  muted pieces inside it are bridged. */
        double floor() {
            int need = oftenSilent ? longPieces : runPieces;
            double least = Double.POSITIVE_INFINITY;
            int first = -1;
            int last = -1;
            double runLeast = Double.POSITIVE_INFINITY;
            for (int k = piecesSeen - Math.min(piecesSeen, pieces.length); k <= piecesSeen; k++) {
                boolean end = k == piecesSeen;
                double v = end ? Double.NaN : pieces[k % pieces.length];
                if (!Double.isNaN(v)) {
                    if (first < 0) {
                        first = k;
                        runLeast = v;
                    }
                    last = k;
                    runLeast = Math.min(runLeast, v);
                } else if (first >= 0 && (end || paused[k % pieces.length])) {
                    if (last - first + 1 >= need) {
                        least = Math.min(least, runLeast);
                    }
                    first = -1;
                }
            }
            return least == Double.POSITIVE_INFINITY
                    ? MUTED_LUFS : lufs(least / (32768.0 * 32768.0));
        }

        /** Measured again from here; the filters run on, as the sound does. */
        void restart() {
            java.util.Arrays.fill(count, 0);
            java.util.Arrays.fill(power, 0);
            kept = 0;
            keptHead = 0;
            stepsSeen = 0;
            sum = 0;
            frames = 0;
            shortSeen = 0;
            piecesSeen = 0;
            pieceSum = 0;
            pieceN = 0;
            silentRun = 0;
            pieceMuted = false;
            piecePause = false;
            pieceSilent = 0;
            firstSound = -1;
        }

        /** BS.1770's loudness of a block whose channels' mean squares, full
         *  scale 1, sum to [z]. */
        static double lufs(double z) {
            return z <= 0 ? Double.NEGATIVE_INFINITY : -0.691 + 10 * Math.log10(z);
        }
    }

    private final int rate;
    /** As it comes, its last WINDOW_S, since the last move between the
     *  two ways (restart). */
    private final Meter now;
    /** As it came, the whole recording: the report's. */
    private final Meter came;
    /** As it goes into the file: the report's, the whole recording and
     *  its last WINDOW_S since the last move. */
    private final Meter saved;
    /** As it goes into the file, its last WINDOW_S: Copy a report's
     *  level, read for nothing else (levelOnly). */
    private final Meter lately;
    /** Where the gain goes, dB; held while the measure is too short. */
    private double wantDb;
    /** The gain before the limiter, dB. */
    private double gainDb;
    /** The factor the last frame went out at, the limiter's cut in it. */
    private double applied = 1;
    /** The raise the last frame in was given, before the limiter. */
    private double lastRaise = 1;
    /** The look-ahead: LOOK frames, each with the raise it was given, the
     *  newest at [lookAt]; the cuts' running minimum (a deque, the oldest
     *  at [lowFirst]) and the LOOK minimums averaged. */
    private final int look;
    private final short[] lookL;
    private final short[] lookR;
    private final double[] lookRaise;
    private int lookAt;
    private final long[] lowAt;
    private final double[] lowCut;
    private int lowFirst;
    private int lowN;
    private long cutsIn;
    private final double[] heldCuts;
    private int heldAt;
    private double heldSum;
    private int heldUnder;
    /** The limiter's way back, a factor a frame: RELEASE_DB_PER_S. */
    private final double up;
    /** The most it was raised, a factor: in dB only when asked, not each
     *  frame. */
    private double maxApplied = 1;
    private long framesIn;
    private long limitedFrames;
    /** The interpolator's last TAPS frames, newest at [history]. */
    private final double[] historyL = new double[TAPS];
    private final double[] historyR = new double[TAPS];
    private int history;
    /** The frames waiting to go out, and the peaks between the last two. */
    private final short[] pending = new short[2 * TP_DELAY];
    private double lastBetween;
    private short[] work = new short[0];
    private double[] tp = new double[0];

    Loudness(int rate) {
        this.rate = rate;
        now = new Meter(rate, WINDOW_S);
        came = new Meter(rate);
        saved = new Meter(rate);
        lately = Meter.levelOnly(rate, WINDOW_S);
        look = Math.max(1, (int) Math.round(rate * LOOK_S));
        lookL = new short[look];
        lookR = new short[look];
        lookRaise = new double[look];
        java.util.Arrays.fill(lookRaise, 1);
        lowAt = new long[look];
        lowCut = new double[look];
        heldCuts = new double[look];
        java.util.Arrays.fill(heldCuts, 1);
        heldSum = look;
        up = Math.pow(10, RELEASE_DB_PER_S / 20 / rate);
    }

    /** Frames a recording goes out late: what comes out is what came this
     *  many frames before, the first this many of a recording silent. */
    int delayFrames() {
        return TP_DELAY + look - 1;
    }

    /** [frames] interleaved stereo frames of [pcm], raised in place, and
     *  delayFrames() late. */
    synchronized void process(short[] pcm, int frames) {
        if (frames <= 0) {
            return;
        }
        double seconds = frames / (double) rate;
        now.measure(pcm, frames);
        came.measure(pcm, frames);
        double heard = now.gatedSeconds();
        if (heard > 0) {
            // The target over the window, the present not taken past
            // SHORT_OVER_LU over it.
            double toTarget = Math.min(TARGET_LUFS - now.integrated(),
                    TARGET_LUFS + SHORT_OVER_LU - now.shortTerm());
            if (heard >= HEARD_S - EPS) {
                // The noise under it raised to QUIET_LUFS at most.
                wantDb = gain(Math.min(toTarget, QUIET_LUFS - now.floor()));
            } else {
                // Up only on HEARD_S of it; down on its first block, but by
                // the target and the guard alone: by the noise too, a move
                // landing on room noise dropped the raise to 0 from 0.5 to
                // 3.3 s, back only at 6.1 (review, 2026-12-15).
                wantDb = Math.min(wantDb, gain(toTarget));
            }
        }
        gainDb = wantDb > gainDb ? Math.min(wantDb, gainDb + RISE_DB_PER_S * seconds) : wantDb;

        // The frames out, TP_DELAY behind, and the true peak around each:
        // the loudest of the points on either side of it.
        if (tp.length < frames) {
            tp = new double[frames];
            work = new short[2 * (frames + TP_DELAY)];
        }
        System.arraycopy(pending, 0, work, 0, 2 * TP_DELAY);
        System.arraycopy(pcm, 0, work, 2 * TP_DELAY, 2 * frames);
        System.arraycopy(work, 2 * frames, pending, 0, 2 * TP_DELAY);
        for (int i = 0; i < frames; i++) {
            double m = between(pcm[2 * i], pcm[2 * i + 1]);
            tp[i] = Math.max(lastBetween, m);
            lastBetween = m;
        }

        // The raise, from the last frame's to this read's across it; each
        // frame's cut, the most it may be raised by with its peaks under
        // the ceiling, where it is raised at all: a call left as it came is
        // not limited.
        double raiseTo = gainDb > 0 ? Math.pow(10, gainDb / 20) : 1;
        double raiseFrom = lastRaise;
        boolean limited = false;
        for (int i = 0; i < frames; i++) {
            // The read's last frame exactly at it: a raise to 1 is no raise.
            double raise = raiseFrom == raiseTo || i == frames - 1
                    ? raiseTo : raiseFrom + (raiseTo - raiseFrom) * (i + 1) / frames;
            double cut = raise > 1 && tp[i] > 0 ? Math.min(1, CEILING / (tp[i] * raise)) : 1;
            // The least cut of the last LOOK frames' (a deque: each value
            // under all after it). The one leaving the window goes first, as
            // a streaming minimum does (Lemire, "Streaming maximum-minimum
            // filter", 2006): pushed first, LOOK rising cuts in a row - a
            // peak falling for 5 ms, a 30 Hz thump - overran the ring onto
            // its least, and clicks after went to +3.2 dBTP, 5.2 dB over
            // the ceiling (review round 4, 2026-12-15).
            if (lowN > 0 && lowAt[lowFirst] <= cutsIn - look) {
                lowFirst = (lowFirst + 1) % look;
                lowN--;
            }
            while (lowN > 0 && lowCut[(lowFirst + lowN - 1) % look] >= cut) {
                lowN--;
            }
            lowAt[(lowFirst + lowN) % look] = cutsIn;
            lowCut[(lowFirst + lowN) % look] = cut;
            lowN++;
            double least = lowCut[lowFirst];
            cutsIn++;
            // Averaged over the last LOOK of those: the ramp.
            double old = heldCuts[heldAt];
            if (old != 1) {
                heldUnder--;
            }
            heldCuts[heldAt] = least;
            if (least != 1) {
                heldUnder++;
            }
            heldAt = (heldAt + 1) % look;
            if (heldUnder == 0) {
                heldSum = look;
            } else if (heldAt == 0) {
                // Summed afresh once a LOOK, so no rounding builds up.
                heldSum = 0;
                for (double v : heldCuts) {
                    heldSum += v;
                }
            } else {
                heldSum += least - old;
            }
            double eased = heldUnder == 0 ? 1 : Math.min(1, heldSum / look);
            // In at the newest place, out from the oldest: LOOK - 1 frames
            // on, with the raise it was given and the cut eased to it.
            lookL[lookAt] = work[2 * i];
            lookR[lookAt] = work[2 * i + 1];
            lookRaise[lookAt] = raise;
            lookAt = (lookAt + 1) % look;
            double given = lookRaise[lookAt];
            // Back at RELEASE_DB_PER_S, and the cut the signal's: a raise
            // that falls takes the cut down with it. Kept as part of the
            // raise, it stacked on a fall - -5.9 dB where -2.1 was the most
            // asked (review round 2, 2026-12-15).
            double g = Math.min(given * eased, applied * up);
            if (g < given * (1 - EPS)) {
                limited = true;
            }
            applied = g;
            short l = lookL[lookAt];
            short r = lookR[lookAt];
            pcm[2 * i] = g == 1 ? l : held(l * g);
            pcm[2 * i + 1] = g == 1 ? r : held(r * g);
            maxApplied = Math.max(maxApplied, g);
        }
        lastRaise = raiseTo;
        if (limited) {
            limitedFrames += frames;
        }
        framesIn += frames;
        saved.measure(pcm, frames);
        lately.measure(pcm, frames);
    }

    /** The recording comes another way now: measured again from here, the
     *  gain held meanwhile. */
    synchronized void restart() {
        now.restart();
        lately.restart();
    }

    private static double gain(double db) {
        return Math.max(0, Math.min(MAX_GAIN_DB, db));
    }

    /** The newest frame into the interpolator; the loudest of its four
     *  points between the frames TP_DELAY and TP_DELAY - 1 back, of those
     *  two frames, each channel and the two mixed as both ears hear them. */
    private double between(short l, short r) {
        history = (history + 1) % TAPS;
        historyL[history] = l;
        historyR[history] = r;
        double most = 0;
        for (double[] phase : OVERSAMPLE) {
            double yl = 0;
            double yr = 0;
            int at = history;
            for (int j = 0; j < TAPS; j++) {
                yl += phase[j] * historyL[at];
                yr += phase[j] * historyR[at];
                at = at == 0 ? TAPS - 1 : at - 1;
            }
            most = Math.max(most, linked(yl, yr));
        }
        int older = (history - TP_DELAY + TAPS) % TAPS;
        int newer = (history - TP_DELAY + 1 + TAPS) % TAPS;
        most = Math.max(most, linked(historyL[older], historyR[older]));
        return Math.max(most, linked(historyL[newer], historyR[newer]));
    }

    /** The louder of the two channels and the two mixed as both ears hear them. */
    private static double linked(double l, double r) {
        return Math.max(Math.max(Math.abs(l), Math.abs(r)), Math.abs(l + r) * BOTH_EARS);
    }

    private static short held(double v) {
        long y = Math.round(v);
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, y));
    }

    private static double db20(double factor) {
        return factor == 1 ? 0 : 20 * Math.log10(factor);
    }

    /** The whole recording as it came, LUFS; NaN before a block is in. */
    synchronized double cameLufs() {
        return came.integrated();
    }

    /** As saved, LUFS. */
    synchronized double savedLufs() {
        return saved.integrated();
    }

    /** How much of the whole recording passed BS.1770's gates, seconds. */
    synchronized double heardSeconds() {
        return came.gatedSeconds();
    }

    /** As saved over the last WINDOW_S since the last move, LUFS. */
    synchronized double latelyLufs() {
        return lately.integrated();
    }

    /** How much that is, seconds: WINDOW_S once it is full. */
    synchronized double latelySeconds() {
        return lately.windowSeconds();
    }

    /** The most it was raised, dB. */
    synchronized double maxGainDb() {
        return db20(maxApplied);
    }

    /** The gain now, dB. */
    synchronized double gainNowDb() {
        return db20(applied);
    }

    /** Whether the noise rule takes the call as often silent: LONG_S. */
    synchronized boolean oftenSilent() {
        return now.oftenSilent();
    }

    /** The share of the recording the limiter took peaks down in. */
    synchronized double limitedShare() {
        return framesIn == 0 ? 0 : limitedFrames / (double) framesIn;
    }

    /** Frames it has seen. */
    synchronized long frames() {
        return framesIn;
    }
}
