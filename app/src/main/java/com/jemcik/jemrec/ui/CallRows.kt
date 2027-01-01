package com.jemcik.jemrec.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.jemcik.jemrec.R
import com.jemcik.jemrec.calls.CallHistory
import com.jemcik.jemrec.calls.CallHistory.Kind
import com.jemcik.jemrec.calls.CallHistory.Status
import com.jemcik.jemrec.minutesSeconds
import com.jemcik.jemrec.text.dotted
import com.jemcik.jemrec.text.words
import com.jemcik.jemrec.ui.theme.LocalLook
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.memoColors
import com.jemcik.jemrec.ui.theme.multitrackColors

/**
 * A call with no recording, on the Calls tab, in the look's own row - Memo's
 * card, Deck's track, Multitrack's lane - built as a recording's row is
 * (design A of the canvas's "The Calls tab, four ways", the user's choice,
 * 2026-10-23): the photo centred beside three lines, the name, the details,
 * and on the third, where a recording's waveform would be, what became of
 * the call. As tall as a recording's row, so the two kinds sit evenly in one
 * list. A call that has a recording is drawn by RecordingRow itself.
 */
@Composable
internal fun CallRow(call: CallHistory.Call, day: Day) {
    when (LocalLook.current) {
        Look.MEMO -> MemoCallRow(call, day)
        Look.DECK -> DeckCallRow(call, day)
        Look.MULTITRACK -> MultitrackCallRow(call, day)
    }
}

/** Whether nobody answered: missed, declined, blocked, voicemail - marked in
 *  the error colour. Not a call answered on another device (Kind.OTHER):
 *  "not incoming and not outgoing" took that in too, and drew it red. */
internal fun unanswered(call: CallHistory.Call) = call.kind in UNANSWERED

private val UNANSWERED = setOf(Kind.MISSED, Kind.DECLINED, Kind.BLOCKED, Kind.VOICEMAIL)

/** The details, as RowMeta's for a phone call: which way, a phone, when. */
@Composable
private fun CallMeta(call: CallHistory.Call, day: Day, style: TextStyle, tint: Color) {
    DetailsLine(
        style, tint,
        incoming = call.incoming,
        phone = true,
        time = timeUnder(day, call.at),
        arrowTint = if (unanswered(call)) MaterialTheme.colorScheme.error else tint,
        arrowWords = kindWord(call),
    )
}

/**
 * The third line: what became of the call - and its mark, where it has one:
 * a warning for what should not have happened, the not-recorded mark for a
 * call left unrecorded by a setting or a rule, the message mark for the
 * answering machine's, the bin for a recording since deleted. In the error
 * colour for a call nobody answered and for what should not have happened.
 * At least as tall as a recording's waveform line, Keep and Share included
 * (ThirdLineHeight).
 */
@Composable
private fun Outcome(call: CallHistory.Call, style: TextStyle, tint: Color) {
    val error = MaterialTheme.colorScheme.error
    val alarming = call.status == Status.NOT_RECORDED || call.status == Status.GREETING_FAILED
    val color = if (alarming || (call.status == Status.NOT_CONNECTED && unanswered(call))) error else tint
    Row(
        Modifier.fillMaxWidth().heightIn(min = ThirdLineHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        outcomeMark(call)?.let { Icon(it, contentDescription = null, tint = color, modifier = Modifier.size(16.dp)) }
        // As many lines as it takes: held to one, Deck cut two of these in
        // English and 19 in the translations, for a call of 12:34 at 360 dp,
        // and nearly all at twice the text size (1.26, CallStatusLinesTest).
        Text(outcomeWords(call), style = style, color = color)
    }
}

private fun outcomeMark(call: CallHistory.Call): ImageVector? = when (call.status) {
    Status.NOT_RECORDED, Status.GREETING_FAILED -> Icons.Filled.Warning
    Status.SKIPPED, Status.TOO_SHORT, Status.RECORDING_OFF, Status.PHONE_CALLS_OFF, Status.ASK_FIRST, Status.NO_RECORDING -> CallIcons.NotRecorded
    Status.GREETING_HANGUP, Status.HUNG_UP_BY_YOU, Status.TEST_CALL -> messageIcon
    Status.IN_TRASH, Status.DELETED -> Icons.Filled.Delete
    Status.RECORDED, Status.PENDING, Status.NOT_CONNECTED, Status.OUT_OF_REACH -> null
}

/** What became of the call, in a few words, with how long it was where it
 *  connected: "3:12 · Recording was off". */
internal fun outcomeWords(call: CallHistory.Call): String =
    dotted(listOfNotNull(callLength(call.seconds).takeIf { call.status != Status.NOT_CONNECTED }, statusWords(call)))

/** What became of a call with no recording, in a few words. */
private fun statusWords(call: CallHistory.Call): String = when (call.status) {
    Status.RECORDED -> ""
    Status.GREETING_HANGUP -> words(R.string.call_hung_up)
    // The caller's, beside it, is missed in the call log and drawn so: the
    // words say who, or two rows read the same with two arrows (the Honor,
    // 2026-12-06). As long as the caller's: "You hung up during the
    // greeting" was cut short in Deck and Multitrack on the Honor's 359 dp
    // (the user chose these words, 2026-12-06).
    Status.HUNG_UP_BY_YOU -> words(R.string.call_hung_up_by_you)
    Status.GREETING_FAILED -> words(R.string.call_greeting_failed)
    Status.TEST_CALL -> words(R.string.call_test)
    Status.IN_TRASH -> words(R.string.call_in_trash)
    Status.DELETED -> words(R.string.call_deleted)
    Status.OUT_OF_REACH -> words(R.string.call_out_of_reach)
    Status.SKIPPED -> words(R.string.call_left_out)
    Status.TOO_SHORT -> words(R.string.call_too_short)
    Status.PENDING -> words(R.string.call_pending)
    Status.RECORDING_OFF -> words(R.string.call_recording_off)
    Status.PHONE_CALLS_OFF -> words(R.string.call_phone_calls_off)
    Status.ASK_FIRST -> words(R.string.call_ask_first)
    Status.NOT_RECORDED -> words(R.string.call_not_recorded)
    Status.NO_RECORDING -> words(R.string.call_no_recording)
    Status.NOT_CONNECTED -> kindWord(call)
}

private fun kindWord(call: CallHistory.Call): String = when (call.kind) {
    Kind.INCOMING -> words(R.string.call_incoming)
    Kind.OUTGOING -> if (call.status == Status.NOT_CONNECTED) words(R.string.call_no_answer) else words(R.string.call_outgoing)
    Kind.MISSED -> words(R.string.call_missed)
    Kind.DECLINED -> words(R.string.call_declined)
    Kind.BLOCKED -> words(R.string.call_blocked)
    Kind.VOICEMAIL -> words(R.string.call_voicemail)
    Kind.OTHER -> words(R.string.call_elsewhere)
}

/** "3:21", from the call log's seconds. */
internal fun callLength(seconds: Int): String = minutesSeconds(seconds.toLong())

@Composable
private fun MemoCallRow(call: CallHistory.Call, day: Day) {
    val c = memoColors()
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.memoCard(c.card, c.cardEdge)) {
        RowHead(
            modifier = Modifier.memoHead(),
            avatar = { CallerAvatar(call.label, call.photo, size = RowPhoto) },
        ) {
            NameLine(call.label, call.favorite, MaterialTheme.typography.bodyLarge)
            CallMeta(call, day, MaterialTheme.typography.bodySmall, scheme.onSurfaceVariant)
            Outcome(call, MaterialTheme.typography.bodySmall, scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DeckCallRow(call: CallHistory.Call, day: Day) {
    val scheme = MaterialTheme.colorScheme
    val mono = deckMono
    RowHead(
        modifier = Modifier.deckTrack(),
        avatar = { CallerAvatar(call.label, call.photo, size = RowPhoto) },
    ) {
        NameLine(call.label, call.favorite, MaterialTheme.typography.bodyLarge)
        CallMeta(call, day, mono, scheme.onSurfaceVariant)
        Outcome(call, mono, scheme.onSurfaceVariant)
    }
}

/**
 * Multitrack: the lane of a call with no recording holds an empty clip - an
 * outline in the caller's colour, dashed, with nothing inside: a region where
 * no audio was laid down.
 */
@Composable
private fun MultitrackCallRow(call: CallHistory.Call, day: Day) {
    val c = multitrackColors()
    val hue = hueFor(call.label, c)
    RowHead(
        modifier = Modifier.multitrackLane(c).multitrackRow(),
        avatar = {
            CallerAvatar(call.label, call.photo, size = RowPhoto, container = hue.copy(alpha = c.tint), content = hue, edge = hue.copy(alpha = c.edge))
        },
        gap = 10.dp,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    val line = 1.dp.toPx()
                    val dash = 4.dp.toPx()
                    drawRoundRect(
                        color = hue.copy(alpha = c.edge),
                        topLeft = Offset(line / 2, line / 2),
                        size = Size(size.width - line, size.height - line),
                        cornerRadius = CornerRadius(8.dp.toPx()),
                        style = Stroke(width = line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash * 0.75f))),
                    )
                }
                .padding(MultitrackClipPadding),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            NameLine(call.label, call.favorite, multitrackName.copy(color = c.text))
            CallMeta(call, day, multitrackMono, c.muted)
            Outcome(call, multitrackMono, c.muted)
        }
    }
}
