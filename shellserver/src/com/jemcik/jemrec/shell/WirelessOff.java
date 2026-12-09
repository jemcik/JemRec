package com.jemcik.jemrec.shell;

/**
 * Wireless debugging switched off after a start, when the app asks
 * (Wire.COMMAND_WIRELESS_OFF): the app asks only for a Wireless debugging
 * JemRec switched on, once its ADB session is closed and this process is up
 * (the app's Revive.askWirelessOff). Plain Java, so each answer is tested
 * off the phone (WirelessOffTest); the settings are Shield's.
 *
 * This process decides, not the app: it is the shell, so it reads both
 * switches' true values - Android 17 hides USB debugging from apps on
 * Pixels, and Android 17 QPR3 may hide Wireless debugging too (Shizuku-Next
 * #224: a test app read 0 where the shell read 1).
 *
 * Written off only while USB debugging reads on: AOSP's AdbService.stopAdbd
 * stops adbd only once neither transport is enabled, so with USB debugging
 * on, Wireless debugging going off leaves adbd, and this process with it,
 * as they were - on the Honor (MagicOS 11, Android 17), 2026-10-26 with no
 * cable, this process kept through Wi-Fi off and on, a lock and a call;
 * 2026-11-21, a computer's cable in, the same process IDs 8 s after. With
 * USB debugging off it would stop adbd, and this process: nothing is
 * written then.
 */
final class WirelessOff {

    private WirelessOff() {
    }

    static final String USB = "adb_enabled";
    static final String WIRELESS = "adb_wifi_enabled";

    /**
     * Switch Wireless debugging off if USB debugging reads on: one of
     * Wire's four answers. Already off - "0", or never set ("null") - is
     * said as that, and nothing written. USB debugging that does not read
     * "1", or could not be read, writes nothing: off then could stop adbd.
     * A write that reads back as something else is refused - an OPPO,
     * OnePlus or realme phone with its Developer options switch off refuses
     * the shell (Shield.putGlobal) - and Wireless debugging is left as it
     * was; one whose read-back could not be read is said so (UNREAD), not
     * refused: it may have gone off. Wireless debugging that could not be
     * read is written off all the same: with USB debugging on the write is
     * safe, and its read-back says how it went.
     * One at a time: each command has a thread of its own (LoopbackServer).
     */
    static synchronized String off(Globals globals) {
        if (!"1".equals(globals.read(USB))) {
            return Wire.WIRELESS_USB_OFF;
        }
        String wireless = globals.read(WIRELESS);
        if ("0".equals(wireless) || "null".equals(wireless)) {
            return Wire.WIRELESS_ALREADY_OFF;
        }
        switch (globals.put(WIRELESS, "0")) {
            case DONE:
                return Wire.WIRELESS_SWITCHED_OFF;
            case REFUSED:
                return Wire.WIRELESS_REFUSED;
            default:
                return Wire.WIRELESS_UNREAD;
        }
    }
}
