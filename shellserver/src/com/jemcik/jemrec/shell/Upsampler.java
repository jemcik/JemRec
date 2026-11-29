package com.jemcik.jemrec.shell;

/**
 * 16 kHz mono to 48 kHz stereo, the same sound in both channels: the call
 * capture asked for in mono (CallForm.MONO) made into the PCM every other
 * capture gives the encoder, so a call can move between captures under one
 * encoder (PhoneCapture) and every file stays 48 kHz stereo.
 *
 * WHY 16 kHz MONO AT ALL. ShizuCallRecorder asked for the call capture as
 * JemRec does, 48 kHz stereo, through scrcpy, and lost the far side on a
 * OnePlus Nord CE 5G (its issue #57, on loudspeaker) and a Galaxy S20+
 * (#130); its 2.0 asks for 16 kHz mono, and both users confirmed both sides
 * (2026-10-15, 2026-10-16). Issue #145's OnePlus gave JemRec only its
 * owner's voice. BCR asks for mono too (16 kHz for Opus).
 *
 * HOW. Interpolation by 3, as any polyphase resampler does it: a zero-stuffed
 * 48 kHz signal through a low-pass FIR, computed one phase at a time, so only
 * the real input samples are multiplied. The filter is a Kaiser-windowed sinc:
 * flat to 7 kHz (AMR-WB, the usual wideband call codec, carries under 7 kHz),
 * at least 69 dB down from 9 kHz, where a 7 kHz tone's first image falls
 * (16 - 7). Those two figures are computed from its taps (to 0.003 dB, and
 * -69.0 dB at the worst place from 9 to 24 kHz, 2026-11-28); UpsamplerTest
 * measures them on tones. Each phase sums to 1, so DC and level come through as they were
 * and no 16 kHz ripple is left by phases of unequal gain. History is kept
 * between chunks: a call read in any chunk sizes gives the same output.
 *
 * DELAY: (TAPS - 1) / 2 output samples, {@link #DELAY_FRAMES} = 1.1 ms, not
 * corrected: the recording's timestamps are the capture's, and a millisecond
 * is below anything they are used for (PacketClock places packets by 20 ms).
 *
 * Plain Java, tested off the phone (UpsamplerTest).
 */
final class Upsampler {

    static final int FACTOR = 3;
    /** Taps per phase; the filter has FACTOR times as many. */
    static final int PER_PHASE = 36;
    static final int TAPS = PER_PHASE * FACTOR;
    /** Output frames the filter delays the signal by: (TAPS - 1) / 2. */
    static final double DELAY_FRAMES = (TAPS - 1) / 2.0;

    /** Output rate 48 kHz: the pass band's edge and the stop band's start. */
    private static final double OUT_RATE = 48_000;
    private static final double PASS_HZ = 7_000;
    private static final double STOP_HZ = 9_000;
    /** Kaiser's beta for about 70 dB (Kaiser: 0.1102 * (A - 8.7) for A > 50). */
    private static final double BETA = 0.1102 * (70 - 8.7);

    /** The filter, by phase: phase p's k-th tap is h[k * FACTOR + p]. */
    private static final double[][] PHASES = phases();

    /** The last PER_PHASE - 1 input samples, oldest first: the history. */
    private final double[] history = new double[PER_PHASE - 1];

    /**
     * [frames] input samples of [in], from 0, upsampled into [out] as
     * interleaved stereo from 0: FACTOR * frames frames, 2 * FACTOR * frames
     * shorts. Returns the frames written.
     */
    int upsample(short[] in, int frames, short[] out) {
        int keep = history.length;
        double[] x = new double[keep + frames];
        System.arraycopy(history, 0, x, 0, keep);
        for (int i = 0; i < frames; i++) {
            x[keep + i] = in[i];
        }
        int o = 0;
        for (int m = 0; m < frames; m++) {
            // x[keep + m] is input sample m; the k-th tap meets sample m - k.
            int newest = keep + m;
            for (int p = 0; p < FACTOR; p++) {
                double[] h = PHASES[p];
                double acc = 0;
                for (int k = 0; k < PER_PHASE; k++) {
                    acc += h[k] * x[newest - k];
                }
                short s = clip(acc);
                out[o++] = s;
                out[o++] = s;
            }
        }
        // The newest samples are the next chunk's history.
        System.arraycopy(x, x.length - keep, history, 0, keep);
        return frames * FACTOR;
    }

    private static short clip(double v) {
        long r = Math.round(v);
        if (r > Short.MAX_VALUE) {
            return Short.MAX_VALUE;
        }
        if (r < Short.MIN_VALUE) {
            return Short.MIN_VALUE;
        }
        return (short) r;
    }

    /** The windowed sinc at 48 kHz, cut off midway between pass and stop,
     *  split into its phases, each made to sum to 1. */
    private static double[][] phases() {
        double cutoff = (PASS_HZ + STOP_HZ) / 2 / OUT_RATE; // cycles per output sample
        double middle = (TAPS - 1) / 2.0;
        double[] h = new double[TAPS];
        for (int n = 0; n < TAPS; n++) {
            double t = n - middle;
            double sinc = t == 0 ? 2 * cutoff : Math.sin(2 * Math.PI * cutoff * t) / (Math.PI * t);
            double r = 2 * n / (double) (TAPS - 1) - 1;
            h[n] = sinc * bessel0(BETA * Math.sqrt(Math.max(0, 1 - r * r))) / bessel0(BETA);
        }
        double[][] phases = new double[FACTOR][PER_PHASE];
        for (int p = 0; p < FACTOR; p++) {
            double sum = 0;
            for (int k = 0; k < PER_PHASE; k++) {
                phases[p][k] = h[k * FACTOR + p];
                sum += phases[p][k];
            }
            for (int k = 0; k < PER_PHASE; k++) {
                phases[p][k] /= sum;
            }
        }
        return phases;
    }

    /** The modified Bessel function of the first kind, order 0, by its series. */
    static double bessel0(double x) {
        double sum = 1;
        double term = 1;
        double half = x / 2;
        for (int k = 1; k < 50; k++) {
            term *= (half / k) * (half / k);
            sum += term;
            if (term < sum * 1e-17) {
                break;
            }
        }
        return sum;
    }
}
