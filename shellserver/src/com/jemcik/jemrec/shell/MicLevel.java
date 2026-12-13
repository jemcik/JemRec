package com.jemcik.jemrec.shell;

/**
 * Your side of a call recorded through the mixer (Voip.Capture: a messenger
 * call, or a phone call that plays through the mixer), raised where it comes
 * in quiet. It is never lowered, and where it comes in loud enough it is left
 * sample for sample as it was. The other side is brought down to meet it
 * where it comes in much louder (THE OTHER SIDE, below).
 *
 * WHY. That side is the plain microphone (Voip.Capture.mic), and how loud it
 * comes is the phone's own choice. In a messenger call, Qualcomm's driver as
 * LineageOS builds it for the Snapdragon 845 puts every capture on the call's
 * microphone path, ours too, and on speaker on its "back mic", tuned by the
 * ROM (android_hardware_qcom_audio, lineage-23.2-caf-sdm845 d5ad5c1,
 * platform.c, platform_get_input_snd_device; read 2026-12-12). Issue #198, a
 * POCO F1: the owner's voice hard to hear, while the other side, which comes
 * levelled by the call app, was loud. The Honor raises it on speaker instead:
 * the owner counting in a WhatsApp call came in at -23.1 dBFS at the ear and
 * -20.1 dBFS on speaker (2026-12-12).
 *
 * HOW, for each block the capture reads (20 ms):
 * - Your speech: a block 10 dB over your side's own noise floor and over
 *   -60 dBFS. The floor is your quietest block of the last 5 s, as noise
 *   trackers take the minimum over a window ("minimum statistics", Martin,
 *   IEEE Trans. Speech Audio Process. 9(5), 2001): speech has pauses, so the
 *   minimum is the noise. It falls at once, and rises within 5 s when the
 *   noise does, as on walking out into a street. Not sooner: on speaker the
 *   room's echo fills the gaps between your words, and a 2 s window read
 *   that as the noise rising in every sentence, the gain dropping with it
 *   (review, 2026-12-12: 31% of the blocks of speech 3 dB or more under the
 *   rest). WebRTC's noise floor is taken over 5 s for that reason, never
 *   under 2 s: "A too small value may cause noise level overestimation"
 *   (noise_level_estimator.cc). The blocks while the other side talks are
 *   left out of it, so the 5 s are 5 s of their silence.
 * - The other side talking: their block over -50 dBFS, and for 0.4 s after
 *   it, or 0.1 s if your microphone has gone quiet since, within 6 dB of
 *   its floor.
 *   On speaker their voice leaks into your microphone. Without the call
 *   app's echo cancellation it cannot be taken out, so it is never taken for
 *   your voice, and never raised: as they start to talk the gain goes back
 *   to 0 dB within 2.5 ms, as their voice may reach your microphone in the
 *   same block as their copy; it comes back over 0.2 s once the hold is
 *   over. The hold lasts while their voice and the room's echo of it come
 *   in: until they die away, the microphone is not quiet. Where none of it
 *   comes in, the hold ends at 0.1 s, so a reply as quick as most is raised
 *   (turn gaps: a median of about 0.1 s, Stivers et al., PNAS 106(26), 2009,
 *   face to face). A fixed 0.4 s left the first half second of such a reply
 *   as it came (review, 2026-12-12). Some phones bring their voice into
 *   your microphone at the ear too: CallVault found a OnePlus's as loud as
 *   their copy, 60-76 ms after it (EchoAligner.kt, bcfab70, 2026-12-12);
 *   the hold lasts there too, if their voice comes within 0.1 s of their
 *   copy: one later, through a car kit, can bring a gap between their last
 *   words after their copy stops, the quiet taken for yours, and their last
 *   word raised a few dB (up to +2.4 at 0.13 s late). Asking for the quiet
 *   at 0.1 s itself instead held a reply begun sooner - about half of them
 *   - until its first pause or 0.4 s, and still raised their word at
 *   0.18 s late (review, 2026-12-12).
 *   ShizuCallRecorder's ducking also ends its 0.4 s hold early,
 *   on the ducked side's own voice; here your voice could not be told from
 *   their leak that way, your microphone going quiet can. At least 0.1 s:
 *   the pauses inside their speech, shorter, keep it held, so your noise
 *   does not rise and fall between their words.
 *   Their side as read can come after what your microphone hears of them:
 *   the microphone paces the reads, and up to 200 ms of their copy may wait
 *   behind it (Voip.Capture), started first. So what of their side has come
 *   and waits counts too, and the hold starts before their voice can reach
 *   your block (found testing the shorter hold, 2026-12-12). Not what has
 *   not come: their voice reaching your microphone before their copy
 *   reaches the recorder is not held - CallVault found it the other way
 *   round. And with their copy waiting, a reply ends the hold that much
 *   later: the file has their copy that much later too.
 * - Your level: your speech blocks' mean power over the last 3 s of your
 *   speech, a sliding window: the short-term loudness of loudness meters
 *   (EBU Tech 3341: 3 s, rectangular), here over your speech alone and only
 *   while the other side is quiet. Not a running mean: one of power keeps a
 *   loud stretch long - after a normal "hello" at -20 dBFS, a whisper at -40
 *   to -55 was raised by +3.1 dB at most over the 15 s of it (the Honor,
 *   2026-12-12); one of dB, which WebRTC takes
 *   (speech_level_estimator_impl.cc), sits under a voice's RMS without a
 *   speech detector to leave out the soft edges and breaths, and raised
 *   speech the Honor gives at -23 dBFS by +2 to +9 dB (review, simulated).
 *   In the window, a voice dropping from -20 to -45 is raised by +14.6 dB
 *   6 s on (MicLevelTest's voice).
 *   Nothing is raised before half a second of your speech is heard: a
 *   burst's first block, fading in, is no measure of a voice (with none, a
 *   voice at -23 dBFS was raised a little from its first block,
 *   MicLevelTest). Then no block counts as more than 10 dB over your level,
 *   nor in that half second over 10 dB above its median block: a cough, a
 *   laugh, a knock or a phone set down is no measure of it either. Counted
 *   whole, a cough at -16 dBFS held a voice at -40 at +3.7 dB for 3 s of
 *   speech (4.4 s of the call), against +15.7, and a thump before your
 *   first words held it at +4.8 dB 4 s on, against +15.6 (simulated,
 *   2026-12-12). WebRTC takes a level only from 12 blocks in a row its
 *   speech detector is sure of (agc2_common.h); with no detector, the
 *   median stands in.
 *   The cost, a known limit: your voice back at its normal level after a
 *   whisper long enough to be raised is raised too, the cap holding the
 *   level back: the test's voice +10.7 dB a second on, its first second at
 *   -9.5 dBFS, under 1 dB 2.6 s on; speech with 20-30 dB between its
 *   syllables -12 to -14 dBFS in its first second, under 1 dB 3.2 to 4.8 s
 *   on, all of it left as recorded within 3 to 7 s (simulated). Its peaks
 *   are held at -1 dBFS by the limiter. A cough cannot be told from such a
 *   voice in its first 0.3 s: counting louder blocks whole once they
 *   outweighed the rest for 0.3 s barely helped such speech (its soft
 *   syllables wore the count away) and let a fit of coughs through (three
 *   held the gain at +2.7 dB for 4 s, against +9.3; review, simulated,
 *   2026-12-12).
 *   WebRTC takes the same cost: its gain falls 6 dB a second at most and
 *   its limiter holds the peaks; its saturation protector follows peaks
 *   over about 9 s (kAttack, saturation_protector.cc).
 * - The call moved, to the speaker, the earpiece or a headset (relearn):
 *   your voice comes through another microphone, at another level, and is
 *   learnt again. The gain goes back to 0 dB over a block.
 * - The gain: TARGET_DBFS less your level. Never under 0 dB, never over
 *   +18 dB, and never so much that your noise comes out over -50 dBFS. The
 *   noise is the mean of your blocks within 6 dB of the floor: the floor is
 *   the quietest block, under a real noise's mean, and a block further over
 *   it is a voice's edge or the room's own sound, not its hiss.
 *   It rises at most 6 dB a second and falls at up to 60: a noise that rose
 *   or a voice that got louder is not raised past the rules for long.
 * - No raised sample goes past -1 dBFS: a block whose peak would is given
 *   less gain, brought down by the first sample that would pass it, not in a
 *   step at the block's start; the cut gives way at 50 dB a second, as
 *   WebRTC's limiter's does (1 dB each 20 ms: kDecayFilterConstant,
 *   fixed_digital_level_estimator.cc).
 * - The gain moves sample by sample, across the block or, as they start to
 *   talk, across 2.5 ms, so a change does not click: WebRTC's limiter cuts
 *   within 0.5 ms (limiter.cc). At 0 dB the block is not touched; zeros
 *   stay zeros.
 *
 * THE OTHER SIDE, brought down to meet yours (1.18.1). Issue #198 again,
 * on 1.18: an outgoing Messenger call on the POCO's speaker raised your side
 * by +6.0 dB on average, up to +15.4 - your voice in at -28.9 dBFS, out at
 * about -23 (inferred) - while their side read -17.9 dB over the whole call
 * (the reporter's call report, 2026-12-13). The raise had stopped at the
 * target, not the cap. The Honor's 35 messenger calls had the other side at
 * a median -17.4 dBFS, yours -18.6 (2026-11-16): where it comes that loud,
 * your side raised to -25 sits well under it. Raising yours to theirs would
 * push a voice's peaks into the limiter: WebRTC aims a voice's level 5 dB
 * under full scale less a margin for its peaks that it keeps between 12 and
 * 25 dB (headroom_db; its saturation protector's kMinMarginDb and
 * kMaxMarginDb). Bringing theirs down cannot clip. So, block by block
 * ({@link #balance}):
 * - Each side's level over its last 10 s of sound: yours as the level
 *   counts it, past the warm-up; theirs, each block over -50 dBFS, as the
 *   file gets it, its first half second capped at 10 dB over its median and
 *   after that no block counted over 10 dB above their level. 10 s, not 3:
 *   this is a balance between two people, not a gain riding each phrase,
 *   nor one that moves their side up and down as you raise or drop your
 *   voice. Plain power, not weighted for the ear (BS.1770): both sides alike.
 * - Their side is brought toward the louder of your level and the target,
 *   where your side is raised to: never under -25 dBFS, so a voice of yours
 *   too quiet for +18 dB to reach it, or held back by its noise, does not
 *   make the whole call quiet.
 * - Up to 3 dB over that, it is left as it came. From 3 to 6 dB over, the
 *   cut grows twice as fast as the gap, so it never jumps; from 6 dB, it is
 *   the whole gap. At most 10 dB: the reporter's gap, 7 to 10 dB by the
 *   report (inferred). It does not ask whether your side was raised.
 * - The cut moves at most 6 dB a second, as WebRTC's gain does, across each
 *   block. It holds where it is until 1.5 s of your speech (the warm-up and
 *   a second) and a second of theirs are heard, and after your level is
 *   learnt anew, until 1.5 s of your speech is heard again. It is applied on
 *   every read, with the microphone or without, so their side never jumps as
 *   the microphone is dropped or opened again. At 0 dB their side is not
 *   touched; zeros stay zeros.
 * - Their level is kept across a route change; yours is learnt again with
 *   it. AOSP gives an output to a remote submix for a policy's mix fixed
 *   volume (SwAudioOutputDescriptor::isFixedVolume, "unit gain if
 *   rerouting to external policy", AudioOutputDescriptor.cpp, frameworks/av
 *   main, read in the code 2026-12-13), so their copy should not follow the
 *   call's volume. On the Honor, 2026-12-13, three steps down did not lower
 *   it; on the emulators a messenger stand-in's copy of a tone reads the
 *   same on 14 to 17 (the emulator checks' logs, 2026-11-20 to 12-12).
 * The costs: where your microphone is quiet, the whole file is quieter,
 * both sides at about -25 dBFS; a quiet ringing tone before the answer holds
 * their level low for about half a minute; and on speaker, their voice
 * coming into your microphone is not brought down, so it can come near or
 * over their copy brought down (4 dB over on the Honor's speaker; the report
 * gives an upper bound for it: your microphone's level while they spoke).
 * Prior art: Auphonic's multitrack leveller brings every speaker to a
 * similar loudness; ShizuCallRecorder (PcmVadDuckingProcessor) brings both
 * sides to -22.3 dBFS block by block, raising and lowering, which here
 * would change both sides on every phone, balanced ones too.
 *
 * Where the figures come from. WebRTC's gain control (AGC2, adaptive
 * digital; api/audio/audio_processing.h, main 4c41299c47, read 2026-12-12)
 * changes its gain by at most 6 dB a second and keeps the noise it puts out
 * under -50 dBFS, with a limiter after it. It works after echo cancellation;
 * going back to 0 dB while the other side talks stands in for that here.
 * ShizuCallRecorder (0205f73, PcmVadDuckingProcessor) levels both sides of
 * its calls toward -22.3 dBFS, by up to +18 dB, and turns a side down while
 * the other talks. The target sits 2 dB under the Honor's own speech at the
 * ear (above), so a phone that already gives a voice that loud is not touched.
 *
 * Plain Java, tested off the phone (MicLevelTest). One reader thread calls
 * {@link #level} and {@link #balance}; the report's getters may be called
 * from another.
 */
final class MicLevel {

    /** Where your speech is raised to. */
    static final double TARGET_DBFS = -25;
    static final double MAX_GAIN_DB = 18;
    /** The loudest your noise may come out. */
    static final double NOISE_OUT_MAX_DBFS = -50;
    static final double RISE_DB_PER_S = 6;
    static final double FALL_DB_PER_S = 60;
    /** How fast the limiter's cut gives way. */
    static final double RELEASE_DB_PER_S = 50;
    /** -1 dBFS, as a whole sample, so a peak raised to it does not round
     *  past it: no raised sample goes past it. */
    static final double LIMIT = Math.floor(32768 * Math.pow(10, -1 / 20.0));

    static final double SPEECH_OVER_FLOOR_DB = 10;
    static final double SPEECH_MIN_DBFS = -60;
    /** A block quieter than this is no sound at all, and says nothing of
     *  the floor: a microphone the guard gave back, or Android silenced,
     *  reads zeros. */
    static final double NO_SOUND_DBFS = -90;
    static final double FLOOR_WINDOW_S = 5;
    /** The window is kept as the minima of its parts, so it slides. */
    private static final int FLOOR_PARTS = 4;
    static final double LEVEL_SECONDS = 3;
    /** The most a block counts toward your level over it, once known. */
    static final double LEVEL_OUTLIER_DB = 10;
    static final double NOISE_SECONDS = 1;
    static final double NOISE_SPREAD_DB = 6;
    /** Your speech heard before anything is raised. */
    static final double WARM_UP_S = 0.5;

    /** Their side, talking. */
    static final double THEIRS_TALK_DBFS = -50;
    static final double THEIRS_HOLD_S = 0.4;
    /** The hold's least, even with your microphone quiet. */
    static final double MIN_HOLD_S = 0.1;
    /** How fast the gain goes back to 0 dB as they start to talk. */
    static final double CLOSE_S = 0.0025;
    /** Block times summed land on 0.1 s, 0.4 s or 0.5 s or a hair either
     *  side: compared with this margin, each ends at its own block (the
     *  hold of 0.1 s after its fifth, not its sixth). */
    private static final double EPS = 1e-9;
    static final double OPEN_S = 0.2;

    /** The balance's look at each side: its last 10 s of sound. */
    static final double BALANCE_SECONDS = 10;
    /** Each side heard this long before their side is brought down: yours
     *  past its warm-up, so 1.5 s of your speech; theirs with its own. */
    static final double BALANCE_HEARD_S = 1;
    /** Their side left as it came up to this far over yours. */
    static final double BALANCE_FREE_DB = 3;
    /** From this far over yours, brought down by the whole of it. */
    static final double BALANCE_FULL_DB = 6;
    static final double MAX_CUT_DB = 10;
    static final double CUT_DB_PER_S = 6;

    private final int rate;

    /** Your noise floor, dBFS; NaN until a block with sound. */
    private double floorDb = Double.NaN;
    /** The quietest block of each part of the floor's window, dBFS. */
    private final double[] partMin = new double[FLOOR_PARTS];
    private int part;
    private double partSeconds;
    /** Your speech's mean power over the window below, in squared
     *  samples; NaN until heard. */
    private double levelPower = Double.NaN;
    /** Your speech heard since the level was last learnt anew, seconds. */
    private double levelSeconds;
    /** Your noise's mean power, in squared samples; NaN until heard. */
    private double noisePower = Double.NaN;
    /** The gain your level asks for, dB, before the other side's hold. */
    private double wantDb;
    /** 1 while the other side is quiet, 0 while they talk. */
    private double open = 1;
    /** Seconds since the other side last talked. */
    private double sinceTheirs = Double.POSITIVE_INFINITY;
    /** Their talk and the hold after it over. */
    private boolean pastHold = true;
    /** Your microphone quiet at some block since they last talked. */
    private boolean quietSince;
    /** CLOSE_S, in samples. */
    private final int closeSamples;
    /** Your speech's last LEVEL_SECONDS, each block as counted. */
    private final Window window = new Window(LEVEL_SECONDS);
    /** Your speech for the balance: the blocks the level counts, past its
     *  warm-up, over BALANCE_SECONDS. */
    private final Window yoursLong = new Window(BALANCE_SECONDS);
    /** Their sound as it goes in the file, over BALANCE_SECONDS. */
    private final Window theirsLong = new Window(BALANCE_SECONDS);
    /** The cut their side's level and yours ask for, dB, 0 or more; held
     *  while either is not known. */
    private double cutWantDb;
    /** The cut on their side at the end of the last block, dB. */
    private double cutDb;
    /** What the limiter took off the gain, dB, at most 0; coming back. */
    private double limitDb;
    /** The gain at the end of the last block, as a factor. */
    private double applied = 1;

    // For the report.
    private double maxGainDb;
    private long blocks;
    private double speechGainSum;
    private double speechPowerSum;
    private long speechBlocks;
    private double speechSeconds;
    private boolean theirsSounded;
    private double maxCutDb;
    private double whileTheyTalkPowerSum;
    private long whileTheyTalkBlocks;
    private long theirBlocks;
    private double theirPowerSum;
    private double theirCutSum;

    MicLevel(int rate) {
        this.rate = rate;
        this.closeSamples = Math.max(1, (int) Math.round(rate * CLOSE_S));
        java.util.Arrays.fill(partMin, Double.POSITIVE_INFINITY);
    }

    /**
     * Your side's block: [frames] samples of [mine], raised in place. [theirs]
     * is the same stretch of the other side, [frames] interleaved stereo
     * frames, only read. [aheadDb]: the loudest 20 ms of their side already
     * come and not yet read, dBFS; -120 if none.
     */
    synchronized void level(short[] mine, short[] theirs, int frames, double aheadDb) {
        if (frames <= 0) {
            return;
        }
        blocks++;
        double seconds = frames / (double) rate;
        double peak = 0;
        double sum = 0;
        for (int i = 0; i < frames; i++) {
            int s = mine[i];
            sum += (double) s * s;
            peak = Math.max(peak, Math.abs(s));
        }
        double power = sum / frames;
        double blockDb = db(Math.sqrt(power));

        double theirSum = 0;
        for (int i = 0; i < 2 * frames; i++) {
            theirSum += (double) theirs[i] * theirs[i];
        }
        boolean theyTalk = Math.max(db(Math.sqrt(theirSum / (2 * frames))), aheadDb) > THEIRS_TALK_DBFS;
        theirsSounded |= theyTalk;
        if (theyTalk) {
            // For the report: on speaker, their voice coming into your
            // microphone, which the balance does not bring down.
            whileTheyTalkPowerSum += power;
            whileTheyTalkBlocks++;
        }
        sinceTheirs = theyTalk ? 0 : sinceTheirs + seconds;
        if (theyTalk) {
            pastHold = false;
            quietSince = false;
        } else if (!pastHold) {
            // Quiet at any block since they stopped, as your reply's own gap
            // before it is: a reply begun inside 0.1 s keeps every block
            // after loud. Asking for this block quiet held such a reply the
            // whole 0.4 s, half of all replies (review, 2026-12-12). With no
            // floor yet, never quiet.
            quietSince |= blockDb < floorDb + NOISE_SPREAD_DB;
            pastHold = sinceTheirs > THEIRS_HOLD_S - EPS
                    || (sinceTheirs > MIN_HOLD_S - EPS && quietSince);
        }
        boolean theyAreQuiet = pastHold;

        if (blockDb >= NO_SOUND_DBFS && theyAreQuiet) {
            noteFloor(blockDb, seconds);
        }
        boolean speech = !Double.isNaN(floorDb) && blockDb >= SPEECH_MIN_DBFS
                && blockDb >= floorDb + SPEECH_OVER_FLOOR_DB;

        if (speech && theyAreQuiet) {
            boolean warming = levelSeconds < WARM_UP_S - EPS;
            levelSeconds += seconds;
            if (warming) {
                window.keep(power, seconds);
                if (levelSeconds >= WARM_UP_S - EPS) {
                    // The warm-up over: none of its blocks counted over 10 dB
                    // above their median. The thump of a phone set down as
                    // the call goes to the speaker comes first, before any
                    // level to measure it by (review, 2026-12-12).
                    window.capToMedian(LEVEL_OUTLIER_DB);
                }
            } else {
                // No block counted over 10 dB above your level: a cough, a
                // laugh or a knock is no measure of it (review, 2026-12-12).
                double counted = Math.min(power, levelPower * Math.pow(10, LEVEL_OUTLIER_DB / 10));
                window.keep(counted, seconds);
                // The balance's own look at your voice: past the warm-up, so
                // every block it takes is counted as the level counts it.
                yoursLong.keep(counted, seconds);
            }
            levelPower = window.mean();
        }
        if (theyAreQuiet && blockDb >= NO_SOUND_DBFS && blockDb < floorDb + NOISE_SPREAD_DB) {
            // Never under the floor: after the noise rises, the mean starts
            // from the new floor, not from the quiet before.
            double floorPower = power(floorDb);
            noisePower = Double.isNaN(noisePower) || noisePower < floorPower ? Math.max(power, floorPower)
                    : noisePower + (power - noisePower) * Math.min(1, seconds / NOISE_SECONDS);
        }
        double cap = MAX_GAIN_DB;
        if (!Double.isNaN(floorDb)) {
            double noiseDb = Double.isNaN(noisePower) ? floorDb
                    : Math.max(floorDb, Math.min(floorDb + NOISE_SPREAD_DB, db(Math.sqrt(noisePower))));
            cap = Math.min(cap, NOISE_OUT_MAX_DBFS - noiseDb);
        }
        double asked = levelSeconds < WARM_UP_S - EPS ? 0 : TARGET_DBFS - db(Math.sqrt(levelPower));
        asked = Math.max(0, Math.min(cap, asked));
        if (asked > wantDb) {
            wantDb = Math.min(asked, wantDb + RISE_DB_PER_S * seconds);
        } else {
            wantDb = Math.max(asked, wantDb - FALL_DB_PER_S * seconds);
        }
        // Their voice may reach your microphone in this very block, as soon
        // as their copy: down within CLOSE_S, not across the block.
        boolean closing = !theyAreQuiet && open > 0;
        open = theyAreQuiet ? Math.min(1, open + seconds / OPEN_S) : 0;
        limitDb = Math.min(0, limitDb + RELEASE_DB_PER_S * seconds);

        double gainDb = Math.max(0, wantDb * open + limitDb);
        double from = applied;
        double to = gainDb == 0 ? 1 : Math.pow(10, gainDb / 20);
        double allowed = Double.POSITIVE_INFINITY;
        // The sample the gain is down to [allowed] by; -1 if it need not be.
        int cutAt = -1;
        if (peak > 0) {
            allowed = Math.max(1, LIMIT / peak);
            if (Math.max(from, to) > allowed) {
                to = Math.min(to, allowed);
                if (from > allowed) {
                    // Down by the first sample [from] would push past the
                    // limit, not in a step at the block's start: those before
                    // it are under the limit at [from] already.
                    cutAt = 0;
                    while (cutAt < frames - 1 && Math.abs(mine[cutAt]) * from <= LIMIT) {
                        cutAt++;
                    }
                }
                // Taken off what the level asks, so the next blocks start here.
                limitDb = Math.min(0, db20(to) - wantDb * open);
            }
        }
        if (from != 1 || to != 1) {
            for (int i = 0; i < frames; i++) {
                double g;
                if (closing) {
                    // To 0 dB within CLOSE_S, and by the first sample [from]
                    // would push past the limit.
                    int span = Math.min(closeSamples, cutAt >= 0 ? cutAt + 1 : frames);
                    g = i + 1 >= span ? to : from + (to - from) * (i + 1) / span;
                } else if (i <= cutAt) {
                    g = from + (allowed - from) * (i + 1) / (cutAt + 1);
                } else if (cutAt >= 0) {
                    g = allowed + (to - allowed) * (i - cutAt) / (frames - 1 - cutAt);
                } else {
                    g = from + (to - from) * (i + 1) / frames;
                }
                long y = Math.round(mine[i] * g);
                mine[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, y));
            }
        }
        applied = to;

        double appliedDb = db20(to);
        maxGainDb = Math.max(maxGainDb, appliedDb);
        if (speech && theyAreQuiet) {
            speechBlocks++;
            speechSeconds += seconds;
            speechGainSum += appliedDb;
            speechPowerSum += power;
        }
    }

    /** [blockDb] into the floor's window, [seconds] long. */
    private void noteFloor(double blockDb, double seconds) {
        partMin[part] = Math.min(partMin[part], blockDb);
        double floor = Double.POSITIVE_INFINITY;
        for (double m : partMin) {
            floor = Math.min(floor, m);
        }
        floorDb = floor;
        partSeconds += seconds;
        if (partSeconds >= FLOOR_WINDOW_S / FLOOR_PARTS) {
            partSeconds = 0;
            part = (part + 1) % FLOOR_PARTS;
            partMin[part] = Double.POSITIVE_INFINITY;
        }
    }

    /**
     * Their side's block: [frames] interleaved stereo frames of [theirs],
     * brought down in place where it comes in louder than yours (THE OTHER
     * SIDE, above). Called on every read, with your microphone or without,
     * after {@link #level}, which reads their side as it came.
     */
    synchronized void balance(short[] theirs, int frames) {
        if (frames <= 0) {
            return;
        }
        double seconds = frames / (double) rate;
        // As the file gets it: the mean of the two channels (Checks.stereo).
        double sum = 0;
        for (int i = 0; i < frames; i++) {
            int mono = (theirs[2 * i] + theirs[2 * i + 1]) / 2;
            sum += (double) mono * mono;
        }
        double power = sum / frames;
        boolean sound = db(Math.sqrt(power)) > THEIRS_TALK_DBFS;
        if (sound) {
            // As for yours: their first half second whole, then none of it
            // counted over 10 dB above its median, and after it no block
            // over 10 dB above their level. A click as their copy opens is
            // no measure of them: counted whole, one 20 ms click at -3 dBFS
            // before a voice at -20 held a 2.7 dB cut at 5.8 dB 4 s on
            // (review, simulated, 2026-12-13). A shout counts, as 10 dB over
            // their level at most.
            boolean warming = theirsLong.seconds() < WARM_UP_S - EPS;
            theirsLong.keep(warming ? power
                    : Math.min(power, theirsLong.mean() * Math.pow(10, LEVEL_OUTLIER_DB / 10)), seconds);
            if (warming && theirsLong.seconds() >= WARM_UP_S - EPS) {
                theirsLong.capToMedian(LEVEL_OUTLIER_DB);
            }
            theirBlocks++;
            theirPowerSum += power;
        }
        // A level from a second of each side, not from its first blocks:
        // theirs counting its half-second warm-up, yours a second past its
        // own.
        if (yoursLong.seconds() >= BALANCE_HEARD_S - EPS && theirsLong.seconds() >= BALANCE_HEARD_S - EPS) {
            double to = Math.max(db(Math.sqrt(yoursLong.mean())), TARGET_DBFS);
            cutWantDb = cutFor(db(Math.sqrt(theirsLong.mean())) - to);
        }
        double from = cutDb;
        double step = CUT_DB_PER_S * seconds;
        cutDb = Math.max(from - step, Math.min(from + step, cutWantDb));
        if (from != 0 || cutDb != 0) {
            // Across the block, sample by sample; never louder than it came:
            // each factor is under 1, and zeros stay zeros.
            double a = Math.pow(10, -from / 20);
            double b = Math.pow(10, -cutDb / 20);
            for (int i = 0; i < frames; i++) {
                double g = a + (b - a) * (i + 1) / frames;
                theirs[2 * i] = (short) Math.round(theirs[2 * i] * g);
                theirs[2 * i + 1] = (short) Math.round(theirs[2 * i + 1] * g);
            }
        }
        maxCutDb = Math.max(maxCutDb, cutDb);
        if (sound) {
            theirCutSum += cutDb;
        }
    }

    /**
     * The cut, dB, for their side [gapDb] over where it is brought: none up
     * to 3 dB; from 3 to 6 dB, growing twice as fast as the gap, so it never
     * jumps; from 6 dB, the whole gap; never more than 10 dB.
     */
    static double cutFor(double gapDb) {
        if (!(gapDb > BALANCE_FREE_DB)) {
            return 0;
        }
        double cut = gapDb >= BALANCE_FULL_DB ? gapDb
                : (gapDb - BALANCE_FREE_DB) * BALANCE_FULL_DB / (BALANCE_FULL_DB - BALANCE_FREE_DB);
        return Math.min(MAX_CUT_DB, cut);
    }

    /**
     * The last [span] seconds of a side's sound, block by block, for its
     * level: a sliding window, not a running mean ("Your level" above). A
     * ring of each block's power as counted and its seconds, oldest at
     * [head].
     */
    static final class Window {
        private final double span;
        private double[] power = new double[256];
        private double[] seconds = new double[256];
        private int head;
        private int n;
        private double total;

        Window(double span) {
            this.span = span;
        }

        /** A block into the window, and the oldest out once the rest still
         *  covers the span. */
        void keep(double blockPower, double blockSeconds) {
            if (n == power.length) {
                double[] p = new double[2 * n];
                double[] t = new double[2 * n];
                for (int i = 0; i < n; i++) {
                    p[i] = power[(head + i) % n];
                    t[i] = seconds[(head + i) % n];
                }
                power = p;
                seconds = t;
                head = 0;
            }
            int at = (head + n) % power.length;
            power[at] = blockPower;
            seconds[at] = blockSeconds;
            n++;
            total += blockSeconds;
            while (n > 1 && total - seconds[head] >= span - EPS) {
                total -= seconds[head];
                head = (head + 1) % power.length;
                n--;
            }
        }

        /** The window's mean power, each block by its seconds; NaN if empty. */
        double mean() {
            double sum = 0;
            double heard = 0;
            for (int i = 0; i < n; i++) {
                int at = (head + i) % power.length;
                sum += power[at] * seconds[at];
                heard += seconds[at];
            }
            return n == 0 ? Double.NaN : sum / heard;
        }

        /** The seconds it holds. */
        double seconds() {
            return total;
        }

        /** No block over [overDb] above the window's median. */
        void capToMedian(double overDb) {
            double[] sorted = new double[n];
            for (int i = 0; i < n; i++) {
                sorted[i] = power[(head + i) % power.length];
            }
            java.util.Arrays.sort(sorted);
            double cap = sorted[(n - 1) / 2] * Math.pow(10, overDb / 10);
            for (int i = 0; i < n; i++) {
                int at = (head + i) % power.length;
                power[at] = Math.min(power[at], cap);
            }
        }

        void clear() {
            head = 0;
            n = 0;
            total = 0;
        }
    }

    /**
     * The loudest [chunk] samples of a ring's [size] from [head], back to
     * back, the last part shorter, as dBFS; -120 if none. Voip.Pump: what of
     * their side has come and waits. The last part counts from 1 ms of
     * stereo (96 samples at 48 kHz): their words' start may be in it.
     */
    static double loudest(short[] ring, int head, int size, int chunk) {
        double most = 0;
        for (int c = 0; c < size; c += chunk) {
            int n = Math.min(chunk, size - c);
            if (n < 96) {
                break;
            }
            double sum = 0;
            for (int i = c; i < c + n; i++) {
                int s = ring[(head + i) % ring.length];
                sum += (double) s * s;
            }
            most = Math.max(most, sum / n);
        }
        return db(Math.sqrt(most));
    }

    /** Back to 0 dB, as for a microphone opened again: its level is new. */
    synchronized void reset() {
        relearn();
        applied = 1;
    }

    /**
     * Learnt again, from 0 dB: the call moved to the speaker, the earpiece or
     * a headset (Voip.Capture.noteRoute), and your voice comes through
     * another microphone at another level. Without this, a voice the earpiece
     * gave loud enough went on being raised for 3 s, to -12 dBFS (simulated,
     * review, 2026-12-12). The sound goes on, so the gain goes back to 0 dB over the
     * next block, not in a step. The report's figures are kept.
     */
    synchronized void relearn() {
        floorDb = Double.NaN;
        java.util.Arrays.fill(partMin, Double.POSITIVE_INFINITY);
        part = 0;
        partSeconds = 0;
        levelPower = Double.NaN;
        levelSeconds = 0;
        window.clear();
        // Your voice for the balance too: it comes through another
        // microphone now. Theirs is kept, their copy the same whatever the
        // route. The cut holds where it is until yours is heard again: kept
        // going toward what your old level asked, it took their side 9.3 dB
        // down within 1.5 s of an early move to the speaker, then back
        // (review, simulated, 2026-12-13).
        yoursLong.clear();
        cutWantDb = cutDb;
        noisePower = Double.NaN;
        wantDb = 0;
        limitDb = 0;
    }

    /** The gain at the end of the last block, dB. */
    synchronized double gainDb() {
        return db20(applied);
    }

    /** The most your side was raised, dB. */
    synchronized double maxGainDb() {
        return maxGainDb;
    }

    /** Blocks of your side seen at all: 0 if the microphone never gave one. */
    synchronized long blocks() {
        return blocks;
    }

    /** Your speech heard on its own, in blocks: 0 if none was. */
    synchronized long speechBlocks() {
        return speechBlocks;
    }

    /** How loud your speech came in, dBFS: its mean power, as it came. */
    synchronized double speechInDb() {
        return speechBlocks == 0 ? -120 : db(Math.sqrt(speechPowerSum / speechBlocks));
    }

    /** How much your speech was raised, on average, dB. */
    synchronized double speechGainDb() {
        return speechBlocks == 0 ? 0 : speechGainSum / speechBlocks;
    }

    /** Your speech heard on its own, in seconds. */
    synchronized double speechSeconds() {
        return speechSeconds;
    }

    /** The cut on their side at the end of the last block, dB. */
    synchronized double cutDb() {
        return cutDb;
    }

    /** The most their side was brought down, dB. */
    synchronized double maxCutDb() {
        return maxCutDb;
    }

    /** How loud your microphone came in while they talked, dBFS: their
     *  voice on speaker, or yours over theirs; -120 if none. */
    synchronized double micWhileTheyTalkDb() {
        return whileTheyTalkBlocks == 0 ? -120 : db(Math.sqrt(whileTheyTalkPowerSum / whileTheyTalkBlocks));
    }

    /** Blocks of their sound: 0 if none came. */
    synchronized long theirBlocks() {
        return theirBlocks;
    }

    /** How loud their sound came in, dBFS: its mean power, as it came. */
    synchronized double theirsInDb() {
        return theirBlocks == 0 ? -120 : db(Math.sqrt(theirPowerSum / theirBlocks));
    }

    /** How much their side was brought down while it sounded, on average, dB. */
    synchronized double theirCutDb() {
        return theirBlocks == 0 ? 0 : theirCutSum / theirBlocks;
    }

    /** Whether the other side ever talked: if not, a sound of theirs leaking
     *  into your microphone could not be told from your voice. */
    synchronized boolean theirsSounded() {
        return theirsSounded;
    }

    /** Full scale, 32768, is 0 dB; silence -120. */
    static double db(double rms) {
        return rms <= 0 ? -120 : 20 * Math.log10(rms / 32768.0);
    }

    /** The mean squared sample of a block at [dbfs]. */
    private static double power(double dbfs) {
        double rms = 32768 * Math.pow(10, dbfs / 20);
        return rms * rms;
    }

    private static double db20(double factor) {
        return factor == 1 ? 0 : 20 * Math.log10(factor);
    }
}
