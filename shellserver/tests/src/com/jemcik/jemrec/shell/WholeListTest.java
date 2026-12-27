package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import org.junit.Test;

/** What Android 13 and 14 gave while players came and went, as measured
 *  (WholeList). */
public class WholeListTest {

    private int reads;

    @SafeVarargs
    private final List<String> read(List<String>... answers) {
        reads = 0;
        Iterator<List<String>> next = Arrays.asList(answers).iterator();
        return WholeList.of(() -> {
            reads++;
            return next.next();
        });
    }

    private static final List<String> NOTHING = Collections.emptyList();

    @Test
    public void aWholeListIsReadOnce() {
        assertEquals(Arrays.asList("ringtone", "call"), read(Arrays.asList("ringtone", "call")));
        assertEquals(1, reads);
    }

    @Test
    public void aListWithNothingInItIsReadAgain() {
        // A player that started during the copy, 13 and 14: a call was up.
        assertEquals(Arrays.asList("call"), read(NOTHING, Arrays.asList("call")));
        assertEquals(Arrays.asList("call"), read(NOTHING, NOTHING, Arrays.asList("call")));
    }

    @Test
    public void aListWithAnEmptyEntryIsReadAgain() {
        // A player that stopped during the copy, 14.
        assertEquals(Arrays.asList("call", "tone"), read(Arrays.asList("call", null), Arrays.asList("call", "tone")));
        assertEquals(2, reads);
    }

    @Test
    public void whereNoReadIsWholeTheFullestCountsWithoutItsEmptyEntries() {
        assertEquals(Arrays.asList("ringtone", "call"),
                read(Arrays.asList("call", null), Arrays.asList("ringtone", "call", null), NOTHING));
        assertEquals(WholeList.READS, reads);
    }

    @Test
    public void aPhoneWhereNothingPlaysSaysSo() {
        assertEquals(NOTHING, read(NOTHING, NOTHING, NOTHING));
        assertEquals(WholeList.READS, reads);
        assertEquals(NOTHING, read(Collections.singletonList(null), NOTHING, NOTHING));
    }

    @Test
    public void anErrorGoesToTheCaller() {
        // The audio service gone: whoever asks decides (AnswerEffects takes it
        // as a call up).
        assertThrows(IllegalStateException.class, () -> WholeList.of(() -> {
            throw new IllegalStateException("dead");
        }));
    }
}
