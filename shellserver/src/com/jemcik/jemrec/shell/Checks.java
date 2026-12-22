package com.jemcik.jemrec.shell;

import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;

/**
 * Small decisions of the daemon's, in plain Java so they can be tested
 * (shellserver/tests: ChecksTest) - each has been got wrong once, or is the
 * kind that would be.
 */
final class Checks {

    private Checks() {
    }

    /**
     * The first eight hex digits of [file]'s SHA-256, null if it cannot be
     * read: how the app tells a file here from its own - this recorder's jar
     * (Main.BUILD) and the greeting (Wire.greeting). The app works out the
     * same (Formats.kt's sumOf).
     */
    static @Nullable String sumOf(File file) {
        try (FileInputStream in = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                digest.update(buf, 0, n);
            }
            byte[] sum = digest.digest();
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                hex.append(String.format("%02x", sum[i]));
            }
            return hex.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    /** The shell's uid: adb, and the tools run over it. */
    static final int SHELL_UID = 2000;

    /**
     * Whether `cmd appops get --uid` says the UID is allowed: its own line,
     * "Uid mode: MANAGE_ONGOING_CALLS: allow". The package's line follows it
     * and says "allow" too when only the package is allowed - which is not
     * enough - so "allow" anywhere in the output proves nothing. Lines may
     * come joined with " | " (Reads.joined) or with newlines.
     */
    static boolean uidAllowed(@Nullable String said) {
        if (said == null) {
            return false;
        }
        for (String line : said.split("[|\n]")) {
            String l = line.trim();
            if (l.startsWith("Uid mode:") && l.endsWith(": allow")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether `cmd appops get <package> SYSTEM_ALERT_WINDOW` says the app may
     * display over other apps: the package's own line, "SYSTEM_ALERT_WINDOW:
     * allow", with or without what follows it ("; time=..."). Where the uid
     * has a mode of its own - not its default - its line comes too and is the
     * one that counts (AppOpsService.checkOperation: a uid's mode before the
     * package's). Lines as in [uidAllowed].
     */
    static boolean overlayAllowed(String said) {
        boolean allowed = false;
        for (String line : said.split("[|\n]")) {
            String l = line.trim();
            boolean uid = l.startsWith("Uid mode:");
            String op = uid ? l.substring("Uid mode:".length()).trim() : l;
            if (!op.startsWith(Overlay.NAME + ":")) {
                continue;
            }
            String mode = op.substring(Overlay.NAME.length() + 1).trim().split("[;\\s]")[0];
            if (uid && !mode.equals("default")) {
                return mode.equals("allow");
            }
            if (!uid) {
                allowed = mode.equals("allow");
            }
        }
        return allowed;
    }

    /**
     * Whether [component] - "package/class", the class written out in full -
     * is among the notification listeners Android allows, as `settings get
     * secure enabled_notification_listeners` prints them: separated by ':',
     * each as ComponentName.flattenToString writes it, the form an Honor
     * kept JemRec's in (2026-11-12). The short form, "package/.class", is
     * the same component and is taken as it.
     */
    static boolean listenerAllowed(@Nullable String enabled, String component) {
        if (enabled == null) {
            return false;
        }
        for (String entry : enabled.split(":")) {
            if (fullComponent(entry.trim()).equals(component)) {
                return true;
            }
        }
        return false;
    }

    /** "package/.class" written out as "package/package.class"; any other
     *  form as it is. */
    private static String fullComponent(String component) {
        int slash = component.indexOf('/');
        if (slash < 0 || slash + 1 >= component.length() || component.charAt(slash + 1) != '.') {
            return component;
        }
        return component.substring(0, slash + 1) + component.substring(0, slash) + component.substring(slash + 1);
    }

    /**
     * Whether a caller with [peer] uid may talk to the daemon, the app's uid
     * being [app]: JemRec itself, the shell, or root. Unknown on either side
     * (negative) is let through, to the handshake.
     */
    static boolean callerAllowed(int peer, int app) {
        return peer < 0 || peer == 0 || peer == SHELL_UID || app < 0 || peer == app;
    }

    /**
     * Whether a session's failure after the handshake is its client's end,
     * not the recorder's error: the socket reset or its pipe broken (a
     * SocketException: JemRec killed mid-transfer, or before it read its
     * reply), or a client silent past the session's timeout. Said in one
     * line, where the recorder's own errors keep their stack trace
     * (LoopbackServer.serve); before the proof the handshake refuses the
     * same ends (Handshake.prove). A request cut short (EOFException) is not
     * one here: the app sends its command and value in the write that
     * carries its proof (DaemonClient.open), so a short request whose proof
     * arrived arrives whole. The one long enough to arrive in parts, a
     * greeting's upload, says its own end (Commands.greeting).
     */
    static boolean clientGone(Throwable t) {
        return t instanceof java.net.SocketException || t instanceof java.net.SocketTimeoutException;
    }

    /**
     * Who a refused connection came from, for the refusal's log line, read
     * from its client's row in /proc/net/tcp: [state] is the row's st column
     * (hex), [uid] its uid; null and -1 for no row. "uid N" while the socket
     * has an owner. A TIME_WAIT row always says 0, and up to Linux 6.16 a
     * socket its owner has already closed is listed under root too
     * (sock_i_uid with no socket file left; 6.17 prints sk_uid, the owner's
     * uid kept) - so a closing row that says 0 is a client already gone, not
     * root: on the Android 15 and 16 AVDs, 2026-12-02, JemRec force-stopped
     * by a check mid-connection was "uid 0" 16 ms later. The closing states
     * are those after a socket's own close (FIN_WAIT1, FIN_WAIT2, TIME_WAIT,
     * CLOSE, CLOSING, and LAST_ACK for the side that closed second;
     * include/net/tcp_states.h); CLOSE_WAIT is the other side's close, its
     * owner still there.
     */
    static String peerOf(@Nullable String state, int uid) {
        if (uid == 0 && state != null) {
            switch (state.toUpperCase(java.util.Locale.ROOT)) {
                case "04": case "05": case "06": case "07": case "09": case "0B":
                    return "a client already gone (its socket closed)";
                default:
                    break;
            }
        }
        return "uid " + uid;
    }

    /**
     * Whether `dumpsys media.audio_policy` shows what the answering machine's
     * greeting needs: 1 for the call's uplink device among the outputs
     * available now and an output with AUDIO_OUTPUT_FLAG_INCALL_MUSIC - the
     * one Qualcomm mixes into the uplink - and 0 for not; -1 for a dump that
     * could not be had, or read, which is no "no": a 0 blocks the answering
     * machine as certain. Android's own isPstnCallAudioInterceptable asks
     * only for the devices, and said yes on an Honor for a route the caller
     * never heard; the emulator has the devices and no such output.
     */
    static int inCallMusic(@Nullable String policy) {
        if (policy == null) {
            return -1;
        }
        int from = policy.indexOf("Available output devices");
        if (from < 0) {
            return -1;
        }
        int to = policy.indexOf("Available input devices", from);
        String outputs = policy.substring(from, to > from ? to : policy.length());
        return outputs.contains("AUDIO_DEVICE_OUT_TELEPHONY_TX")
                && policy.contains("AUDIO_OUTPUT_FLAG_INCALL_MUSIC") ? 1 : 0;
    }

    /**
     * Where `dumpsys media.audio_flinger` shows process [pid]'s track active:
     * 1 on an in-call music output - the greeting going where the caller
     * hears it, rather than somewhere that looks the same from the app's
     * side - 0 on another output, and -1 nowhere to be read: a dump that
     * failed, or track tables unlike the Honor's (Android 17,
     * "Client(pid/uid)"), which prove nothing either way. The track tables
     * are read; the "Local log" under each thread is history, not state, and
     * the input threads are another table, both skipped.
     */
    static int trackOutput(@Nullable String flinger, int pid) {
        if (flinger == null) {
            return -1;
        }
        java.util.regex.Pattern active = java.util.regex.Pattern.compile(
                "(?m)^\\s+(?:[A-Z]\\s+)?\\d+\\s+yes\\s+" + pid + "/");
        int found = -1;
        for (String thread : flinger.split("\nOutput thread ")) {
            int log = thread.indexOf("Local log:");
            String state = log >= 0 ? thread.substring(0, log) : thread;
            int input = state.indexOf("\nInput thread ");
            if (input >= 0) {
                state = state.substring(0, input);
            }
            if (active.matcher(state).find()) {
                if (state.contains("AUDIO_OUTPUT_FLAG_INCALL_MUSIC")) {
                    return 1;
                }
                found = 0;
            }
        }
        return found;
    }

    /**
     * Whether the audio mode has left the family of the one a call-screening
     * track was made in ([madeIn]) - AOSP's own condition for releasing the
     * track under its maker (AudioManager.CallInjectionModeChangedListener):
     * in call, call screening or call redirect for a phone call's; in
     * communication or communication redirect for one through the mixer.
     * Made in neither, no such track was made, and nothing left.
     */
    static boolean modeLeftTrack(int madeIn, int now) {
        int family = callPath(madeIn);
        return family != PATH_NONE && family != callPath(now);
    }

    /** No call's mode: normal, ringtone, or one this does not know. */
    static final int PATH_NONE = 0;
    /** The call's own voice path, through the modem: in-call music mixes
     *  into its uplink. */
    static final int PATH_VOICE = 1;
    /** Through the mixer, as a messenger's call: a Galaxy S23's Wi-Fi Calling
     *  (Checks.phoneCallInMixer). */
    static final int PATH_MIXER = 2;

    /** The way a call's audio takes, by the audio mode: AudioManager's
     *  MODE_IN_CALL, MODE_CALL_SCREENING, MODE_CALL_REDIRECT (2, 4, 5) the
     *  voice path; MODE_IN_COMMUNICATION, MODE_COMMUNICATION_REDIRECT (3, 6)
     *  the mixer; any other none - AOSP's two families for a call-screening
     *  track (modeLeftTrack). */
    static int callPath(int mode) {
        switch (mode) {
            case 2:
            case 4:
            case 5:
                return PATH_VOICE;
            case 3:
            case 6:
                return PATH_MIXER;
            default:
                return PATH_NONE;
        }
    }

    /** A call's short marks in Telecom's line for it: " HD wifi" in
     *  "prop=[ HD wifi]" - not the long "props=[Properties: ...]" a Samsung
     *  writes too. */
    private static final java.util.regex.Pattern CALL_PROPS = java.util.regex.Pattern.compile(", prop=\\[([^\\]]*)\\]");

    /**
     * Whether Telecom has the call under way on Wi-Fi: 1 where the active
     * call in `dumpsys telecom`'s list of the calls there are now
     * (CallsManager's "mCalls:") carries the wifi property, "prop=[ HD wifi]"
     * - Android's own PROPERTY_WIFI, the mark the call log's Wi-Fi flag is
     * taken from - 0 where it carries none, and -1 where no such call is
     * listed or the dump could not be had. With no active call, the one
     * disconnecting: a test whose greeting failed is hung up by the machine
     * before its mid-greeting check, and a call this phone hangs up is
     * listed DISCONNECTING until it is gone (Call.getParcelableCallState, in
     * AOSP's Telecom). Never one ringing or held beside it, which is another
     * call, nor one on another device ("xtrnl"). Only that list: the rest of
     * the dump is history, with earlier calls on Wi-Fi in it. The voice
     * network type cannot tell: a Galaxy S23 on Android 17 gave LTE (13) for
     * a test call Telecom had on Wi-Fi from its start, marked wifi there and
     * in the call log (2026-11-12).
     */
    static int callOnWifi(@Nullable String telecom) {
        java.util.List<String> calls = callsNow(telecom);
        if (calls == null) {
            return -1;
        }
        int active = -1;
        int disconnecting = -1;
        for (String call : calls) {
            java.util.regex.Matcher props = CALL_PROPS.matcher(call);
            boolean isActive = call.contains(", state=ACTIVE,");
            if (!props.find() || !(isActive || call.contains(", state=DISCONNECTING,"))) {
                continue;
            }
            java.util.List<String> marks = java.util.Arrays.asList(props.group(1).trim().split("\\s+"));
            if (marks.contains("xtrnl")) {
                continue;
            }
            int wifi = marks.contains("wifi") ? 1 : 0;
            if (isActive) {
                active = Math.max(active, wifi);
            } else {
                disconnecting = Math.max(disconnecting, wifi);
            }
        }
        return active >= 0 ? active : disconnecting;
    }

    /** The calls there are now in `dumpsys telecom` (CallsManager's
     *  "mCalls:"), a line each, "[Call id=...", none for no call; null where
     *  it has no such list, or the dump could not be had. The rest of the
     *  dump is history and other lists of the same calls. */
    private static @Nullable java.util.List<String> callsNow(@Nullable String telecom) {
        if (telecom == null) {
            return null;
        }
        String[] lines = telecom.split("\n");
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].trim().equals("mCalls:")) {
                continue;
            }
            int depth = indent(lines[i]);
            java.util.List<String> calls = new java.util.ArrayList<>();
            for (int j = i + 1; j < lines.length && indent(lines[j]) > depth; j++) {
                String call = lines[j].trim();
                if (call.startsWith("[Call id=")) {
                    calls.add(call);
                }
            }
            return calls;
        }
        return null;
    }

    /**
     * Whether an app's own call is in front, from `dumpsys telecom`'s list of
     * the calls there are now (CallsManager's "mCalls:"): a call marked
     * self-managed, "prop=[ self_mng]" - Telecom's short mark for
     * PROPERTY_SELF_MANAGED (Connection.propertiesToStringShort) - in a state
     * that can hold the phone's audio. This is what "communication" mode in the
     * middle of a phone call needs to know: whether it is an app's call.
     *
     * NOT IN ANY STATE. While a call is active or dialing, Telecom's audio
     * focus is that call's; held calls come next, ringing ones after them
     * (CallAudioModeStateMachine.calculateProperStateFromArgs; Telecom's
     * android15- and android17-release, read 2026-12-01). So while a phone
     * call is active or dialing, an app's call that only rings, waits on hold
     * or is ending - RINGING, SIMULATED_RINGING, ON_HOLD, DISCONNECTING,
     * DISCONNECTED, ABORTED - is not the one the mode is for; any other state,
     * or none printed, counts (the safe side: the call capture). Until 1.13.4
     * a call in any state counted, as isInSelfManagedCall counts them: a
     * WhatsApp call ringing over a Samsung Wi-Fi call put on the mixer took
     * the recording back to the silent call capture at the next look.
     *
     * THE LIST, NOT isInSelfManagedCall ALONE (issue #159). Telecom also
     * counts there a self-managed call still being set up, and one it never
     * lists never leaves that count: only addCall and removeCall take a call
     * out (CallsManager, android15- and android17-release, read 2026-12-01),
     * and neither runs for an incoming call that fails to connect
     * (onFailedIncomingCall) or that Telecom refuses before listing it
     * (notifyCreateConnectionFailed: not permitted beside another call, too
     * many ringing, an emergency call up). On the Android 17 AVD (2026-12-01) a stand-in
     * app's incoming call whose connection came after Telecom's 5 s left it
     * answering yes, with nothing listed, at idle a minute later and after
     * that app's next call ended - until a restart. A call being set up is
     * read as none until it is listed: a second later at most, at the
     * capture's next look (as on Android 14 since 1.13.3).
     *
     * The dumps measured: the Android 14 AVD's (2026-11-30), the Android 17
     * AVD's and a Galaxy S23's on One UI 9 (2026-12-01), where Samsung adds
     * "caps=[...], props=[...]" after the bracket with the short marks. Null
     * where it cannot be told: no dump, no list, or a call listed with no
     * marks at all - a build that printed none would read as no app's call,
     * the side that records an app's call with the phone's.
     */
    static @Nullable Boolean appCallInFront(@Nullable String telecom) {
        java.util.List<String> calls = callsNow(telecom);
        if (calls == null) {
            return null;
        }
        boolean app = false;
        for (String call : calls) {
            java.util.regex.Matcher props = CALL_PROPS.matcher(call);
            if (!props.find()) {
                return null;
            }
            if (!java.util.Arrays.asList(props.group(1).trim().split("\\s+")).contains("self_mng")) {
                continue;
            }
            java.util.regex.Matcher state = CALL_STATE.matcher(call);
            app |= !state.find() || !NOT_IN_FRONT.contains(state.group(1));
        }
        return app;
    }

    /**
     * Whether a hang-up asked of Telecom now could end a call of the user's
     * own, by `dumpsys telecom`'s list of the calls there are now: a call
     * being placed, or an app's call in front (appCallInFront). Asked before
     * the hang-up of a message an ended framework left
     * (Answering.hangUpCut): TelecomManager.endCall names no call and ends
     * the one in front: one connecting ahead of one that is up, and one
     * dialing with the other held (CallAudioManager.updateForegroundCall,
     * TelecomServiceImpl.endCallInternal; android12- and android16-release,
     * read 2026-12-10). To the call states the two are both off-hook.
     *
     * The message's own call is never in these states: Telecom adopts it as
     * an unknown call, ACTIVE on the Android 12 AVD and NEW on the 16
     * (onSuccessfulUnknownCall in five runs' logs, 2026-12-09). One the user
     * places is CONNECTING from its first moment in the list, before the
     * phone process is told to dial - 0.7 s of it on the 12 AVD, 5.8 s on
     * the 16 (2026-12-10) - which the precise call state (CallVault's way, AnswerWait.kt) does not show.
     *
     * An app's call in front is not the message's either: Android 12 refuses
     * to end one, 16 ends it for the shell (endCallInternal,
     * isPrivilegedUid).
     *
     * A call answered at the far end before the first look reads ACTIVE, as
     * the message's does: not told apart. Null where it cannot be told, and
     * then no hang-up is asked.
     */
    static @Nullable Boolean usersCall(@Nullable String telecom) {
        java.util.List<String> calls = callsNow(telecom);
        if (calls == null) {
            return null;
        }
        boolean unread = false;
        for (String call : calls) {
            java.util.regex.Matcher state = CALL_STATE.matcher(call);
            if (!state.find()) {
                unread = true;
            } else if (BEING_PLACED.contains(state.group(1))) {
                return true;
            }
        }
        Boolean app = appCallInFront(telecom);
        if (Boolean.TRUE.equals(app)) {
            return true;
        }
        return unread ? null : app;
    }

    /** A call's state in Telecom's list, its first ", state=": "[Call id=TC@3,
     *  state=DIALING, ..." on Android 14 and a Galaxy S23, "[Call id=TC@2,
     *  tId=1538, state=RINGING, ..." on the Android 17 AVD (2026-12-01). */
    private static final java.util.regex.Pattern CALL_STATE =
            java.util.regex.Pattern.compile(", state=([A-Z_]+)");

    /** The states of a call that do not hold the phone's audio while another
     *  is active or dialing (appCallInFront); Telecom's names (CallState). */
    private static final java.util.Set<String> NOT_IN_FRONT = java.util.Set.of(
            "RINGING", "SIMULATED_RINGING", "ON_HOLD", "DISCONNECTING", "DISCONNECTED", "ABORTED");

    /** The states of a call being placed, until it is answered: Telecom's
     *  names (CallState; android12- to android16-release). */
    private static final java.util.Set<String> BEING_PLACED = java.util.Set.of(
            "CONNECTING", "SELECT_PHONE_ACCOUNT", "DIALING", "PULLING");

    /**
     * What Telecom answered to "is the communication mode an app's call?"
     * (Platform.appCallOfItsOwn): [up] true, false, or null where it cannot
     * be told - each caller takes null for its own safe side - and [said],
     * for the log and the call's report, empty where Telecom simply said no.
     */
    static final class AppCallAnswer {
        final @Nullable Boolean up;
        final String said;
        /** Telecom said yes for an app (isInSelfManagedCall), whatever its
         *  list then showed. */
        final boolean saidYes;

        AppCallAnswer(@Nullable Boolean up, String said) {
            this(up, said, false);
        }

        AppCallAnswer(@Nullable Boolean up, String said, boolean saidYes) {
            this.up = up;
            this.said = said;
            this.saidYes = saidYes;
        }

        /** The same, saying [why] Telecom's list was read and not the call
         *  tracker's picture (Platform.hiddenFromTrackers): "...; its list
         *  shows none in front (com.whatsapp keeps its calls from call
         *  trackers)". As it is for no reason, or where nothing was said. */
        AppCallAnswer because(@Nullable String why) {
            if (why == null || said.isEmpty()) {
                return this;
            }
            return new AppCallAnswer(up, said + " (" + why + ")", saidYes);
        }
    }

    /**
     * Whether a read of Telecom's list under way, begun at [startedAtMs], may
     * be joined by a caller whose mode changed at [notBeforeMs]: only if it
     * began then or after. One begun before is a list of before the change -
     * an app's call the user is answering still RINGING in it, read as none
     * in front, would outweigh Telecom's live yes: the greeting cut and
     * played again in the user's app call (review round 2 of 1.13.4). Not
     * joined, a read is asked for anew, queued after it. Reads are stamped
     * as they are asked for, never later than they begin.
     */
    static boolean listReadJoinable(long startedAtMs, long notBeforeMs) {
        return startedAtMs >= notBeforeMs;
    }

    /**
     * Whether a finished read of Telecom's list, begun at [startedAtMs] and
     * done at [finishedAtMs], answers in place of one not finished in time
     * at [nowMs]: begun at or after [notBeforeMs], the caller's mode change
     * (listReadJoinable), and done within [freshMs] - older, it may be a
     * call before this one's (review round 2 of 1.13.3).
     */
    static boolean listAnswerUsable(long startedAtMs, long finishedAtMs, long notBeforeMs, long nowMs,
                                    long freshMs) {
        return startedAtMs >= notBeforeMs && nowMs - finishedAtMs <= freshMs;
    }

    /**
     * The answering machine's reading of [answer] (AnswerEffects.phoneCallOnMixer),
     * whose safe side differs from the capture's: an app's call, true or
     * false - or null for Telecom's yes that its list has not borne out yet,
     * taken as an app's call for now and looked at again once the list has
     * landed (AnswerMachine.LIST_LOOK_MS).
     *
     * As 1.13.3 read it where the list cannot tell: Telecom's yes was an app's
     * call (Android 15 and later, where it answers), its refusal the phone
     * call's (Android 14) - no call is answered while another app's is up
     * (otherAppCallUp), so "communication" mid-greeting is the phone call's
     * but for one the user took since, which Telecom's yes says. Waiting for
     * the list on the looper the call watch shares, at most
     * Platform.MAIN_LIST_WAIT_MS, missed often on a Galaxy S23 (57 to 253 ms
     * to read it, 2026-12-01), and read as the phone call's an app's call
     * the user took over the greeting: the greeting cut, played again on the
     * call-screening route in their app's call, the microphone muted again
     * (review round 1 of 1.13.4).
     */
    static @Nullable Boolean machineSeesAppCall(AppCallAnswer answer) {
        if (answer.up != null) {
            return answer.up;
        }
        return answer.saidYes ? null : Boolean.FALSE;
    }

    /**
     * The answer from Telecom's two: [saidYes], the packages isInSelfManagedCall
     * said yes for, or [refused] if it would not say (Android 14 lets only the
     * system ask); and [listed], appCallInFront on its list. A no from
     * isInSelfManagedCall is the answer, and the list is not read: it counts
     * every self-managed call, so no means none. Its yes, or a refusal, is
     * only what the list then shows (appCallInFront: a yes can be a call that
     * failed long ago, issue #159).
     */
    static AppCallAnswer appCallUp(java.util.List<String> saidYes, boolean refused, @Nullable Boolean listed) {
        return appCallUp(saidYes, refused, listed, false);
    }

    /** As above, [listed] from the app's call tracker if [tracked]
     *  (AppCallPicture, 1.13.5) - said so - not from Telecom's list. */
    static AppCallAnswer appCallUp(java.util.List<String> saidYes, boolean refused, @Nullable Boolean listed,
            boolean tracked) {
        if (!refused && saidYes.isEmpty()) {
            return new AppCallAnswer(Boolean.FALSE, "");
        }
        // A yes, then a refusal for a later account: the yes still named.
        String asked = saidYes.isEmpty() ? "Telecom would not say whether an app is in a call"
                : "Telecom said " + String.join(", ", saidYes)
                        + (saidYes.size() == 1 ? " is in a call of its own" : " are in calls of their own")
                        + (refused ? ", and would not say for the rest" : "");
        // Each said whole: the emulator checks wait for these (LogLinesTest).
        String shows = listed == null ? "its list of calls could not be read"
                : tracked ? (listed ? "the call tracker shows an app's call in front"
                        : "the call tracker shows none in front")
                : listed ? "its list shows an app's call in front" : "its list shows none in front";
        return new AppCallAnswer(listed, asked + "; " + shows, !saidYes.isEmpty());
    }

    /** The spaces [line] starts with. */
    private static int indent(String line) {
        int n = 0;
        while (n < line.length() && line.charAt(n) == ' ') {
            n++;
        }
        return n;
    }

    /**
     * How much of [channel]'s power in interleaved 16-bit [pcm] (the first
     * [frames] frames of [channels] each) is at [hz] - Goertzel against the
     * total, 0 to about 1. The check tone shows as most of it; speech and
     * silence as a sliver.
     */
    static double toneShare(short[] pcm, int channels, int channel, int frames, double hz, int rate) {
        double k = 2 * Math.cos(2 * Math.PI * hz / rate);
        double s1 = 0;
        double s2 = 0;
        double total = 0;
        for (int i = 0; i < frames; i++) {
            double v = pcm[i * channels + channel];
            double s0 = v + k * s1 - s2;
            s2 = s1;
            s1 = s0;
            total += v * v;
        }
        if (total <= 0 || frames == 0) {
            return 0;
        }
        double tone = (s1 * s1 + s2 * s2 - k * s1 * s2) * 2 / frames;
        return tone / total;
    }

    /**
     * A message's recording file, named so that any collector - the hang-up's
     * or a reconcile days later - knows it is one, and where the message
     * starts: "_msg" and the start in ms from the capture's first sample (0
     * when no start is known: all of it is kept), or "_msgnone" when
     * [nothingLeft] - the caller hung up during the greeting without a word -
     * or "_msgfail" when the greeting could not be played at all, just before
     * the direction tag that the app reads by "_in." and "_out.". Ahead of
     * it, "_byuser" where [byUser]: the user's own Hang up ended it, which
     * the app reads to post no Missed call (1.16) - from the file and not
     * from a flag in its memory, which a process ending or a reply late or
     * sent for a call already over got wrong (1.16's review round 2).
     * jemrec_rec_1792661198533_in.dat -> jemrec_rec_1792661198533_msg8120_in.dat
     */
    static String messageRecfile(String name, long messageStart, long captureStart, boolean nothingLeft,
                                 boolean greetingFailed, boolean byUser) {
        return withTag(name, (byUser ? "_byuser" : "") + (greetingFailed ? "_msgfail"
                : nothingLeft ? "_msgnone"
                : "_msg" + offset(messageStart, captureStart)));
    }

    /**
     * Which [blockFrames]-long blocks of 16-bit little-endian mono [pcm] are
     * at or above [rms]: the answering machine's own sound, as it is played.
     * A last, partial block counts as a block.
     */
    static boolean[] loudBlocks(byte[] pcm, int blockFrames, double rms) {
        int frames = pcm.length / 2;
        boolean[] loud = new boolean[(frames + blockFrames - 1) / blockFrames];
        for (int b = 0; b < loud.length; b++) {
            int from = b * blockFrames;
            int to = Math.min(frames, from + blockFrames);
            double sum = 0;
            for (int i = from; i < to; i++) {
                double s = (short) ((pcm[2 * i] & 0xff) | (pcm[2 * i + 1] << 8));
                sum += s * s;
            }
            loud[b] = Math.sqrt(sum / (to - from)) >= rms;
        }
        return loud;
    }

    /** Whether any block within [margin] of [block] is loud. Past the end of
     *  what was written, nothing is. */
    static boolean loudAround(boolean[] loud, long block, int margin) {
        long from = Math.max(0, block - margin);
        long to = Math.min(loud.length - 1L, block + margin);
        for (long b = from; b <= to; b++) {
            if (loud[(int) b]) {
                return true;
            }
        }
        return false;
    }

    /**
     * A call the user took over from the answering machine, named with where
     * it starts: "_from" and the start in ms from the capture's first sample,
     * before the direction tag. The app trims to it, as for a message, and
     * keeps the call as an ordinary recording, not a message.
     * jemrec_rec_1792661198533_in.dat -> jemrec_rec_1792661198533_from8120_in.dat
     */
    static String takenRecfile(String name, long start, long captureStart) {
        return withTag(name, "_from" + offset(start, captureStart));
    }

    /**
     * A recording whose encoder ended [missedMs] before it was stopped - the
     * call went on unrecorded (RecordingSession.Ending) - named so: "_early"
     * and the ms just after its start, where a phone call's and a
     * messenger's names both have it, ahead of any message's or takeover's
     * tag and of a messenger's package, whose own underscores the app's
     * reading never looks into (DaemonFile).
     * jemrec_rec_1792661198533_in.dat -> jemrec_rec_1792661198533_early41250_in.dat
     */
    static String earlyRecfile(String name, long missedMs) {
        return name.replaceFirst("^(jemrec_rec_\\d+)_", "$1_early" + Math.max(0, missedMs) + "_");
    }

    /**
     * The answering machine's test call, ended [lengthMs] after its start:
     * "_test" and the length, just after its start, where the app's
     * DaemonFile reads it. Its save notes the call in the app's ledger and
     * deletes the file, keeping nothing (1.16.1).
     * jemrec_rec_1792661198533_in.dat -> jemrec_rec_1792661198533_test41250_in.dat
     */
    static String testRecfile(String name, long lengthMs) {
        return name.replaceFirst("^(jemrec_rec_\\d+)_", "$1_test" + Math.max(0, lengthMs) + "_");
    }

    /** Where [at] falls in a capture that began at [captureStart], in ms: 0
     *  when either is unknown, or [at] came first. */
    private static long offset(long at, long captureStart) {
        return Math.max(0, at > 0 && captureStart > 0 ? at - captureStart : 0);
    }

    /** The last line of a whole LIST reply: how many names it sent. No
     *  recording's name can be it (Paths.REC_PREFIX). The app reads a reply
     *  without it, from a recorder whose pong says list-end, as one it could
     *  not get, and one with it as whole (DaemonClient.listingFrom). */
    static String listEnd(int count) {
        return "end " + count;
    }

    /** What a LIST line for the file being written starts with: the app
     *  never fetches it, and counts its call as recorded, not saved yet. */
    static final String LIST_OPEN = "open ";

    /**
     * A whole LIST reply's lines, from the recorder's [files] - their names,
     * any order - and the one being written now, [active] (null for none):
     * each finished file by its name, the one being written as "open
     * <name>", and last "end N", N the lines before it. Until 1.16.1 the
     * open file was left out: a call being recorded, or ended and not yet
     * closed - about 2 s after the call on the Android 12 and 17 emulators,
     * 2026-12-07 - read as no recording in the app's Calls tab, "Not
     * recorded" in red, and in its missed-call check. An app before 1.16.1
     * meets this recorder only after a downgrade, until its next revive
     * replaces it (a build that differs): the line is a name to it, its
     * fetch refused (Paths), its call read as pending all the same. Pure.
     */
    static java.util.List<String> listReply(java.util.Collection<String> files, @Nullable String active) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        boolean open = false;
        for (String name : files) {
            if (name.equals(active)) {
                open = true;
            } else {
                lines.add(name);
            }
        }
        if (open) {
            lines.add(LIST_OPEN + active);
        }
        lines.add(listEnd(lines.size()));
        return lines;
    }

    /** [tag] in a recording's name, just before its direction. */
    private static String withTag(String name, String tag) {
        return name.replaceFirst("(_in|_out)\\.dat$", tag + "$1.dat");
    }

    /**
     * The test call's check tone: [hz] at [peak], [frames] long, with 10 ms of
     * fade at each end - a tone that starts at full amplitude clicks. PCM16
     * little-endian mono, as the chime. Here rather than in GreetingPlayer so
     * a test can play it to toneShare, which listens for it on the call.
     */
    static byte[] tone(int rate, int hz, int frames, double peak) {
        int fadeFrames = rate / 100;
        byte[] pcm = new byte[frames * 2];
        for (int i = 0; i < frames; i++) {
            double fade = Math.min(1.0, Math.min(i, frames - 1 - i) / (double) fadeFrames);
            short s = (short) (Math.sin(2 * Math.PI * hz * i / rate) * peak * fade);
            pcm[2 * i] = (byte) s;
            pcm[2 * i + 1] = (byte) (s >> 8);
        }
        return pcm;
    }

    /**
     * The sound that ends the greeting: a ding-dong - E5 then C5, a falling
     * third, each note with a soft second partial and its own decay - chosen
     * by the user over a plain 1000 Hz beep, which was "acute and unpleasant"
     * (2026-10-22). [peak] is its loudest sample. PCM16 little-endian mono,
     * 0.85 s; both notes sit well inside what a phone line carries.
     */
    static byte[] chime(int rate, double peak) {
        double[] mix = new double[(int) (0.85 * rate)];
        addNote(mix, rate, 0.0, 0.45, 659.25, 0.18);
        addNote(mix, rate, 0.22, 0.60, 523.25, 0.22);
        double max = 0;
        for (double v : mix) {
            max = Math.max(max, Math.abs(v));
        }
        byte[] pcm = new byte[mix.length * 2];
        for (int i = 0; i < mix.length; i++) {
            short s = (short) Math.round(mix[i] / max * peak);
            pcm[2 * i] = (byte) s;
            pcm[2 * i + 1] = (byte) (s >> 8);
        }
        return pcm;
    }

    /** One bell-like note into [mix]: a 5 ms attack, an exponential decay of
     *  [tau] s, a 20 ms fade at its end so it never clicks. */
    private static void addNote(double[] mix, int rate, double start, double length, double hz, double tau) {
        int from = (int) (start * rate);
        int frames = (int) (length * rate);
        for (int i = 0; i < frames && from + i < mix.length; i++) {
            double t = (double) i / rate;
            double envelope = Math.min(1.0, t / 0.005) * Math.exp(-t / tau) * Math.min(1.0, (length - t) / 0.02);
            mix[from + i] += envelope * (Math.sin(2 * Math.PI * hz * t) + 0.25 * Math.sin(2 * Math.PI * 2 * hz * t));
        }
    }

    /** AudioManager's modes, as numbers, for the decisions below. */
    static final int MODE_IN_CALL = 2;
    static final int MODE_IN_COMMUNICATION = 3;

    /**
     * Whether a messenger call being recorded goes on, given the audio mode
     * and whether its app still plays and captures call audio. The mode
     * alone is not enough: a phone call ringing over the messenger call
     * takes it to the ringtone's (measured on an Honor, 2026-10-22, with
     * Telegram: the recording was cut in two at the ring). Only a phone call
     * actually up - MODE_IN_CALL - ends it while the app still talks: then
     * the phone call is the call.
     */
    static boolean messengerCallGoesOn(int mode, boolean appStillCalling) {
        return mode == MODE_IN_COMMUNICATION || (mode != MODE_IN_CALL && appStillCalling);
    }

    /** Android 14: from here the shell holds CAPTURE_VOICE_COMMUNICATION_OUTPUT,
     *  which copying a call's playback needs (Voip.Policy). */
    static final int SDK_VOICE_COPY = 34;

    /** The way a phone call's audio takes, by [mode] on [sdk]: in call its
     *  voice path, the mixer where a phone call plays through it
     *  (phoneCallInMixer), any other none - as its audio is up or not for
     *  the answering machine (AnswerEffects.callAudioUp). */
    static int phoneCallPath(int mode, int sdk) {
        if (mode == MODE_IN_CALL) {
            return PATH_VOICE;
        }
        return phoneCallInMixer(mode, sdk) ? PATH_MIXER : PATH_NONE;
    }

    /**
     * Whether a phone call plays through Android's mixer, as a messenger call
     * does, instead of the modem's voice path - and so is recorded as one
     * (Voip.Capture), because VOICE_CALL hears nothing of it. Told by the
     * audio mode while the phone call is up.
     *
     * Measured on a Galaxy S23 (One UI, Android 16, 2026-10-24), over Wi-Fi
     * Calling: MODE_IN_COMMUNICATION from the dialling, the far side played
     * by voice-communication players of the call stack (uid 1000); VOICE_CALL
     * at 48k stereo, 16k and 8k mono, VOICE_DOWNLINK and VOICE_UPLINK all
     * delivered zeros at the full rate, a whole call long; the messenger
     * capture had the far side from the copy and her side from the
     * microphone, with the call's own microphone never silenced and both
     * people hearing each other. Every phone call measured before - the
     * Honor's and the emulators' - is MODE_IN_CALL, and goes through the
     * modem as always.
     */
    static boolean phoneCallInMixer(int mode, int sdk) {
        return mode == MODE_IN_COMMUNICATION && sdk >= SDK_VOICE_COPY;
    }

    /**
     * Whether a phone call goes on through the mixer (Voip.Capture) or the
     * call capture (VOICE_CALL), asked when its audio mode changed during the
     * call, and again each second while a change put it on the mixer.
     * [onMixer]: what it is on now; [startedOnMixer]: the mode said so as the
     * call went off-hook.
     *
     * The mode is read once as the call goes off-hook (PhoneCapture), and
     * that was all until 0.24. A call whose mode turns "communication" only
     * after that - a Wi-Fi call put through after the off-hook, or a call
     * handed over from mobile to Wi-Fi - stayed on the call capture, which
     * there hears nothing (the S23) or only the microphone: Samsung's Exynos
     * audio code makes a VOICE_CALL capture outside MODE_IN_CALL an ordinary
     * microphone capture (the open SLSI audio_hw.c, read 2026-10-27), and a
     * Galaxy M34's Wi-Fi call came out with its owner's voice alone (issue
     * #37). The way back, MODE_IN_CALL, is a call handed to the modem, which
     * the call capture records on every phone measured.
     *
     * ONLY ON TOP OF WHAT 0.23 DID. A call that began on the mixer is left
     * there whatever else plays, as 0.23 left it, and leaves it only for the
     * modem's voice path. A call that began on the call capture goes to the
     * mixer only while no app's own call is in front [appCall] - in the middle of
     * a call, "communication" can also be another app's call brought to the
     * front over a phone call on hold, as Telecom gives Google Meet's that
     * mode, and the mixer would record it - and only while Telecom holds a
     * phone call [phoneCallInTelecom] (not one ending into an app's call,
     * CallStates.audioModeChanged). Null: Telecom could not be asked, and
     * the mode is taken at its word. Kept off the mixer by these, the call is
     * recorded as 0.23 recorded it. Any other mode - normal at the end,
     * ringtone, call screening - changes nothing.
     *
     * WHERE IT CANNOT BE TOLD [appCall null] whether an app's call is in
     * front, the call stays where it is (1.13.4): off the mixer as 0.23 kept
     * it, or on the mixer a change put it on, looked at again a second later
     * (CallPath.recheck). Until then a look that could not tell took a call
     * on the mixer back to the call capture, where nothing looks again until
     * the mode changes: with a stale yes from Telecom every look reads its
     * list (issue #159), and one read that failed or ran past its 2 s left a
     * Samsung Wi-Fi call silent for the rest of it (review round 1 of 1.13.4).
     */
    static boolean mixerAfterModeChange(boolean onMixer, boolean startedOnMixer, int mode, int sdk,
                                        @Nullable Boolean phoneCallInTelecom, @Nullable Boolean appCall) {
        if (mode == MODE_IN_CALL) {
            return false;
        }
        if (!phoneCallInMixer(mode, sdk)) {
            return onMixer;
        }
        if (startedOnMixer) {
            return true;
        }
        // No phone call left in Telecom: off the mixer whatever else is told,
        // as 1.13.3 took it (review round 2 of 1.13.4).
        if (Boolean.FALSE.equals(phoneCallInTelecom)) {
            return false;
        }
        if (appCall == null) {
            return onMixer;
        }
        return !appCall;
    }

    /**
     * Whether a call kept off the mixer by [appCall] null - it could not be
     * told whether an app's call is in front - is looked at again, as a mixer
     * wanted and not had is (CallPath.recheck, MIXER_TRIES a second apart):
     * mode [mode] on Android [sdk] says the call plays through the mixer,
     * and it did not begin there. Otherwise one read of Telecom's list that
     * failed as the mode turned "communication" left a Samsung Wi-Fi call on
     * the silent call capture for the rest of it, nothing looking again till
     * the mode changed - on Android 14, where every look reads the list,
     * since 1.13.3 (review round 2 of 1.13.4; AudioService looks again at a
     * mode owner it cannot judge yet, MSG_CHECK_MODE_FOR_UID).
     */
    static boolean lookAgainUntold(@Nullable Boolean appCall, @Nullable Boolean phoneCallInTelecom, boolean onMixer,
                                   boolean startedOnMixer, int mode, int sdk) {
        return appCall == null && !Boolean.FALSE.equals(phoneCallInTelecom) && !onMixer && !startedOnMixer
                && phoneCallInMixer(mode, sdk);
    }

    /**
     * Whether anyone is in a call, from what plays and captures: the owners'
     * uids of the voice-call players [voicePlayerUids], and of every capture
     * with its source - -1 where Android does not say whose it is. A call is
     * one app playing voice-call audio and capturing at once.
     *
     * ANDROID 12 DOES NOT SAY. The shell lacks MODIFY_AUDIO_ROUTING there
     * (granted from 13), and Android hands it every player as uid -1 and no
     * capture's owner at all (the Android 12 AVD, 2026-10-27). Asked for one
     * app doing both, the answering machine found none, and went by the audio
     * mode alone - which the ringtone of a phone call ringing over a messenger
     * call takes: on that AVD it answered such a call whenever the ringtone
     * got the mode first (answer_during_voip, four runs of five). So where
     * an owner is hidden, a voice-call player and a call
     * app's kind of capture - voice communication or the microphone, not a
     * hotword's - count as a call together: left ringing is the safe side.
     */
    static boolean someoneInCall(int[] voicePlayerUids, int[] captureUids, int[] captureSources) {
        if (voicePlayerUids.length == 0) {
            return false;
        }
        boolean hidden = false;
        for (int uid : voicePlayerUids) {
            hidden |= uid < 0;
        }
        for (int i = 0; i < captureUids.length; i++) {
            int uid = captureUids[i];
            boolean callCapture = captureSources[i] == SOURCE_VOICE_COMMUNICATION || captureSources[i] == SOURCE_MIC;
            if ((hidden || uid < 0) && callCapture) {
                return true;
            }
            for (int player : voicePlayerUids) {
                if (uid >= 0 && uid == player) {
                    return true;
                }
            }
        }
        return false;
    }

    /** MediaRecorder.AudioSource's. */
    static final int SOURCE_MIC = 1;
    static final int SOURCE_VOICE_COMMUNICATION = 7;

    /**
     * What follows the start in a rec-file name: "_in" or "_out" for a phone
     * call; for an app's call "_voip-" and the app, after "_in" or "_out" where
     * Telecom said which way it went - Google Meet's, whose ring the call watch
     * hears: jemrec_rec_1793017768333_in_voip-com.google.android.apps.tachyon.dat.
     * The app reads the app back from after "_voip-", and the way from before
     * it (VoipApps); a messenger outside Telecom leaves the way to its
     * notification, as before.
     */
    static String recfileTag(boolean incoming, @Nullable String app, @Nullable Boolean appIncoming,
                             boolean joined) {
        if (app == null) {
            // A call joined mid-call: "_joined" ahead of the direction, which
            // is then only the recorder's guess (no ring seen) - the app
            // takes the call up at the recording's start, either way.
            return (joined ? "_joined" : "") + (incoming ? "_in" : "_out");
        }
        return (appIncoming == null ? "" : appIncoming ? "_in" : "_out") + "_voip-" + app;
    }

    /** What kind of call a report is about, the way recfileTag tells it:
     *  "a phone call, incoming", "a call in com.whatsapp". [answered]: by
     *  this process's answering machine. */
    static String callInWords(boolean incoming, @Nullable String app, @Nullable Boolean appIncoming,
                              boolean answered) {
        if (app == null) {
            return "a phone call, " + (incoming ? "incoming" : "outgoing")
                    + (answered ? ", answered by the answering machine" : "");
        }
        return "a call in " + app + (appIncoming == null ? "" : appIncoming ? ", incoming" : ", outgoing");
    }

    /** Root mean square of one [channel] of the first [frames] frames of
     *  interleaved [pcm]. */
    static double channelRms(short[] pcm, int channels, int channel, int frames) {
        if (frames <= 0) {
            return 0;
        }
        double sum = 0;
        for (int i = 0; i < frames; i++) {
            double v = pcm[i * channels + channel];
            sum += v * v;
        }
        return Math.sqrt(sum / frames);
    }

    /**
     * The two sides of a call as stereo PCM (Voip.Capture): [mine], the
     * microphone, on the left, and [theirs], the stereo copy of the call made
     * mono, on the right - for every call, so the sides never swap with its
     * kind: where the call capture has them on a phone that splits the sides
     * (the Honor: its left all zeros while muted, 2026-10-22), and where the
     * answering machine reads its own side (Answering.onChunk). Up to 0.24 a
     * messenger call had them the other way round. In the
     * platform's byte order, as AudioRecord writes it; a ByteBuffer starts out
     * big-endian, which would be noise.
     */
    static void stereo(short[] mine, short[] theirs, int frames, java.nio.ByteBuffer out) {
        out.order(Pcm.ORDER);
        for (int i = 0; i < frames; i++) {
            out.putShort(mine[i]);
            out.putShort((short) ((theirs[2 * i] + theirs[2 * i + 1]) / 2));
        }
    }

    /**
     * Whether a USB port's current mode (UsbPortStatus.getCurrentMode) means
     * a cable is in. 0 is MODE_NONE, nothing attached; measured on the Honor,
     * 2026-10-24: 1 plugged into a computer, 8 into a wall charger, 0 with
     * neither. A negative mode is a port that could not be read, not a cable.
     */
    static boolean cableIn(int mode) {
        return mode > 0;
    }

    /**
     * One reading of every port: the highest mode, so any port with a cable
     * in is a cable in; one that could not be read (-1) counts for nothing,
     * and if none could, the reading is -1 - nothing is known, so nothing
     * has changed.
     */
    static int portsReading(int... modes) {
        int reading = -1;
        for (int mode : modes) {
            reading = Math.max(reading, mode);
        }
        return reading;
    }

    /**
     * What a reading of the cable means for the recorder: "unplugged",
     * "plugged in", or null for nothing new. The first reading ([before] null)
     * is how things are, not a change.
     */
    static @Nullable String cableChange(@Nullable Boolean before, boolean now) {
        if (before == null || before == now) {
            return null;
        }
        return now ? "plugged in" : "unplugged";
    }

    /**
     * Whether USB debugging is among the functions in a sys.usb.config value,
     * "hisuite,mtp,mass_storage,adb" on the Honor plugged into a computer:
     * "adb" as one of its comma-separated names. Honor's own "hdb" is not it.
     */
    static boolean usbAdb(@Nullable String config) {
        if (config == null) {
            return false;
        }
        for (String function : config.split(",")) {
            if (function.trim().equals("adb")) {
                return true;
            }
        }
        return false;
    }

    /**
     * The timestamp of the newest background stop worth telling the user
     * about, among the process-exit records in `dumpsys activity exit-info`
     * output: a system kill - reason 13 (OTHER KILLS BY SYSTEM, which is how
     * a vendor power manager's kill reads: the Honor's was
     * iAwareR[SmartClean]) or 14 (FREEZER) - that cost something. Null when
     * there is none.
     *
     * COST, BECAUSE REASON 13 IS ALSO ROUTINE. It is how Android and the
     * vendors reclaim an idle app too, and JemRec is idle between calls by
     * design. Measured on the Honor (2026-10-25): 2,015 of its 2,062 reason-13
     * records were of apps idle in the background (importance 400: "iAwareK",
     * "too many empty"), and none of the 136 apps last killed that way was
     * left stopped. Such a kill costs JemRec nothing - the recorder runs on as
     * shell and wakes the app for the next call - and warning of it would be a
     * false alarm after nearly every call. So a kill counts when JemRec was
     * WORKING (importance below {@link #IMPORTANCE_CACHED}: the Honor's harmful
     * kill was 125, a foreground service), or when the phone LEFT IT STOPPED,
     * which [stopped] answers: a stopped app loses its scheduled jobs and the
     * boot broadcast, so nothing would bring a recorder back once it goes. On
     * the Honor only iAwareR kills left apps stopped: the four such apps not
     * running again were all stopped=true. [stopped] is asked only when the
     * newest record is an idle kill, and lends to that record alone: the
     * user's own Force stop leaves the app stopped too, and must not make an
     * older idle kill look like one.
     *
     * The user's own Force stop (10), a crash (4), an app update (16) and the
     * rest are passed over, not stopped at: a kill followed within the
     * daemon's minute by a swipe-away is still a kill to tell about, as the
     * app's own check (BackgroundKill.systemKill) sees it.
     *
     * Records come newest first (measured on the Honor: #0 an update at
     * 14:58, #2 the kill at 13:52), so the first match is the newest. The
     * timestamp string is the daemon's handle for "have I already reported
     * this one": it changes only when a newer stop lands.
     *
     * Tolerant of Reads.joined joining lines with " | ": the work is regex within
     * each record's text, and the record markers and key=value pairs survive
     * the join.
     */
    static @Nullable String backgroundKillStamp(@Nullable String dumpsys, java.util.function.BooleanSupplier stopped) {
        if (dumpsys == null) {
            return null;
        }
        boolean newest = true;
        int start = dumpsys.indexOf(EXIT_RECORD);
        while (start >= 0) {
            int next = dumpsys.indexOf(EXIT_RECORD, start + 1);
            String record = next < 0 ? dumpsys.substring(start) : dumpsys.substring(start, next);
            java.util.regex.Matcher reason = EXIT_REASON.matcher(record);
            if (reason.find()) {
                int code = Integer.parseInt(reason.group(1));
                if (code == 13 || code == 14) {
                    // Every Android since 11 prints it; one that did not
                    // would leave the kill counted, as before this rule.
                    java.util.regex.Matcher importance = EXIT_IMPORTANCE.matcher(record);
                    boolean working = !importance.find() || Integer.parseInt(importance.group(1)) < IMPORTANCE_CACHED;
                    if (working || (newest && stopped.getAsBoolean())) {
                        java.util.regex.Matcher stamp = EXIT_STAMP.matcher(record);
                        return stamp.find() ? stamp.group(1) : null;
                    }
                }
            }
            newest = false;
            start = next;
        }
        return null;
    }

    /**
     * Whether `dumpsys package <app>` says the app is stopped for user 0 -
     * the state a Force stop leaves, and the Honor's iAwareR kills too (see
     * backgroundKillStamp). Read from the "User 0:" line, where the Honor
     * also prints an iAwareStopped= of its own, which is not this. False when
     * the dump could not be read.
     */
    static boolean packageStopped(@Nullable String dumpsys) {
        if (dumpsys == null) {
            return false;
        }
        java.util.regex.Matcher m = USER0_STOPPED.matcher(dumpsys);
        return m.find() && m.group(1).equals("true");
    }

    /**
     * Whether [stamp] (backgroundKillStamp) is a stop not yet told, noting it
     * in [told] if so. Every stamp told is kept, not only the last: the newest
     * stop that counts can go BACK to an older one. An idle kill counts only
     * while the app is stopped, the wake that tells of it starts the app and
     * clears the flag, and the next look then finds the stop before it -
     * which, compared with the last stamp alone, read as new and woke the app
     * a second time. A handful of stamps a year; nothing to bound.
     */
    static boolean newStop(java.util.Set<String> told, @Nullable String stamp) {
        return stamp != null && told.add(stamp);
    }

    /** ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED: an exit at or
     *  above it found the process idle in the background. */
    static final int IMPORTANCE_CACHED = 400;

    private static final String EXIT_RECORD = "ApplicationExitInfo #";
    /** "reason=", not the "reason=" inside "subreason=": printed after it on
     *  the Honor, but nothing promises that order everywhere. */
    private static final java.util.regex.Pattern EXIT_REASON =
            java.util.regex.Pattern.compile("(?<![A-Za-z])reason=(\\d+)");
    private static final java.util.regex.Pattern EXIT_IMPORTANCE =
            java.util.regex.Pattern.compile("(?<![A-Za-z])importance=(\\d+)");
    private static final java.util.regex.Pattern EXIT_STAMP =
            java.util.regex.Pattern.compile("timestamp=(\\d{4}-\\d{2}-\\d{2} [\\d:.]+)");
    /** Within the line: Reads.joined joins lines with " | ". */
    private static final java.util.regex.Pattern USER0_STOPPED =
            java.util.regex.Pattern.compile("User 0:[^|\\n]*?(?<![A-Za-z])stopped=(true|false)");

    /** Android's Settings.Global.ADB_ALLOWED_CONNECTION_TIME: how long a
     *  debugging pairing lasts, in milliseconds; 0 for never forgotten. */
    static final String PAIRING_TIMEOUT = "adb_allowed_connection_time";

    /** A value the setting can be put back to: a number, or "null" for
     *  never set, as `settings get` prints that. */
    private static boolean timeoutValue(@Nullable String value) {
        return value != null && (value.equals("null") || value.matches("-?\\d+"));
    }

    /**
     * What to record before the pairing timeout is turned off
     * (PairingTimeout.keep): the setting as `settings get` printed it, or
     * null to record nothing - where it could not be read, and where it is
     * off already. Off already is either this process's own earlier write,
     * whose record holds what came before it, or the user's own choice,
     * which is theirs: nothing of JemRec's to put back.
     */
    static @Nullable String pairingTimeoutToRecord(@Nullable String current) {
        if (!timeoutValue(current) || "0".equals(current)) {
            return null;
        }
        return current;
    }

    /**
     * What putting the pairing timeout back writes (PairingTimeout.giveBack):
     * the value recorded before it was turned off - "null" to delete the
     * setting, never set before - or null to write nothing. Nothing without
     * a record, as nothing was turned off; nothing for a record that is not
     * a value; and nothing once the setting no longer reads off, as someone
     * changed it since and theirs stands.
     */
    static @Nullable String pairingTimeoutToGiveBack(@Nullable String recorded, @Nullable String current) {
        if (!timeoutValue(recorded) || "0".equals(recorded) || !"0".equals(current)) {
            return null;
        }
        return recorded;
    }

    /**
     * Whether the shield writes USB debugging back on (Shield.checkShield):
     * where adb_enabled read as anything but "1" - and not where it could
     * not be read (null): unknown is skipped, the next look 10 s on. Nor
     * while debugging is going off by the user's choice
     * (Wire.COMMAND_DEBUGGING_OFF): putting it back would undo that.
     */
    static boolean usbDebuggingToPutBack(@Nullable String usb, boolean switchingOff) {
        return usb != null && !"1".equals(usb) && !switchingOff;
    }

    /**
     * Whether exact call tracking's permission is allowed again at a
     * heartbeat (Tracking.ensureTracking): with tracking on, where `cmd
     * appops get` was read and does not say the uid is allowed - not where
     * it could not be read (null): two writes then would fail as the read
     * did, and the next heartbeat looks again.
     */
    static boolean trackingToAllowAgain(boolean trackingOn, @Nullable String said) {
        return trackingOn && said != null && !uidAllowed(said);
    }

    /** Root mean square of the first [frames] frames of interleaved [pcm],
     *  every channel together. */
    static double rms(short[] pcm, int channels, int frames) {
        int n = frames * channels;
        if (n == 0) {
            return 0;
        }
        double sum = 0;
        for (int i = 0; i < n; i++) {
            sum += (double) pcm[i] * pcm[i];
        }
        return Math.sqrt(sum / n);
    }
}
