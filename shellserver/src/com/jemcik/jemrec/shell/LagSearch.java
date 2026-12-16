package com.jemcik.jemrec.shell;

/**
 * How far apart their voice is in your microphone and in its copy: the lag
 * EchoLineUp lines the two sides up by.
 *
 * Where their voice comes back into your microphone well after its copy,
 * the two in the file are heard as an echo or a hollow voice, also with the
 * leak brought down (MicLevel's duck). On the Honor Magic 8 Pro (WhatsApp,
 * 2026-12-15) it came back 74.0 ms late at the earpiece, upside down, 13 to
 * 14 dB under their side as it went into the file, and the user heard
 * "significant echo"; brought down 10 dB more it was still hollow, and
 * moved 75 ms to land on its copy it was not. On the speaker it came 4.4 ms
 * late: one voice. CallVault meets a OnePlus earpiece 60 to 76 ms late, as
 * loud as the copy, and lines the two up the same way (server/echo,
 * bcfab70).
 *
 * GCC-PHAT (Knapp and Carter, 1976): the cross-spectrum of the two, each bin
 * brought to one, back to time. Whitened, every frequency counts alike, so
 * a copy of their voice in the microphone gives one sharp peak at its lag
 * whatever its level or its tone, and your own voice, which is not in their
 * copy, only a low, flat floor. A steady tone gives none: whitened, one
 * frequency is a sinusoid across every lag. A ring that starts and stops
 * gives its own lag by its edges, which is their voice's: it comes back the
 * same way (the Honor's WhatsApp ring, 74.0 to 74.1 ms, as the voice).
 *
 * At 16 kHz, over the last 2.048 s; one search at a time, its arrays kept.
 * Plain Java: tested off the phone (LagSearchTest).
 */
final class LagSearch {

    /** What it works at: the 48 kHz capture, each three samples averaged
     *  into one (EchoLineUp.feed, as CallVault). */
    static final int RATE = 16_000;
    /** The last 2.048 s searched: CallVault's window, enough for a few
     *  words of theirs at the slowest speech. */
    static final int SIZE = 32_768;
    /** Zero-padded to twice the window: lags under SIZE do not wrap. */
    private static final int FFT = 2 * SIZE;
    /** Shorter lags are taken as one voice, not an echo: 20 ms is
     *  CallVault's floor. Where two copies of a sound are heard apart runs
     *  from about 2 ms to 100 ms or more by the sound and the listener (the
     *  precedence effect; Litovsky et al., JASA 106(4), 1999); the Honor's
     *  speaker's 4.4 ms was heard as one voice, its earpiece's 74 ms as an
     *  echo (2026-12-15). A copy within it that is the strongest - CallVault
     *  has seen one at about 0 ms in a real call - means nothing is lined up
     *  (Estimate.strong). */
    static final int MIN_LAG = RATE / 50;
    /** Their voice back up to 250 ms after its copy (CallVault's range). */
    static final int MAX_BEHIND = RATE / 4;
    /** Their voice back up to 200 ms before its copy: the copy read late,
     *  waiting in Voip.Capture up to 200 ms (MAX_AHEAD there): 0 to 90 ms
     *  on the emulators (trace17, 2026-12-14), all 200 on one boot of the
     *  Android 16 AVD (ear_echo, 2026-12-15). */
    static final int MAX_AHEAD = RATE / 5;
    /** Their copy quieter than -40 dBFS over the window: nothing to find. */
    static final double MIN_COPY_RMS = 0.01 * 32768;
    /** How far the peak must stand over the RMS of the lags searched: 8,
     *  CallVault's. The Honor's ear call, where strong: 12.1 to 32.5
     *  (2026-12-15). */
    static final double MIN_PROMINENCE = 8;
    /** Under this a bin holds nothing to whiten: left out. */
    private static final double TINY = 1e-9;

    /** One search's answer: [lag] in 16 kHz samples, positive where your
     *  microphone hears their voice after its copy, and [fine] between
     *  samples; [peak] the whitened correlation there, negative where their
     *  voice comes back upside down (the Honor's earpiece: -0.07 to -0.28,
     *  2026-12-15); [prominence] that over the RMS of all lags searched. */
    static final class Estimate {
        final int lag;
        final double fine;
        final double peak;
        final double prominence;
        /** The strongest copy under MIN_LAG, as |correlation|, and its lag. */
        final double near;
        final int nearLag;

        Estimate(int lag, double fine, double peak, double prominence, double near, int nearLag) {
            this.lag = lag;
            this.fine = fine;
            this.peak = peak;
            this.prominence = prominence;
            this.near = near;
            this.nearLag = nearLag;
        }

        /** Their voice in your microphone, its strongest copy, 20 ms or more
         *  from its copy and standing clear of the other lags. Stronger
         *  than any copy within 20 ms too: on the Honor's speaker call (4.4
         *  ms) 12 of 158 searches passed the bar at some far lag, 1 with
         *  this; and where a closer copy is the louder, lining up a later one
         *  would put the louder that far off, an echo of its own. */
        boolean strong() {
            return prominence >= MIN_PROMINENCE && Math.abs(peak) > near;
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.US, "%.2f ms (peak %.2f, %.1f over the rest, near %.2f)",
                    fine * 1000.0 / RATE, peak, prominence, near);
        }
    }

    /** 2 MB in all: made only where a search is made (EchoLineUp). */
    private final double[] micRe = new double[FFT];
    private final double[] micIm = new double[FFT];
    private final double[] copyRe = new double[FFT];
    private final double[] copyIm = new double[FFT];
    private final Fft fft = new Fft(FFT);

    /**
     * The lag of their voice in [mic] behind [copy], both SIZE samples at
     * RATE, the oldest first; null where their copy held too little sound
     * to tell (MIN_COPY_RMS).
     */
    @Nullable Estimate search(double[] mic, double[] copy) {
        if (mic.length != SIZE || copy.length != SIZE) {
            throw new IllegalArgumentException("wants " + SIZE + " samples a side");
        }
        double sum = 0;
        for (double v : copy) {
            sum += v * v;
        }
        if (Math.sqrt(sum / SIZE) < MIN_COPY_RMS) {
            return null;
        }
        double[] mr = micRe;
        double[] mi = micIm;
        double[] cr = copyRe;
        double[] ci = copyIm;
        System.arraycopy(mic, 0, mr, 0, SIZE);
        java.util.Arrays.fill(mr, SIZE, FFT, 0);
        java.util.Arrays.fill(mi, 0);
        System.arraycopy(copy, 0, cr, 0, SIZE);
        java.util.Arrays.fill(cr, SIZE, FFT, 0);
        java.util.Arrays.fill(ci, 0);
        fft.transform(mr, mi, false);
        fft.transform(cr, ci, false);
        // mic times the copy's conjugate, each bin brought to one: back in
        // time, the peak at k where mic[n] holds copy[n - k].
        for (int k = 0; k < FFT; k++) {
            double re = mr[k] * cr[k] + mi[k] * ci[k];
            double im = mi[k] * cr[k] - mr[k] * ci[k];
            double mag = Math.hypot(re, im);
            if (mag < TINY) {
                mr[k] = 0;
                mi[k] = 0;
            } else {
                mr[k] = re / mag;
                mi[k] = im / mag;
            }
        }
        fft.transform(mr, mi, true);
        int best = 0;
        double bestAbs = -1;
        double nearAbs = 0;
        int nearLag = 0;
        double sumSq = 0;
        int count = 0;
        // Behind: k from MIN_LAG; ahead: wrapped to the array's end.
        for (int lag = -MAX_AHEAD; lag <= MAX_BEHIND; lag++) {
            double v = at(mr, lag);
            if (Math.abs(lag) < MIN_LAG) {
                if (Math.abs(v) > nearAbs) {
                    nearAbs = Math.abs(v);
                    nearLag = lag;
                }
                continue;
            }
            sumSq += v * v;
            count++;
            if (Math.abs(v) > bestAbs) {
                bestAbs = Math.abs(v);
                best = lag;
            }
        }
        double rms = Math.sqrt(sumSq / count);
        double peak = at(mr, best);
        // Between samples: a parabola through the peak and its neighbours,
        // their signs turned with the peak's. At 48 kHz the line-up then
        // lands within a sample (LagSearchTest).
        double before = at(mr, best - 1) * Math.signum(peak);
        double after = at(mr, best + 1) * Math.signum(peak);
        double curve = before - 2 * Math.abs(peak) + after;
        double shift = curve < 0 ? 0.5 * (before - after) / curve : 0;
        return new Estimate(best, best + Math.max(-0.5, Math.min(0.5, shift)), peak,
                rms > 0 ? bestAbs / rms : 0, nearAbs, nearLag);
    }

    /** The correlation at [lag], an ahead lag wrapped to the array's end. */
    private static double at(double[] correlation, int lag) {
        return correlation[lag >= 0 ? lag : FFT + lag];
    }

    /**
     * An iterative radix-2 FFT of one size, its tables made once. Inverse
     * scaled by 1/n, so a round trip gives back what went in.
     */
    static final class Fft {
        private final int n;
        private final double[] cos;
        private final double[] sin;
        private final int[] reversed;

        Fft(int n) {
            if (n < 2 || Integer.bitCount(n) != 1) {
                throw new IllegalArgumentException("a power of two: " + n);
            }
            this.n = n;
            cos = new double[n / 2];
            sin = new double[n / 2];
            for (int i = 0; i < n / 2; i++) {
                cos[i] = Math.cos(2 * Math.PI * i / n);
                sin[i] = Math.sin(2 * Math.PI * i / n);
            }
            reversed = new int[n];
            int bits = Integer.numberOfTrailingZeros(n);
            for (int i = 0; i < n; i++) {
                reversed[i] = Integer.reverse(i) >>> (32 - bits);
            }
        }

        void transform(double[] re, double[] im, boolean inverse) {
            if (re.length != n || im.length != n) {
                throw new IllegalArgumentException("wants " + n + " values");
            }
            for (int i = 0; i < n; i++) {
                int j = reversed[i];
                if (j > i) {
                    double t = re[i];
                    re[i] = re[j];
                    re[j] = t;
                    t = im[i];
                    im[i] = im[j];
                    im[j] = t;
                }
            }
            double sign = inverse ? 1 : -1;
            for (int size = 2; size <= n; size *= 2) {
                int half = size / 2;
                int step = n / size;
                for (int start = 0; start < n; start += size) {
                    for (int k = 0; k < half; k++) {
                        double wr = cos[k * step];
                        double wi = sign * sin[k * step];
                        int a = start + k;
                        int b = a + half;
                        double xr = re[b] * wr - im[b] * wi;
                        double xi = re[b] * wi + im[b] * wr;
                        re[b] = re[a] - xr;
                        im[b] = im[a] - xi;
                        re[a] += xr;
                        im[a] += xi;
                    }
                }
            }
            if (inverse) {
                for (int i = 0; i < n; i++) {
                    re[i] /= n;
                    im[i] /= n;
                }
            }
        }
    }
}
