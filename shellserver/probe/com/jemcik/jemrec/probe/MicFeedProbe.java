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
 *       com.jemcik.jemrec.probe.MicFeedProbe <dBFS> <seconds>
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
 * Prints "fed: ok" once the policy is in and the voice playing, then a line a
 * second; ends after <seconds>, the policy with it.
 */
public final class MicFeedProbe {

    private static final int RATE = 48000;

    private MicFeedProbe() {
    }

    public static void main(String[] args) throws Exception {
        double dbfs = Double.parseDouble(args[0]);
        int seconds = Integer.parseInt(args[1]);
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
            System.out.println("fed: ok, " + dbfs + " dBFS in the bursts, for " + seconds + " s");
            long end = SystemClock.elapsedRealtime() + seconds * 1000L;
            long nextSay = SystemClock.elapsedRealtime() + 1000;
            int at = 0;
            int block = RATE / 50;
            while (SystemClock.elapsedRealtime() < end) {
                int n = Math.min(block, voice.length - at);
                int wrote = track.write(voice, at, n);
                if (wrote < 0) {
                    System.out.println("fed: write " + wrote + ", stopping");
                    break;
                }
                at = (at + wrote) % voice.length;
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
