package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.audio.AudioCapture;
import com.genymobile.scrcpy.audio.AudioCaptureException;
import com.genymobile.scrcpy.audio.AudioConfig;
import com.genymobile.scrcpy.util.Ln;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaCodec;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Messenger calls - WhatsApp, Viber, Telegram, Signal, any app that calls over
 * the internet - recorded by this process, to a file, both sides, the way phone
 * calls are. Only for the apps the user switched on (the app sends the list),
 * and nothing at all while the list is empty.
 *
 * THE OTHER PERSON: an audio policy copies every player using
 * USAGE_VOICE_COMMUNICATION into a stream this process reads, while the call
 * still plays in the user's ear (ROUTE_FLAG_LOOP_BACK_RENDER). Capturing that
 * usage needs CAPTURE_VOICE_COMMUNICATION_OUTPUT, which the shell holds, and
 * voiceCommunicationCaptureAllowed on the rule - set BEFORE build(); scrcpy's
 * playback capture sets it after, where it does nothing. The policy is
 * registered when the list stops being empty, long before any call, on the
 * belief that Android routes a stream only when the app creates it. Not so on
 * the Android 17 emulator (2026-10-27): a policy registered mid-call copied a
 * player already playing (AudioPolicyManager re-checks the players then,
 * checkSecondaryOutputs), and on a Galaxy S23 one registered at the answer
 * had the far side from the first half second. Armed early all the same: a
 * low-latency (MMAP) player opened before it would never be copied, and one
 * opened after it is refused that path. An app that marks its audio
 * ALLOW_CAPTURE_BY_NONE is not copied whatever this holds - Android
 * honouring the app, and nothing here tries to get round it.
 *
 * THE USER: the microphone, opened NOT privacy-sensitive, so it never takes
 * the input from the call app - a recorder that leaves the other person unable
 * to hear you is worse than none. As a guard on top, if Android ever reports
 * the call app's own capture silenced while this records, the microphone here
 * is dropped at once and the rest of the call has the other side only.
 *
 * Measured on an Honor BKQ-N49, MagicOS 11.0.0.120 / Android 17, 2026-10-20,
 * with Viber (first with a separate probe, then this), Telegram and WhatsApp:
 * both sides recorded clearly, both directions, and the other person heard
 * the user throughout every call.
 *
 * GOOGLE MEET is one of these too, though Android's call service carries its
 * calls and the call state reports them as phone calls: CallStates leaves
 * them here. On the same Honor, 2026-10-26, Meet played its calls as voice-call
 * audio (AAudio, flags 0) and this copy had the other side of two calls and a
 * meeting, while Meet's own microphone stayed unsilenced.
 *
 * WHEN IS IT A CALL: the audio mode at MODE_IN_COMMUNICATION, which every VoIP
 * app sets and TelephonyCallback reports for none of them but those whose
 * calls go through Telecom, as Meet's (above) - AND an app on the list both
 * playing voice-call audio and capturing at once. Mode alone also comes from
 * a voice message played at the ear; capturing is what a call has and a
 * message does not. Its end is the mode leaving, confirmed after a moment,
 * because apps flip it while switching the route.
 */
final class Voip {

    interface Listener {
        void onVoipCallStart(String app);

        void onVoipCallEnd();
    }

    private Voip() {
    }

    private static final int SAMPLE_RATE = AudioConfig.SAMPLE_RATE;
    /** How often a call is looked for, and its end, while one may be up. */
    private static final long POLL_MS = 500L;
    /** The mode has to stay out of a call this long for the call to be over. */
    private static final long END_CONFIRM_MS = 1500L;

    /** The packages whose calls are recorded. Empty: nothing is watched. */
    private static volatile Set<String> apps = Collections.emptySet();
    /** The copy's policy, and the captures reading through it (PolicyUse). */
    private static final PolicyUse<Policy> POLICY = new PolicyUse<>(new PolicyUse.Registry<Policy>() {
        @Override
        public Policy register() throws Exception {
            return Policy.register();
        }

        @Override
        public void unregister(Policy policy) {
            policy.unregister();
        }
    });
    private static @Nullable Watch watch;
    /** What configure was last given, so a recording's end can disarm. */
    private static @Nullable Handler wiredHandler;
    private static @Nullable AudioManager wiredAudio;
    private static @Nullable Listener wiredListener;
    /** The capture of the call being recorded, for the guard. */
    private static volatile @Nullable Capture current;

    static Set<String> apps() {
        return apps;
    }

    static boolean armed() {
        return POLICY.armed() != null;
    }

    /** The switched-on app whose call the watch is following, or null. A
     *  call that began while a phone call was recorded is followed but not
     *  recorded; Calls records it when the phone call ends. On the handler's
     *  thread, as the watch is. */
    static @Nullable String followedApp() {
        Watch w = watch;
        return w == null ? null : w.active;
    }

    /** "com.whatsapp,com.viber.voip" - the environment's form and the
     *  command's (Launch.apps, which writes it back for a fresh recorder). */
    static Set<String> parse(@Nullable String list) {
        return Launch.apps(list);
    }

    /**
     * Take the list the app sent and act on it: arm the policy and start
     * watching when it gains its first app, disarm when it loses its last.
     * Never mid-recording: the copy feeding it would go with the policy.
     */
    static synchronized void configure(Set<String> newApps, Handler handler, AudioManager audio, Listener listener) {
        wiredHandler = handler;
        wiredAudio = audio;
        wiredListener = listener;
        apps = Collections.unmodifiableSet(new LinkedHashSet<>(newApps));
        Ln.i("voip: apps = " + (apps.isEmpty() ? "none" : String.join(",", apps)));
        if (!apps.isEmpty()) {
            if (POLICY.armed() == null) {
                try {
                    POLICY.arm();
                } catch (Throwable t) {
                    Ln.e("voip: could not register the audio policy; messenger calls will not be recorded", t);
                }
            }
            if (watch == null && POLICY.armed() != null) {
                Watch started = new Watch(handler, audio, listener);
                watch = started;
                handler.post(started::start);
            }
        } else if (POLICY.disarmIfIdle()) {
            // No capture reads through the policy - none running, none
            // starting - and it is let go; one that does keeps it until it
            // stops, and its end comes back here (recordingEnded).
            if (watch != null) {
                Watch gone = watch;
                handler.removeCallbacks(gone);
                watch = null;
                // A messenger call it was following - one not being recorded,
                // or there would be a capture - still has to end, or the daemon
                // would go on believing it is in one and refuse every phone
                // call after it.
                handler.post(gone::stop);
            }
        }
    }

    /** A recording just ended: if the list emptied while it ran, disarm now. */
    private static void recordingEnded() {
        Handler handler = wiredHandler;
        AudioManager audio = wiredAudio;
        Listener listener = wiredListener;
        if (handler != null && audio != null && listener != null && apps.isEmpty()) {
            handler.post(() -> configure(apps, handler, audio, listener));
        }
    }

    /** A capture for the call that just started, or null if not armed;
     *  [withMic] false for one made anew where the guard had given the
     *  microphone back to the call app (micKept). [level]: the recording's
     *  leveller of the user's side (MicLevel), null for none. */
    static @Nullable AudioCapture newCapture(boolean withMic, @Nullable MicLevel level) {
        Policy p = POLICY.armed();
        return p == null ? null : new Capture(p, false, true, withMic, level);
    }

    /**
     * Whether [failed], the capture a new one replaces, still had the
     * microphone - not given back to the call app by the guard (dropMic):
     * what a capture made anew for the same call takes up (RecordingSession).
     * Opened again, the guard gave it back only at its next look, the call
     * app's microphone silenced until then (review, 2026-11-18). Read from
     * the capture itself, stopped as it failed (RestartLoop): the one in
     * progress, as this read first, is none by then.
     */
    static boolean micKept(AudioCapture failed) {
        return !(failed instanceof Capture) || !((Capture) failed).micDropped;
    }

    /** A claim on the policy across a capture's restart (Restarting). */
    private static boolean holding;

    /**
     * The policy held while a capture through the mixer is made anew -
     * a messenger call's, or a phone call's on the mixer: the failed one is
     * stopped first (RestartLoop), and with the list empty - emptied during
     * a messenger call, or never filled on a phone that copies only its
     * phone calls - the stop let the policy go: the watch with it and so a
     * messenger call; for a phone call, a policy registered again while the
     * audio server is still down may be refused (AudioService's
     * registerAudioPolicy, read). Held, the policy is the one Android
     * reconnects itself once the server is back (onAudioServerDied, read)
     * (reviews, 2026-11-18). Until releaseHold; with no policy registered,
     * nothing is held.
     */
    static synchronized void holdPolicy() {
        if (holding) {
            return;
        }
        try {
            holding = POLICY.claim(false) != null;
        } catch (Throwable t) {
            Ln.w("voip: could not hold the audio policy over a restart: " + t);
        }
    }

    /** The restart over: the hold let go, and the policy too if nothing
     *  else holds it and the list is empty. */
    static void releaseHold() {
        boolean was;
        synchronized (Voip.class) {
            was = holding;
            holding = false;
        }
        if (was) {
            POLICY.release();
            recordingEnded();
        }
    }

    /**
     * A capture for a PHONE call that plays through the mixer (Checks.
     * phoneCallInMixer): the messenger capture, the copy armed for this call
     * if no messenger app has armed it, and disarmed when the recording ends
     * with none on the list (recordingEnded). Null when Android refuses the
     * copy; the call is then recorded as any other. [level]: the recording's
     * leveller of the user's side, or null for a call the answering machine
     * answered (RecordingSession).
     */
    static synchronized @Nullable AudioCapture newPhoneCapture(boolean withMic, @Nullable MicLevel level) {
        Policy p;
        try {
            p = POLICY.arm();
        } catch (Throwable t) {
            Ln.e("voip: could not copy the phone call's audio", t);
            return null;
        }
        return new Capture(p, true, true, withMic, level);
    }

    // --- the audio policy --------------------------------------------------------

    static final class Policy {
        private final Object policy;
        private final Object mix;
        private final Class<?> policyClass;
        private final Class<?> mixClass;

        private Policy(Object policy, Object mix, Class<?> policyClass, Class<?> mixClass) {
            this.policy = policy;
            this.mix = mix;
            this.policyClass = policyClass;
            this.mixClass = mixClass;
        }

        @SuppressLint("PrivateApi")
        static Policy register() throws Exception {
            Class<?> ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule");
            Class<?> ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule$Builder");
            Object ruleBuilder = ruleBuilderClass.getConstructor().newInstance();
            // Android 13 and later only; before it, the role follows from the
            // first rule - a usage rule makes a mix of players, which is what
            // this is. On Android 12 asking for the method threw before Android
            // was even asked.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ruleBuilderClass.getMethod("setTargetMixRole", int.class)
                        .invoke(ruleBuilder, ruleClass.getField("MIX_ROLE_PLAYERS").getInt(null));
            }
            AudioAttributes voice = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build();
            ruleBuilderClass.getMethod("addMixRule", int.class, Object.class)
                    .invoke(ruleBuilder, ruleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null), voice);
            ruleBuilderClass.getMethod("voiceCommunicationCaptureAllowed", boolean.class).invoke(ruleBuilder, true);
            Object rule = ruleBuilderClass.getMethod("build").invoke(ruleBuilder);

            Class<?> mixClass = Class.forName("android.media.audiopolicy.AudioMix");
            Class<?> mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix$Builder");
            Object mixBuilder = mixBuilderClass.getConstructor(ruleClass).newInstance(rule);
            mixBuilderClass.getMethod("setFormat", AudioFormat.class).invoke(mixBuilder, AudioConfig.createAudioFormat());
            mixBuilderClass.getMethod("setRouteFlags", int.class)
                    .invoke(mixBuilder, mixClass.getField("ROUTE_FLAG_LOOP_BACK_RENDER").getInt(null));
            Object mix = mixBuilderClass.getMethod("build").invoke(mixBuilder);

            Class<?> policyClass = Class.forName("android.media.audiopolicy.AudioPolicy");
            Class<?> policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy$Builder");
            Object policyBuilder = policyBuilderClass.getConstructor(Context.class).newInstance(FakeContext.get());
            policyBuilderClass.getMethod("addMix", mixClass).invoke(policyBuilder, mix);
            Object policy = policyBuilderClass.getMethod("build").invoke(policyBuilder);

            Method register = AudioManager.class.getDeclaredMethod("registerAudioPolicyStatic", policyClass);
            register.setAccessible(true);
            int result = (int) register.invoke(null, policy);
            if (result != 0) {
                // Android's reason is in its own log (AudioService). Where the
                // shell lacks CAPTURE_VOICE_COMMUNICATION_OUTPUT - stock Android
                // before 14 - this is always the answer; the app checks for that
                // permission first (VoipApps.supported) and does not ask.
                throw new IllegalStateException("registerAudioPolicyStatic returned " + result
                        + " - Android refused to let the shell copy call audio");
            }
            Ln.i("voip: audio policy registered, copying voice-call playback");
            return new Policy(policy, mix, policyClass, mixClass);
        }

        AudioRecord sink() throws Exception {
            return (AudioRecord) policyClass.getMethod("createAudioRecordSink", mixClass).invoke(policy, mix);
        }

        void unregister() {
            try {
                Method m = AudioManager.class.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", policyClass);
                m.setAccessible(true);
                m.invoke(null, policy);
                Ln.i("voip: audio policy unregistered");
            } catch (Throwable t) {
                Ln.w("voip: could not unregister the audio policy: " + t);
            }
        }
    }

    // --- spotting a call -------------------------------------------------------------

    /**
     * Spots a messenger call, and its end. Android says when the audio mode
     * changes, and only while it is "communication" - or a call is still being
     * followed - is anything polled. Asking for the mode twice a second, as
     * this did first, was a log line every time in system_server
     * ("AS.AudioService: getMode mode = 0") and another in this process on
     * MagicOS: on an Honor (2026-10-20) the daemon's own lines were gone from
     * the 256 KiB log buffer within a minute, before anyone could read why a
     * call went wrong. Polling stays the fallback where the callback cannot be
     * had. Everything here runs on [handler]'s thread.
     */
    static final class Watch implements Runnable {
        private final Handler handler;
        private final AudioManager audio;
        private final Listener listener;
        /** The mode as Android last said; read once at the start. */
        private int mode;
        /** Null when Android would not take it: then the mode is polled. */
        private @Nullable AudioManager.OnModeChangedListener modeChanges;
        /** A tick is posted, so a mode change does not start a second loop. */
        private boolean ticking;
        private @Nullable String active;
        /** The uid of [active]'s app, to ask whether it is still in its call. */
        private int activeUid = -1;
        /** The mode left "communication" while the app still talked; said once. */
        private boolean heldOver;
        private long leftAt;
        /** The app last reported as calling but not switched on, so it is
         *  said once per call, not twice a second. */
        private @Nullable String noted;
        /** Since when a switched-on app has looked to be in a call this is
         *  not taking (NotTaken.callLike), 0 while none does; and whether
         *  that stretch has been looked at for Copy a report. */
        private long callLikeSince;
        private boolean callLikeSeen;
        /** Android's word that a player or a capture came or went: what
         *  wakes the watch outside communication mode, where an app that
         *  never sets the mode would otherwise never be looked at. Null when
         *  Android would not take them. */
        private @Nullable AudioManager.AudioPlaybackCallback playbackChanges;
        private @Nullable AudioManager.AudioRecordingCallback recordingChanges;

        Watch(Handler handler, AudioManager audio, Listener listener) {
            this.handler = handler;
            this.audio = audio;
            this.listener = listener;
        }

        void start() {
            try {
                AudioManager.OnModeChangedListener changes = changed -> {
                    mode = changed;
                    wake();
                };
                audio.addOnModeChangedListener(handler::post, changes);
                modeChanges = changes;
                Ln.i("voip: watching for a call (told of audio mode changes)");
            } catch (Throwable t) {
                Ln.w("voip: no audio mode callback; polling the mode instead: " + t);
            }
            try {
                AudioManager.AudioPlaybackCallback players = new AudioManager.AudioPlaybackCallback() {
                    @Override
                    public void onPlaybackConfigChanged(java.util.List<AudioPlaybackConfiguration> configs) {
                        wake();
                    }
                };
                AudioManager.AudioRecordingCallback captures = new AudioManager.AudioRecordingCallback() {
                    @Override
                    public void onRecordingConfigChanged(java.util.List<AudioRecordingConfiguration> configs) {
                        wake();
                    }
                };
                audio.registerAudioPlaybackCallback(players, handler);
                playbackChanges = players;
                audio.registerAudioRecordingCallback(captures, handler);
                recordingChanges = captures;
            } catch (Throwable t) {
                Ln.w("voip: no player or capture callbacks; a call not taken is seen only in communication mode: " + t);
            }
            // After registering, not before: a change in between would
            // otherwise never be heard, and nothing would poll for it.
            mode = audio.getMode();
            wake();
        }

        /** Stopped watching: the call is over as far as this goes. */
        void stop() {
            if (modeChanges != null) {
                try {
                    audio.removeOnModeChangedListener(modeChanges);
                } catch (Throwable t) {
                    Ln.w("voip: could not drop the audio mode callback: " + t);
                }
                modeChanges = null;
            }
            try {
                if (playbackChanges != null) {
                    audio.unregisterAudioPlaybackCallback(playbackChanges);
                }
                if (recordingChanges != null) {
                    audio.unregisterAudioRecordingCallback(recordingChanges);
                }
            } catch (Throwable t) {
                Ln.w("voip: could not drop the player and capture callbacks: " + t);
            }
            playbackChanges = null;
            recordingChanges = null;
            callLikeSince = 0;
            callLikeSeen = false;
            endNow();
        }

        private void wake() {
            if (!ticking && watch == this) {
                ticking = true;
                handler.post(this);
            }
        }

        /** Stopped watching mid-call: the call is over as far as this goes. */
        void endNow() {
            if (active != null) {
                Ln.i("voip: no longer watching; ending the call in " + active);
                active = null;
                activeUid = -1;
                heldOver = false;
                listener.onVoipCallEnd();
            }
        }

        @Override
        public void run() {
            ticking = false;
            try {
                tick();
            } catch (Throwable t) {
                Ln.w("voip: watch tick failed: " + t);
            }
            boolean callPossible = active != null || mode == AudioManager.MODE_IN_COMMUNICATION
                    || (callLikeSince != 0 && !callLikeSeen);
            if (watch == this && (modeChanges == null || callPossible)) {
                ticking = true;
                handler.postDelayed(this, POLL_MS);
            }
        }

        private void tick() {
            if (modeChanges == null) {
                mode = audio.getMode();
            }
            boolean inCommunication = mode == AudioManager.MODE_IN_COMMUNICATION;
            if (active == null) {
                if (inCommunication) {
                    String app = callingApp();
                    if (app != null) {
                        active = app;
                        leftAt = 0;
                        if (callLikeSeen) {
                            // Taken after all, in the same stretch: what was
                            // seen was the call's start, not a call missed.
                            Reports.dropNotTaken(callLikeSince);
                        }
                        callLikeSince = 0;
                        callLikeSeen = false;
                        Ln.i("voip: call in " + app);
                        listener.onVoipCallStart(app);
                        return;
                    }
                } else {
                    noted = null;
                }
                watchNotTaken();
                return;
            }
            if (inCommunication) {
                leftAt = 0;
                heldOver = false;
                guard(active);
                return;
            }
            boolean stillCalling = activeUid >= 0 && callingUids(audio, false).contains(activeUid);
            if (Checks.messengerCallGoesOn(mode, stillCalling)) {
                // A phone call ringing over it took the mode; the messenger
                // call itself goes on, and so does its recording.
                leftAt = 0;
                if (!heldOver) {
                    heldOver = true;
                    Ln.i("voip: the audio mode left the call (" + mode + ") but " + active
                            + " still plays and captures call audio - recording on");
                }
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (leftAt == 0) {
                leftAt = now;
            } else if (now - leftAt >= END_CONFIRM_MS) {
                Ln.i("voip: call in " + active + " ended (audio mode " + mode + ")");
                active = null;
                activeUid = -1;
                heldOver = false;
                leftAt = 0;
                listener.onVoipCallEnd();
            }
        }

        /**
         * A switched-on app that looks to be in a call this is not taking
         * (NotTaken): once it has for NotTaken.AFTER_MS, what plays and
         * captures goes to Copy a report, once a stretch.
         */
        private void watchNotTaken() {
            java.util.List<NotTaken.Player> players = new java.util.ArrayList<>();
            for (AudioPlaybackConfiguration p : players(audio)) {
                Integer uid = uidOf(p);
                players.add(new NotTaken.Player(uid == null ? -1 : uid, p.getAudioAttributes().getUsage(), started(p), ""));
            }
            java.util.List<NotTaken.Capture> captures = new java.util.ArrayList<>();
            for (AudioRecordingConfiguration r : audio.getActiveRecordingConfigurations()) {
                Integer uid = uidOf(r);
                if (uid != null && uid != android.os.Process.myUid()) {
                    captures.add(new NotTaken.Capture(uid, ""));
                }
            }
            if (!NotTaken.callLike(players, captures, Voip::switchedOnApp)) {
                callLikeSince = 0;
                callLikeSeen = false;
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (callLikeSince == 0) {
                callLikeSince = now;
            } else if (!callLikeSeen && now - callLikeSince >= NotTaken.AFTER_MS) {
                callLikeSeen = true;
                Reports.lookNotTaken(audio, Voip::switchedOnApp, callLikeSince);
            }
        }

        /** An app on the list that is playing voice-call audio and capturing:
         *  a call, not a voice message. */
        private @Nullable String callingApp() {
            for (int uid : callingUids(audio, false)) {
                String[] packages = FakeContext.get().getPackageManager().getPackagesForUid(uid);
                if (packages == null) {
                    continue;
                }
                for (String pkg : packages) {
                    if (apps.contains(pkg)) {
                        activeUid = uid;
                        return pkg;
                    }
                }
                String who = String.join(",", packages);
                if (!who.equals(noted)) {
                    noted = who;
                    Ln.i("voip: a call in " + who + ", which is not switched on");
                }
            }
            return null;
        }

        /** The call app's own capture silenced while we record: give the
         *  microphone back at once. */
        private void guard(String app) {
            Capture capture = current;
            if (capture == null || !capture.hasMic()) {
                return;
            }
            Integer silenced = silencedCapture(audio, uid -> {
                String[] packages = FakeContext.get().getPackageManager().getPackagesForUid(uid);
                return packages != null && java.util.Arrays.asList(packages).contains(app);
            });
            if (silenced != null) {
                Ln.w("voip: " + app + "'s microphone was silenced while recording - dropping ours");
                capture.dropMic();
            }
        }
    }

    /** What plays now, for everyone who asks: Android's own list can be
     *  spoilt (WholeList). Its list of captures is copied under the lock it
     *  is changed under (RecordingActivityMonitor, AOSP 12, 14 and main). */
    static java.util.List<AudioPlaybackConfiguration> players(AudioManager audio) {
        return WholeList.of(audio::getActivePlaybackConfigurations);
    }

    /**
     * The apps in a call right now - any app, switched on here or not: each
     * playing voice-call audio and capturing at once, which a call does and a
     * voice message does not. This process too only when [withThisProcess].
     */
    static Set<Integer> callingUids(AudioManager audio, boolean withThisProcess) {
        Set<Integer> playing = new HashSet<>();
        for (AudioPlaybackConfiguration p : players(audio)) {
            if (p.getAudioAttributes().getUsage() == AudioAttributes.USAGE_VOICE_COMMUNICATION) {
                Integer uid = uidOf(p);
                if (uid != null) {
                    playing.add(uid);
                }
            }
        }
        Set<Integer> calling = new HashSet<>();
        for (AudioRecordingConfiguration r : audio.getActiveRecordingConfigurations()) {
            Integer uid = uidOf(r);
            if (uid != null && (withThisProcess || uid != android.os.Process.myUid()) && playing.contains(uid)) {
                calling.add(uid);
            }
        }
        return calling;
    }

    /**
     * Whether anyone is in a call - playing voice-call audio and capturing at
     * once, this process too - for the answering machine, which must never
     * answer a phone call ringing over one (AnswerEffects.otherAppCallUp). The rule
     * is Checks.someoneInCall; this reads the phone into it, -1 for an owner
     * Android does not name.
     */
    static boolean someoneInCall(AudioManager audio) {
        java.util.List<Integer> players = new java.util.ArrayList<>();
        for (AudioPlaybackConfiguration p : players(audio)) {
            if (p.getAudioAttributes().getUsage() == AudioAttributes.USAGE_VOICE_COMMUNICATION) {
                Integer uid = uidOf(p);
                players.add(uid == null ? -1 : uid);
            }
        }
        java.util.List<AudioRecordingConfiguration> records = audio.getActiveRecordingConfigurations();
        int[] captureUids = new int[records.size()];
        int[] captureSources = new int[records.size()];
        for (int i = 0; i < records.size(); i++) {
            Integer uid = uidOf(records.get(i));
            captureUids[i] = uid == null ? -1 : uid;
            captureSources[i] = records.get(i).getClientAudioSource();
        }
        return Checks.someoneInCall(players.stream().mapToInt(Integer::intValue).toArray(), captureUids,
                captureSources);
    }

    // getClientUid is a system API: by reflection, or null.
    /** The uid of an active capture Android has silenced - not this
     *  process's - that [which] picks; null for none. The guards' one look:
     *  a call's own microphone silenced while we record means ours goes. */
    private static @Nullable Integer silencedCapture(AudioManager audio, java.util.function.IntPredicate which) {
        for (AudioRecordingConfiguration r : audio.getActiveRecordingConfigurations()) {
            Integer uid = uidOf(r);
            if (uid != null && uid != android.os.Process.myUid() && r.isClientSilenced() && which.test(uid)) {
                return uid;
            }
        }
        return null;
    }

    /** Whether Android says [player] is playing: started, not idle, paused
     *  or stopped (AudioPlaybackConfiguration.PLAYER_STATE_STARTED, 2, a
     *  hidden getter). Where Android does not say, it counts as playing, as
     *  every listed player did before 1.12. */
    static boolean started(AudioPlaybackConfiguration player) {
        try {
            Object state = player.getClass().getMethod("getPlayerState").invoke(player);
            return !(state instanceof Integer) || (Integer) state == 2;
        } catch (Throwable t) {
            return true;
        }
    }

    /** The switched-on package under [uid], or null: for NotTaken, which
     *  asks only of the apps here, never of the rest of the phone. */
    static @Nullable String switchedOnApp(int uid) {
        if (uid < android.os.Process.FIRST_APPLICATION_UID) {
            return null;
        }
        try {
            String[] packages = FakeContext.get().getPackageManager().getPackagesForUid(uid);
            if (packages != null) {
                for (String pkg : packages) {
                    if (apps.contains(pkg)) {
                        return pkg;
                    }
                }
            }
        } catch (Throwable ignored) {
            // Not known: not one of ours, as far as this goes.
        }
        return null;
    }

    static @Nullable Integer uidOf(Object config) {
        try {
            return (Integer) config.getClass().getMethod("getClientUid").invoke(config);
        } catch (Throwable t) {
            return null;
        }
    }

    // --- the capture -----------------------------------------------------------------

    /**
     * Both sides as one stereo stream: the user on the left, the other person
     * on the right (Checks.stereo says why).
     *
     * The microphone is the clock. Each read takes the next block of it and
     * whatever the copy of the call has delivered: silence where the copy is
     * short (the app paused its player, a route change), and the oldest of it
     * dropped if it ever runs too far ahead, so two clocks that drift apart
     * over a long call cannot pull the sides out of step by more than that.
     * Without a microphone - dropped by the guard, or never started - a timer
     * paces the reads instead, so the encoder never stalls.
     */
    static final class Capture implements AudioCapture {
        private static final int FRAMES = 960;              // 20 ms
        private static final int MAX_AHEAD = SAMPLE_RATE / 5; // 200 ms

        /** Reads between two looks for the phone call's own microphone
         *  silenced: about a second (phoneGuard). */
        private static final int GUARD_READS = 50;
        /** Reads between two looks at where the call is heard: 0.2 s, so a
         *  voice the earpiece gives loud is not raised as the speaker's was
         *  for long (MicLevel.relearn). Two binder calls each, made on
         *  ROUTES, never on the reader's thread: AOSP's AudioDeviceBroker
         *  keeps getCommunicationDevice waiting while a route is being set,
         *  up to 3 s (SET_COMMUNICATION_DEVICE_TIMEOUT_MS, Android 15 and
         *  16; its device lock on 12-14), and getMode waits on setMode -
         *  just as the call moves to the speaker. A read held that long
         *  loses all but 200 ms of their side, and past 2 s yours (review,
         *  2026-12-12, from the code). The once-a-second checks ask the
         *  recording list, which takes no route lock. */
        private static final int ROUTE_READS = 10;
        /** One thread for every capture's look at the route: one at a
         *  time, each capture with at most one waiting (looking). */
        private static final java.util.concurrent.Executor ROUTES =
                java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                    Thread thread = new Thread(r, "jemrec-route");
                    thread.setDaemon(true);
                    return thread;
                });

        private final Policy policy;
        /** A phone call's recording, not a messenger call's (newPhoneCapture). */
        private final boolean phone;
        private int reads;
        /** For phoneGuard and noteRoute: looked up once, at start. */
        private @Nullable AudioManager audio;
        /** Where the call was heard at noteRoute's last look: an
         *  AudioDeviceInfo type, -1 for none; NOT_ASKED before the first.
         *  Volatile: set at start, read and set on ROUTES. */
        private volatile int route = CallReport.NOT_ASKED;
        /** The call's volume (STREAM_VOICE_CALL's index) at noteRoute's last
         *  look; NOT_ASKED before the first. As route. */
        private volatile int volume = CallReport.NOT_ASKED;
        /** A look at the route asked for and not yet over. */
        private final java.util.concurrent.atomic.AtomicBoolean looking =
                new java.util.concurrent.atomic.AtomicBoolean();
        /** The user's side raised where it comes quiet (MicLevel); null for
         *  a probe's capture and a call the answering machine answered. One
         *  for the whole recording, so its report covers every capture made
         *  anew; each starts it again, the microphone being opened anew. */
        private final @Nullable MicLevel level;
        private @Nullable AudioRecord far;
        private volatile @Nullable AudioRecord near;
        private @Nullable Pump farPump;
        /** Volatile: the guard's thread closes it, the reader opens it again. */
        private volatile @Nullable Pump nearPump;
        private volatile boolean running;
        private long framesOut;
        private long startUs;
        /** One read's worth of each side, reused: fifty reads a second. */
        private final short[] mine = new short[FRAMES];
        private final short[] theirs = new short[FRAMES * 2];

        /** Handed out by Voip, its policy claimed as it starts (PolicyUse);
         *  a probe's, reading through the policy it was given. */
        private final boolean handedOut;
        /** Claimed and not yet let go: stop() lets go once. */
        private final java.util.concurrent.atomic.AtomicBoolean claimed =
                new java.util.concurrent.atomic.AtomicBoolean();
        /** Whether to open the microphone at all (micKept). */
        private final boolean withMic;
        /** Given back to the call app by the guard (dropMic). */
        volatile boolean micDropped;
        /** The leveller to be made ready at the next read (start). */
        private volatile boolean levelDue;

        Capture(Policy policy, boolean phone) {
            this(policy, phone, false, true, null);
        }

        private Capture(Policy policy, boolean phone, boolean handedOut, boolean withMic,
                        @Nullable MicLevel level) {
            this.policy = policy;
            this.phone = phone;
            this.handedOut = handedOut;
            this.withMic = withMic;
            this.level = level;
        }

        boolean hasMic() {
            return near != null;
        }

        @Override
        public void checkCompatibility() throws AudioCaptureException {
            if (policy == null) {
                throw new AudioCaptureException();
            }
        }

        @Override
        public void start() throws AudioCaptureException {
            Policy live = policy;
            if (handedOut) {
                // The policy as it is now, held until this stops: the one
                // this was handed out with may be gone - the list emptied,
                // or the last capture's end let it go.
                Policy claim;
                try {
                    claim = POLICY.claim(phone);
                } catch (Throwable t) {
                    Ln.e("voip: could not copy the phone call's audio", t);
                    throw new AudioCaptureException();
                }
                if (claim == null) {
                    Ln.w("voip: the messenger apps were switched off as the call began; not recording it");
                    throw new AudioCaptureException();
                }
                claimed.set(true);
                live = claim;
            }
            try {
                far = live.sink();
                far.startRecording();
            } catch (Throwable t) {
                Ln.e("voip: could not read the call's audio", t);
                throw new AudioCaptureException();
            }
            farPump = new Pump("far", far, 2);
            farPump.start();
            if (!withMic) {
                // Made anew after the guard gave it back: it stays the call's.
                micDropped = true;
                Ln.i("voip: the microphone stays with the call, as the capture before left it");
            } else {
                try {
                    AudioRecord mic = mic();
                    mic.startRecording();
                    near = mic;
                    nearPump = new Pump("near", mic, 1);
                    nearPump.start();
                } catch (Throwable t) {
                    // The other side alone is still worth having.
                    Ln.w("voip: no microphone, recording the other side only: " + t);
                }
            }
            audio = (AudioManager) FakeContext.get().getSystemService(Context.AUDIO_SERVICE);
            // The leveller made ready for this capture at its first read,
            // not here: a move from the call capture starts this on the
            // mode's thread while the encoder still reads that one through
            // CallSides, and its last reads went out with your raise dropped
            // in a step, their side's blocks into windows cleared for the
            // mixer (review round 2, 2026-12-15).
            levelDue = level != null;
            route = CallReport.NOT_ASKED;
            volume = CallReport.NOT_ASKED;
            running = true;
            // The monotonic clock, as every other capture stamps with
            // (AudioRecordReader, AudioEncoder.fixTimestamp) and the app
            // places packets by (PacketClock): elapsedRealtime, which this
            // used, runs on through the phone's sleep, and would put the
            // first packet of a phone call recorded here that far past its
            // place - found reading the code (2026-10-24), not seen.
            startUs = System.nanoTime() / 1000;
            current = this;
            Ln.i("voip: recording both sides (" + (near != null ? "mic on" : "mic off") + ")");
        }

        @SuppressLint({"WrongConstant", "MissingPermission"})
        private static AudioRecord mic() {
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build();
            return new AudioRecord.Builder()
                    .setContext(FakeContext.get())
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(format)
                    .setPrivacySensitive(false)
                    .setBufferSizeInBytes(8 * AudioRecord.getMinBufferSize(
                            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT))
                    .build();
        }

        /** The microphone opened again once after its record failed. */
        private boolean micReopened;

        /** Our microphone said silenced, once. */
        private boolean silencedNoted;

        /**
         * Our own microphone silenced by Android for another app's capture:
         * a capture outranked "continues to run, but receives silence"
         * (developer.android.com, Sharing audio input) - the user's side of
         * the call gone silent, with nothing failing. Said in the call's
         * report, once; the guards look only at the call app's capture and
         * left it unsaid (review, 2026-11-18).
         */
        private void noteIfSilenced() {
            AudioRecord mic = near;
            if (silencedNoted || mic == null) {
                return;
            }
            try {
                android.media.AudioRecordingConfiguration config = mic.getActiveRecordingConfiguration();
                if (config != null && config.isClientSilenced()) {
                    silencedNoted = true;
                    Ln.w("voip: our microphone is silenced by Android for another capture");
                    CallReport report = Reports.lastReport;
                    if (report != null) {
                        report.note("our microphone was silenced by Android for another app's capture: your side silent from here");
                    }
                }
            } catch (Throwable t) {
                silencedNoted = true; // not asked again; nothing said
            }
        }

        /**
         * The microphone's record failed (read [failed]) with the other
         * side's going on: opened again, once - left closed, the user's own
         * side was gone for the rest of the call unless the other side failed
         * too, and Copy a report never said so (review, 2026-11-18). Not
         * where the guard gave it back: that is the call app's.
         */
        private void reopenMic(int failed) {
            CallReport report = Reports.lastReport;
            if (micDropped || micReopened) {
                if (report != null) {
                    report.note("the microphone's record failed (read " + failed + "): the other side alone from here");
                }
                return;
            }
            micReopened = true;
            AudioRecord mic = null;
            try {
                mic = mic();
                mic.startRecording();
                Pump pump = new Pump("near", mic, 1);
                pump.start();
                nearPump = pump;
                near = mic;
                // The guard may have given it back meanwhile, finding none
                // to close: closed now (check-then-act; review, 2026-11-18).
                if (micDropped) {
                    closeMic();
                    return;
                }
                Ln.i("voip: the microphone opened again");
                // Its level may be another: learnt again, from 0 dB.
                if (level != null) {
                    level.reset();
                }
                if (report != null) {
                    report.note("the microphone's record failed (read " + failed + "): opened again");
                }
            } catch (Throwable t) {
                if (mic != null) {
                    mic.release();
                }
                Ln.w("voip: the microphone would not open again: " + t);
                if (report != null) {
                    report.note("the microphone's record failed (read " + failed
                            + ") and would not open again: the other side alone from here");
                }
            }
        }

        /** The guard's call: the call app needs the microphone more - for
         *  the rest of the call (micKept, CallPath.micGone). */
        void dropMic() {
            micDropped = true;
            closeMic();
        }

        /** The microphone let go: by the guard, or as this stops - which is
         *  not the guard's drop, and leaves [micDropped] as it was. */
        private void closeMic() {
            AudioRecord mic = near;
            near = null;
            if (mic != null && nearPump != null) {
                nearPump.close();
            }
        }

        @Override
        public int read(ByteBuffer out, MediaCodec.BufferInfo info) {
            if (levelDue && level != null) {
                levelDue = false;
                level.reset(MicLevel.Feed.MIXER);
                // A capture made anew: what the last one left in the delay
                // is dropped (EchoLineUp.cut), not written at this start.
                level.lineUp().cut();
            }
            if (!running) {
                return -1;
            }
            Pump np = nearPump;
            boolean fromMic = near != null && np != null && np.take(mine, FRAMES, true);
            if (!running) {
                return -1;
            }
            if (!fromMic) {
                // No microphone - never started, dropped by the guard while
                // this read waited on it, or failed (below). The call goes on
                // with the other side only, paced by the clock.
                java.util.Arrays.fill(mine, (short) 0);
                long due = startUs + (framesOut + FRAMES) * 1_000_000L / SAMPLE_RATE;
                long wait = due - System.nanoTime() / 1000;
                if (wait > 0) {
                    SystemClock.sleep(wait / 1000 + 1);
                }
            }
            Pump fp = farPump;
            if (fp == null) {
                return -1; // start() sets it before running, or throws
            }
            // The other side's record failed - the audio server gone, say:
            // its error, so the recording's capture is made anew
            // (Restarting). Until 1.2's reviews it was read as silence, and
            // the rest of a messenger call, or of a phone call through the
            // mixer, would have been recorded silent with nothing said (read
            // from the code, 2026-11-18; not produced).
            if (fp.failed != 0) {
                return fp.failed;
            }
            // The microphone's failed: let go, said, and the other side goes
            // on - failed as a read, a microphone that would not come back
            // ended the whole recording once the restarts ran out, the call's
            // side with it. Not the guard's drop, which is the call's for the
            // rest of it (micDropped): a capture made anew later opens the
            // microphone again (reviews, 2026-11-18). The guard's own drop
            // closes the pump, whose read then stops unsaid (Pump.run).
            if (np != null && np.failed != 0 && near != null) {
                Ln.w("voip: the microphone's record failed (read " + np.failed + "); the other side goes on");
                closeMic();
                reopenMic(np.failed);
            }
            fp.dropBeyond(MAX_AHEAD * 2);
            fp.take(theirs, FRAMES * 2, false);
            EchoLineUp lineUp = level != null ? level.lineUp() : null;
            if (lineUp != null) {
                // The two as captured: where their voice comes back into
                // your microphone is searched before any level moves them.
                lineUp.feed(mine, fromMic, theirs, FRAMES);
            }
            if (level != null) {
                if (fromMic) {
                    level.level(mine, theirs, FRAMES, fp.loudestWaiting(FRAMES * 2));
                }
                // Every read, with the microphone or without: their side
                // never jumps as it is dropped or opened again.
                level.balance(theirs, FRAMES);
            }
            if (lineUp != null) {
                // And as they go into the file: their side (or yours) later,
                // onto their voice in your microphone.
                lineUp.apply(mine, theirs, FRAMES);
                String moved = lineUp.takeNote();
                if (moved != null) {
                    Ln.i(moved);
                }
                String failed = lineUp.takeFailure();
                if (failed != null) {
                    Ln.w(failed);
                }
            }
            Checks.stereo(mine, theirs, FRAMES, out);
            int bytes = FRAMES * AudioConfig.CHANNELS * AudioConfig.BYTES_PER_SAMPLE;
            long pts = startUs + framesOut * 1_000_000L / SAMPLE_RATE;
            framesOut += FRAMES;
            info.set(0, bytes, pts, 0);
            if (++reads % ROUTE_READS == 0 && looking.compareAndSet(false, true)) {
                ROUTES.execute(() -> {
                    try {
                        noteRoute();
                    } finally {
                        looking.set(false);
                    }
                });
            }
            if (reads % GUARD_READS == 0) {
                noteIfSilenced();
                if (phone) {
                    phoneGuard();
                }
            }
            return bytes;
        }

        /**
         * Where the call is heard - the earpiece, the speaker, a headset -
         * into the call's report each time it changes: the user's side comes
         * through another microphone with each, at another level (MicLevel).
         * Issue #198's report had the route only from its one look, 3 s in
         * (Reports.lookSoon); the switch to speaker went unsaid. The level
         * is learnt again with each change.
         *
         * Only while a call is on: as it ends, the call app lets the device
         * go before the capture stops, and Android names its default, the
         * earpiece, which the call was not heard through (review,
         * 2026-12-12).
         */
        private void noteRoute() {
            AudioManager am = audio;
            // A probe's capture records no call: the last call's report is not its.
            // A look asked for as the capture stopped finds it stopped.
            if (!handedOut || am == null || !running) {
                return;
            }
            int type;
            int index;
            try {
                int mode = am.getMode();
                if (mode != AudioManager.MODE_IN_CALL && mode != AudioManager.MODE_IN_COMMUNICATION) {
                    return;
                }
                // AudioService asks the audio policy which device the call
                // plays on, then reads that device's index under its volume
                // lock (getStreamVolume, AOSP): it can wait as a route is
                // set, as the device can.
                index = am.getStreamVolume(AudioManager.STREAM_VOICE_CALL);
                android.media.AudioDeviceInfo device = am.getCommunicationDevice();
                type = device == null ? -1 : device.getType();
            } catch (Throwable t) {
                return; // unable to ask: nothing to say, as the scene says it
            }
            // Asked again after the calls, which can wait 3 s: a capture
            // stopped meanwhile, and one made anew with the same level, is
            // not this look's (review, 2026-12-12).
            if (!running) {
                return;
            }
            boolean rerouted = route != CallReport.NOT_ASKED && type != route;
            if (level != null && rerouted) {
                level.relearn();
            }
            route = type;
            CallReport report = Reports.lastReport;
            if (report != null) {
                report.heardThrough(type);
            }
            // The call's volume moved: their voice comes back into your
            // microphone louder or softer, their copy not (MicLevel
            // .volumeChanged). Turned up 16 dB halfway through their turn
            // and unsaid, their voice was taken for yours over theirs and
            // raised by up to 7.6 dB through that turn and their next two
            // (simulated, 2026-12-14); said, only until this look sees it. A route change learns it anew anyway, and each
            // device has an index of its own: the next look's is the one to
            // go by. Read just before the device, this look's index may be
            // the old device's, and taken as the new one's it said the
            // volume moved when nothing was pressed (review, 2026-12-14).
            boolean moved = volume != CallReport.NOT_ASKED && index != volume;
            volume = rerouted ? CallReport.NOT_ASKED : index;
            if (level != null && moved && !rerouted) {
                level.volumeChanged();
                if (report != null) {
                    report.note("the call's volume moved: how loud their voice comes back learnt again");
                }
            }
        }

        /**
         * A phone call's own microphone silenced while we record: give ours
         * back at once. A messenger's is an app on the list (Watch.guard); a
         * phone call's is the call stack's - uid 1000 on the Galaxy S23 - so
         * any system capture silenced counts, and no app's. Not seen: the
         * call's capture outranks ours, and the S23's ran unsilenced through
         * a whole call recorded this way (2026-10-24). But a recording must
         * never cost the call its voice.
         */
        private void phoneGuard() {
            if (near == null) {
                return;
            }
            AudioManager am = audio;
            try {
                if (am == null) {
                    throw new IllegalStateException("no audio service");
                }
                Integer uid = silencedCapture(am, u -> u < android.os.Process.FIRST_APPLICATION_UID);
                if (uid != null) {
                    Ln.w("recording: the call's microphone (uid " + uid + ") was silenced while recording - dropping ours");
                    dropMic();
                }
            } catch (Throwable t) {
                // Unable to look: the microphone goes, as the safe answer.
                Ln.w("recording: could not check the call's microphone, dropping ours: " + t);
                dropMic();
            }
        }

        @Override
        public void stop() {
            running = false;
            if (current == this) {
                current = null;
            }
            closeMic();
            if (farPump != null) {
                farPump.close();
            }
            if (claimed.compareAndSet(true, false)) {
                POLICY.release();
            }
            recordingEnded();
        }
    }

    /**
     * One AudioRecord drained on its own thread into a bounded queue of
     * samples, so neither side's reads ever wait on the other's.
     */
    static final class Pump implements Runnable {
        private final String name;
        private final AudioRecord record;
        private final Thread thread;
        private final short[] ring;
        private int head;
        private int size;
        private volatile boolean running = true;

        /** The read error this side stopped on, or 0: the capture says it,
         *  rather than going on with silence for it (Capture.read). */
        volatile int failed;

        Pump(String name, AudioRecord record, int channels) {
            this.name = name;
            this.record = record;
            this.ring = new short[SAMPLE_RATE * channels * 2]; // two seconds
            this.thread = new Thread(this, "jemrec-voip-" + name);
        }

        void start() {
            thread.start();
        }

        void halt() {
            running = false;
            synchronized (this) {
                notifyAll();
            }
        }

        /**
         * In this order: stop reading, stop the record (which wakes a read
         * blocked in it), wait for the thread to leave read(), and only then
         * release. Releasing an AudioRecord another thread is still reading
         * frees it under that read.
         */
        void close() {
            halt();
            try {
                record.stop();
            } catch (Throwable ignored) {
                // already stopped
            }
            try {
                thread.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (thread.isAlive()) {
                Ln.w("voip: " + name + " reader did not stop; leaving the record unreleased");
                return;
            }
            record.release();
        }

        @Override
        public void run() {
            short[] buf = new short[SAMPLE_RATE / 50 * 2];
            while (running) {
                int n = record.read(buf, 0, buf.length);
                if (n < 0) {
                    Ln.w("voip: " + name + " read error " + n);
                    // An error of the record's own, not one from close()
                    // stopping it under this read: only that one is said.
                    if (running) {
                        failed = n;
                    }
                    break;
                }
                if (n > 0) {
                    put(buf, n);
                }
            }
            // However it ended, say so: a read waiting on this side must not
            // wait for samples that will never come.
            halt();
        }

        private synchronized void put(short[] src, int n) {
            for (int i = 0; i < n; i++) {
                if (size == ring.length) {
                    // Full: the oldest goes, nothing blocks the reader.
                    head = (head + 1) % ring.length;
                    size--;
                }
                ring[(head + size) % ring.length] = src[i];
                size++;
            }
            notifyAll();
        }

        /** Fill dst with n samples. Waiting for them if [wait]; otherwise what
         *  there is, and silence for the rest. False if it stopped first. */
        synchronized boolean take(short[] dst, int n, boolean wait) {
            if (wait) {
                while (size < n && running) {
                    try {
                        wait(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
                if (size < n) {
                    return false;
                }
            }
            int got = Math.min(n, size);
            for (int i = 0; i < got; i++) {
                dst[i] = ring[head];
                head = (head + 1) % ring.length;
            }
            size -= got;
            for (int i = got; i < n; i++) {
                dst[i] = 0;
            }
            return true;
        }

        /** The loudest [chunk] samples waiting, back to back from the
         *  oldest, as dBFS (MicLevel.db); -120 if none. */
        synchronized double loudestWaiting(int chunk) {
            return MicLevel.loudest(ring, head, size, chunk);
        }

        /** Keep at most [max] samples waiting: the rest is the past. */
        synchronized void dropBeyond(int max) {
            if (size > max) {
                int drop = size - max;
                head = (head + drop) % ring.length;
                size = max;
            }
        }
    }
}
