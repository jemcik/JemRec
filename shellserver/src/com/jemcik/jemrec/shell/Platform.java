package com.jemcik.jemrec.shell;

import com.genymobile.scrcpy.FakeContext;
import com.genymobile.scrcpy.util.Ln;

import android.content.Context;
import android.media.AudioManager;
import android.os.Handler;
import android.telecom.TelecomManager;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import java.lang.reflect.Field;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Android as this process reaches it: every hidden or system API the recorder
 * calls by reflection, and the services it holds, rebound to the shell's
 * context - what an app process is handed at its start and this one, started
 * from a shell, never is. In one place because each can fail on a phone of
 * its own, and fails here alone: Voip, Forwarding, AudioScene and the
 * greeting's player keep theirs, and Main its one, the main looper set
 * before anything else may run (prepareMainLooper).
 */
final class Platform {

    private Platform() {
    }

    // Volatile, each: set on the main thread as the call watch starts, read
    // on binder threads (Arrivals), the mode thread and command threads too.
    static volatile @Nullable Handler mainHandler;
    static volatile @Nullable AudioManager callAudio;
    static volatile @Nullable TelecomManager telecom;
    static volatile @Nullable TelephonyManager phone;

    /**
     * TelephonyManager reaches the phone service through a static "service
     * registerer" that a normal app process is handed during startup and this
     * process never is - it was started from a shell, not by the system. Left
     * unset it is null and registration dies in getITelephony() with an NPE
     * (measured). The class that holds it is hidden, so it is set the way
     * scrcpy sets every other piece of app-process furniture this daemon
     * lacks: by reflection.
     */
    static void bindTelephonyService() throws ReflectiveOperationException {
        Class<?> initializer = Class.forName("android.telephony.TelephonyFrameworkInitializer");
        Class<?> managerClass = Class.forName("android.os.TelephonyServiceManager");
        Object manager = managerClass.getDeclaredConstructor().newInstance();
        initializer.getDeclaredMethod("setTelephonyServiceManager", managerClass)
                .invoke(null, manager);
    }

    /**
     * The manager the system hands back is bound to the system context, whose
     * package is "android" - and telephony checks the calling package belongs
     * to the calling uid, so it throws "Package android does not belong to
     * 2000" (measured, the second wall this hit). Its mContext is repointed at
     * the FakeContext, whose package is com.android.shell and DOES belong to
     * shell - the identical trick FakeContext already plays for the clipboard,
     * and better than the hidden TelephonyManager(Context) constructor, which
     * is not in the platform jar this compiles against.
     */
    static void rebindTelephony(TelephonyManager telephony, Context context) {
        try {
            Field mContext = TelephonyManager.class.getDeclaredField("mContext");
            mContext.setAccessible(true);
            mContext.set(telephony, context);
        } catch (ReflectiveOperationException e) {
            Ln.w("callwatch: could not rebind telephony context: " + e.getMessage());
        }
    }

    /**
     * Handed out with no context at all: setMicrophoneMute reads the caller's
     * package from it, as setMode does - which died of an NPE in the
     * answering-machine probe (the Honor, 2026-10-22). getMode swallows the
     * same NPE, which is why the call watch never noticed. Only the answering
     * machine mutes, so a phone where this fails loses that, not the watch.
     * True once rebound: the microphone can be muted from here.
     */
    static boolean rebindAudio(AudioManager audio, Context context) {
        try {
            for (String name : new String[]{"mOriginalContext", "mApplicationContext"}) {
                Field field = AudioManager.class.getDeclaredField(name);
                field.setAccessible(true);
                field.set(audio, context);
            }
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Ln.w("answer: could not rebind the audio context, so no mute and no answering: " + e);
            return false;
        }
    }

    /** As telephony's (rebindTelephony), for the answering machine's accept
     *  and hang-up. */
    static void rebindTelecom(TelecomManager telecom, Context context) {
        try {
            Field mContext = TelecomManager.class.getDeclaredField("mContext");
            mContext.setAccessible(true);
            mContext.set(telecom, context);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // The answering machine's, not the watch's: whatever this
            // throws must not stop the call watch from registering.
            Ln.w("answer: could not rebind the telecom context: " + e);
        }
    }

    /** Whether the phone is in its emergency callback mode: a SystemApi
     *  under READ_PRIVILEGED_PHONE_STATE, the shell's. False if it cannot
     *  be asked. */
    static boolean emergencyCallbackMode(TelephonyManager phone) {
        try {
            return (boolean) TelephonyManager.class.getMethod("getEmergencyCallbackMode").invoke(phone);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Whether Telecom has an emergency call: a SystemApi under
     *  MODIFY_PHONE_STATE (TelecomServiceImpl.isInEmergencyCall), the
     *  shell's (AOSP frameworks/base packages/Shell/AndroidManifest.xml,
     *  android12-release). False if it cannot be asked, as it was before
     *  this was looked at - said, as that is a guess; and false, unsaid, as
     *  TelecomManager itself answers when Telecom cannot be reached (a
     *  RemoteException, no service). Said once a recorder: the hang-up asks
     *  every half second (the review of round 5's fixes). */
    static boolean inEmergencyCall(@Nullable TelecomManager t) {
        if (t == null) {
            emergencyUnasked("no Telecom to ask whether an emergency call is up");
            return false;
        }
        try {
            return (boolean) TelecomManager.class.getMethod("isInEmergencyCall").invoke(t);
        } catch (java.lang.reflect.InvocationTargetException e) {
            emergencyUnasked("could not ask Telecom whether an emergency call is up: " + e.getCause());
            return false;
        } catch (Throwable e) {
            emergencyUnasked("could not ask Telecom whether an emergency call is up: " + e);
            return false;
        }
    }

    private static volatile boolean emergencyUnaskedSaid;

    private static void emergencyUnasked(String why) {
        if (!emergencyUnaskedSaid) {
            emergencyUnaskedSaid = true;
            Ln.w("answer: " + why + "; read as none (said once)");
        }
    }

    /** Whether call screening can play into a phone call here: false before
     *  Android 13, where it is not there, or where it is not allowed. */
    static boolean pstnCallAudioInterceptable(@Nullable AudioManager audio) {
        try {
            return (boolean) AudioManager.class.getMethod("isPstnCallAudioInterceptable").invoke(audio);
        } catch (Throwable ignored) {
            // Not there before Android 13, or not allowed.
            return false;
        }
    }

    /** A system property, through the hidden SystemProperties; null if it
     *  cannot be read. */
    static @Nullable String property(String name) {
        try {
            return (String) Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class).invoke(null, name);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Android's USB service, the hidden IUsbManager; throws where there is
     *  none to ask yet. */
    private static Object usbService() throws ReflectiveOperationException {
        Object binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "usb");
        if (binder == null) {
            throw new ReflectiveOperationException("no usb service");
        }
        return Class.forName("android.hardware.usb.IUsbManager$Stub")
                .getMethod("asInterface", android.os.IBinder.class).invoke(null, binder);
    }

    /**
     * Developer options' Default USB configuration - the functions Android
     * switches to at an unlock (IUsbManager.getScreenUnlockedFunctions, under
     * MANAGE_USB, which Shell's manifest holds; the same on Android 12, 16 and
     * main) - as UsbManager's bits: 0 for No data transfer, 4 for File
     * transfer (MTP). Null where it cannot be asked (UsbDefault).
     */
    static @Nullable Long usbDefault() {
        try {
            Object usb = usbService();
            Long functions = (Long) usb.getClass().getMethod("getScreenUnlockedFunctions").invoke(usb);
            usbDefaultUnreadable = false;
            return functions;
        } catch (Throwable t) {
            // Once until it reads again: the app asks at each of home's
            // readings, and a ROM that refuses the shell would fill the log.
            if (!usbDefaultUnreadable) {
                Ln.w("usb: cannot read the Default USB configuration: " + Shell.rootCause(t));
                usbDefaultUnreadable = true;
            }
            return null;
        }
    }

    /** Whether the last read of the Default USB configuration failed (said once). */
    private static volatile boolean usbDefaultUnreadable;

    /**
     * The Default USB configuration set to none, No data transfer
     * (IUsbManager.setScreenUnlockedFunctions(0)): whether the service took
     * it. Android stores it and applies it on its own handler, after this
     * returns - and where the current functions change, that can restart
     * adbd and end this process (UsbDefault).
     */
    static boolean usbDefaultNone() {
        try {
            Object usb = usbService();
            usb.getClass().getMethod("setScreenUnlockedFunctions", long.class).invoke(usb, 0L);
            return true;
        } catch (Throwable t) {
            Ln.w("usb: cannot set the Default USB configuration to none: " + Shell.rootCause(t));
            return false;
        }
    }

    /**
     * The USB service and its ports, read through the hidden IUsbManager:
     * shell's MANAGE_USB reads a port's status, which flips the moment the
     * cable does (see CableWatch.watchCable).
     */
    static final class Usb {
        private final Object service;
        private final java.lang.reflect.Method status;
        private final java.lang.reflect.Method mode;
        /** The ports' ids, as Android names them; empty when it has none yet. */
        final java.util.List<String> ports;

        private Usb(Object service, java.lang.reflect.Method status, java.lang.reflect.Method mode,
                java.util.List<String> ports) {
            this.service = service;
            this.status = status;
            this.mode = mode;
            this.ports = ports;
        }

        /** The service and its ports now; throws if it cannot be asked yet. */
        static Usb find() throws ReflectiveOperationException {
            Object usb = usbService();
            java.util.List<?> found = (java.util.List<?>) usb.getClass().getMethod("getPorts").invoke(usb);
            java.lang.reflect.Method status = usb.getClass().getMethod("getPortStatus", String.class);
            java.lang.reflect.Method mode = Class.forName("android.hardware.usb.UsbPortStatus").getMethod("getCurrentMode");
            java.util.List<String> ports = new java.util.ArrayList<>();
            if (found != null) {
                for (Object port : found) {
                    ports.add(portId(port));
                }
            }
            return new Usb(usb, status, mode, ports);
        }

        /** UsbPortStatus.getCurrentMode for [port], or -1 if it could not be
         *  read. No status at all is a port the service does not know -
         *  unknown, not "no cable", which is a status with mode 0. */
        int mode(String port) {
            try {
                Object reading = status.invoke(service, port);
                return reading == null ? -1 : (Integer) mode.invoke(reading);
            } catch (Throwable t) {
                return -1;
            }
        }

        /** A port's id: the method where there is one, the field where Android
         *  17 has only that, and the Honor's one port's name failing both. */
        private static String portId(Object parcelable) {
            try {
                return (String) parcelable.getClass().getMethod("getId").invoke(parcelable);
            } catch (Throwable ignored) {
                // Android 17's ParcelableUsbPort has no getter.
            }
            try {
                Field field = parcelable.getClass().getDeclaredField("mId");
                field.setAccessible(true);
                return (String) field.get(parcelable);
            } catch (Throwable ignored) {
                return "port0";
            }
        }
    }

    /** How long a caller off the main looper waits for Telecom's list:
     *  dumpsys's own cap, and a little. */
    static final long LIST_WAIT_MS = Shell.DUMP_TIMEOUT_MS + 500L;

    /** And the main looper, the call watch's (AnswerEffects.phoneCallOnMixer):
     *  no more than this, then the list's last answer. */
    static final long MAIN_LIST_WAIT_MS = 100L;

    /**
     * Whether an app is in a call of its own through Telecom (a self-managed
     * call, as Google Meet's are) and in front of the phone call: what
     * "communication" mode means in the middle of a phone call when it is not
     * the phone call's - an app outside Telecom cannot take the mode from
     * Telecom. Every app with an account in Telecom is asked, whatever it
     * plays: the stand-in call of the emulator check could not always make a
     * sound (the Android 17 AVD, 2026-10-27), and an app's call held off the
     * mixer by what it plays alone would have left the microphone recording
     * it. Asked at [listWaitMs] (LIST_WAIT_MS off the main looper, where the
     * capture asks; MAIN_LIST_WAIT_MS on it), with a list begun at or after
     * [notBeforeMs] (SystemClock.elapsedRealtime), when the caller's mode
     * changed - 0 for any.
     *
     * isInSelfManagedCall's no is the answer. Its yes, or a refusal, is what
     * Telecom's own list of calls then shows (Checks.appCallUp,
     * Checks.appCallInFront): a yes alone can be a call that failed to connect
     * long ago, never dropped by Telecom (issue #159, the Android 17 AVD,
     * 2026-12-01). Every account is asked, so the report names each package
     * that said yes.
     */
    static Checks.AppCallAnswer appCallOfItsOwn(long listWaitMs, long notBeforeMs) {
        TelecomManager t = telecom;
        if (t == null) {
            return new Checks.AppCallAnswer(null, "no Telecom to ask whether an app is in a call");
        }
        long asked = android.os.SystemClock.elapsedRealtime();
        java.util.List<String> saidYes = new java.util.ArrayList<>();
        Throwable refused = null;
        // Every account, and those Telecom said yes for: where the app's
        // call tracker cannot see an app's calls (hiddenFromTrackers), only
        // Telecom's list has them. All gathered before the first question:
        // Android 14 refuses it, at the first account (review round 1).
        java.util.List<android.telecom.PhoneAccountHandle> handles = new java.util.ArrayList<>();
        java.util.List<android.telecom.PhoneAccountHandle> yesHandles = new java.util.ArrayList<>();
        try {
            // SystemApis: the accounts under MODIFY_PHONE_STATE, the calls
            // from Android 15 under READ_PRIVILEGED_PHONE_STATE - the
            // shell's both; the mixer is never asked about before 14. Android
            // 14 lets only the system ask whether a package is in a call
            // (TelecomServiceImpl, android14-release): there Telecom's own
            // list of its calls decides alone.
            java.util.List<?> accounts = (java.util.List<?>) TelecomManager.class
                    .getMethod("getAllPhoneAccountHandles").invoke(t);
            java.lang.reflect.Method inCall = TelecomManager.class.getMethod("isInSelfManagedCall",
                    String.class, android.os.UserHandle.class);
            if (accounts == null) {
                return new Checks.AppCallAnswer(null, "Telecom gave no list of its accounts");
            }
            for (Object account : accounts) {
                handles.add((android.telecom.PhoneAccountHandle) account);
            }
            for (android.telecom.PhoneAccountHandle handle : handles) {
                String pkg = handle.getComponentName().getPackageName();
                if (Boolean.TRUE.equals(inCall.invoke(t, pkg, handle.getUserHandle()))) {
                    yesHandles.add(handle);
                    if (!saidYes.contains(pkg)) {
                        saidYes.add(pkg);
                    }
                }
            }
        } catch (Throwable e) {
            refused = e instanceof java.lang.reflect.InvocationTargetException && e.getCause() != null
                    ? e.getCause() : e;
        }
        if (refused == null && saidYes.isEmpty()) {
            return Checks.appCallUp(saidYes, false, null);
        }
        // The app's call tracker first, where it is telling and has told
        // since the change: no dump (AppCallPicture, 1.13.5). Else Telecom's
        // list of its calls (Checks.appCallInFront), as before - also where an
        // app's calls are kept from the tracker.
        // No accounts read at all - Telecom refused the list itself: whose
        // calls the tracker misses cannot be told, so the list (review round 2).
        String hidden = handles.isEmpty() ? "Telecom's accounts could not be read"
                : hiddenFromTrackers(t, refused != null ? handles : yesHandles);
        Boolean tracked = hidden != null ? null : AppCallPicture.CURRENT.await(notBeforeMs, listWaitMs,
                android.os.SystemClock::elapsedRealtime, Thread::sleep);
        if (tracked != null) {
            return Checks.appCallUp(saidYes, refused != null, tracked, true);
        }
        // What is left of the one wait (review round 1): the main looper's
        // 100 ms are no more than that with the picture waited for first.
        long left = Math.max(0L, listWaitMs - (android.os.SystemClock.elapsedRealtime() - asked));
        Boolean listed = telecomList(left, notBeforeMs);
        if (listed == null && listWaitMs >= LIST_WAIT_MS) {
            // Not for the main looper's short wait: on a Galaxy S23 the list
            // took 57 to 253 ms (2026-12-01), so its miss is routine there,
            // and the answering machine looks again (LIST_LOOK_MS).
            Ln.w("recording: could not tell whether another app's call is up: "
                    + (refused != null ? refused : "Telecom said " + saidYes + ", and its list could not be read"));
        } else if (listed != null && refused != null && !readTelecomList) {
            readTelecomList = true;
            Ln.i("recording: Telecom would not say whether another app's call is up (" + refused
                    + "); reading its list of calls instead");
        }
        // Why the list, where the tracker could not answer for an app: in the
        // words Copy a report keeps, each call (review round 2).
        return Checks.appCallUp(saidYes, refused != null, listed).because(hidden);
    }

    /**
     * Why the app's call tracker cannot see the calls of one of [handles] -
     * those Telecom said yes for, or all where it would not say - in words
     * for the log; null where it sees them all. Its picture misses such a
     * call, Telecom's list does not (android17-release, read 2026-12-01):
     * - an account of another user or profile - a work profile's WhatsApp:
     *   Telecom gives an in-call service only its own user's calls
     *   (InCallController.addCallToConnectedServices), and binds one for
     *   another profile's only with INTERACT_ACROSS_PROFILES, which JemRec
     *   does not hold (review round 1);
     * - an account whose EXTRA_ADD_SELF_MANAGED_CALLS_TO_INCALLSERVICE is
     *   false (CallsManager setVisibleToInCallService, InCallController);
     * - an account that could not be read.
     * The shell may read any account (TelecomServiceImpl.getPhoneAccount lets
     * SHELL_UID past its check).
     */
    private static @Nullable String hiddenFromTrackers(TelecomManager t,
            java.util.List<android.telecom.PhoneAccountHandle> handles) {
        android.os.UserHandle ours = android.os.Process.myUserHandle();
        for (android.telecom.PhoneAccountHandle handle : handles) {
            String pkg = handle.getComponentName().getPackageName();
            boolean otherUser = !ours.equals(handle.getUserHandle());
            try {
                android.telecom.PhoneAccount account = t.getPhoneAccount(handle);
                if (account == null) {
                    if (otherUser) {
                        return pkg + " has an account in another user, not readable";
                    }
                    continue;
                }
                // The SIMs' and other managed accounts' calls are phone calls,
                // never counted as an app's.
                if (!account.hasCapabilities(android.telecom.PhoneAccount.CAPABILITY_SELF_MANAGED)) {
                    continue;
                }
                if (otherUser) {
                    return pkg + " has an account in another user or profile";
                }
                android.os.Bundle extras = account.getExtras();
                if (extras != null && !extras.getBoolean(
                        android.telecom.PhoneAccount.EXTRA_ADD_SELF_MANAGED_CALLS_TO_INCALLSERVICE, true)) {
                    return pkg + " keeps its calls from call trackers";
                }
            } catch (Throwable e) {
                return pkg + "'s account in Telecom could not be read (" + e.getClass().getSimpleName() + ")";
            }
        }
        return null;
    }

    /** Whether appCallOfItsOwn has said it reads Telecom's list: once a recorder. */
    private static volatile boolean readTelecomList;

    /** Telecom's list is read here, not on the caller's thread: `dumpsys
     *  telecom` is a process of its own, and the answering machine asks on
     *  the main looper, where the call watch's states wait behind it (review
     *  round 1 of 1.13.3). One read at a time. */
    private static final ExecutorService TELECOM_LIST = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "jemrec-telecom-list");
        t.setDaemon(true);
        return t;
    });

    /** The read under way or last made, and when it was asked for
     *  (SystemClock.elapsedRealtime); guarded by Platform.class. */
    private static @Nullable Future<?> listing;
    private static long listingStartedAt;

    /** The last read's answer, when it was asked for and when it was done
     *  (SystemClock.elapsedRealtime, the answering machine's clock too). */
    private static final class Listed {
        final @Nullable Boolean appCall;
        final long startedAtMs;
        final long atMs;

        Listed(@Nullable Boolean appCall, long startedAtMs, long atMs) {
            this.appCall = appCall;
            this.startedAtMs = startedAtMs;
            this.atMs = atMs;
        }
    }

    private static volatile @Nullable Listed listed;

    /** How old a read's answer may be, given in place of one not finished in
     *  time: the capture's own next look is a second off. Older, it may be a
     *  call before this one's (review round 2 of 1.13.3). */
    static final long LIST_FRESH_MS = 1_000L;

    /** Telecom's list read afresh - joining a read already under way if it
     *  began at or after [notBeforeMs], the caller's mode change
     *  (Checks.listReadJoinable) - waited on at most [waitMs]; past that, the
     *  last read's answer if it began then or after and is fresh
     *  (Checks.listAnswerUsable), else null: cannot tell, which each caller
     *  takes for its own safe side. */
    private static @Nullable Boolean telecomList(long waitMs, long notBeforeMs) {
        Future<?> read;
        synchronized (Platform.class) {
            Future<?> now = listing;
            if (now == null || now.isDone() || !Checks.listReadJoinable(listingStartedAt, notBeforeMs)) {
                // Queued after any read under way: the list's one thread.
                long asked = android.os.SystemClock.elapsedRealtime();
                now = TELECOM_LIST.submit(() -> {
                    Boolean appCall = Checks.appCallInFront(Shell.dump("telecom"));
                    listed = new Listed(appCall, asked, android.os.SystemClock.elapsedRealtime());
                });
                listing = now;
                listingStartedAt = asked;
            }
            read = now;
        }
        try {
            read.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // Past the wait: below, the last answer only if it is fresh.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
        Listed last = listed;
        if (last == null || !Checks.listAnswerUsable(last.startedAtMs, last.atMs, notBeforeMs,
                android.os.SystemClock.elapsedRealtime(), LIST_FRESH_MS)) {
            return null;
        }
        return last.appCall;
    }

    /** Telecom's list read for whether a hang-up now could end a call of the
     *  user's own (Checks.usersCall), on the list's own thread; [then] told
     *  there, null where it cannot be told. */
    static void readUsersCall(UsersCall then) {
        TELECOM_LIST.execute(() -> {
            Boolean usersCall = null;
            try {
                usersCall = Checks.usersCall(Shell.dump("telecom"));
            } catch (Throwable t) {
                Ln.e("could not read Telecom's list of calls", t);
            }
            then.told(usersCall);
        });
    }

    /** What readUsersCall found. */
    interface UsersCall {
        void told(@Nullable Boolean usersCall);
    }

    /** Whether Telecom holds any call - "an ongoing phone call (can be in
     *  dialing, ringing, active or holding states) originating from either a
     *  manager or self-managed ConnectionService" (TelecomManager.isInCall,
     *  public, READ_PHONE_STATE, the shell's); null if it cannot be asked. */
    static @Nullable Boolean callInTelecom() {
        TelecomManager t = telecom;
        if (t == null) {
            return null;
        }
        try {
            return t.isInCall();
        } catch (Throwable e) {
            Ln.w("could not ask Telecom whether any call is up: " + e);
            return null;
        }
    }

    /**
     * The SIMs' own call state, as their phones hold it, not Telecom's
     * (CallStates.simState): TelephonyManager.getCallStateForSubscription
     * (API 31) reads Phone.getState() in AOSP's PhoneInterfaceManager -
     * android12 to main - the IMS phone's first (GsmCdmaPhone.getState), so
     * VoLTE and Wi-Fi Calling count. READ_PHONE_STATE, the shell's. Every
     * visible active SIM - a hidden one, an opportunistic subscription in a
     * group, is left out (SubscriptionController.getActiveSubIdList with
     * visibleOnly): SubscriptionManager.getActiveSubscriptionIdList, a
     * SystemApi, so asked by name, as emergencyCallbackMode is - no
     * permission in android12's SubscriptionController,
     * READ_PRIVILEGED_PHONE_STATE (the shell's) in later ones, and no
     * package passed, so its manager needs no rebinding. Each SIM's
     * TelephonyManager is rebound as the watch's own is, whatever context
     * it was made with. SIM_UNKNOWN when they cannot be read - said once:
     * asked every 2 s while such a call is up, and at a recorder's start.
     */
    static int simCallState() {
        TelephonyManager telephony = phone;
        if (telephony == null) {
            return CallStates.SIM_UNKNOWN;
        }
        try {
            Context context = FakeContext.get();
            SubscriptionManager subscriptions = context.getSystemService(SubscriptionManager.class);
            Object list = subscriptions == null ? null
                    : SubscriptionManager.class.getMethod("getActiveSubscriptionIdList").invoke(subscriptions);
            @Nullable int[] states = null;
            if (list instanceof int[]) {
                int[] ids = (int[]) list;
                states = new int[ids.length];
                for (int i = 0; i < ids.length; i++) {
                    TelephonyManager sim = telephony.createForSubscriptionId(ids[i]);
                    rebindTelephony(sim, context);
                    states[i] = sim.getCallStateForSubscription();
                }
            }
            return CallStates.simState(states);
        } catch (java.lang.reflect.InvocationTargetException e) {
            simUnread(String.valueOf(e.getCause()));
            return CallStates.SIM_UNKNOWN;
        } catch (Throwable t) {
            simUnread(String.valueOf(t));
            return CallStates.SIM_UNKNOWN;
        }
    }

    private static void simUnread(String why) {
        if (!simUnreadSaid) {
            simUnreadSaid = true;
            Ln.w("callwatch: could not read the SIMs' own call state: " + why + " (said once)");
        }
    }

    private static volatile boolean simUnreadSaid;

    /** Whether Telecom holds a phone call - not an app's through it, as
     *  Google Meet's are; null if it cannot be asked. */
    static @Nullable Boolean phoneCallInTelecom() {
        TelecomManager t = telecom;
        if (t == null) {
            return null;
        }
        try {
            // READ_PHONE_STATE, the shell's: asked as the shell on the Honor,
            // 2026-10-26, it answered with no error.
            return t.isInManagedCall();
        } catch (Throwable e) {
            Ln.w("callwatch: could not ask Telecom whether a phone call is up: " + e);
            return null;
        }
    }
}
