package com.jemcik.jemrec.shell;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Android's list of what plays (AudioManager.getActivePlaybackConfigurations),
 * read again where a sound that started or stopped meanwhile spoilt it.
 *
 * WHY. On Android 13 and on 14 as first released the audio service copies the
 * list under one lock and changes it under another (PlaybackActivityMonitor:
 * mPlayers against mPlayerLock; AOSP android-13.0.0_r1 to r83 and
 * android-14.0.0_r1, right in 14.0.0_r30 and 15). So on 14 a player gone
 * during the copy left an empty entry, and one come made the copy throw
 * inside the service; on 13 either made it throw. That reaches the caller not
 * as an error but as a list with NOTHING IN IT: the reply of a call that threw
 * has no words, and no words read as no entries. It is the worse of the two: the
 * answering machine asks this list whether anyone is in a call before it
 * answers (Voip.someoneInCall), and took it as nobody. Seen by itself once,
 * an empty entry as a phone tone ended (the Android 14 AVD, 2026-12-25);
 * then made to happen (2026-12-26, tmp/languages-1.27/players): with two
 * threads making and ending players for a minute, 422 of 189,937 reads were
 * empty on 13, 257 of 184,122 empty or with an empty entry on 14, two in a
 * row at most, and none on 12 (the shell's copy is made under both locks
 * there) or on 15 to 17.
 *
 * So an empty list and one with an empty entry are read again, READS times in
 * all, and of what was read the fullest is taken without its empty entries: an
 * empty entry is a player that has just ended. A phone where nothing plays
 * costs two more reads, a third of a millisecond each on those AVDs. An error
 * goes to the caller, as before: this fault gives none.
 *
 * Plain Java: tested off the phone (WholeListTest).
 */
final class WholeList {

    /** With a thousand players made and ended a second, the test above, none of
     *  157,450 lists on 13 and 178,747 on 14 was still spoilt after three
     *  reads. At 2,300 a second 55 of 23,527 were, on 13. A phone makes a few
     *  as a call rings, is answered and ends. */
    static final int READS = 3;

    private WholeList() {
    }

    static <T> List<T> of(Supplier<List<T>> android) {
        List<T> fullest = new ArrayList<>();
        for (int read = 0; read < READS; read++) {
            List<T> whole = new ArrayList<>();
            boolean emptyEntry = false;
            for (T entry : android.get()) {
                if (entry == null) {
                    emptyEntry = true;
                } else {
                    whole.add(entry);
                }
            }
            if (!whole.isEmpty() && !emptyEntry) {
                return whole;
            }
            if (whole.size() > fullest.size()) {
                fullest = whole;
            }
        }
        return fullest;
    }
}
