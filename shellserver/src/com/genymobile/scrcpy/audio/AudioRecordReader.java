package com.genymobile.scrcpy.audio;

import com.genymobile.scrcpy.AndroidVersions;
import com.genymobile.scrcpy.util.Ln;

import android.annotation.TargetApi;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.MediaCodec;

import java.nio.ByteBuffer;

public class AudioRecordReader {

    // PATCHED (JemRec, 1.13): a chunk's length, for ChunkStamps; upstream's
    // ONE_SAMPLE_US went there with its monotonic rule.
    private static final int BYTES_PER_SECOND =
            AudioConfig.CHANNELS * AudioConfig.BYTES_PER_SAMPLE * AudioConfig.SAMPLE_RATE;

    private final AudioRecord recorder;

    private final AudioTimestamp timestamp = new AudioTimestamp();
    // PATCHED (JemRec, 1.13): the stamps' arithmetic, shared with the
    // daemon's mono call capture: ChunkStamps, which says what it does.
    private final ChunkStamps stamps = new ChunkStamps(AudioConfig.SAMPLE_RATE);
    // PATCHED: the frames read so far, as the capture counts them: where
    // each chunk begins, for its stamp (JemRec, 1.13.2).
    private long framesRead;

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
        // PATCHED (JemRec, 1.13 and 1.13.2): stamped by ChunkStamps, with the
        // time the chunk's first frame was captured (framesRead); upstream's
        // arithmetic here, its guess when there is no stamp and its
        // monotonic rule are in there.
        boolean stamped = ret == AudioRecord.SUCCESS;
        long pts = stamps.next(stamped ? timestamp.nanoTime : ChunkStamps.NO_STAMP, stamped ? timestamp.framePosition : 0,
                framesRead, AudioConfig.SAMPLE_RATE, System.nanoTime() / 1000, ChunkStamps.durationUs(r, BYTES_PER_SECOND));
        framesRead += r / (AudioConfig.CHANNELS * AudioConfig.BYTES_PER_SAMPLE);
        if (stamps.tookFirstGuess()) {
            Ln.w("Could not get initial audio timestamp");
        }

        outBufferInfo.set(0, r, pts, 0);
        return r;
    }
}
