package com.jemcik.jemrec.probe;

import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.Workarounds;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * A voice for the recorder's microphone, for tools/emulator_checks.py
 * (quiet_side): the emulators run with -no-audio, and their microphone hears
 * nothing. NOT shipped.
 *
 *   CLASSPATH=/data/local/tmp/voip-probe.jar app_process / \
 *       com.jemcik.jemrec.probe.MicFeedProbe <dBFS> <seconds> [leak <dB> | echo <dB> <ms>]
 *
 * Every capture from the MIC source - the recorder's own side of a call
 * through the mixer (Voip.Capture.mic); the stand-in call's capture is
 * VOICE_COMMUNICATION and is left alone - is fed a speech-like voice at
 * <dBFS> RMS inside its bursts: a 180 Hz voice with four harmonics, 250 ms
 * on and 150 ms off, over a hiss at -80 dBFS, as MicLevelTest's. The way in
 * is VoipInjectProbe's: an audio policy's injector mix, matched here by the
 * capture preset, which Android routes a capture to as it opens - so this is
 * registered before the recorder opens its microphone.
 *
 * With "leak", while LEAK_FLAG exists: FakeCallProbe's "sway leak" sound,
 * its voice of five harmonics of 220 Hz, <dB> under its -15 and -21 dBFS by
 * the same clock, added to yours: the other side's voice coming back into
 * the microphone on the speaker, rising and falling with their copy
 * (speaker_leak, 1.18.2). Each 20 ms block looks at the flag and the clock
 * as it is written; "fed: leak on" and "fed: leak off" say when it changed.
 *
 * With "echo", while LEAK_FLAG exists: FakeCallProbe's "speech" talker,
 * <dB> under its -15 dBFS, <ms> after the stand-in plays it (before, if
 * negative), by the start the flag holds: their voice back in your
 * microphone at the earpiece, late (ear_echo, 1.18.2). From then on by its
 * own count of what it wrote, so one lag holds through the call: only the
 * two ways' latencies move it, and they stay. "fed: echo on" says when it
 * started.
 *
 * Prints "fed: ok" once the policy is in and the voice playing, then a line a
 * second; ends after <seconds>, the policy with it.
 */
public final class MicFeedProbe {

    private static final int RATE = 48000;
    static final String LEAK_FLAG = "/data/local/tmp/micfeed-leak";

    private MicFeedProbe() {
    }

    public static void main(String[] args) throws Exception {
        double dbfs = Double.parseDouble(args[0]);
        int seconds = Integer.parseInt(args[1]);
        double leakDb = args.length > 3 && args[2].equals("leak") ? Double.parseDouble(args[3]) : Double.NaN;
        double echoDb = args.length > 4 && args[2].equals("echo") ? Double.parseDouble(args[3]) : Double.NaN;
        long echoMs = Double.isNaN(echoDb) ? 0 : Long.parseLong(args[4]);
        java.io.File flag = new java.io.File(LEAK_FLAG);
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

        Class<?> ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule");
        Class<?> ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
        Object ruleBuilder = ruleBuilderClass.getConstructor().newInstance();
        if (Build.VERSION.SDK_INT >= 33) {
            ruleBuilderClass.getMethod("setTargetMixRole", int.class)
                    .invoke(ruleBuilder, ruleClass.getField("MIX_ROLE_INJECTOR").getInt(null));
        }
        AudioAttributes.Builder attrs = new AudioAttributes.Builder();
        AudioAttributes.Builder.class.getMethod("setCapturePreset", int.class)
                .invoke(attrs, MediaRecorder.AudioSource.MIC);
        ruleBuilderClass.getMethod("addMixRule", int.class, Object.class).invoke(ruleBuilder,
                ruleClass.getField("RULE_MATCH_ATTRIBUTE_CAPTURE_PRESET").getInt(null), attrs.build());
        Object rule = ruleBuilderClass.getMethod("build").invoke(ruleBuilder);

        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build();
        Class<?> mixClass = Class.forName("android.media.audiopolicy.AudioMix");
        Class<?> mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix$Builder");
        Object mixBuilder = mixBuilderClass.getConstructor(ruleClass).newInstance(rule);
        mixBuilderClass.getMethod("setFormat", AudioFormat.class).invoke(mixBuilder, format);
        mixBuilderClass.getMethod("setRouteFlags", int.class)
                .invoke(mixBuilder, mixClass.getField("ROUTE_FLAG_LOOP_BACK").getInt(null));
        Object mix = mixBuilderClass.getMethod("build").invoke(mixBuilder);

        Class<?> policyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
        Class<?> policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
        Object policyBuilder = policyBuilderClass.getConstructor(Context.class).newInstance(context);
        policyBuilderClass.getMethod("addMix", mixClass).invoke(policyBuilder, mix);
        Object policy = policyBuilderClass.getMethod("build").invoke(policyBuilder);
        Method register = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", policyClass);
        register.setAccessible(true);
        int result = (int) register.invoke(null, policy);
        if (result != 0) {
            System.out.println("fed: the policy was refused (" + result + ")");
            System.exit(1);
        }
        AudioTrack track = null;
        try {
            track = (AudioTrack) policyClass.getMethod("createAudioTrackSource", mixClass).invoke(policy, mix);
            track.play();
            short[] voice = voice(dbfs);
            // FakeCallProbe's talker made now, in every mode, not at the first
            // block that reaches that class - the echo's, or the leak's
            // FakeCallProbe.voice(): making it there took 79 ms with the JIT
            // and 432 ms without on the Mac (reviews, 2026-12-15), a stall
            // in the feed just as the echo's place was fixed from the clock,
            // or the leak began.
            float[] talker = FakeCallProbe.SPEECH;
            short[] mixed = new short[RATE / 50];
            long played = 0;
            System.out.println("fed: ok, " + dbfs + " dBFS in the bursts, for " + seconds + " s"
                    + (Double.isNaN(leakDb) ? "" : ", their tone " + leakDb + " dB under while " + LEAK_FLAG + " exists")
                    + (Double.isNaN(echoDb) ? "" : ", their talker " + echoDb + " dB under and " + echoMs
                            + " ms after it while " + LEAK_FLAG + " exists"));
            long end = SystemClock.elapsedRealtime() + seconds * 1000L;
            long nextSay = SystemClock.elapsedRealtime() + 1000;
            int at = 0;
            int block = RATE / 50;
            boolean leaking = false;
            // Where in FakeCallProbe.SPEECH the echo is, at 48 kHz: three
            // of ours to each of its samples. Long.MIN_VALUE: not started.
            long echoAt = Long.MIN_VALUE;
            while (SystemClock.elapsedRealtime() < end) {
                int n = Math.min(block, voice.length - at);
                short[] out = voice;
                int from = at;
                boolean leakNow = !Double.isNaN(leakDb) && flag.exists();
                if (leakNow != leaking) {
                    leaking = leakNow;
                    System.out.println("fed: leak " + (leaking ? "on" : "off"));
                }
                boolean echoNow = !Double.isNaN(echoDb) && flag.exists();
                if (echoNow && echoAt == Long.MIN_VALUE) {
                    long soundFrom = startOf(flag);
                    echoAt = (SystemClock.elapsedRealtime() - soundFrom - echoMs) * RATE / 1000;
                    System.out.println("fed: echo on, " + echoMs + " ms after their talker, at its sample "
                            + echoAt / 3);
                } else if (!echoNow && echoAt != Long.MIN_VALUE) {
                    echoAt = Long.MIN_VALUE;
                    System.out.println("fed: echo off");
                }
                if (echoNow) {
                    double rms = Math.pow(10, (-15 - echoDb) / 20) * 32768;
                    for (int i = 0; i < n; i++) {
                        long k = echoAt + i;
                        double v = voice[at + i];
                        if (k >= 0) {
                            // Between its samples, by a straight line.
                            int j = (int) (k / 3 % talker.length);
                            double frac = k % 3 / 3.0;
                            v += rms * Math.sqrt(2) * (talker[j] * (1 - frac) + talker[(j + 1) % talker.length] * frac);
                        }
                        mixed[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(v)));
                    }
                    echoAt += n;
                    out = mixed;
                    from = 0;
                } else if (leakNow) {
                    // Their voice by the stand-in's clock, its phase running on.
                    long now = SystemClock.elapsedRealtime();
                    double rms = Math.pow(10, (-15 - leakDb - (now / 2000 % 2 == 1 ? 6 : 0)) / 20) * 32768;
                    for (int i = 0; i < n; i++) {
                        double v = voice[at + i] + rms * Math.sqrt(2) * FakeCallProbe.voice(played + i, RATE);
                        mixed[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(v)));
                    }
                    out = mixed;
                    from = 0;
                }
                int wrote = track.write(out, from, n);
                if (wrote < 0) {
                    System.out.println("fed: write " + wrote + ", stopping");
                    break;
                }
                at = (at + wrote) % voice.length;
                played += wrote;
                if (SystemClock.elapsedRealtime() >= nextSay) {
                    System.out.println("fed: playing");
                    nextSay += 1000;
                }
            }
        } finally {
            if (track != null) {
                track.stop();
                track.release();
            }
            Method unregister = AudioManager.class.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", policyClass);
            unregister.setAccessible(true);
            unregister.invoke(null, policy);
            System.out.println("fed: done");
        }
        System.exit(0);
    }

    /** The elapsedRealtime FakeCallProbe's talker started at, as the flag
     *  holds it; now if it holds none. */
    private static long startOf(java.io.File flag) {
        try {
            return Long.parseLong(new String(java.nio.file.Files.readAllBytes(flag.toPath()),
                    java.nio.charset.StandardCharsets.US_ASCII).trim());
        } catch (java.io.IOException | NumberFormatException e) {
            System.out.println("fed: no start in " + flag + " (" + e + ")");
            return SystemClock.elapsedRealtime();
        }
    }

    /** Four seconds of the voice, looped: ten bursts. */
    private static short[] voice(double dbfs) {
        int n = RATE * 4;
        short[] s = new short[n];
        java.util.Random r = new java.util.Random(1);
        double hiss = 32768 * Math.pow(10, -80 / 20.0);
        // Five harmonics of equal weight: their sum's RMS is sqrt(5/2) of one's peak.
        double peak = 32768 * Math.pow(10, dbfs / 20) / Math.sqrt(5 / 2.0);
        int period = RATE * 4 / 10;
        int burst = RATE / 4;
        int fade = RATE / 50;
        for (int i = 0; i < n; i++) {
            double x = hiss * r.nextGaussian();
            int t = i % period;
            if (t < burst) {
                double env = Math.min(1, Math.min(t, burst - 1 - t) / (double) fade);
                double v = 0;
                for (int h = 1; h <= 5; h++) {
                    v += Math.sin(2 * Math.PI * 180 * h * i / RATE + h);
                }
                x += env * peak * v;
            }
            s[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(x)));
        }
        return s;
    }
}
