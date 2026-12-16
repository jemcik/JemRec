package com.jemcik.jemrec.probe;

import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.Workarounds;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Looper;
import android.os.SystemClock;

import java.lang.reflect.Field;

/**
 * A stand-in for a messenger call, for tools/emulator_checks.py: the audio
 * mode at MODE_IN_COMMUNICATION, call audio playing and the microphone open,
 * as WhatsApp's or a meeting's would be - so that the answering machine can be
 * checked to leave a phone call ringing over it. NOT shipped.
 *
 *   CLASSPATH=/data/local/tmp/voip-probe.jar app_process / \
 *       com.jemcik.jemrec.probe.FakeCallProbe <seconds> [tone [<after>] [sway] [leak] [speech]]
 *
 * Prints the audio mode once a second, so a check can see whether a phone call
 * ringing over it takes the mode away. With "tone" its call audio is a 440 Hz
 * tone at -12 dBFS peak (-15 dBFS RMS) instead of silence, for a check that a
 * copy of the call's audio has something in it (mode_switch: a phone call
 * turned "communication" by this, mid-call); from <after> seconds on, if
 * given, silence before it: the other side starting to talk mid-call
 * (quiet_side: their side brought down to meet yours). With "sway" the tone
 * is 6 dB softer in every other pair of seconds of the phone's clock
 * (elapsedRealtime: -15 dBFS RMS from 0 to 2 s, -21 from 2 to 4, ...), so
 * that MicFeedProbe, by the same clock, can play it into the microphone as
 * their voice coming back on the speaker, rising and falling with it. With
 * "leak" it is a voice's spectrum, not a tone - five equal harmonics of 220
 * Hz at the same level: MicLevel learns nothing of their voice in the
 * microphone from a tone (TONE_SPREAD) - its level swaying 1.5 dB each way
 * ten times a second, as a voice's does from one 20 ms block to the next:
 * nor from a sound held at one level, a ring's notes (HELD_DB) - and
 * MicFeedProbe.LEAK_FLAG is made
 * as it starts, so the microphone gets it back from its first block
 * (speaker_leak), and removed as it ends; a stand-in stopped by pkill leaves
 * the flag to the check. With "speech" (and "tone") it plays SPEECH, a
 * talker's 30 s, from its start on as the sound, and makes the flag too,
 * holding the elapsedRealtime the sound started at: MicFeedProbe's "echo"
 * plays the same talker into the microphone a set time after it (ear_echo:
 * their voice back at the earpiece, which EchoLineUp lines up; a loop of
 * one sound has no one lag to find). From the sound's start it prints
 * "fakecall: sound <n> s" each second.
 */
public final class FakeCallProbe {

    private static final int RATE = 16000;

    private FakeCallProbe() {
    }

    public static void main(String[] args) throws Exception {
        int seconds = args.length > 0 ? Integer.parseInt(args[0]) : 60;
        boolean tone = args.length > 1 && args[1].equals("tone");
        int after = 0;
        boolean sway = false;
        boolean leak = false;
        boolean speech = false;
        for (int i = 2; i < args.length; i++) {
            if (args[i].equals("sway")) {
                sway = true;
            } else if (args[i].equals("leak")) {
                leak = true;
            } else if (args[i].equals("speech")) {
                speech = true;
            } else {
                after = Integer.parseInt(args[i]);
            }
        }
        // Before ANY mention of Workarounds - see VoipProbe.
        Looper.prepare();
        Field mainLooper = Looper.class.getDeclaredField("sMainLooper");
        mainLooper.setAccessible(true);
        mainLooper.set(null, Looper.myLooper());
        Workarounds.apply();
        Context context = FakeContext.get();
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        for (String name : new String[] {"mOriginalContext", "mApplicationContext"}) {
            Field field = AudioManager.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(audio, context);
        }

        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        AudioRecord mic = new AudioRecord.Builder()
                .setContext(context)
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build())
                .build();
        audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
        track.play();
        mic.startRecording();
        System.out.println("fakecall: up, mode=" + audio.getMode());

        // A tenth of a second: 44 whole cycles of 440 Hz, 22 of 220, so it
        // loops clean.
        byte[] quiet = new byte[RATE / 10 * 2];
        byte[] sound = new byte[RATE / 10 * 2];
        byte[] soft = new byte[RATE / 10 * 2];
        if (tone) {
            for (int i = 0; i < sound.length / 2; i++) {
                double x = leak ? voice(i, RATE) * (1 + 0.17 * Math.sin(2 * Math.PI * 10 * i / RATE))
                        : Math.sin(2 * Math.PI * 440 * i / RATE);
                short v = (short) (x * 32768 * 0.25);
                sound[2 * i] = (byte) v;
                sound[2 * i + 1] = (byte) (v >> 8);
                short w = (short) (v / 2);
                soft[2 * i] = (byte) w;
                soft[2 * i + 1] = (byte) (w >> 8);
            }
        }
        byte[] in = new byte[RATE / 10 * 2];
        java.io.File flag = new java.io.File(MicFeedProbe.LEAK_FLAG);
        long start = SystemClock.elapsedRealtime();
        long until = start + seconds * 1000L;
        long nextSay = 0;
        long soundFrom = -1;
        long nextSound = 0;
        int said = 0;
        boolean flagged = leak || speech;
        while (SystemClock.elapsedRealtime() < until) {
            long now = SystemClock.elapsedRealtime();
            boolean on = tone && now - start >= after * 1000L;
            if (on && soundFrom < 0) {
                soundFrom = now;
                nextSound = now + 1000;
                if (speech) {
                    java.nio.file.Files.write(flag.toPath(),
                            Long.toString(soundFrom).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                } else if (leak && !flag.createNewFile() && !flag.exists()) {
                    System.out.println("fakecall: could not make " + flag);
                }
                System.out.println("fakecall: sound on" + (flagged ? ", " + flag + " made" : ""));
            }
            if (on && speech) {
                // The talker on, sample after sample: never the same 100 ms twice.
                for (int i = 0; i < sound.length / 2; i++) {
                    short v = (short) Math.round(SPEECH[(said + i) % SPEECH.length] * 32768 * 0.25);
                    sound[2 * i] = (byte) v;
                    sound[2 * i + 1] = (byte) (v >> 8);
                }
                said = (said + sound.length / 2) % SPEECH.length;
            }
            byte[] play = !on ? quiet : sway && now / 2000 % 2 == 1 ? soft : sound;
            track.write(play, 0, play.length);
            mic.read(in, 0, in.length);
            if (SystemClock.elapsedRealtime() >= nextSay) {
                System.out.println("fakecall: mode=" + audio.getMode());
                nextSay = SystemClock.elapsedRealtime() + 1000;
            }
            if (soundFrom >= 0 && SystemClock.elapsedRealtime() >= nextSound) {
                System.out.println("fakecall: sound " + (SystemClock.elapsedRealtime() - soundFrom) / 1000 + " s");
                nextSound += 1000;
            }
        }
        if (flagged && flag.delete()) {
            System.out.println("fakecall: " + flag + " removed");
        }
        mic.stop();
        mic.release();
        track.stop();
        track.release();
        audio.setMode(AudioManager.MODE_NORMAL);
        System.out.println("fakecall: down");
        System.exit(0);
    }

    /** A talker's 30 s at 16 kHz, the same every time: syllables of 80 to
     *  300 ms, each at a pitch of its own (100 to 250 Hz) gliding by up to
     *  20% and wandering, six harmonics falling 4 dB each over breath, the
     *  first 15 ms noise; pauses of 50 to 400 ms. As loud (RMS) in its
     *  syllables as a sine of peak 1, as voice(). LagSearchTest's talker. */
    static final float[] SPEECH = speech();

    private static float[] speech() {
        int n = RATE * 30;
        double[] x = new double[n];
        java.util.Random r = new java.util.Random(198);
        int i = r.nextInt(RATE / 5);
        while (i < n) {
            int len = RATE * (80 + r.nextInt(220)) / 1000;
            double f0 = 100 + 150 * r.nextDouble();
            double glide = 1 + (r.nextDouble() - 0.5) * 0.4;
            double phase = 0;
            double jitter = 0;
            int noisy = RATE * 15 / 1000;
            for (int k = 0; k < len && i + k < n; k++) {
                double env = Math.min(1, Math.min(k, len - 1 - k) / (RATE * 0.01));
                jitter = 0.995 * jitter + 0.002 * r.nextGaussian();
                phase += 2 * Math.PI * f0 * (1 + (glide - 1) * k / len) * (1 + jitter) / RATE;
                double v = 0;
                for (int h = 1; h <= 6; h++) {
                    v += Math.pow(10, -4 * (h - 1) / 20.0) * Math.sin(h * phase);
                }
                v += 0.15 * r.nextGaussian();
                if (k < noisy) {
                    v = v * 0.3 + r.nextGaussian();
                }
                x[i + k] = env * v;
            }
            i += len + RATE * (50 + r.nextInt(350)) / 1000;
        }
        double sum = 0;
        int sounding = 0;
        for (double v : x) {
            if (v != 0) {
                sum += v * v;
                sounding++;
            }
        }
        double scale = Math.sqrt(0.5) / Math.sqrt(sum / Math.max(1, sounding));
        float[] out = new float[n];
        for (int k = 0; k < n; k++) {
            out[k] = (float) (x[k] * scale);
        }
        return out;
    }

    /** A voice's spectrum at sample [i] of [rate]: five equal harmonics
     *  of 220 Hz, as loud (RMS) as a sine of peak 1. MicFeedProbe plays the
     *  same. */
    static double voice(long i, int rate) {
        double v = 0;
        for (int h = 1; h <= 5; h++) {
            v += Math.sin(2 * Math.PI * 220 * h * i / rate + h);
        }
        return v / Math.sqrt(5);
    }
}
