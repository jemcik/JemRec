package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.audio.AudioCapture;
import com.genymobile.scrcpy.audio.AudioCaptureException;
import com.genymobile.scrcpy.audio.AudioConfig;
import com.genymobile.scrcpy.audio.AudioDirectCapture;
import com.genymobile.scrcpy.util.Ln;

import android.media.MediaCodec;

import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The call capture (VOICE_CALL) in the form its call started with
 * (CallForm): every place that opens it makes this - a call's start, a swap
 * back from the mixer, one made anew mid-call, the self-test.
 *
 * STEREO opens scrcpy's capture, as every call was recorded until 1.13.
 * MONO opens MonoCallCapture; where Android will not open or start it, the
 * call is recorded in stereo after all, and the log and the report say so:
 * a call always gets a recording. The call's form is then STEREO for every
 * capture made for it after (made anew, swapped back from the mixer): one
 * recording never changes form partway (review round 2).
 *
 * IN STEREO, a call's sides balanced where they come apart (CallSides,
 * 1.18.2) - not the self-test's, which has no leveller.
 *
 * NEVER TWO AT ONCE: the mono capture that failed is released before the
 * stereo one opens. On a OnePlus 12, a second voice capture open beside a
 * call's recording made the recording lose its owner's side, with no error
 * anywhere (CallVault, A/B on real calls, 2026-08-23).
 */
final class CallCapture implements AudioCapture {

    /** The call's form, shared by every capture made for it. */
    private final AtomicReference<CallForm> callForm;
    private final @Nullable CallReport report;
    /** The call's leveller (MicLevel), null for the self-test and a call
     *  the answering machine took. */
    private final @Nullable MicLevel level;
    /** The leveller's feed for this capture, in stereo only. */
    private volatile @Nullable CallSides sides;
    private final short[] samples = new short[AudioConfig.MAX_READ_SIZE / AudioConfig.BYTES_PER_SAMPLE];
    // Started on one thread (a call's start, the mode's thread), read and
    // stopped on others.
    private volatile @Nullable AudioCapture running;
    private volatile CallForm ran = CallForm.STEREO;

    /** [callForm]: the call's, one for all its captures; [report]: where a
     *  fall back to stereo is said, and [level] the call's leveller: both
     *  null for the self-test. */
    CallCapture(AtomicReference<CallForm> callForm, @Nullable CallReport report, @Nullable MicLevel level) {
        this.callForm = callForm;
        this.report = report;
        this.level = level;
    }

    /** The form it runs in once started: the call's, or STEREO where mono was refused. */
    CallForm ran() {
        return ran;
    }

    @Override
    public void checkCompatibility() throws AudioCaptureException {
        new AudioDirectCapture(RecordingSession.AUDIO_SOURCE).checkCompatibility();
    }

    @Override
    public void start() throws AudioCaptureException {
        if (callForm.get() == CallForm.MONO) {
            MonoCallCapture mono = new MonoCallCapture();
            try {
                mono.start();
                running = mono;
                ran = CallForm.MONO;
                return;
            } catch (AudioCaptureException | RuntimeException e) {
                mono.stop();
                callForm.set(CallForm.STEREO);
                String why = e instanceof AudioCaptureException ? "refused" : e.toString();
                Ln.w("recording: the call capture would not open in mono (" + why + "); recording it in stereo");
                if (report != null) {
                    report.note("the call capture would not open in mono (" + why + "): stereo used");
                }
            }
        }
        AudioDirectCapture stereo = new AudioDirectCapture(RecordingSession.AUDIO_SOURCE);
        // Before its start, which may throw: stop() releases what it made.
        running = stereo;
        ran = CallForm.STEREO;
        stereo.start();
        MicLevel l = level;
        if (l != null) {
            sides = new CallSides(l, AudioConfig.SAMPLE_RATE);
        }
    }

    @Override
    public void stop() {
        AudioCapture r = running;
        if (r != null) {
            r.stop();
        }
    }

    @Override
    public int read(ByteBuffer outDirectBuffer, MediaCodec.BufferInfo outBufferInfo) {
        AudioCapture r = running;
        if (r == null) {
            return -1;
        }
        int n = r.read(outDirectBuffer, outBufferInfo);
        CallSides s = sides;
        if (n > 0 && s != null) {
            int frames = Math.min(n / AudioConfig.BYTES_PER_SAMPLE, samples.length) / AudioConfig.CHANNELS;
            int count = frames * AudioConfig.CHANNELS;
            ByteBuffer view = Pcm.view(outDirectBuffer);
            view.position(outBufferInfo.offset);
            view.limit(outBufferInfo.offset + count * AudioConfig.BYTES_PER_SAMPLE);
            ShortBuffer shorts = view.asShortBuffer();
            shorts.get(samples, 0, count);
            s.process(samples, frames);
            shorts.position(0);
            shorts.put(samples, 0, count);
        }
        return n;
    }

    @Override
    public boolean stampedWhenCaptured() {
        AudioCapture r = running;
        return r != null && r.stampedWhenCaptured();
    }
}
