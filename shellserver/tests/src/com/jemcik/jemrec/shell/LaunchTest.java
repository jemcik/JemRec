package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

/**
 * A recorder's start: each setting the environment carries read back as it
 * was written (Launch.environment), as the fresh recorder after Android's
 * framework restarts must start with the settings of the one before it, not
 * those of its launch (FrameworkWatch).
 */
public class LaunchTest {

    private final List<String> lines = new ArrayList<>();
    private final LogLines log = new LogLines() {
        @Override
        public void info(String line) {
            lines.add("I " + line);
        }

        @Override
        public void warn(String line) {
            lines.add("W " + line);
        }
    };

    private static Map<String, String> env(int mode, Set<String> apps, boolean tracking, AnswerSettings answer,
                                           int bitRate, CallForm form) {
        return Launch.environment("t0k3n", mode, apps, tracking, answer, bitRate, form);
    }

    private static final AnswerSettings ANSWER = new AnswerSettings(true, 120, AnswerSettings.ROUTE_SCREENING);

    @Test
    public void everyNameTheLaunchWritesIsWritten() {
        assertEquals(List.of(Launch.TOKEN_ENV, Launch.MODE_ENV, Launch.VOIP_ENV, Launch.TRACK_ENV, Launch.ANSWER_ENV,
                        Launch.QUALITY_ENV, Launch.CALL_FORM_ENV),
                new ArrayList<>(env(1, Set.of(), false, AnswerSettings.OFF, 32_000, CallForm.STEREO).keySet()));
        assertEquals("t0k3n", env(1, Set.of(), false, AnswerSettings.OFF, 32_000, CallForm.STEREO).get(Launch.TOKEN_ENV));
    }

    @Test
    public void everyModeIsReadBack() {
        for (int mode : new int[] {CallDecisions.MODE_OFF, CallDecisions.MODE_AUTOMATIC, CallDecisions.MODE_ON_DEMAND,
                CallDecisions.MODE_AUTOMATIC_APPS, CallDecisions.MODE_ON_DEMAND_APPS}) {
            String wire = env(mode, Set.of(), false, AnswerSettings.OFF, 32_000, CallForm.STEREO).get(Launch.MODE_ENV);
            assertEquals(mode, Launch.mode(wire, log));
        }
        assertEquals("I recording: mode 4 from the environment", lines.get(lines.size() - 1));
    }

    @Test
    public void anUnusableModeIsOff() {
        assertEquals(CallDecisions.MODE_OFF, Launch.mode(null, log));
        assertEquals(CallDecisions.MODE_OFF, Launch.mode("7", log));
        assertEquals(CallDecisions.MODE_OFF, Launch.mode("auto", log));
        assertEquals("W recording: no usable mode in the environment ('auto'), capturing nothing until the app says"
                + " otherwise", lines.get(lines.size() - 1));
    }

    @Test
    public void theMessengerAppsAreReadBackInTheirOrder() {
        Set<String> apps = new java.util.LinkedHashSet<>(List.of("org.telegram.messenger", "com.whatsapp", "com.viber.voip"));
        String wire = env(1, apps, false, AnswerSettings.OFF, 32_000, CallForm.STEREO).get(Launch.VOIP_ENV);
        assertEquals(new ArrayList<>(apps), new ArrayList<>(Launch.apps(wire)));
        assertEquals(Set.of(), Launch.apps(env(1, Set.of(), false, AnswerSettings.OFF, 32_000, CallForm.STEREO)
                .get(Launch.VOIP_ENV)));
        // Package names only.
        assertEquals(Set.of("com.whatsapp"), Launch.apps("com.whatsapp, rm -rf /,"));
    }

    @Test
    public void trackingIsReadBack() {
        for (boolean tracking : new boolean[] {true, false}) {
            String wire = env(1, Set.of(), tracking, AnswerSettings.OFF, 32_000, CallForm.STEREO).get(Launch.TRACK_ENV);
            assertEquals(tracking, Launch.tracking(wire));
        }
        assertFalse(Launch.tracking(null));
    }

    @Test
    public void theAnsweringMachinesSettingsAreReadBack() {
        for (AnswerSettings answer : new AnswerSettings[] {ANSWER, AnswerSettings.OFF,
                new AnswerSettings(true, AnswerSettings.NO_LIMIT, AnswerSettings.ROUTE_MUSIC)}) {
            AnswerSettings back = AnswerSettings.parse(
                    env(1, Set.of(), false, answer, 32_000, CallForm.STEREO).get(Launch.ANSWER_ENV));
            assertEquals(answer.on, back.on);
            assertEquals(answer.maxMessageSeconds, back.maxMessageSeconds);
            assertEquals(answer.route, back.route);
        }
    }

    @Test
    public void theQualityIsReadBack() {
        for (int bps : new int[] {24_000, 32_000, 64_000, 128_000}) {
            String wire = env(1, Set.of(), false, AnswerSettings.OFF, bps, CallForm.STEREO).get(Launch.QUALITY_ENV);
            // Not the default it falls back to: what was written.
            assertEquals(bps, Quality.from(wire, 1));
        }
    }

    @Test
    public void theCallFormIsReadBack() {
        for (CallForm form : CallForm.values()) {
            String wire = env(1, Set.of(), false, AnswerSettings.OFF, 32_000, form).get(Launch.CALL_FORM_ENV);
            CallForm other = form == CallForm.MONO ? CallForm.STEREO : CallForm.MONO;
            assertEquals(form, CallForm.from(wire, other));
        }
    }

    @Test
    public void theLineStartsTheRecorderInASessionOfItsOwnKeepingTheLogBefore() {
        String line = Launch.command(28472, "/data/local/tmp/jemrec-capture.out");
        assertEquals("/system/bin/mv -f /data/local/tmp/jemrec-capture.out /data/local/tmp/jemrec-capture.out.1"
                + " 2>/dev/null; /system/bin/setsid /system/bin/nohup /system/bin/app_process /"
                + " com.jemcik.jemrec.shell.Main 28472 < /dev/null > /data/local/tmp/jemrec-capture.out 2>&1 &", line);
        // No setting, and no token, in the line: they go on the process.
        assertFalse(line.contains("JEMREC_"));
        assertTrue(line.endsWith("&"));
    }

    @Test
    public void aMessageCutIsHandedOverOnlyWhenOneWas() {
        Map<String, String> env = env(1, Set.of(), false, AnswerSettings.OFF, 32_000, CallForm.STEREO);
        Launch.handOver(env, false);
        assertFalse(Launch.messageCut(env.get(Launch.MESSAGE_CUT)));
        Launch.handOver(env, true);
        assertTrue(Launch.messageCut(env.get(Launch.MESSAGE_CUT)));
        // Anything else is no message: a launch never says one.
        assertFalse(Launch.messageCut("0"));
        assertFalse(Launch.messageCut(""));
    }

    @Test
    public void aRecorderStartedWithAMessageCutHandsNoneOnByItself() {
        // The fresh recorder's environment is this one's, the handover put
        // over it (Child.run, ProcessBuilder): a "1" this recorder was
        // started with must not reach a recorder it starts later.
        Map<String, String> child = new HashMap<>(Map.of(Launch.MESSAGE_CUT, "1"));
        Map<String, String> env = env(1, Set.of(), false, AnswerSettings.OFF, 32_000, CallForm.STEREO);
        Launch.handOver(env, false);
        child.putAll(env);
        assertFalse(Launch.messageCut(child.get(Launch.MESSAGE_CUT)));
    }
}
