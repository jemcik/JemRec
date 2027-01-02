package com.jemcik.jemrec.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.jemcik.jemrec.R
import com.jemcik.jemrec.playback.Output
import com.jemcik.jemrec.playback.PlaySpeed
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.appCall
import com.jemcik.jemrec.text.whole
import com.jemcik.jemrec.text.words
import com.jemcik.jemrec.ui.theme.DeckColors
import com.jemcik.jemrec.ui.theme.JemRecColors
import com.jemcik.jemrec.ui.theme.LocalLook
import com.jemcik.jemrec.ui.theme.Look
import com.jemcik.jemrec.ui.theme.LookFonts
import com.jemcik.jemrec.ui.theme.MultitrackColors
import com.jemcik.jemrec.ui.theme.deckColors
import com.jemcik.jemrec.ui.theme.memoColors
import com.jemcik.jemrec.ui.theme.multitrackColors
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What a recording's row can ask for: playing it, seeking and stopping,
 * keeping and sharing it, and selecting it. MainViewModel's, in the app; a
 * picture's rows (ThemePreview) take [None], as they take no taps. A row
 * gets this and the state it draws, not the whole view model.
 */
interface RowEvents {
    fun play(recording: Recording)
    fun seekTo(ms: Int)

    /** Where the sound of the recording playing is now, for the playhead's
     *  every frame; null when nothing can say - the row then draws what its
     *  state says. */
    fun positionNow(): Int? = null
    fun stopPlaying()

    /** The player's button: the earpiece, or back to the speaker. */
    fun chooseOutput(output: Output)

    /** The player's speed button (SpeedSheet). */
    fun chooseSpeed()
    fun toggleKept(recording: Recording)
    fun share(recording: Recording)

    /** The player's ⓘ: what this recording is (DetailsSheet). */
    fun details(recording: Recording)
    fun startSelecting(recording: Recording)
    fun toggleSelected(recording: Recording)

    /** Asks for nothing: a picture's rows. */
    object None : RowEvents {
        override fun play(recording: Recording) = Unit
        override fun seekTo(ms: Int) = Unit
        override fun stopPlaying() = Unit
        override fun chooseOutput(output: Output) = Unit
        override fun chooseSpeed() = Unit
        override fun toggleKept(recording: Recording) = Unit
        override fun share(recording: Recording) = Unit
        override fun details(recording: Recording) = Unit
        override fun startSelecting(recording: Recording) = Unit
        override fun toggleSelected(recording: Recording) = Unit
    }
}

/**
 * One recording in the list, as the look draws it: Memo a card, Deck a
 * recorder's track, Multitrack an editor's lane - and in each the same three
 * lines beside the photo: the name, the details, then the waveform with the
 * length, Keep and Share at its end. Design A of the canvas's "Recordings
 * list, four ways", with player 1 of "The player, three ways" - the user's
 * choices, 2026-10-23, for one layout in all three looks and more room for
 * the name.
 *
 * WHAT THE ROW DID BEFORE, AND WHERE EACH NOW IS:
 * - a tap plays, a long press starts selecting, and while selecting a tap
 *   picks: rowTaps, the same in every look;
 * - the photo, flipping to a tick, and tapped to select: RowAvatar - now in
 *   every look and in the player too, where it used to become the play key;
 * - the name or number, with the contact's favourite star: RowName, now with
 *   the whole width of its line;
 * - direction, message, messenger app, time - each giving way in order when
 *   short of room: RowMeta, now with a phone for a phone call, and in
 *   Multitrack too, which said the kind in words and the time over the photo;
 * - a play mark by the length, a pause mark on the one playing, neither
 *   while selecting: PlayLength;
 * - Keep and Share, gone while selecting: RowActions, now at the end of the
 *   waveform's line;
 * - at least 64dp tall, selecting or not; the playing one tinted, not while
 *   selecting;
 * - the player under the one playing, with its waveform (or the slider
 *   until that is worked out) and a way to fold it: each look's player, now
 *   the card's whole width, its play key at the head of a bar with the time,
 *   Keep, Share and the fold.
 * Dropped, at the user's word: Multitrack's clips as long as their calls -
 * every clip is full width now, so none gives up room for its name.
 */
@Composable
internal fun RecordingRow(recording: Recording, day: Day, state: UiState, events: RowEvents) {
    when (LocalLook.current) {
        Look.MEMO -> MemoRow(recording, day, state, events)
        Look.DECK -> DeckRow(recording, day, state, events)
        Look.MULTITRACK -> MultitrackRow(recording, day, state, events)
    }
}

/**
 * Whether the rows may start a selection: not on the Calls tab, which has
 * none - there a recorded call's row is its Recordings row in every other
 * way, and a long press or a tap on its photo would start a selection with
 * no toolbar to act on it.
 */
internal val LocalRowsSelectable = staticCompositionLocalOf { true }

/**
 * Whether this row is where its recording's player opens. Always, but on
 * the Calls tab, where a call that came in during another's recording (call
 * waiting) shares it: there the player opens under one of their rows (the
 * topmost), not both - each opened its own, two seek bars for one playback.
 * The other row shows the recording playing, tinted, as any current row.
 */
internal val LocalPlayerHere = staticCompositionLocalOf { true }

/** What a tap means: play - or, selecting, pick; a long press starts
 *  selecting, as Material's selection pattern has it: "On touch devices,
 *  select an item by pressing and holding it" (m1.material.io, Patterns >
 *  Selection, read 2026-10-23). Which is why a long press is not a menu.
 *  Not @ReadOnlyComposable: its lambdas are cached in slots, which need a
 *  group of their own (instructionTap, HeaderParts). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.rowTaps(recording: Recording, state: UiState, events: RowEvents): Modifier {
    val haptics = LocalHapticFeedback.current
    if (!LocalRowsSelectable.current) {
        return clickable(onClickLabel = words(R.string.row_play_action)) { haptics.tap(); events.play(recording) }
    }
    // Selecting, the row says whether it is picked - TalkBack's "Selected" -
    // and what a tap does to it: the custom control's own state, as Android
    // asks (Compose accessibility, semantics). Until 1.2 every row said
    // "Select", picked or not; only a picked row's photo said "Selected".
    val picked = state.selecting && recording.name in state.selected
    val selection = if (state.selecting) {
        semantics { selected = picked; stateDescription = if (picked) words(R.string.row_selected) else words(R.string.row_not_selected) }
    } else {
        this
    }
    return selection.combinedClickable(
        onClickLabel = if (state.selecting) (if (picked) words(R.string.row_deselect) else words(R.string.row_select)) else words(R.string.row_play_action),
        onLongClickLabel = if (state.selecting) (if (picked) words(R.string.row_deselect) else words(R.string.row_select)) else words(R.string.row_start_selecting),
        onClick = {
            if (state.selecting) {
                haptics.toggle(recording.name !in state.selected)
                events.toggleSelected(recording)
            } else {
                haptics.tap()
                events.play(recording)
            }
        },
        onLongClick = {
            if (state.selecting) {
                haptics.toggle(recording.name !in state.selected)
                events.toggleSelected(recording)
            } else {
                haptics.longPress()
                events.startSelecting(recording)
            }
        },
    )
}

/** The photo: tapped, it selects the row (the Gmail split - the photo
 *  selects, the row plays), and it turns over to a tick when picked. */
@Composable
internal fun RowAvatar(
    recording: Recording,
    state: UiState,
    events: RowEvents,
    container: Color = MaterialTheme.colorScheme.secondary,
    content: Color = MaterialTheme.colorScheme.onSecondary,
    edge: Color? = null,
) {
    val haptics = LocalHapticFeedback.current
    val size = RowPhoto
    if (!LocalRowsSelectable.current) {
        CallerAvatar(recording.caller, recording.callerPhoto, size, container, content, edge)
        return
    }
    val selected = recording.name in state.selected
    SelectableAvatar(recording.caller, recording.callerPhoto, selected, size, container, content, edge) {
        if (state.selecting) {
            haptics.toggle(!selected)
            events.toggleSelected(recording)
        } else {
            haptics.longPress()
            events.startSelecting(recording)
        }
    }
}

/** The contact's name, or the number; the address book's favourite star -
 *  read-only, not something to toggle here. */
@Composable
internal fun RowName(recording: Recording, style: TextStyle) {
    NameLine(recording.caller ?: recording.whenLabel, recording.callerFavorite, style)
}

/** A row's name line, with the favourite star: a recording's (RowName) and
 *  a call's on the Calls tab, so the two kinds, side by side there, are one
 *  line - the Calls tab's was a copy of it. */
@Composable
internal fun NameLine(label: String, favorite: Boolean, style: TextStyle) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            whole(label),
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (favorite) {
            Icon(
                Icons.Filled.Star,
                contentDescription = words(R.string.row_favourite),
                tint = JemRecColors.favorite,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * The line under the name, the same in every look: direction, how the call
 * came - a phone for a phone call, the messenger's own icon for one of
 * theirs, so every call's row says it and not only the messengers' (the
 * user, 2026-10-23) - a message's mark, when, and for a call recorded in parts
 * which part ("Part 1 of 2", PartNumbers). The time gives way first when
 * room is short (see YieldingRow), the part before it, the app's name in
 * words, where its icon cannot be had, before both. The length is not here:
 * it ends the waveform's line.
 */
@Composable
internal fun RowMeta(recording: Recording, day: Day, style: TextStyle, tint: Color) {
    // Which app, by its own icon - unless the headline already says it
    // ("Viber call").
    val app = recording.app?.takeIf { recording.caller != appCall(it) }
    val appIcon = recording.parsedName?.app
        ?.takeIf { app != null }
        ?.let { rememberAppIcon(packagesForTag(it), 16.dp) }
    DetailsLine(
        style, tint,
        // No arrow where the direction is not known (a messenger call whose
        // app did not say).
        incoming = recording.incoming.takeIf { recording.directionKnown },
        // No phone either on a file that says nothing of a call.
        phone = recording.phoneCall,
        appIcon = appIcon,
        appName = app,
        message = recording.message,
        part = recording.partOf?.let { words(R.string.row_part, it.index, it.of) },
        // With no caller the headline already is the date.
        time = if (recording.caller != null) {
            (recording.shownAt ?: recording.startedAtMillis)?.let { timeUnder(day, it) } ?: recording.whenLabel
        } else {
            null
        },
    )
}

/**
 * A row's details line - which way, a phone or the messenger's icon, the
 * answering machine's mark, when, which part - giving way in a set order
 * when short of room (YieldingRow): a recording's (RowMeta) and an
 * unrecorded call's on the Calls tab (CallMeta), so the two kinds, side by
 * side there, are one line - the call's was a copy in a plain row, and broke
 * otherwise at large text. [arrowTint] and [arrowWords] are the call's: red, and its kind, for
 * one nobody answered.
 */
@Composable
internal fun DetailsLine(
    style: TextStyle,
    tint: Color,
    incoming: Boolean?,
    phone: Boolean,
    time: String?,
    arrowTint: Color = tint,
    arrowWords: String? = null,
    appIcon: ImageBitmap? = null,
    appName: String? = null,
    message: Boolean = false,
    part: String? = null,
) {
    YieldingRow(gap = 4.dp) {
        if (incoming != null) {
            if (arrowWords != null) {
                DirectionArrow(incoming, tint = arrowTint, description = arrowWords)
            } else {
                DirectionArrow(incoming, tint = arrowTint)
            }
        }
        if (phone) {
            Icon(Icons.Filled.Call, contentDescription = words(R.string.row_phone_call), tint = tint, modifier = Modifier.size(14.dp))
        }
        if (appIcon != null) Image(appIcon, contentDescription = appName, modifier = Modifier.size(16.dp))
        if (message) {
            Icon(messageIcon, contentDescription = words(R.string.row_message), tint = tint, modifier = Modifier.size(16.dp))
        }
        if (time != null) {
            Text(
                time,
                style = style,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.layoutId(GivesWay(order = 3)),
            )
        }
        if (part != null) {
            Text(
                "· $part",
                style = style,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.layoutId(GivesWay(order = 2, atLeast = 40.dp)),
            )
        }
        val app = appName
        if (app != null && appIcon == null) {
            Text(
                "· $app",
                style = style,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.layoutId(GivesWay(order = 1, atLeast = 40.dp)),
            )
        }
    }
}

/**
 * The length, with the play mark that says the row plays and for how long -
 * the pause mark on the one playing; neither while selecting, where a tap
 * picks the row instead.
 */
@Composable
internal fun PlayLength(recording: Recording, state: UiState, style: TextStyle, tint: Color, mark: Color = JemRecColors.play) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (!state.selecting) {
            if (state.playingName == recording.name && state.playing) {
                PauseGlyph(tint = mark, size = 13.dp)
            } else {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = mark, modifier = Modifier.size(15.dp))
            }
        }
        Text(recording.durationLabel, style = style, color = tint, maxLines = 1, softWrap = false)
    }
}

/**
 * An icon button [size] across, its ripple round. The rows' Keep and Share
 * are 36dp, under Android's 48dp touch-target advice
 * (developer.android.com, "Make apps more accessible"): the user chose the
 * room for the name over the full size (2026-10-23). The player's are 40dp:
 * Material's icon button DRAWN size - its touch target is 48dp all the same
 * (minimumInteractiveComponentSize), which these, plain clickables, do not
 * keep. Until 1.2 this said 40dp was Material's size; whether to give them the
 * 48dp target, which moves the player's layout, is the user's to decide (the
 * practice audit, 2026-11-17).
 */
@Composable
private fun SmallIconButton(onClick: () -> Unit, size: Dp, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Keep and Share, in [tint] - Keep in [kept] once kept. Keep is the mark
 *  itself, filled when kept. Delete is not here: it lives in selection, a
 *  deliberate step. */
@Composable
internal fun RowActions(recording: Recording, events: RowEvents, tint: Color, kept: Color, size: Dp = 36.dp) {
    val haptics = LocalHapticFeedback.current
    Row {
        SmallIconButton({ haptics.tap(); events.toggleKept(recording) }, size) {
            Icon(
                if (recording.kept) KeepIcons.Kept else KeepIcons.NotKept,
                contentDescription = if (recording.kept) words(R.string.row_kept) else words(R.string.row_keep),
                tint = if (recording.kept) kept else tint,
                modifier = Modifier.size(20.dp),
            )
        }
        SmallIconButton({ haptics.tap(); events.share(recording) }, size) {
            Icon(Icons.Filled.Share, contentDescription = words(R.string.row_share), tint = tint, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * The playing card's corner, at the end of its name and details - the
 * player's own bar has no room left at 360dp: the earpiece button, offered
 * while the phone has an earpiece and no headphones are in (EarWatch), the
 * speed, and Details. The earpiece is first, as the others are always there:
 * headphones going in or out then move nothing. After the name, as little as
 * can be: an icon has 10dp of nothing round it in its button, where "1.25x"
 * has none. With 12dp here in front of those ten, "Olivia Bennett" and its
 * star were cut for the speed's button (the Honor in Memo, 2027-01-02).
 */
@Composable
private fun PlayerCorner(recording: Recording, state: UiState, events: RowEvents, tint: Color, on: Color) {
    val haptics = LocalHapticFeedback.current
    Row(Modifier.padding(start = if (state.earpieceOffered) 2.dp else 8.dp)) {
        if (state.earpieceOffered) EarpieceButton(state.earpiece, events, tint, on)
        SpeedButton(state.playSpeed, state.skipSilence, events, tint, on)
        SmallIconButton({ haptics.tap(); events.details(recording) }, 40.dp) {
            Icon(Icons.Outlined.Info, contentDescription = words(R.string.row_details), tint = tint, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * The earpiece, or back to the loudspeaker. It shows where the recording
 * plays: a loudspeaker in [tint], or an ear in [on] at the earpiece; a tap
 * moves it to the other. Raising the phone does the same by itself
 * (AtTheEar); this is for a phone without a proximity sensor, one set off by
 * a hand, or Loudspeaker in Settings' "Play recordings".
 */
@Composable
private fun EarpieceButton(earpiece: Boolean, events: RowEvents, tint: Color, on: Color) {
    val haptics = LocalHapticFeedback.current
    SmallIconButton({ haptics.tap(); events.chooseOutput(if (earpiece) Output.SPEAKER else Output.EARPIECE) }, 40.dp) {
        Icon(
            if (earpiece) EarpieceIcons.Ear else EarpieceIcons.Loudspeaker,
            contentDescription = if (earpiece) {
                words(R.string.row_on_earpiece)
            } else {
                words(R.string.row_on_speaker)
            },
            tint = if (earpiece) on else tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * How fast it plays, as "1.5x": a tap opens SpeedSheet. In [tint] when as
 * recorded; in [on] when not - faster, slower, or its long pauses skipped,
 * which 1x alone would not say. Forty dp as its neighbours, and wider for a
 * larger font rather than cut.
 */
@Composable
private fun SpeedButton(speed: PlaySpeed, skipSilence: Boolean, events: RowEvents, tint: Color, on: Color) {
    val haptics = LocalHapticFeedback.current
    val label = speedLabel(speed)
    val says = if (skipSilence) words(R.string.row_speed_skipping, label) else words(R.string.row_speed, label)
    Box(
        Modifier
            .defaultMinSize(40.dp, 40.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button) { haptics.tap(); events.chooseSpeed() }
            .clearAndSetSemantics { contentDescription = says; role = Role.Button; onClick { events.chooseSpeed(); true } },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = when (LocalLook.current) {
                Look.MEMO -> MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
                Look.DECK -> deckMono.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Look.MULTITRACK -> multitrackMono.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
            },
            color = if (speed == PlaySpeed.AS_RECORDED && !skipSilence) tint else on,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** [recording] is the one loaded, playing or paused - not while selecting,
 *  which stops it and has a tint of its own. */
private fun isCurrent(recording: Recording, state: UiState) = !state.selecting && state.playingName == recording.name

/** Whether [recording]'s player shows under this row: it is loaded, known
 *  long, the list is not selecting - where the row's taps pick instead -
 *  and the player opens here (LocalPlayerHere). */
@Composable
@ReadOnlyComposable
private fun playerShows(recording: Recording, state: UiState) =
    LocalPlayerHere.current && !state.selecting && state.playingName == recording.name && state.durationMs > 0

/**
 * The photo, centred beside the row's lines: three of them, or - playing -
 * the name and details, with the player under both. Centred, not at the
 * top, at the user's word: the photo is the row's, not its first line's.
 */
@Composable
internal fun RowHead(
    avatar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    gap: Dp = 12.dp,
    apart: Dp = LINES_APART,
    lines: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        avatar()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(apart), content = lines)
    }
}

/** Between a row's lines. */
internal val LINES_APART = 2.dp

/**
 * A recording's lines in a row's head: [name] and [meta], and under them
 * [line] while the player is not open - or, open, [corner] beside them. The
 * line is under the corner, not beside it: as the corner came, the line was
 * at once that much narrower, its buttons a thumb's width to the side.
 */
@Composable
private fun Lines(
    player: PlayerOpening,
    name: @Composable () -> Unit,
    meta: @Composable () -> Unit,
    corner: @Composable () -> Unit,
    line: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LINES_APART)) {
            name()
            meta()
        }
        player.Corner(corner)
    }
    player.Line(line)
}

/**
 * The third line: the row's waveform across, then [length] - and, not while
 * selecting, Keep and Share. The waveform gives way to them: it is the line
 * the room was taken from, so the name and details keep all of theirs.
 */
@Composable
private fun WaveLine(
    recording: Recording,
    state: UiState,
    events: RowEvents,
    wave: Color,
    tint: Color,
    kept: Color,
    length: @Composable () -> Unit,
) {
    // As tall selecting as not: without Keep and Share the line would be
    // shorter, and every row would shrink - the list lurching - as
    // selection starts.
    Row(
        Modifier.fillMaxWidth().heightIn(min = ThirdLineHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val levels = rememberRowLevels(recording)
        Box(Modifier.weight(1f).height(16.dp)) {
            if (levels != null) MiniWave(levels, wave, Modifier.fillMaxSize())
        }
        length()
        if (!state.selecting) RowActions(recording, events, tint, kept)
    }
}

/**
 * The waveform the player seeks with, or the plain slider until it is worked
 * out; [onDrag] has where a drag is, for the time shown with it.
 */
@Composable
private fun Seeker(
    state: UiState,
    events: RowEvents,
    dragging: Int?,
    onDrag: (Int?) -> Unit,
    played: Color,
    rest: Color,
    head: Color,
    modifier: Modifier = Modifier,
) {
    val waveform = state.waveform
    if (waveform != null) {
        WaveformScrubber(
            levels = waveform,
            positionMs = dragging ?: state.positionMs,
            durationMs = state.durationMs,
            onDrag = onDrag,
            onSeek = { events.seekTo(it) },
            modifier = modifier,
            played = played,
            rest = rest,
            head = head,
            playing = state.playing && dragging == null,
            positionNow = events::positionNow,
            speed = state.playSpeed.times,
        )
    } else {
        // Where the drag is, read when it ends. A tap, and TalkBack's adjust,
        // call onValueChange and onValueChangeFinished in one go (material3
        // 1.4.0), before [dragging] - this composition's value - can change:
        // reading that, a tap never sought.
        val pending = remember { mutableStateOf<Int?>(null) }
        val drag by rememberUpdatedState(onDrag)
        val asked by rememberUpdatedState(events)
        // The waveform can arrive mid-drag and take the slider's place; the
        // drag then never ends here, and the row's dragging stayed set - the
        // clock frozen, the seek lost. It ends as the slider goes instead.
        DisposableEffect(Unit) {
            onDispose {
                pending.value?.let {
                    asked.seekTo(it)
                    pending.value = null
                    drag(null)
                }
            }
        }
        // What material3 1.5's deprecated value overload does inside (its
        // bytecode): a state given the value each composition, and the change
        // passed straight on - the drag comes back as [dragging]. Its value is
        // a share of the recording: with a range in milliseconds the state was
        // made again as the length changed, the session's after the list's
        // (Playback.play), and let go of a finger already on it.
        val length by rememberUpdatedState(state.durationMs)
        val slider = remember { SliderState(0f, 0, 0f..1f) }
        slider.value = if (length > 0) ((dragging ?: state.positionMs).toFloat() / length).coerceIn(0f, 1f) else 0f
        LeftToRight {
            // As tall as the waveform that takes its place: 4dp taller, it
            // moved the row's controls and every row under them as it went.
            Slider(
                state = slider,
                onValueChange = { share ->
                    val at = (share * length).roundToInt()
                    pending.value = at
                    onDrag(at)
                },
                onValueChangeFinished = {
                    pending.value?.let { events.seekTo(it) }
                    pending.value = null
                    onDrag(null)
                },
                colors = SliderDefaults.colors(thumbColor = head, activeTrackColor = played, inactiveTrackColor = rest),
                modifier = modifier.height(SeekerHeight),
            )
        }
    }
}

/**
 * Play or pause, as a key of the look's own shape at the head of the
 * player's bar - Memo's rounded square, Deck's key, Multitrack's transport
 * button. Never a circle in the photo's place, as it was: the user found it
 * out of line with the photos around it (2026-10-23). Each look gives it
 * corners that follow its card's - the card's radius less the room between
 * them - and as much room below it as beside it, at the user's word.
 * [modifier] is the key's face: its shape and ground, and whatever else the
 * look's keys have - Deck's edge and lower lip (deckKey).
 */
@Composable
private fun PlayKey(
    state: UiState,
    recording: Recording,
    events: RowEvents,
    width: Dp,
    height: Dp,
    ink: Color,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val playing = state.playing && state.playingName == recording.name
    val says = if (playing) words(R.string.row_pause) else words(R.string.row_play)
    Box(
        modifier
            .size(width, height)
            .clickable(onClickLabel = says) { haptics.tap(); events.play(recording) }
            .semantics { contentDescription = says },
        contentAlignment = Alignment.Center,
    ) {
        // The marks in proportion to the key, so a smaller key is not a
        // crowded one.
        if (playing) {
            PauseGlyph(tint = ink, size = height * 0.5f)
        } else {
            Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = ink, modifier = Modifier.size(height * 0.62f))
        }
    }
}

/**
 * The player's bar, under its waveform: [key] first, then [time], then
 * Keep, Share and the fold - the controls the row has, and one more.
 */
@Composable
private fun TransportBar(
    recording: Recording,
    events: RowEvents,
    tint: Color,
    kept: Color,
    key: @Composable () -> Unit,
    time: @Composable RowScope.() -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        key()
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, content = time)
        Row {
            RowActions(recording, events, tint, kept, size = 40.dp)
            SmallIconButton({ haptics.tap(); events.stopPlaying() }, 40.dp) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = words(R.string.row_collapse), tint = tint)
            }
        }
    }
}

// THE FRAMES: each look's, a recording's row and a call's alike - on the
// Calls tab the two kinds sit in one list, and the call rows' copies of these
// had to be kept in step by hand.

/** The photo beside a row's lines, in every look and both kinds of row. */
internal val RowPhoto = 40.dp

/** A row's third line, at least: the waveform with Keep and Share, or an
 *  unrecorded call's outcome (CallRows' Outcome), so the two kinds of row
 *  are one height. */
internal val ThirdLineHeight = 36.dp

private val MemoCard = RoundedCornerShape(20.dp)

/** Memo's card, [ground] on its [edge]. */
internal fun Modifier.memoCard(ground: Color, edge: Color): Modifier =
    padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(MemoCard).background(ground).border(1.dp, edge, MemoCard)

/** Where the photo and lines sit in Memo's card - [bottom] more over a
 *  player - with [taps] over all of it. */
internal fun Modifier.memoHead(taps: Modifier = Modifier, bottom: Dp = 4.dp): Modifier =
    then(taps).padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = bottom)

/** A row is at least this tall. */
private val RowHeight = 64.dp

/** Deck's track: the photo 16dp in, [taps] over all of it. The frame of a
 *  player's row too, on its way from this to the open one's: [least] high,
 *  [bottom] over the player, on a face [inset] from the list's sides. */
internal fun Modifier.deckTrack(taps: Modifier = Modifier, least: Dp = RowHeight, inset: Dp = 0.dp, bottom: Dp = 4.dp): Modifier =
    heightIn(min = least).then(taps).padding(start = 16.dp - inset, end = 8.dp - inset, top = 8.dp, bottom = bottom)

/** Multitrack's lane: [ground] - the playing one's - on the line under it. */
internal fun Modifier.multitrackLane(c: MultitrackColors, ground: Color = Color.Transparent): Modifier =
    background(ground).lineUnder(c.lane)

/** A lane's row: the photo 12dp in, then its clip; [taps] over all of it. */
internal fun Modifier.multitrackRow(taps: Modifier = Modifier): Modifier =
    heightIn(min = RowHeight).then(taps).padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)

/** The same row with its player open, or on its way: the clip is under all of
 *  it, and [taps] are inside the clip. */
private fun Modifier.multitrackOpenRow(taps: Modifier, least: Dp, top: Dp, bottom: Dp): Modifier =
    heightIn(min = least).padding(start = 12.dp, end = 8.dp, top = top).then(taps).padding(bottom = bottom)

/** Inside a lane's clip, the name, details and third line, 9dp in. */
internal val MultitrackClipPadding = PaddingValues(start = 9.dp, end = 2.dp, top = 5.dp, bottom = 1.dp)

// MEMO: a card per recording; playing, the card holds the player.

@Composable
private fun MemoRow(recording: Recording, day: Day, state: UiState, events: RowEvents) {
    val c = memoColors()
    val scheme = MaterialTheme.colorScheme
    val lit = playingShare(isCurrent(recording, state))
    val player = rememberPlayerOpening(playerShows(recording, state), state, events)
    Column(
        Modifier.memoCard(ground = mixed(c.card, c.cardPlaying, lit), edge = mixed(c.cardEdge, c.cardPlayingEdge, lit)),
    ) {
        RowHead(
            modifier = Modifier.memoHead(taps = Modifier.rowTaps(recording, state, events), bottom = player.between(4.dp, 6.dp)),
            avatar = { RowAvatar(recording, state, events) },
            apart = 0.dp,
        ) {
            Lines(
                player,
                name = { RowName(recording, MaterialTheme.typography.bodyLarge) },
                meta = { RowMeta(recording, day, MaterialTheme.typography.bodySmall, scheme.onSurfaceVariant) },
                corner = { PlayerCorner(recording, player.state, player.events, tint = scheme.secondary, on = scheme.primary) },
            ) {
                WaveLine(recording, state, events, c.strip, tint = scheme.secondary, kept = scheme.primary) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(c.lengthPill)
                            .padding(start = 7.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
                    ) {
                        PlayLength(
                            recording,
                            state,
                            MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            tint = c.lengthInk,
                            mark = c.lengthInk,
                        )
                    }
                }
            }
        }
        player.Player {
            val (state, events) = player.state to player.events
            var dragging by remember { mutableStateOf<Int?>(null) }
            // The key 48x36 (it was 56x40, large beside the photo on the
            // Honor), 12dp from the card's edge below as beside it - the bar
            // is 40dp tall, the key 36 - and its corners the card's, less
            // that 12dp, so they curve round with the card's.
            Column(Modifier.padding(start = 12.dp, end = 6.dp, bottom = 10.dp)) {
                Seeker(
                    state, events, dragging, { dragging = it },
                    played = scheme.primary, rest = scheme.secondaryContainer, head = scheme.primary,
                    modifier = Modifier.fillMaxWidth().padding(end = 6.dp),
                )
                TransportBar(
                    recording, events, tint = scheme.secondary, kept = scheme.primary,
                    key = {
                        PlayKey(
                            state, recording, events, 48.dp, 36.dp,
                            ink = scheme.onPrimary,
                            modifier = Modifier.clip(RoundedCornerShape(20.dp - 12.dp)).background(scheme.primary),
                        )
                    },
                ) {
                    Text(
                        whole(clock(dragging ?: state.positionMs) + " / " + clock(state.durationMs)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// DECK: a recorder's track; playing, one aluminium card with the LCD.

/**
 * A track, or - its recording playing - one piece of the recorder: its line,
 * the photo where the other tracks have theirs, the name - then the LCD
 * across the whole card, with where it is, what is left and the waveform to
 * seek in, and under it the keys: play and pause, Keep, Share and the fold.
 * The row's own small waveform and length are not drawn twice.
 *
 * One row in both states since 1.31, its player opening in it: they were two,
 * and one took the other's place in a frame.
 */
@Composable
private fun DeckRow(recording: Recording, day: Day, state: UiState, events: RowEvents) {
    val c = deckColors()
    val scheme = MaterialTheme.colorScheme
    val current = isCurrent(recording, state)
    val player = rememberPlayerOpening(playerShows(recording, state), state, events)
    val open = player.share
    val mono = deckMono
    // Open, the face is inset by 6dp; the paddings inside make up the rest, so
    // the photo and the buttons sit where the other tracks' do, 16dp in and
    // 8dp from the end. (The edge is drawn over the padding, not beside it.)
    val inset = player.between(0.dp, 6.dp)
    val shape = RoundedCornerShape(18.dp * open)
    val ground = mixed(mixed(Color.Transparent, c.rowPlaying, playingShare(current)), c.face, open)
    Column(
        Modifier
            .padding(horizontal = inset, vertical = player.between(0.dp, 4.dp))
            .fillMaxWidth()
            .then(
                if (open > 0f) {
                    Modifier.clip(shape).background(ground).border(1.dp, mixed(Color.Transparent, c.faceEdge, open), shape)
                } else {
                    Modifier.background(ground)
                },
            ),
    ) {
        RowHead(
            modifier = Modifier.deckTrack(
                taps = Modifier.rowTaps(recording, state, events),
                least = player.between(RowHeight, 0.dp),
                inset = inset,
                bottom = player.between(4.dp, 6.dp),
            ),
            avatar = { RowAvatar(recording, state, events) },
            apart = 0.dp,
        ) {
            Lines(
                player,
                name = { RowName(recording, MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface)) },
                meta = { RowMeta(recording, day, mono, mixed(scheme.onSurfaceVariant, c.label, open)) },
                corner = { PlayerCorner(recording, player.state, player.events, tint = scheme.secondary, on = scheme.onSurface) },
            ) {
                WaveLine(
                    recording, state, events,
                    wave = if (current) c.wavePlaying else c.wave,
                    tint = scheme.secondary, kept = scheme.onSurface,
                ) {
                    PlayLength(recording, state, mono.copy(fontSize = 14.sp), tint = scheme.onSurface)
                }
            }
        }
        player.Player { DeckPlayer(recording, player.state, player.events, c, inset) }
    }
}

/**
 * A time in the LCD's dots, its colon two plain squares: Doto's own colon is
 * a pair of dotted marks that read as a dagger (the user, on the canvas,
 * 2026-10-23). Heard as the time it shows.
 */
@Composable
private fun DeckClock(ms: Int, style: TextStyle, ink: Color, modifier: Modifier = Modifier, sign: String = "") {
    val words = clock(ms)
    val minutes = words.substringBefore(':')
    val seconds = words.substringAfter(':')
    val dot = with(LocalDensity.current) { (style.fontSize * 0.18f).toDp() }
    Row(
        modifier.clearAndSetSemantics { contentDescription = sign + words },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(sign + minutes, style = style, maxLines = 1, softWrap = false)
        Column(
            Modifier.padding(horizontal = dot),
            verticalArrangement = Arrangement.spacedBy(dot * 1.6f),
        ) {
            repeat(2) { Box(Modifier.size(dot).background(ink)) }
        }
        Text(seconds, style = style, maxLines = 1, softWrap = false)
    }
}

/** The open track's LCD and keys, on a face [inset] from the list's sides. */
@Composable
private fun DeckPlayer(recording: Recording, state: UiState, events: RowEvents, c: DeckColors, inset: Dp) {
    val scheme = MaterialTheme.colorScheme
    var dragging by remember { mutableStateOf<Int?>(null) }
    val position = dragging ?: state.positionMs
    val glow = deckGlow(c)
    val lcdText = TextStyle(fontFamily = LookFonts.lcd, fontWeight = FontWeight.Black, fontSize = 17.sp, color = c.ink, shadow = glow)
    val lcdShape = RoundedCornerShape(10.dp)
    Column {
        Column(
            Modifier
                .padding(horizontal = 16.dp - inset)
                .fillMaxWidth()
                .clip(lcdShape)
                .background(c.lcd)
                .border(3.dp, c.bezel, lcdShape)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            // Where it is and what is left, as a recorder's counter does: at
            // the waveform's two ends, which stay where they are in Hebrew.
            LeftToRight {
                Row(Modifier.fillMaxWidth()) {
                    DeckClock(position, lcdText, c.ink, Modifier.weight(1f))
                    DeckClock((state.durationMs - position).coerceAtLeast(0), lcdText, c.ink, sign = "-")
                }
            }
            Seeker(
                state, events, dragging, { dragging = it },
                played = c.ink, rest = c.ink.copy(alpha = 0.28f), head = c.ink,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        // 10dp under the key to the face's edge, as beside it; the key's
        // corners are the face's less that 10dp.
        Box(Modifier.padding(start = 16.dp - inset, end = 8.dp - inset, top = 6.dp, bottom = 8.dp)) {
            TransportBar(
                // The rows' Keep and Share grey, not the face's darker icon
                // grey: the same buttons, one grey.
                recording, events, tint = scheme.secondary, kept = scheme.onSurface,
                key = {
                    PlayKey(
                        state, recording, events, 52.dp, 36.dp,
                        ink = c.keyMark,
                        modifier = Modifier.deckKey(c, on = true, RoundedCornerShape(18.dp - 10.dp)),
                    )
                },
            ) {}
        }
    }
}

// MULTITRACK: an editor's lane - a clip in the caller's colour - and,
// playing, the clip opened up across the lane with its transport.

/** A caller's colour: theirs, so a caller's clips are one colour all down
 *  the list; a bare number's is the neutral one. */
@Composable
@ReadOnlyComposable
internal fun hueOf(recording: Recording, c: MultitrackColors): Color = hueFor(recording.caller, c)

/** The colour for [caller], a name or a number: the one CallerColours gave
 *  the name, so the Calls tab's rows wear the same colour as the caller's
 *  recordings - or, not given one yet, the name's hash's. */
@Composable
@ReadOnlyComposable
internal fun hueFor(caller: String?, c: MultitrackColors): Color {
    val name = caller?.takeIf { CallerColours.named(it) } ?: return c.unknown
    val index = LocalCallerColours.current[CallerColours.keyOf(name)] ?: CallerColours.legacyIndex(name, c.hues.size)
    return c.hues[index % c.hues.size]
}

/** Deck's small engraved words: a row's details, the Calls tab's. */
internal val deckMono = TextStyle(fontFamily = LookFonts.engraved, fontSize = 13.sp)

/** Deck's LCD glow in dark - its segments lit, a negative LCD's - or none
 *  in light: the header's, the player's, Settings' bar and marks. */
internal fun deckGlow(c: DeckColors, ink: Color = c.ink, blur: Float = 14f): Shadow? =
    if (c.glow) Shadow(ink.copy(alpha = 0.55f), blurRadius = blur) else null

internal val multitrackName =
    TextStyle(fontFamily = LookFonts.grotesk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)

internal val multitrackMono = TextStyle(fontFamily = LookFonts.mono, fontSize = 11.sp, letterSpacing = 0.04.em)

/**
 * A lane, its clip beside the photo - or, its recording playing, the clip
 * opened up across the lane, holding the photo and the name, the waveform to
 * seek in, and the transport: the play key, the timecode, Keep, Share and the
 * fold. The open clip starts 4dp in and the photo inside it sits where the
 * other lanes' do, 12dp in. One row in both states since 1.31, as Deck's.
 */
@Composable
private fun MultitrackRow(recording: Recording, day: Day, state: UiState, events: RowEvents) {
    val c = multitrackColors()
    val hue = hueOf(recording, c)
    val player = rememberPlayerOpening(playerShows(recording, state), state, events)
    val open = player.share
    // The lines' place in the clip, none of it once the clip is round the
    // whole row.
    val inside = with(MultitrackClipPadding) {
        PaddingValues(
            start = player.between(calculateStartPadding(LayoutDirection.Ltr), 0.dp),
            end = player.between(calculateEndPadding(LayoutDirection.Ltr), 0.dp),
            top = player.between(calculateTopPadding(), 0.dp),
            bottom = player.between(calculateBottomPadding(), 0.dp),
        )
    }
    val shape = RoundedCornerShape(8.dp)
    val clip = Modifier.clip(shape).background(hue.copy(alpha = c.tint)).border(1.dp, hue.copy(alpha = c.edge), shape)
    val ground = mixed(mixed(Color.Transparent, c.lanePlaying, playingShare(isCurrent(recording, state))), c.lanePlaying, open)
    Box(Modifier.fillMaxWidth().multitrackLane(c, ground)) {
        // The clip on its way across the lane: under the row, which stays
        // where it is, from beside the photo to 4dp from the lane's sides.
        val from = player.between(12.dp + RowPhoto + PHOTO_TO_CLIP, 4.dp)
        val to = player.between(8.dp, 4.dp)
        if (open > 0f) {
            Box(Modifier.matchParentSize().padding(start = from, end = to, top = 6.dp, bottom = 6.dp).then(clip))
        }
        Column {
            val taps = Modifier.rowTaps(recording, state, events)
            RowHead(
                modifier = if (open > 0f) {
                    Modifier.multitrackOpenRow(
                        taps,
                        least = player.between(RowHeight, 0.dp),
                        top = player.between(6.dp, 12.dp),
                        bottom = player.between(6.dp, 0.dp),
                    )
                } else {
                    Modifier.multitrackRow(taps)
                },
                avatar = {
                    val tint = hue.copy(alpha = c.tint)
                    RowAvatar(recording, state, events, container = mixed(tint, c.panel, open), content = hue, edge = hue.copy(alpha = c.edge))
                },
                gap = PHOTO_TO_CLIP,
            ) {
                // The clip: every one the lane's whole width.
                Column(Modifier.fillMaxWidth().then(if (open > 0f) Modifier else clip).padding(inside)) {
                    Lines(
                        player,
                        name = { RowName(recording, multitrackName.copy(color = c.text)) },
                        meta = { RowMeta(recording, day, multitrackMono, c.muted) },
                        corner = {
                            PlayerCorner(recording, player.state, player.events, tint = c.control, on = MaterialTheme.colorScheme.primary)
                        },
                    ) {
                        WaveLine(
                            recording, state, events,
                            wave = hue.copy(alpha = 0.85f),
                            tint = c.control, kept = MaterialTheme.colorScheme.primary,
                        ) {
                            PlayLength(recording, state, multitrackMono.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), tint = hue, mark = hue)
                        }
                    }
                }
            }
            // Only as far as the clip has come, and the clip's own distance
            // from the lane's foot under it: the key and the waveform stood
            // out over the clip's edges on the way.
            player.Player { MultitrackPlayer(recording, player.state, player.events, c, hue, Modifier.within(from, to)) }
            Spacer(Modifier.height(player.between(0.dp, 6.dp)))
        }
    }
}

/** Drawn only from [start] to [end] in from its sides, in the language's order. */
private fun Modifier.within(start: Dp, end: Dp): Modifier = drawWithContent {
    val (left, right) = if (layoutDirection == LayoutDirection.Ltr) start to end else end to start
    clipRect(left = left.toPx(), right = size.width - right.toPx()) { this@drawWithContent.drawContent() }
}

/** Between a lane's photo and its clip. */
private val PHOTO_TO_CLIP = 10.dp

/** Hours, minutes and seconds, as an editor's timecode: 00:01:43. */
private fun timecode(ms: Int): String {
    val s = ms / 1000
    return "%02d:%02d:%02d".format(Locale.US, s / 3600, s / 60 % 60, s % 60)
}

/** The open clip's waveform and transport. */
@Composable
private fun MultitrackPlayer(
    recording: Recording,
    state: UiState,
    events: RowEvents,
    c: MultitrackColors,
    hue: Color,
    modifier: Modifier = Modifier,
) {
    var dragging by remember { mutableStateOf<Int?>(null) }
    // 8dp under the key to the clip's edge, as beside it: the bar is 40dp
    // tall, the key 32.
    Column(modifier.padding(start = 12.dp, end = 8.dp, bottom = 4.dp)) {
        Seeker(
            state, events, dragging, { dragging = it },
            played = hue, rest = hue.copy(alpha = 0.3f), head = c.text,
            modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
        )
        TransportBar(
            recording, events, tint = c.control, kept = MaterialTheme.colorScheme.primary,
            // The clip's 8dp corners less the 8dp to its edge would leave
            // none, and a square key looked wrong (the user, 2026-10-23):
            // 4dp, never square.
            key = {
                PlayKey(
                    state, recording, events, 44.dp, 32.dp,
                    ink = c.keyInk,
                    modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(c.key),
                )
            },
        ) {
            Text(
                whole(timecode(dragging ?: state.positionMs) + " / " + timecode(state.durationMs)),
                fontFamily = LookFonts.mono,
                fontSize = 12.sp,
                color = c.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
