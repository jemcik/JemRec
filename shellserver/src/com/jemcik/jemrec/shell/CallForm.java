package com.jemcik.jemrec.shell;

/**
 * How a phone call's capture (VOICE_CALL) is asked for: the app's Call
 * capture setting, in the environment at spawn (Launch.CALL_FORM_ENV) and over
 * Wire.COMMAND_SET_CALL_FORM whenever the user changes it, the way Quality
 * comes. Plain Java, tested in ../tests.
 *
 * STEREO at 48 kHz is what every call was recorded with until 1.13. Where the
 * phone keeps the sides apart it gives them apart: the Honor's owner on the
 * left, the other person on the right (ARCHITECTURE, "Two channels").
 *
 * MONO at 16 kHz is how BCR and ShizuCallRecorder ask for it. A phone that
 * hands over only its owner's voice asked in stereo may give both sides
 * this way: ShizuCallRecorder's users on a OnePlus Nord CE 5G and a Galaxy
 * S20+ did (its issues #57 and #130, October 2026), and issue #145's OnePlus
 * gave JemRec only its owner's voice in stereo. It is not the default, as the
 * opposite is measured too: on a Sony XZ2c (Snapdragon 845) mono gave silence
 * and stereo both sides (BCR #943, 2026-09-10). Which way works is the phone's.
 *
 * A call keeps the form it started with; a change applies from the next
 * call (RecordingSession reads it once, at the start).
 */
enum CallForm {
    STEREO("stereo"),
    MONO("mono");

    /** Its name on the wire and in the environment. */
    final String wire;

    CallForm(String wire) {
        this.wire = wire;
    }

    /** What the next call starts with; one under way keeps its own. */
    static volatile CallForm current = STEREO;

    /** The form named by [wire]; null if it names none. */
    static @Nullable CallForm parse(@Nullable String wire) {
        if (wire == null) {
            return null;
        }
        String name = wire.trim();
        for (CallForm f : values()) {
            if (f.wire.equals(name)) {
                return f;
            }
        }
        return null;
    }

    /** How a call was captured, as a test call reports it: "mono",
     *  "stereo", or "stereo-refused" - mono asked for, refused, and the call
     *  recorded in stereo (CallCapture), where switching the setting either
     *  way changes nothing. [asked]: the form the call started with; [now]:
     *  the call's, set to STEREO on a refusal (an AtomicReference's, so
     *  nullable to NullAway; null is no mono). */
    static String said(CallForm asked, @Nullable CallForm now) {
        if (asked == MONO) {
            return now == MONO ? MONO.wire : "stereo-refused";
        }
        return STEREO.wire;
    }

    /** [wire]'s form, or [now] where it names none: a value that is not a
     *  form keeps the one there is, as an unusable mode or quality does. */
    static CallForm from(@Nullable String wire, CallForm now) {
        CallForm f = parse(wire);
        return f != null ? f : now;
    }
}
