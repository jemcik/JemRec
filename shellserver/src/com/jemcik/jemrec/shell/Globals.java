package com.jemcik.jemrec.shell;

/**
 * Android's global settings, as Shield reads and writes them with the
 * `settings` tool (Shield.GLOBALS): apart, so what is decided on them is
 * tested off the phone (WirelessOffTest, PairingTimeoutTest).
 */
interface Globals {
    /** `settings get global`, trimmed: "null" for a setting never set; null
     *  - unknown, never a value - where it could not be read (Reads). */
    @Nullable String read(String name);

    /** `settings put global`, read back: whether it now says so. */
    Written put(String name, String value);

    /** `settings delete global`, read back: whether it now reads as never
     *  set ("null"). */
    Written delete(String name);

    /** How a write went, as its read-back says. Three, not two: a read-back
     *  that could not be read (Reads) is not a refusal - until 1.16.1's
     *  review it was, and the shield logged "could not turn USB debugging
     *  back on" for a write that may have landed. */
    enum Written {
        /** It reads back as written. */
        DONE,
        /** It reads back as something else: refused (an OPPO, OnePlus or
         *  realme phone with Developer options off refuses the shell). */
        REFUSED,
        /** The read-back could not be read, twice: unknown. */
        UNREAD,
    }
}
