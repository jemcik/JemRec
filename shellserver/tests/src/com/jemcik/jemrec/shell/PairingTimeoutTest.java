package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Keep JemRec paired (PairingTimeout): the timeout turned off with its old
 * value recorded, and put back from the record - against settings of the
 * test's own, which fail the way Android's do while it restarts: unread
 * (Reads gives null), every write refused. Until 1.16.1 an unread put-back
 * forgot the record and left the timeout off for good.
 */
public class PairingTimeoutTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** Android's settings: "null" for never set, as `settings get` prints
     *  it; with [down], every read unread and every write refused. */
    private static class Settings implements Globals {
        final Map<String, String> values = new HashMap<>();
        boolean down;

        Settings(String timeout) {
            values.put(Checks.PAIRING_TIMEOUT, timeout);
        }

        @Override
        public @Nullable String read(String name) {
            return down ? null : values.getOrDefault(name, "null");
        }

        /** Down, a write is refused and its read-back unread, as
         *  Shield.putGlobal finds it with the service gone. */
        @Override
        public Written put(String name, String value) {
            if (down) {
                return Written.UNREAD;
            }
            values.put(name, value);
            return Written.DONE;
        }

        @Override
        public Written delete(String name) {
            if (down) {
                return Written.UNREAD;
            }
            values.put(name, "null");
            return Written.DONE;
        }

        String timeout() {
            return values.get(Checks.PAIRING_TIMEOUT);
        }
    }

    private static final class Lines implements LogLines {
        final List<String> said = new ArrayList<>();

        @Override
        public void info(String line) {
            said.add("I " + line);
        }

        @Override
        public void warn(String line) {
            said.add("W " + line);
        }
    }

    private final Lines log = new Lines();

    private File record() {
        return new File(folder.getRoot(), "pairing-timeout");
    }

    private String recorded() throws IOException {
        return new String(Files.readAllBytes(record().toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void keptRecordsItThenPutsItBack() throws IOException {
        // Never set on most phones: put back by deleting it.
        Settings s = new Settings("null");
        assertTrue(PairingTimeout.keep(s, record(), log));
        assertEquals("0", s.timeout());
        assertEquals("null", recorded());
        assertTrue(PairingTimeout.giveBack(s, record(), log));
        assertEquals("null", s.timeout());
        assertFalse(record().exists());
    }

    @Test
    public void anUnreadPutBackKeepsTheRecordForTheNextTry() throws IOException {
        Settings s = new Settings("604800000");
        assertTrue(PairingTimeout.keep(s, record(), log));
        s.down = true;
        assertFalse(PairingTimeout.giveBack(s, record(), log));
        assertEquals("604800000", recorded());
        assertTrue(log.said.toString(), log.said.contains("W pairing: could not read the timeout to put it back"));
        // Android back: the next try puts it back.
        s.down = false;
        assertTrue(PairingTimeout.giveBack(s, record(), log));
        assertEquals("604800000", s.timeout());
        assertFalse(record().exists());
    }

    @Test
    public void someoneElsesValueStandsAndTheRecordGoes() {
        Settings s = new Settings("604800000");
        assertTrue(PairingTimeout.keep(s, record(), log));
        s.values.put(Checks.PAIRING_TIMEOUT, "86400000");
        assertTrue(PairingTimeout.giveBack(s, record(), log));
        assertEquals("86400000", s.timeout());
        assertFalse(record().exists());
    }

    @Test
    public void anUnreadKeepWritesNothing() {
        Settings s = new Settings("604800000");
        s.down = true;
        assertFalse(PairingTimeout.keep(s, record(), log));
        assertFalse(record().exists());
        assertEquals("604800000", s.values.get(Checks.PAIRING_TIMEOUT));
        assertEquals(List.of("W pairing: could not read the timeout (unread)"), log.said);
    }

    @Test
    public void aWriteThatCannotBeToldKeepsItsRecord() throws IOException {
        // The write landed and nothing could read it back: forgotten, the
        // timeout would stay off with nothing to put it back.
        // Its read-back unread once, then the service answers again.
        Settings reading = new Settings("604800000") {
            int puts;

            @Override
            public Written put(String name, String value) {
                values.put(name, value);
                return puts++ == 0 ? Written.UNREAD : Written.DONE;
            }
        };
        assertFalse(PairingTimeout.keep(reading, record(), log));
        assertEquals("604800000", recorded());
        assertEquals("0", reading.timeout());
        assertTrue(log.said.toString(),
                log.said.contains("W pairing: could not tell whether the timeout went off; its record kept"));
        // The put-back then finds it off, and puts it back.
        assertTrue(PairingTimeout.giveBack(reading, record(), log));
        assertEquals("604800000", reading.timeout());
        assertFalse(record().exists());
    }

    @Test
    public void aWriteRefusedForgetsItsRecord() {
        Settings refusing = new Settings("604800000") {
            @Override
            public Written put(String name, String value) {
                return Written.REFUSED;
            }
        };
        assertFalse(PairingTimeout.keep(refusing, record(), log));
        assertFalse(record().exists());
    }

    @Test
    public void aPutBackThatCannotBeToldKeepsItsRecordAndTheNextTryLeavesIt() throws IOException {
        // Put back, and its read-back unread: kept; the next try finds the
        // timeout not off - put back after all - and forgets the record.
        Settings s = new Settings("604800000");
        assertTrue(PairingTimeout.keep(s, record(), log));
        Settings unseen = new Settings("0") {
            @Override
            public Written put(String name, String value) {
                values.put(name, value);
                return Written.UNREAD;
            }
        };
        assertFalse(PairingTimeout.giveBack(unseen, record(), log));
        assertEquals("604800000", recorded());
        assertTrue(log.said.toString(),
                log.said.contains("W pairing: could not tell whether the timeout was put back; its record kept"));
        assertTrue(PairingTimeout.giveBack(unseen, record(), log));
        assertEquals("604800000", unseen.timeout());
        assertFalse(record().exists());
    }

    @Test
    public void aPutBackRefusedKeepsItsRecord() throws IOException {
        Settings s = new Settings("604800000");
        assertTrue(PairingTimeout.keep(s, record(), log));
        Settings refusing = new Settings("0") {
            @Override
            public Written put(String name, String value) {
                return Written.REFUSED;
            }
        };
        assertFalse(PairingTimeout.giveBack(refusing, record(), log));
        assertEquals("604800000", recorded());
        assertTrue(log.said.toString(), log.said.contains("W pairing: could not put the timeout back"));
    }

    @Test
    public void nothingRecordedIsNothingToPutBack() {
        Settings s = new Settings("0");
        assertTrue(PairingTimeout.giveBack(s, record(), log));
        assertEquals("0", s.timeout());
    }
}
