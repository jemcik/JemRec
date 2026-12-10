package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.Test;

/**
 * Whether an app's own call is in front, read from Telecom's list of calls
 * (Checks.appCallInFront), and the answer made of it with isInSelfManagedCall's
 * (Checks.appCallUp) - what the recorder asks before it puts a phone call
 * turned "communication" on the mixer (issue #159). The dumps:
 * - the Android 14 AVD's own (2026-11-30, `dumpsys telecom` during the
 *   emulator checks app_call_in_front and mode_switch): a stand-in app call -
 *   the debug build's FakeAppCallService, a self-managed account - over a
 *   phone call on hold; the phone call alone; and no call;
 * - the Android 17 AVD's after a stand-in incoming call failed to connect
 *   (2026-12-01): Telecom said yes for the app from then on, its list empty,
 *   the failed call only in its history;
 * - a Galaxy S23's Wi-Fi call on One UI 9 (2026-12-01): its call line as
 *   TelecomProbe read it, numbers masked, in the section's AOSP shape -
 *   Samsung adds "caps=[...], props=[...]" after the bracket;
 * - the same S23's line for a real Google Meet call (2026-12-01, its final
 *   test), from Telecom's history, masked: a UUID for its id, not "TC@n".
 *   Answered over a VoLTE call put on hold, the recorder read the list as
 *   an app's call in front and kept the call capture.
 */
public class ChecksTelecomListTest {

    private static String dump(String name) throws IOException {
        InputStream stream = ChecksTelecomListTest.class.getResourceAsStream("/" + name);
        if (stream == null) {
            throw new IllegalStateException(name + " is not on the test classpath (shellserver/tests/fixtures)");
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            return reader.lines().collect(Collectors.joining("\n"));
        }
    }

    @Test
    public void anAppsCallOverAPhoneCallOnHold() throws IOException {
        // Dialling over the held phone call: in front.
        assertEquals(Boolean.TRUE, Checks.appCallInFront(dump("avd14-telecom-app-call.txt")));
    }

    @Test
    public void thePhoneCallAloneIsNoAppsCall() throws IOException {
        assertEquals(Boolean.FALSE, Checks.appCallInFront(dump("avd14-telecom-phone-call.txt")));
        assertEquals(Boolean.FALSE, Checks.appCallInFront(dump("avd14-telecom-no-call.txt")));
    }

    @Test
    public void onlyAnAppsCallInFrontCounts() throws IOException {
        // Until 1.13.4 every state counted, as isInSelfManagedCall counts
        // them. While a call is active or dialing, Telecom's audio focus is
        // that call's; held ones come next, ringing ones after them
        // (CallAudioModeStateMachine.calculateProperStateFromArgs): a ringing,
        // held or ending app's call does not hold the mode. Every state
        // Telecom names (CallState), and one it might name later.
        String dialling = dump("avd14-telecom-app-call.txt");
        String[] inFront = {"NEW", "CONNECTING", "SELECT_PHONE_ACCOUNT", "DIALING", "ACTIVE", "PULLING", "ANSWERED",
            "AUDIO_PROCESSING", "SOMETHING_NEW"};
        String[] notInFront = {"RINGING", "SIMULATED_RINGING", "ON_HOLD", "DISCONNECTING", "DISCONNECTED", "ABORTED"};
        for (String state : inFront) {
            String now = dialling.replace("[Call id=TC@3, state=DIALING,", "[Call id=TC@3, state=" + state + ",");
            assertEquals(state, Boolean.TRUE, Checks.appCallInFront(now));
        }
        for (String state : notInFront) {
            String now = dialling.replace("[Call id=TC@3, state=DIALING,", "[Call id=TC@3, state=" + state + ",");
            assertEquals(state, Boolean.FALSE, Checks.appCallInFront(now));
        }
    }

    @Test
    public void android17sLineHasItsTelecomIdBeforeTheState() throws IOException {
        // "[Call id=TC@2, tId=1538, state=RINGING, ...": the Android 17
        // AVD's own line (2026-12-01, TelecomProbe). The first pattern looked
        // for the state right after the id, found none there, and counted
        // the ringing call in front: app_call_ringing failed on the 17 AVD.
        String ringing = dump("avd17-telecom-app-call-ringing.txt");
        assertEquals(Boolean.FALSE, Checks.appCallInFront(ringing));
        assertEquals(Boolean.TRUE, Checks.appCallInFront(ringing.replace(", state=RINGING,", ", state=ACTIVE,")));
    }

    @Test
    public void anAppsCallWithNoStateCountsInFront() throws IOException {
        // The safe side, the call capture, where a build prints no state.
        String noState = dump("avd14-telecom-app-call.txt").replace("[Call id=TC@3, state=DIALING,", "[Call id=TC@3,");
        assertEquals(Boolean.TRUE, Checks.appCallInFront(noState));
    }

    @Test
    public void aFailedAppCallIsNotInTheList() throws IOException {
        // Telecom said yes for this app from then on; its list says no. The
        // failed call is in the dump's history ("SelfMgd CallTC@1", "Pending
        // destruction"), not in the list of calls there are now.
        assertEquals(Boolean.FALSE, Checks.appCallInFront(dump("avd17-telecom-failed-app-call.txt")));
    }

    @Test
    public void aSamsungWifiCallIsNoAppsCall() throws IOException {
        String wifi = dump("s23-telecom-wifi-call.txt");
        assertEquals(Boolean.FALSE, Checks.appCallInFront(wifi));
        // Samsung's line read as AOSP's: an app's call beside it, in front, counts.
        String withApp = wifi.replace("  mCallAudioManager:",
                "    [Call id=TC@27, state=ACTIVE, tpac=ComponentInfo{com.whatsapp/Calls}, ***, UserHandle{0},"
                        + " cap=[ hld sup_hld], prop=[ self_mng]], voip=truecaps=[Capabilities:],"
                        + " props=[Properties: PROPERTY_SELF_MANAGED], conf(false), had_child(false)\n"
                        + "  mCallAudioManager:");
        assertEquals(Boolean.TRUE, Checks.appCallInFront(withApp));
    }

    @Test
    public void aSamsungMeetCallInFrontOfAHeldPhoneCall() throws IOException {
        // Samsung's own line for a self-managed call, its id a UUID: in
        // front while active, not while ringing or held.
        String meet = dump("s23-telecom-meet-over-held-call.txt");
        assertEquals(Boolean.TRUE, Checks.appCallInFront(meet));
        String meetLine = "[Call id=e6cacfcb-8b42-4d10-bb0d-2f8576a1c6b2, state=ACTIVE,";
        assertTrue(meet.contains(meetLine));
        for (String state : new String[] {"RINGING", "ON_HOLD"}) {
            String now = meet.replace(meetLine, meetLine.replace("ACTIVE", state));
            assertEquals(state, Boolean.FALSE, Checks.appCallInFront(now));
        }
    }

    @Test
    public void onlyTheListOfCallsThereAreNow() throws IOException {
        // A self-managed call further down - history, or another section -
        // is not one up now.
        String history = dump("avd14-telecom-phone-call.txt") + "\n  mCallAudioManager:\n"
                + "    [Call id=TC@9, state=ACTIVE, tpac=ComponentInfo{com.example.chat/Calls}, ***, UserHandle{0},"
                + " cap=[ hld sup_hld], prop=[ self_mng]], voip=true\n";
        assertEquals(Boolean.FALSE, Checks.appCallInFront(history));
    }

    @Test
    public void whatCannotBeToldIsNull() throws IOException {
        assertNull(Checks.appCallInFront(null));
        assertNull(Checks.appCallInFront("CallsManager: \n  mCallAudioManager:\n"));
        // A build whose list prints no marks: no app's call would be the side
        // that records an app's call with the phone call's.
        String unmarked = dump("avd14-telecom-phone-call.txt").replaceAll(", prop=\\[[^\\]]*\\]", "");
        assertNull(Checks.appCallInFront(unmarked));
    }

    @Test
    public void aCallBeingPlacedIsTheUsers() throws IOException {
        // The message's call adopted after a framework restart: ACTIVE (the
        // Android 12 AVD) or NEW (the 16) - never one of the states a call
        // is in while it is placed. Alone, in each dump's way of writing a
        // call.
        String avd14 = dump("avd14-telecom-phone-call.txt");
        String[] dumps = {avd14, dump("s23-telecom-wifi-call.txt"), dump("avd17-telecom-app-call-ringing.txt")
                .replace("self_mng", "")};
        for (String telecom : dumps) {
            java.util.regex.Matcher line = java.util.regex.Pattern.compile("\\[Call id=[^,]*(?:, tId=\\d+)?, state=[A-Z_]+")
                    .matcher(telecom);
            assertTrue(line.find());
            String call = line.group();
            for (String state : new String[] {"CONNECTING", "SELECT_PHONE_ACCOUNT", "DIALING", "PULLING"}) {
                String now = telecom.replace(call, call.replaceFirst("state=[A-Z_]+", "state=" + state));
                assertEquals(state, Boolean.TRUE, Checks.usersCall(now));
            }
            for (String state : new String[] {"NEW", "ACTIVE", "ON_HOLD", "DISCONNECTING", "DISCONNECTED", "RINGING"}) {
                String now = telecom.replace(call, call.replaceFirst("state=[A-Z_]+", "state=" + state));
                assertEquals(state, Boolean.FALSE, Checks.usersCall(now));
            }
        }
        // And listed after the message's call, held for it: the phone call
        // on hold of an S23's list, the second one a placed call.
        String two = dump("s23-telecom-meet-over-held-call.txt").replace("self_mng", "");
        for (String state : new String[] {"CONNECTING", "SELECT_PHONE_ACCOUNT", "DIALING", "PULLING"}) {
            assertEquals(state, Boolean.TRUE, Checks.usersCall(two.replace("2f8576a1c6b2, state=ACTIVE", "2f8576a1c6b2, state=" + state)));
        }
        assertEquals(Boolean.FALSE, Checks.usersCall(two));
        // No call listed: Telecom is still adopting the message's.
        assertEquals(Boolean.FALSE, Checks.usersCall(dump("avd14-telecom-no-call.txt")));
    }

    @Test
    public void anAppsCallInFrontIsTheUsersToo() throws IOException {
        // Never the message's, whatever its state, and what a hang-up ends
        // while it is in front.
        String app = dump("avd14-telecom-app-call.txt");
        for (String state : new String[] {"DIALING", "ACTIVE", "NEW", "ANSWERED"}) {
            assertEquals(state, Boolean.TRUE,
                    Checks.usersCall(app.replace("[Call id=TC@3, state=DIALING,", "[Call id=TC@3, state=" + state + ",")));
        }
        // Not in front: the message's call is what a hang-up ends.
        for (String state : new String[] {"RINGING", "ON_HOLD", "DISCONNECTED"}) {
            assertEquals(state, Boolean.FALSE,
                    Checks.usersCall(app.replace("[Call id=TC@3, state=DIALING,", "[Call id=TC@3, state=" + state + ",")));
        }
        // A real Meet call, its id a UUID, over a phone call on hold.
        assertEquals(Boolean.TRUE, Checks.usersCall(dump("s23-telecom-meet-over-held-call.txt")));
    }

    @Test
    public void whoseCallItIsCannotBeTold() throws IOException {
        assertNull(Checks.usersCall(null));
        assertNull(Checks.usersCall("Can't find service: telecom"));
        assertNull(Checks.usersCall("CallsManager: \n  mCallAudioManager:\n"));
        String phone = dump("avd14-telecom-phone-call.txt");
        // A call with no state, or no marks, by a build that writes neither.
        assertNull(Checks.usersCall(phone.replaceAll(", state=[A-Z_]+", "")));
        assertNull(Checks.usersCall(phone.replaceAll(", prop=\\[[^\\]]*\\]", "")));
        // But a call being placed is one, whatever else could not be read.
        String placed = dump("avd14-telecom-app-call.txt").replace("[Call id=TC@2, state=ON_HOLD,", "[Call id=TC@2,")
                .replaceAll(", prop=\\[[^\\]]*\\]", "");
        assertEquals(Boolean.TRUE, Checks.usersCall(placed));
        // A call being placed further down - history, or another list - is
        // not one now.
        assertEquals(Boolean.FALSE, Checks.usersCall(dump("avd14-telecom-no-call.txt")
                + "\n    [Call id=TC@9, state=DIALING, prop=[]]\n"));
    }

    @Test
    public void telecomsNoIsTheAnswerAndTheListIsNotRead() {
        for (Boolean listed : new Boolean[] {Boolean.TRUE, Boolean.FALSE, null}) {
            Checks.AppCallAnswer answer = Checks.appCallUp(List.of(), false, listed);
            assertEquals(Boolean.FALSE, answer.up);
            assertEquals("", answer.said);
        }
    }

    @Test
    public void telecomsYesIsWhatTheListShows() {
        List<String> yes = List.of("com.whatsapp", "com.google.android.apps.tachyon");
        Checks.AppCallAnswer inFront = Checks.appCallUp(yes, false, Boolean.TRUE);
        assertEquals(Boolean.TRUE, inFront.up);
        assertEquals("Telecom said com.whatsapp, com.google.android.apps.tachyon are in calls of their own;"
                + " its list shows an app's call in front", inFront.said);
        Checks.AppCallAnswer none = Checks.appCallUp(yes, false, Boolean.FALSE);
        assertEquals(Boolean.FALSE, none.up);
        assertEquals("Telecom said com.whatsapp, com.google.android.apps.tachyon are in calls of their own;"
                + " its list shows none in front", none.said);
        Checks.AppCallAnswer unread = Checks.appCallUp(yes, false, null);
        assertNull(unread.up);
        assertTrue(unread.said.endsWith("; its list of calls could not be read"));
    }

    @Test
    public void theTrackersAnswerAndWhyNotAreSaid() {
        // 1.13.5: the app's call tracker answers in the list's place, said
        // so; where it cannot see an app's calls, the list, and why.
        List<String> yes = List.of("com.whatsapp");
        assertEquals("Telecom said com.whatsapp is in a call of its own; the call tracker shows none in front",
                Checks.appCallUp(yes, false, Boolean.FALSE, true).said);
        Checks.AppCallAnswer hidden = Checks.appCallUp(yes, false, Boolean.FALSE)
                .because("com.whatsapp has an account in another user or profile");
        assertEquals("Telecom said com.whatsapp is in a call of its own; its list shows none in front"
                + " (com.whatsapp has an account in another user or profile)", hidden.said);
        assertEquals(Boolean.FALSE, hidden.up);
        assertTrue(hidden.saidYes);
        // No reason, or nothing said (Telecom's no): the words as they were.
        Checks.AppCallAnswer plain = Checks.appCallUp(yes, false, Boolean.TRUE);
        assertEquals(plain.said, plain.because(null).said);
        assertEquals("", Checks.appCallUp(List.of(), false, null).because("anything").said);
    }

    @Test
    public void aYesThenARefusalStillNamesTheYes() {
        // One account answered yes, a later one would not say: the list
        // decides, and the package that said yes is still named (row 4).
        Checks.AppCallAnswer answer = Checks.appCallUp(List.of("com.whatsapp"), true, Boolean.FALSE);
        assertEquals(Boolean.FALSE, answer.up);
        assertEquals("Telecom said com.whatsapp is in a call of its own, and would not say for the rest;"
                + " its list shows none in front", answer.said);
    }

    @Test
    public void theMachineTakesALateListAfterAYesAsAnAppsCallForNow() {
        // 1.13.3's reading where the list cannot tell: Telecom's yes an app's
        // call (Android 15+), its refusal the phone call's (Android 14) - and
        // a yes whose list is late looked at again (null).
        assertNull(Checks.machineSeesAppCall(Checks.appCallUp(List.of("com.whatsapp"), false, null)));
        assertNull(Checks.machineSeesAppCall(Checks.appCallUp(List.of("com.whatsapp"), true, null)));
        assertEquals(Boolean.FALSE, Checks.machineSeesAppCall(Checks.appCallUp(List.of(), true, null)));
        assertEquals(Boolean.FALSE, Checks.machineSeesAppCall(new Checks.AppCallAnswer(null, "no Telecom")));
        // The list, read in time, decides.
        assertEquals(Boolean.TRUE, Checks.machineSeesAppCall(Checks.appCallUp(List.of("com.whatsapp"), false, true)));
        assertEquals(Boolean.FALSE, Checks.machineSeesAppCall(Checks.appCallUp(List.of("com.whatsapp"), false, false)));
        assertEquals(Boolean.FALSE, Checks.machineSeesAppCall(Checks.appCallUp(List.of(), false, null)));
    }

    @Test
    public void onlyAListReadSinceTheModeChangedCounts() {
        // Joined only if begun at or after the change; else asked for anew.
        assertTrue(Checks.listReadJoinable(1_000L, 1_000L));
        assertTrue(Checks.listReadJoinable(1_200L, 1_000L));
        assertFalse(Checks.listReadJoinable(999L, 1_000L));
        assertTrue("no change known: any", Checks.listReadJoinable(5L, 0L));
        // A finished read answers in place of a late one only if begun since
        // the change and done within the freshness.
        assertTrue(Checks.listAnswerUsable(1_000L, 1_250L, 1_000L, 1_400L, 1_000L));
        assertFalse("begun before the change", Checks.listAnswerUsable(900L, 1_250L, 1_000L, 1_400L, 1_000L));
        assertFalse("too old", Checks.listAnswerUsable(1_000L, 1_250L, 1_000L, 2_300L, 1_000L));
        assertTrue(Checks.listAnswerUsable(1_000L, 1_250L, 1_000L, 2_250L, 1_000L));
    }

    @Test
    public void aRefusalIsWhatTheListShows() {
        // Android 14 lets only the system ask: its list decides alone.
        assertEquals(Boolean.TRUE, Checks.appCallUp(List.of(), true, Boolean.TRUE).up);
        assertEquals(Boolean.FALSE, Checks.appCallUp(List.of(), true, Boolean.FALSE).up);
        assertNull(Checks.appCallUp(List.of(), true, null).up);
        assertEquals("Telecom would not say whether an app is in a call; its list shows none in front",
                Checks.appCallUp(List.of(), true, Boolean.FALSE).said);
    }
}
