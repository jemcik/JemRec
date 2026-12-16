package com.jemcik.jemrec.shell;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Lines their side up with their voice in your microphone, so a recording
 * holds their voice once where it comes back late - at the earpiece, mostly.
 *
 * In a messenger call your side is the microphone and theirs a copy of
 * their voice from the mixer. Where the phone plays them at the ear, the
 * microphone hears them too, and that copy comes into it later than theirs
 * into the file: 74.0 ms on the Honor Magic 8 Pro (WhatsApp, 2026-12-15),
 * upside down, 13 to 14 dB under their side as written. Two copies that far
 * apart are heard as an echo, a hollow voice (the user, listening); brought
 * down 10 dB more it still was, and their side moved 75 ms later it was not.
 * So their side is delayed by the lag LagSearch finds, and the two land
 * together. It is also when you heard them: the file then matches the call
 * as it reached your ear. Where the microphone hears them before their copy
 * - the copy read late, waiting up to 200 ms in Voip.Capture (0 to 90 ms
 * on the emulators on 2026-12-14, all 200 on one boot of the Android 16
 * AVD on 2026-12-15) - your side is delayed instead. Under 20 ms nothing moves:
 * two copies that close are taken as one voice (the Honor's speaker: 4.4
 * ms, heard as one).
 *
 * CallVault does the same for its mono mix (server/echo, bcfab70, from a
 * OnePlus earpiece 60 to 76 ms late): GCC-PHAT once a second, three
 * searches agreeing within 1 ms, a move while their side is quiet or after
 * 10 s. Unlike it, a move here waits for quiet across all it repeats or
 * skips - the last lag's worth, not only the last 20 ms, which can hold the
 * tail of their last word - and is faded across 20 ms where it cannot wait;
 * the lag is found either way; a route change takes the delay back to none,
 * as the lag is the route's; and a lag is taken only where its copy is the
 * strongest within 20 ms of their side too (LagSearch.Estimate.strong):
 * where a copy closer than that is the louder - CallVault saw one at about
 * 0 ms in a real call, not saying on which phone - lining up the later one
 * would put the louder copy that far off, an echo of its own, so nothing
 * moves.
 *
 * Works on the recording as written, after MicLevel: level() and balance()
 * see the two as captured, and every level rule stands. Feed and apply on
 * the read's thread; relearn from any. Plain Java: tested off the phone
 * (EchoLineUpTest).
 */
final class EchoLineUp {

    static final int RATE = 48_000;
    private static final int DECIMATE = RATE / LagSearch.RATE;
    /** A search a second of recording, as CallVault. */
    static final int SEARCH_EVERY = RATE;
    /** Of the last OF searches with their side sounding, AGREE must find
     *  their voice at one lag. */
    static final int AGREE = 4;
    static final int OF = 5;
    /** Within 1 ms of each other, in 16 kHz samples. */
    private static final double AGREE_SPREAD = LagSearch.RATE / 1000.0;
    /** A settled lag this far from the one applied moves it: 1 ms. */
    static final int RETUNE = RATE / 1000;
    /** A side under this (about -36 dBFS) is quiet: a move there is not heard. */
    static final int QUIET_PEAK = 500;
    /** A move waits for quiet 10 s at most. */
    static final int FORCE_AFTER = 10 * RATE;
    /** Their side delayed 250 ms at most, yours 200 ms: LagSearch's range. */
    static final int MAX_THEIRS = LagSearch.MAX_BEHIND * DECIMATE;
    static final int MAX_MINE = LagSearch.MAX_AHEAD * DECIMATE;

    /** One thread for every recording's searches, made at the first. */
    private static final class Shared {
        static final Executor SEARCHES = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "jemrec-echo");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** One search's result, for the recording state it was asked in. */
    private static final class Result {
        final int generation;
        @Nullable final LagSearch.Estimate estimate;

        Result(int generation, @Nullable LagSearch.Estimate estimate) {
            this.generation = generation;
            this.estimate = estimate;
        }
    }

    /** The last 2.048 s of both sides at 16 kHz, and copies for a search.
     *  Made at the first feed: a recording with no mixer copy never needs it. */
    private static final class History {
        final double[] mic = new double[LagSearch.SIZE];
        final double[] copy = new double[LagSearch.SIZE];
        final double[] micShot = new double[LagSearch.SIZE];
        final double[] copyShot = new double[LagSearch.SIZE];
        int pos;
        int filled;
        int phase;
        double micSum;
        double copySum;
        int sinceSearch;

        void clear() {
            pos = 0;
            filled = 0;
            phase = 0;
            micSum = 0;
            copySum = 0;
            sinceSearch = 0;
        }
    }

    private final Executor searches;
    private final DelayLine theirLine = new DelayLine(2, MAX_THEIRS);
    private final DelayLine myLine = new DelayLine(1, MAX_MINE);
    private final ArrayDeque<LagSearch.Estimate> recent = new ArrayDeque<>();
    private final AtomicBoolean searching = new AtomicBoolean();
    private final AtomicReference<Result> finished = new AtomicReference<>();
    private final AtomicBoolean relearn = new AtomicBoolean();
    private final AtomicBoolean cut = new AtomicBoolean();
    /** Read and written on the read's thread only. */
    private @Nullable History history;
    /** Bumped at each relearn, on the read's thread: a search asked before
     *  it is dropped. */
    private int generation;
    /** Made on the search thread at its first search; the flag `searching`
     *  orders one search after the last. */
    private @Nullable LagSearch search;
    private @Nullable String note;
    private long framesOut;

    // For the report: written on the read's thread, read by CallReport.
    private final AtomicInteger searched = new AtomicInteger();
    private final AtomicInteger found = new AtomicInteger();
    private final AtomicInteger moves = new AtomicInteger();
    private final AtomicInteger forced = new AtomicInteger();
    private final AtomicInteger settles = new AtomicInteger();
    private volatile int appliedFrames;
    private volatile int targetFrames;
    private volatile double firstMovedS = -1;
    private volatile boolean upsideDown;
    private volatile double lastFoundMs = Double.NaN;
    private volatile @Nullable LagSearch.Estimate lastSearch;
    private volatile @Nullable String failure;

    /** At [rate], the capture's one rate (AudioConfig.SAMPLE_RATE). */
    EchoLineUp(int rate) {
        this(rate, null);
    }

    /** [searches] runs each search; tests run them in place. */
    EchoLineUp(int rate, @Nullable Executor searches) {
        if (rate != RATE) {
            throw new IllegalArgumentException("lines up at " + RATE + " Hz, not " + rate);
        }
        this.searches = searches != null ? searches : Shared.SEARCHES;
    }

    /**
     * One read's two sides as captured, before MicLevel: [mine] mono, and
     * [theirs] two channels interleaved, [frames] each. [fromMic] false -
     * no microphone - pauses the search; what is applied stays.
     */
    void feed(short[] mine, boolean fromMic, short[] theirs, int frames) {
        if (cut.getAndSet(false)) {
            relearn.set(false);
            forget();
            theirLine.clear();
            myLine.clear();
            appliedFrames = 0;
        } else if (relearn.getAndSet(false)) {
            forget();
        }
        Result done = finished.getAndSet(null);
        if (done != null && done.generation == generation) {
            take(done.estimate);
        }
        if (failure != null || !fromMic) {
            return;
        }
        History h = history;
        if (h == null) {
            h = history = new History();
        }
        for (int i = 0; i < frames; i++) {
            h.micSum += mine[i];
            h.copySum += (theirs[2 * i] + theirs[2 * i + 1]) * 0.5;
            if (++h.phase == DECIMATE) {
                h.mic[h.pos] = h.micSum / DECIMATE;
                h.copy[h.pos] = h.copySum / DECIMATE;
                h.pos = (h.pos + 1) % LagSearch.SIZE;
                h.filled = Math.min(LagSearch.SIZE, h.filled + 1);
                h.phase = 0;
                h.micSum = 0;
                h.copySum = 0;
            }
        }
        h.sinceSearch += frames;
        if (h.sinceSearch < SEARCH_EVERY || h.filled < LagSearch.SIZE) {
            return;
        }
        // Still busy with the last: tried again at the next read, not queued.
        if (!searching.compareAndSet(false, true)) {
            return;
        }
        h.sinceSearch = 0;
        int tail = LagSearch.SIZE - h.pos;
        System.arraycopy(h.mic, h.pos, h.micShot, 0, tail);
        System.arraycopy(h.mic, 0, h.micShot, tail, h.pos);
        System.arraycopy(h.copy, h.pos, h.copyShot, 0, tail);
        System.arraycopy(h.copy, 0, h.copyShot, tail, h.pos);
        double[] mic = h.micShot;
        double[] copy = h.copyShot;
        int asked = generation;
        try {
            searches.execute(() -> run(mic, copy, asked));
        } catch (RejectedExecutionException e) {
            searching.set(false);
            fail(e);
        }
    }

    /** On the search thread: one search, its answer left for the next feed. */
    private void run(double[] mic, double[] copy, int asked) {
        try {
            LagSearch s = search;
            if (s == null) {
                s = search = new LagSearch();
            }
            finished.set(new Result(asked, s.search(mic, copy)));
        } catch (Throwable e) {
            // Anything: a fault in a search ends the line-up for this
            // recording, said once, and touches nothing else (out of this
            // thread, Main's handler would log it with no word of what it
            // cost). CallVault passes its far side through raw for the rest
            // of the call on any throw (SafeFarAligner).
            fail(e);
        } finally {
            searching.set(false);
        }
    }

    /** No search is made again in this recording. What is applied stays,
     *  and a move already settled is still made; a change of route still
     *  takes the delay back to none, as a lag kept from another route would
     *  put their voice that far off its copy. */
    private void fail(Throwable e) {
        if (failure == null) {
            failure = e.toString();
        }
    }

    private void take(@Nullable LagSearch.Estimate e) {
        if (e == null) {
            return; // their side quiet: nothing to judge
        }
        searched.incrementAndGet();
        lastSearch = e;
        if (e.strong()) {
            found.incrementAndGet();
            lastFoundMs = e.fine * 1000.0 / LagSearch.RATE;
        }
        recent.addLast(e);
        if (recent.size() > OF) {
            recent.removeFirst();
        }
        double[] lags = new double[OF];
        int n = 0;
        boolean inverted = false;
        for (LagSearch.Estimate r : recent) {
            if (r.strong()) {
                lags[n++] = r.fine;
                inverted = r.peak < 0; // the newest that found it
            }
        }
        Arrays.sort(lags, 0, n);
        // The first AGREE in a row within 1 ms: their middle one.
        double settled = Double.NaN;
        for (int i = 0; i + AGREE <= n; i++) {
            if (lags[i + AGREE - 1] - lags[i] <= AGREE_SPREAD) {
                settled = lags[i + AGREE / 2];
                break;
            }
        }
        if (Double.isNaN(settled)) {
            return;
        }
        int lag = (int) Math.round(settled * DECIMATE);
        lag = Math.max(-MAX_MINE, Math.min(MAX_THEIRS, lag));
        if (Math.abs(lag - target()) >= RETUNE) {
            upsideDown = inverted;
            theirLine.moveTo(Math.max(0, lag));
            myLine.moveTo(Math.max(0, -lag));
            targetFrames = target();
            settles.incrementAndGet();
        }
    }

    /** Where the two lines are heading: + their side later, - yours. */
    private int target() {
        return theirLine.target > 0 ? theirLine.target : -myLine.target;
    }

    /**
     * The same read after MicLevel, as it goes into the file: each side
     * delayed in place by what is applied, a move made where it goes unheard.
     */
    void apply(short[] mine, short[] theirs, int frames) {
        boolean movedTheirs = theirLine.process(theirs, frames);
        boolean movedMine = myLine.process(mine, frames);
        if (movedTheirs || movedMine) {
            moves.incrementAndGet();
            if ((movedTheirs && theirLine.wasForced) || (movedMine && myLine.wasForced)) {
                forced.incrementAndGet();
            }
            // Their side against yours: while one line has moved and the
            // other not yet, both may hold a delay.
            int now = theirLine.applied - myLine.applied;
            appliedFrames = now;
            if (now != 0 && firstMovedS < 0) {
                firstMovedS = framesOut / (double) RATE;
            }
            note = now == 0 ? "voip: the two sides back as captured, nothing lined up"
                    : String.format(Locale.US, "voip: %s side %.1f ms later, onto their voice in your microphone%s%s",
                            now > 0 ? "their" : "your", Math.abs(now) * 1000.0 / RATE,
                            upsideDown ? " (upside down)" : "",
                            (movedTheirs && theirLine.wasForced) || (movedMine && myLine.wasForced)
                                    ? ", moved after 10 s without a quiet moment" : "");
        }
        framesOut += frames;
    }

    /** A line to log about the last move, once. */
    @Nullable String takeNote() {
        String n = note;
        note = null;
        return n;
    }

    /** A line to log, once, where a search failed. */
    @Nullable String takeFailure() {
        String failed = failure;
        if (failed == null || failureSaid) {
            return null;
        }
        failureSaid = true;
        return "voip: the echo search failed, no lag looked for from now on: " + failed;
    }

    private boolean failureSaid;

    /** Heard elsewhere now - the earpiece, the speaker, a headset - or the
     *  capture or its microphone opened again: the lag is the route's and
     *  the capture's, so it is learnt anew from none. A volume change keeps
     *  it (74 ms across presses, the Honor). Any thread. */
    void relearn() {
        relearn.set(true);
    }

    /** A capture made anew for this recording (at its first read,
     *  Voip.Capture.read): the delay is dropped at once, not moved where
     *  quiet - the file already has a seam here, and the last capture's end,
     *  never written, would come out first. Then learnt anew, as relearn.
     *  Any thread. */
    void cut() {
        cut.set(true);
    }

    private void forget() {
        generation++;
        recent.clear();
        History h = history;
        if (h != null) {
            h.clear();
        }
        theirLine.moveTo(0);
        myLine.moveTo(0);
        targetFrames = 0;
    }

    // The report.

    /** Searches made with their side sounding. */
    int searched() {
        return searched.get();
    }

    /** Of those, ones that found their voice in your microphone. */
    int found() {
        return found.get();
    }

    int moves() {
        return moves.get();
    }

    int forced() {
        return forced.get();
    }

    /** Lags settled on, each a move asked for: made, replaced by a newer
     *  one, or dropped by a change of route or capture before a quiet
     *  moment. */
    int settles() {
        return settles.get();
    }

    /** What is applied now, in ms: + their side later, - yours. */
    double appliedMs() {
        return appliedFrames * 1000.0 / RATE;
    }

    /** Where a settled lag has the two going, in ms, as appliedMs: where it
     *  differs, the move waits for a quiet moment. */
    double targetMs() {
        return targetFrames * 1000.0 / RATE;
    }

    /** When it was first lined up, in s of the recording through the mixer;
     *  -1 never. */
    double firstMovedS() {
        return firstMovedS;
    }

    boolean upsideDown() {
        return upsideDown;
    }

    /** The last search made with their side sounding, found or not: where
     *  nothing lines up, what it saw. */
    @Nullable LagSearch.Estimate lastSearch() {
        return lastSearch;
    }

    /** Where the last search that found it put their voice in your
     *  microphone, in ms after their copy as captured (- before); NaN none. */
    double lastFoundMs() {
        return lastFoundMs;
    }

    @Nullable String failure() {
        return failure;
    }

    /**
     * A delay of one side, by whole frames, moved where it goes unheard.
     * A move repeats (later) or skips (sooner) the frames between the two
     * delays: it is made once all of that, and the 20 ms around it, is
     * quiet; after 10 s it is made anyway, faded across one block so it
     * does not click.
     */
    static final class DelayLine {
        private final int channels;
        private final int max;
        private final short[] ring;
        private final int mask;
        private int write;
        int applied;
        int target;
        private int pendingFor = -1;
        /** Frames in a row, the newest last, with every channel under QUIET_PEAK. */
        private int quietRun;
        boolean wasForced;

        DelayLine(int channels, int max) {
            this.channels = channels;
            this.max = max;
            int frames = Integer.highestOneBit(2 * (max + RATE / 10) - 1);
            ring = new short[frames * channels];
            mask = frames - 1;
            quietRun = frames; // nothing written yet: silence
        }

        /** Back to none at once, the ring emptied. */
        void clear() {
            Arrays.fill(ring, (short) 0);
            applied = 0;
            target = 0;
            pendingFor = -1;
            quietRun = mask + 1;
            wasForced = false;
        }

        void moveTo(int frames) {
            target = Math.max(0, Math.min(max, frames));
            if (target == applied) {
                pendingFor = -1;
            } else if (pendingFor < 0) {
                pendingFor = 0;
            }
        }

        /** [buf], [frames] of [channels] interleaved, delayed in place;
         *  true where the delay moved in it. */
        boolean process(short[] buf, int frames) {
            if (frames > mask + 1 - max) {
                throw new IllegalArgumentException("a block of " + frames + " frames");
            }
            for (int i = 0; i < frames; i++) {
                boolean loud = false;
                int at = ((write + i) & mask) * channels;
                for (int c = 0; c < channels; c++) {
                    short v = buf[i * channels + c];
                    ring[at + c] = v;
                    loud |= Math.abs(v) >= QUIET_PEAK;
                }
                quietRun = loud ? 0 : Math.min(quietRun + 1, mask + 1);
            }
            int from = applied;
            int to = applied;
            wasForced = false;
            if (target != applied) {
                pendingFor += frames;
                if (quietRun >= Math.max(applied, target) + frames) {
                    to = target;
                } else if (pendingFor >= FORCE_AFTER) {
                    to = target;
                    wasForced = true;
                }
            }
            for (int i = 0; i < frames; i++) {
                int old = ((write + i - from) & mask) * channels;
                int now = ((write + i - to) & mask) * channels;
                double w = (i + 1) / (double) frames;
                for (int c = 0; c < channels; c++) {
                    buf[i * channels + c] = from == to ? ring[old + c]
                            : (short) Math.round(ring[old + c] * (1 - w) + ring[now + c] * w);
                }
            }
            write = (write + frames) & mask;
            if (from == to) {
                return false;
            }
            applied = to;
            pendingFor = -1;
            return true;
        }
    }
}
