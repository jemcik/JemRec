package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import org.junit.Test;

/**
 * Whether another app is in a call of its own, read from Telecom's list of
 * calls (Checks.appCallInTelecom) - what the recorder asks on Android 14,
 * where isInSelfManagedCall lets only the system ask. The dumps are the
 * Android 14 AVD's own (2026-11-30, `dumpsys telecom` during the emulator
 * checks app_call_in_front and mode_switch): a stand-in app call - the debug
 * build's FakeAppCallService, a self-managed account - over a phone call on
 * hold; the phone call alone; and no call.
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
        assertEquals(Boolean.TRUE, Checks.appCallInTelecom(dump("avd14-telecom-app-call.txt")));
    }

    @Test
    public void thePhoneCallAloneIsNoAppsCall() throws IOException {
        assertEquals(Boolean.FALSE, Checks.appCallInTelecom(dump("avd14-telecom-phone-call.txt")));
        assertEquals(Boolean.FALSE, Checks.appCallInTelecom(dump("avd14-telecom-no-call.txt")));
    }

    @Test
    public void anAppsCallCountsInAnyState() throws IOException {
        // As Telecom's own isInSelfManagedCall counts its list
        // (CallsManager, android14-release): no state asked.
        String dialling = dump("avd14-telecom-app-call.txt");
        for (String state : new String[] {"ACTIVE", "ON_HOLD", "RINGING", "DISCONNECTING"}) {
            String now = dialling.replace("[Call id=TC@3, state=DIALING,", "[Call id=TC@3, state=" + state + ",");
            assertEquals(state, Boolean.TRUE, Checks.appCallInTelecom(now));
        }
    }

    @Test
    public void onlyTheListOfCallsThereAreNow() throws IOException {
        // A self-managed call further down - history, or another section -
        // is not one up now.
        String history = dump("avd14-telecom-phone-call.txt") + "\n  mCallAudioManager:\n"
                + "    [Call id=TC@9, state=ACTIVE, tpac=ComponentInfo{com.example.chat/Calls}, ***, UserHandle{0},"
                + " cap=[ hld sup_hld], prop=[ self_mng]], voip=true\n";
        assertEquals(Boolean.FALSE, Checks.appCallInTelecom(history));
    }

    @Test
    public void whatCannotBeToldIsNull() throws IOException {
        assertNull(Checks.appCallInTelecom(null));
        assertNull(Checks.appCallInTelecom("CallsManager: \n  mCallAudioManager:\n"));
        // A build whose list prints no marks: no app's call would be the side
        // that records an app's call with the phone call's.
        String unmarked = dump("avd14-telecom-phone-call.txt").replaceAll(", prop=\\[[^\\]]*\\]", "");
        assertNull(Checks.appCallInTelecom(unmarked));
    }
}
