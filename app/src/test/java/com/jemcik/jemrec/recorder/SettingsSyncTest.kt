package com.jemcik.jemrec.recorder

import com.jemcik.jemrec.answering.Greeting
import com.jemcik.jemrec.recorder.SettingsSync.Setting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which of the recorder's settings the keep-alive sends again
 *  (SettingsSync.stale), read from its watch reply. */
class SettingsSyncTest {

    private val none = Greeting.idOf(ByteArray(0))
    private val other = Greeting.Id(48_000, "5e6f7a8b")

    private val wanted = SettingsSync.Wanted(
        mode = 0,
        messengers = "com.viber.voip,com.whatsapp",
        tracking = true,
        quality = "32000",
        form = "stereo",
        greeting = Greeting.Id(96_000, "1a2b3c4d"),
        answering = "1,60,music",
    )

    /** A recorder holding exactly [wanted]. */
    private val inStep = DaemonClient.parseWatch(
        "WATCH 1 since=1 watching=1 looper=ok mode=0 call=0 events=0 lastevent=0 offhooks=0 lastoffhook=0 " +
            "recording=0 voip=2 voiparmed=1 tracking=1 answer=1 greeting=1 " +
            "voipapps=com.viber.voip,com.whatsapp quality=32000 form=stereo answering=1,60,music greetingbytes=96000 greetingsum=1a2b3c4d",
    )!!

    @Test fun aRecorderInStepIsSentNothing() {
        assertEquals(emptyList<Setting>(), SettingsSync.stale(inStep, wanted))
    }

    /** 1.13.5's low 3: the switch off, the Off lost - the recorder still on
     *  Automatic (1). */
    @Test fun aLostOffIsSentAgain() {
        assertEquals(listOf(Setting.MODE), SettingsSync.stale(inStep.copy(mode = 1), wanted))
    }

    @Test fun eachSettingIsComparedOnItsOwn() {
        assertEquals(listOf(Setting.MESSENGERS), SettingsSync.stale(inStep.copy(voipList = "com.whatsapp"), wanted))
        assertEquals(listOf(Setting.TRACKING), SettingsSync.stale(inStep.copy(tracking = false), wanted))
        assertEquals(listOf(Setting.QUALITY), SettingsSync.stale(inStep.copy(quality = "24000"), wanted))
        assertEquals(listOf(Setting.FORM), SettingsSync.stale(inStep.copy(form = "mono"), wanted))
        assertEquals(listOf(Setting.GREETING), SettingsSync.stale(inStep.copy(greetingId = other), wanted))
        assertEquals(listOf(Setting.ANSWERING), SettingsSync.stale(inStep.copy(answering = "0,60,music"), wanted))
    }

    /** No messenger switched on, none in the recorder: "" on both sides
     *  ("voipapps=" reads as ""). */
    @Test fun anEmptyListMatchesAnEmptyList() {
        val none = DaemonClient.parseWatch(
            "WATCH 1 since=1 watching=1 looper=ok mode=0 call=0 events=0 lastevent=0 offhooks=0 lastoffhook=0 " +
                "recording=0 voip=0 voiparmed=0 tracking=1 answer=1 greeting=1 " +
                "voipapps= quality=32000 form=stereo answering=1,60,music greetingbytes=96000 greetingsum=1a2b3c4d",
        )!!
        assertEquals("", none.voipList)
        assertEquals(emptyList<Setting>(), SettingsSync.stale(none, wanted.copy(messengers = "")))
    }

    /** A recorder before 1.14 says none of the five: each counts as
     *  differing, and is sent - what every start does anyway. The mode it
     *  has always said. */
    @Test fun aRecorderTooOldToSayIsSentWhatItCannotSay() {
        val old = DaemonClient.parseWatch(
            "WATCH 1 since=1 watching=1 looper=ok mode=0 call=0 events=0 lastevent=0 offhooks=0 lastoffhook=0 " +
                "recording=0 voip=2 voiparmed=1 tracking=1 answer=1 greeting=1",
        )!!
        assertEquals(
            listOf(Setting.MESSENGERS, Setting.QUALITY, Setting.FORM, Setting.GREETING, Setting.ANSWERING),
            SettingsSync.stale(old, wanted),
        )
    }

    /** A new greeting as long as the one before, its sending failed: another
     *  greeting by its sum. By the length alone, until 1.22, it was in step,
     *  and callers went on hearing the old one. */
    @Test fun aGreetingAsLongAsTheOldOneIsAnother() {
        val before = Greeting.idOf(ByteArray(96_000) { 1 })
        val now = Greeting.idOf(ByteArray(96_000) { 2 })
        assertEquals(before.bytes, now.bytes)
        assertEquals(listOf(Setting.GREETING), SettingsSync.stale(inStep.copy(greetingId = before), wanted.copy(greeting = now)))
        assertEquals(emptyList<Setting>(), SettingsSync.stale(inStep.copy(greetingId = now), wanted.copy(greeting = now)))
    }

    /** A recorder of 1.14 to 1.21, still up after an update, says the length
     *  alone: it is gone by, or every look sent it again. */
    @Test fun aRecorderThatSaysTheLengthAloneIsGoneByThat() {
        fun said(greeting: String) = DaemonClient.parseWatch(
            "WATCH 1 since=1 watching=1 looper=ok mode=0 call=0 events=0 lastevent=0 offhooks=0 lastoffhook=0 " +
                "recording=0 voip=2 voiparmed=1 tracking=1 answer=1 greeting=1 " +
                "voipapps=com.viber.voip,com.whatsapp quality=32000 form=stereo answering=1,60,music $greeting",
        )!!
        assertEquals(emptyList<Setting>(), SettingsSync.stale(said("greetingbytes=96000"), wanted))
        assertEquals(listOf(Setting.GREETING), SettingsSync.stale(said("greetingbytes=48000"), wanted))
        assertEquals(emptyList<Setting>(), SettingsSync.stale(said("greetingbytes=0"), wanted.copy(greeting = none)))
        assertEquals(emptyList<Setting>(), SettingsSync.stale(said("greetingbytes=0 greetingsum="), wanted.copy(greeting = none)))
    }

    /** With the answering machine off, a greeting is only dropped - one the
     *  recorder lacks waits for the machine to be switched on, not read and
     *  sent at every revive (1.14's review round 1). */
    @Test fun withTheMachineOffAGreetingIsOnlyDropped() {
        val off = wanted.copy(answering = "0,60,music")
        val stepOff = inStep.copy(answering = "0,60,music")
        assertEquals(emptyList<Setting>(), SettingsSync.stale(stepOff.copy(greetingId = none), off))
        assertEquals(emptyList<Setting>(), SettingsSync.stale(stepOff.copy(greetingId = other), off))
        assertEquals(listOf(Setting.GREETING), SettingsSync.stale(stepOff, off.copy(greeting = none)))
        assertEquals(listOf(Setting.GREETING), SettingsSync.stale(inStep.copy(greetingId = none), wanted))
    }

    /** In the order a push sends them: the greeting before the machine that
     *  plays it. */
    @Test fun allOfThemComeInThePushOrder() {
        val wrong = inStep.copy(
            mode = 2, voipList = "", tracking = false, quality = "64000", form = "mono",
            greetingId = none, answering = "0,60,music",
        )
        assertEquals(Setting.entries.toList(), SettingsSync.stale(wrong, wanted))
    }

    @Test fun theLogSaysWhatWasSentAndWhatWasNotTaken() {
        assertNull(SettingsSync.Outcome(emptyList(), emptyList()).words())
        assertEquals("sent again: mode", SettingsSync.Outcome(listOf(Setting.MODE), emptyList()).words())
        assertEquals(
            "sent again: mode, quality; not taken: quality",
            SettingsSync.Outcome(listOf(Setting.MODE, Setting.QUALITY), listOf(Setting.QUALITY)).words(),
        )
    }
}
