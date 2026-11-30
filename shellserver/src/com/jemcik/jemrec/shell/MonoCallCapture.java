package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.Workarounds;
import com.genymobile.scrcpy.audio.AudioCapture;
import com.genymobile.scrcpy.audio.AudioCaptureException;
import com.genymobile.scrcpy.audio.AudioConfig;
import com.genymobile.scrcpy.audio.ChunkStamps;
import com.genymobile.scrcpy.util.Ln;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.MediaCodec;
import android.media.MediaRecorder;

import java.nio.ByteBuffer;

/**
 * The call capture asked for in mono at 16 kHz (CallForm.MONO), as
 * ShizuCallRecorder 2.0 asks for it (its AudioConfig.kt and
 * AudioRecordCapture.kt, read 2026-11-28): VOICE_CALL, CHANNEL_IN_MONO,
 * 16-bit, a buffer of 8 times the minimum, the shell's FakeContext. Each chunk
 * read is upsampled to the 48 kHz stereo the encoder takes from every
 * capture (Upsampler), and stamped as scrcpy's reader stamps the stereo one
 * (ChunkStamps), from this capture's own clock.
 *
 * Measured on the Android 12, 13, 16 and 17 emulators in a gsm call
 * (2026-11-28, tmp/issue-145/measurements): it opens, gives 16000 frames a
 * second, and carries what the stereo capture carries.
 */
final class MonoCallCapture implements AudioCapture {

    // Its chunks stamped by its AudioRecord's clock (ChunkStamps; JemRec, 1.13.2).
    @Override
    public boolean stampedWhenCaptured() {
        return true;
    }

    static final int RATE = 16_000;
    /** 20 ms a read: 960 frames out, under AudioConfig.MAX_READ_SIZE. */
    static final int CHUNK_FRAMES = 320;
    private static final int BYTES_IN_A_SECOND = RATE * AudioConfig.BYTES_PER_SAMPLE;
    private static final int OUT_FRAME_BYTES = AudioConfig.CHANNELS * AudioConfig.BYTES_PER_SAMPLE;

    // Made on the thread that starts it, released from another.
    private volatile @Nullable AudioRecord recorder;
    private final short[] in = new short[CHUNK_FRAMES];
    private final short[] out = new short[CHUNK_FRAMES * Upsampler.FACTOR * AudioConfig.CHANNELS];
    private final Upsampler upsampler = new Upsampler();
    private final AudioTimestamp timestamp = new AudioTimestamp();
    private final ChunkStamps stamps = new ChunkStamps(AudioConfig.SAMPLE_RATE);
    // The frames read from this capture's AudioRecord, at RATE: where each
    // chunk begins, for its stamp (1.13.2). A new one counts from 0
    // (AudioRecord.getTimestamp: startRecording resets the count).
    private long framesRead;

    @Override
    public void checkCompatibility() {
        // The daemon runs on Android 12 and newer (Main), where this opens.
    }

    @SuppressLint({"WrongConstant", "MissingPermission"})
    @Override
    public void start() throws AudioCaptureException {
        AudioRecord made;
        try {
            AudioRecord.Builder builder = new AudioRecord.Builder()
                    .setContext(FakeContext.get())
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_CALL)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build());
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min > 0) {
                builder.setBufferSizeInBytes(8 * min);
            }
            made = builder.build();
        } catch (NullPointerException e) {
            // As AudioDirectCapture: the Builder fails so on Vivo phones
            // (scrcpy issue #3805).
            made = Workarounds.createAudioRecord(MediaRecorder.AudioSource.VOICE_CALL, RATE,
                    AudioFormat.CHANNEL_IN_MONO, 1, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        }
        recorder = made;
        framesRead = 0;
        if (made.getState() != AudioRecord.STATE_INITIALIZED) {
            Ln.w("recording: the mono call capture did not initialize");
            throw new AudioCaptureException();
        }
        made.startRecording();
        if (made.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            Ln.w("recording: the mono call capture did not start (state " + made.getRecordingState() + ")");
            throw new AudioCaptureException();
        }
    }

    @Override
    public void stop() {
        AudioRecord r = recorder;
        if (r != null) {
            // As AudioDirectCapture: release() stops it first if need be.
            r.release();
        }
    }

    @Override
    public int read(ByteBuffer outDirectBuffer, MediaCodec.BufferInfo outBufferInfo) {
        AudioRecord r = recorder;
        if (r == null) {
            return -1;
        }
        int room = outDirectBuffer.capacity() / (OUT_FRAME_BYTES * Upsampler.FACTOR);
        int n = r.read(in, 0, Math.min(CHUNK_FRAMES, room));
        if (n <= 0) {
            return n;
        }
        int frames = upsampler.upsample(in, n, out);
        int samples = frames * AudioConfig.CHANNELS;
        // In the platform's order, as the encoder and LevelTap read it
        // (Pcm); from 0, as the buffer info says.
        ByteBuffer view = Pcm.view(outDirectBuffer);
        view.clear();
        view.asShortBuffer().put(out, 0, samples);
        int ret = r.getTimestamp(timestamp, AudioTimestamp.TIMEBASE_MONOTONIC);
        boolean stamped = ret == AudioRecord.SUCCESS;
        // Its frames at the capture's own rate, as its clock counts them.
        long pts = stamps.next(stamped ? timestamp.nanoTime : ChunkStamps.NO_STAMP, stamped ? timestamp.framePosition : 0,
                framesRead, RATE, System.nanoTime() / 1000,
                ChunkStamps.durationUs(n * AudioConfig.BYTES_PER_SAMPLE, BYTES_IN_A_SECOND));
        framesRead += n;
        if (stamps.tookFirstGuess()) {
            Ln.w("recording: no first timestamp from the mono call capture");
        }
        int bytes = samples * AudioConfig.BYTES_PER_SAMPLE;
        outBufferInfo.set(0, bytes, pts, 0);
        return bytes;
    }
}
