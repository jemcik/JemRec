package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.audio.AudioCapture;
import com.genymobile.scrcpy.audio.AudioCaptureException;
import com.genymobile.scrcpy.audio.AudioConfig;

import android.media.MediaCodec;

import java.nio.ByteBuffer;
import java.nio.ShortBuffer;

/**
 * A call's capture raised as a whole on its way to the encoder (Loudness):
 * the last step, after LevelTap, so the answering machine and the report's
 * levels read the capture as it came. Each read's samples are taken out,
 * raised, and put back in their place; a read that fails is passed on as it
 * is (Restarting makes the capture anew).
 */
final class Louder implements AudioCapture {

    private final AudioCapture inner;
    private final Loudness loudness;
    private final CallReport report;
    private final short[] samples = new short[AudioConfig.MAX_READ_SIZE / AudioConfig.BYTES_PER_SAMPLE];
    /** The way the recording came at the last read: a move restarts the
     *  measure (Loudness.restart). */
    private @Nullable CallReport.Route way;

    Louder(AudioCapture inner, Loudness loudness, CallReport report) {
        this.inner = inner;
        this.loudness = loudness;
        this.report = report;
    }

    @Override
    public void checkCompatibility() throws AudioCaptureException {
        inner.checkCompatibility();
    }

    @Override
    public void start() throws AudioCaptureException {
        inner.start();
    }

    @Override
    public void stop() {
        inner.stop();
    }

    @Override
    public int read(ByteBuffer outDirectBuffer, MediaCodec.BufferInfo outBufferInfo) {
        int r = inner.read(outDirectBuffer, outBufferInfo);
        if (r <= 0) {
            return r;
        }
        CallReport.Route now = report.way();
        if (now != way) {
            if (way != null) {
                loudness.restart();
            }
            way = now;
        }
        int frames = Math.min(r / AudioConfig.BYTES_PER_SAMPLE, samples.length) / AudioConfig.CHANNELS;
        int count = frames * AudioConfig.CHANNELS;
        ByteBuffer view = Pcm.view(outDirectBuffer);
        view.position(outBufferInfo.offset);
        view.limit(outBufferInfo.offset + count * AudioConfig.BYTES_PER_SAMPLE);
        ShortBuffer shorts = view.asShortBuffer();
        shorts.get(samples, 0, count);
        loudness.process(samples, frames);
        shorts.position(0);
        shorts.put(samples, 0, count);
        return r;
    }

    @Override
    public boolean stampedWhenCaptured() {
        return inner.stampedWhenCaptured();
    }
}
