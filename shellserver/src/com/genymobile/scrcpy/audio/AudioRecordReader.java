package com.genymobile.scrcpy.audio;

import com.genymobile.scrcpy.AndroidVersions;
import com.genymobile.scrcpy.util.Ln;

import android.annotation.TargetApi;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.MediaCodec;

import java.nio.ByteBuffer;

public class AudioRecordReader {

    private static final int BYTES_PER_SECOND =
            AudioConfig.CHANNELS * AudioConfig.BYTES_PER_SAMPLE * AudioConfig.SAMPLE_RATE;

    private final AudioRecord recorder;

    private final AudioTimestamp timestamp = new AudioTimestamp();
    // The stamps' arithmetic, shared with the daemon's mono call capture
    // (JemRec, 1.13): ChunkStamps, which says what it does.
    private final ChunkStamps stamps = new ChunkStamps(AudioConfig.SAMPLE_RATE);

    public AudioRecordReader(AudioRecord recorder) {
        this.recorder = recorder;
    }

    @TargetApi(AndroidVersions.API_24_ANDROID_7_0)
    public int read(ByteBuffer outDirectBuffer, MediaCodec.BufferInfo outBufferInfo) {
        int r = recorder.read(outDirectBuffer, AudioConfig.MAX_READ_SIZE);
        if (r <= 0) {
            return r;
        }

        int ret = recorder.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_MONOTONIC);
        long pts = stamps.next(ret == AudioRecord.SUCCESS ? timestamp.nanoTime : ChunkStamps.NO_STAMP,
                System.nanoTime() / 1000, ChunkStamps.durationUs(r, BYTES_PER_SECOND));
        if (stamps.tookFirstGuess()) {
            Ln.w("Could not get initial audio timestamp");
        }

        outBufferInfo.set(0, r, pts, 0);
        return r;
    }
}
