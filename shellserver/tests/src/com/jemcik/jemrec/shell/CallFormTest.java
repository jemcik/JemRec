package com.jemcik.jemrec.shell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class CallFormTest {

    @Test
    public void theAppsWordsNameTheForms() {
        assertEquals(CallForm.STEREO, CallForm.parse("stereo"));
        assertEquals(CallForm.MONO, CallForm.parse("mono"));
        assertEquals(CallForm.MONO, CallForm.parse(" mono\n"));
    }

    @Test
    public void anythingElseNamesNone() {
        assertNull(CallForm.parse(null));
        assertNull(CallForm.parse(""));
        assertNull(CallForm.parse("MONO"));
        assertNull(CallForm.parse("16000"));
    }

    @Test
    public void aValueThatNamesNoFormKeepsTheOneThereIs() {
        assertEquals(CallForm.MONO, CallForm.from("bogus", CallForm.MONO));
        assertEquals(CallForm.STEREO, CallForm.from(null, CallForm.STEREO));
        assertEquals(CallForm.STEREO, CallForm.from("stereo", CallForm.MONO));
    }

    /** How a test call names the form it ran in: a refused mono is told
     *  apart, as the setting then changes nothing for that phone. */
    @Test
    public void aTestCallNamesTheFormTheCallGot() {
        assertEquals("stereo", CallForm.said(CallForm.STEREO, CallForm.STEREO));
        assertEquals("mono", CallForm.said(CallForm.MONO, CallForm.MONO));
        assertEquals("stereo-refused", CallForm.said(CallForm.MONO, CallForm.STEREO));
    }

    @Test
    public void stereoUntilTheAppSaysOtherwise() {
        assertEquals(CallForm.STEREO, CallForm.current);
    }

    @Test
    public void theReportNamesTheCallCaptureByItsForm() {
        assertEquals(CallReport.Route.CALL_CAPTURE, CallReport.Route.callCapture(CallForm.STEREO));
        assertEquals(CallReport.Route.CALL_CAPTURE_MONO, CallReport.Route.callCapture(CallForm.MONO));
    }
}
