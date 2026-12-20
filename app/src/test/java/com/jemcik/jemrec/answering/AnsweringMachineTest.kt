package com.jemcik.jemrec.answering

import com.jemcik.jemrec.answering.AnsweringMachine.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The answering machine's ring-time decision: every doubt is a "no". */
class AnsweringMachineTest {

    private fun ringing(
        enabled: Boolean = true,
        greeting: Boolean = true,
        recorderOn: Boolean = true,
        trackingOn: Boolean = true,
        otherCalls: Int = 0,
        roaming: Boolean = false,
        rulesKeep: Boolean? = true,
        dndSilences: Boolean = false,
        delay: Int = 20,
        dndShort: Boolean = true,
        simAllowed: Boolean = true,
    ) = AnsweringMachine.Ringing(
        enabled, greeting, recorderOn, trackingOn, otherCalls, roaming, rulesKeep, dndSilences, delay, dndShort, simAllowed,
    )

    private fun no(r: AnsweringMachine.Ringing) = assertTrue("$r", AnsweringMachine.decide(r) is Decision.No)

    @Test fun answersAfterTheDelay() {
        assertEquals(Decision.Answer(20), AnsweringMachine.decide(ringing()))
        assertEquals(Decision.Answer(5), AnsweringMachine.decide(ringing(delay = 5)))
    }

    @Test fun doNotDisturbAnswersAfterTwoRings() {
        assertEquals(Decision.Answer(AnsweringMachine.DND_DELAY), AnsweringMachine.decide(ringing(dndSilences = true)))
        // "The same delay" chosen: DND changes nothing.
        assertEquals(Decision.Answer(20), AnsweringMachine.decide(ringing(dndSilences = true, dndShort = false)))
        // Never later than the user's own delay.
        assertEquals(Decision.Answer(5), AnsweringMachine.decide(ringing(dndSilences = true, delay = 5)))
    }

    /** Chosen, only a caller known to be a stranger: one who cannot be told
     *  from a contact - no permission, a lookup that failed - rings on. */
    @Test fun aStrangerIsAnsweredAtOnceWhenChosen() {
        fun answer(strangersAtOnce: Boolean, known: Boolean?, dnd: Boolean = false) =
            AnsweringMachine.decide(ringing(dndSilences = dnd).copy(strangersAtOnce = strangersAtOnce, known = known))
        assertEquals(Decision.Answer(0), answer(strangersAtOnce = true, known = false))
        assertEquals(Decision.Answer(20), answer(strangersAtOnce = true, known = true))
        assertEquals(Decision.Answer(20), answer(strangersAtOnce = true, known = null))
        assertEquals(Decision.Answer(20), answer(strangersAtOnce = false, known = false))
        // Do Not Disturb's two rings are for whoever is left.
        assertEquals(Decision.Answer(0), answer(strangersAtOnce = true, known = false, dnd = true))
        assertEquals(Decision.Answer(AnsweringMachine.DND_DELAY), answer(strangersAtOnce = true, known = true, dnd = true))
        assertEquals(Decision.Answer(AnsweringMachine.DND_DELAY), answer(strangersAtOnce = true, known = null, dnd = true))
    }

    /** At once changes when, never whether. */
    @Test fun aStrangerIsStillNotAnsweredWhereNobodyIs() {
        val stranger = ringing().copy(strangersAtOnce = true, known = false)
        no(stranger.copy(enabled = false))
        no(stranger.copy(greeting = false))
        no(stranger.copy(recorderOn = false))
        no(stranger.copy(trackingOn = false))
        no(stranger.copy(otherCalls = 1))
        no(stranger.copy(otherAppCall = true))
        no(stranger.copy(emergencyCallback = true))
        no(stranger.copy(emergencyPaused = true))
        no(stranger.copy(roaming = true))
        no(stranger.copy(simAllowed = false))
        no(stranger.copy(rulesKeep = false))
        no(stranger.copy(rulesKeep = null))
    }

    @Test fun everyDoubtIsANo() {
        no(ringing(enabled = false))
        no(ringing(greeting = false))
        no(ringing(recorderOn = false))
        no(ringing(trackingOn = false))
        no(ringing(otherCalls = 1))
        // On WhatsApp or in a meeting: not a Telecom call, but a call.
        no(ringing().copy(otherAppCall = true))
        no(ringing(roaming = true))
        no(ringing(rulesKeep = false))
        // Recording keeps a call it cannot place; answering does not.
        no(ringing(rulesKeep = null))
        no(ringing(simAllowed = false))
    }

    @Test fun neverAnEmergencyCallback() {
        // Marked as one by the network or the phone: never answered.
        no(ringing().copy(emergencyCallback = true))
        // A day after the user called an emergency number, no call is: the
        // callback could come from any number.
        no(ringing().copy(emergencyPaused = true))
    }

    @Test fun theRecorderReadsTheWire() {
        assertEquals("1,60,music", AnsweringMachine.wire(on = true, longest = 60, route = "music"))
        assertEquals("0,120,screening", AnsweringMachine.wire(on = false, longest = 120, route = "screening"))
        // No limit is 0, as the recorder's AnswerSettings reads it.
        assertEquals("1,0,music", AnsweringMachine.wire(on = true, longest = AnsweringMachine.NO_LIMIT, route = "music"))
    }
}
