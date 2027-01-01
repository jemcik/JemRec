package com.jemcik.jemrec.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.util.lerp
import kotlin.math.roundToInt

/*
 * How the lists move (1.31, discussion #194): a row's player opens and closes,
 * a row deleted fades and the ones below move up, a call that comes in or
 * comes back makes its own room. One pace for all of it, in every look.
 *
 * Android's "Remove animations" needs nothing here: Compose takes the phone's
 * animator scale into every one of these.
 */

/** Material 3's standard easing and its "medium 2" length, for what begins
 *  and ends on the screen (m3.material.io, Styles > Motion > Easing and
 *  duration): no bounce. */
internal const val MOVE_MS = 300
private val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** How long a row that goes takes to fade. Short: a chip's rows go so too,
 *  whatever takes their place there at once ([MovingRow]). */
private const val LEAVE_MS = 100

private fun <T> moving(): FiniteAnimationSpec<T> = tween(MOVE_MS, easing = Standard)

private fun fading(ms: Int = MOVE_MS): FiniteAnimationSpec<Float> = tween(ms, easing = LinearEasing)

/**
 * True in the composition where [list] has other rows, by their [key], than
 * in the one before: a call deleted, saved or restored. Then, and only then,
 * its rows move ([MovingRow]). Not as the first ones land in an empty list -
 * the app opened, a list read - which show at once. And not for another copy
 * of the same rows, which every refresh brings: a player opening just after
 * one was slowed by it, the rows under it a tenth of a second behind.
 *
 * WHY NOT ALWAYS. Android's list animation takes every new place of a row for
 * a move. A player opening moves the rows under it a little at each frame, and
 * each of those started a move of its own: the rows came after the card, over
 * its foot. And a chip or a letter typed in the search would send every row
 * across the screen.
 */
@Composable
private fun <T> rememberListChanged(list: List<T>, key: (T) -> Any?): Boolean {
    val before = remember { arrayOf(list) }
    val was = before[0]
    val changed = was !== list && was.isNotEmpty() && (was.size != list.size || was.indices.any { key(was[it]) != key(list[it]) })
    SideEffect { before[0] = list }
    return changed
}

/** What a list's rows do now. */
internal data class ListMotion(
    /** They go to new places, and those that come in fade in. */
    val moves: Boolean,
    /** Each covers what is under it: some are on their way, or going. */
    val covers: Boolean,
)

/**
 * What the rows of a [list] do, compared by their [key]. They move when the
 * list itself changes (rememberListChanged), and cover what is under them from
 * then until they are there. They cover too whenever something of what is
 * [drawn] goes and fades - the keys the LazyColumn has, headings and rows from
 * the top: a chip or the search leaves a row out, a call gets its person's
 * name, the day turns. Not for more rows at the foot, which only the scrolling
 * brings.
 *
 * WHY NOT COVER ALWAYS. It paints the whole list twice, in every frame of
 * every scroll: 2,000 recordings flung on the Android 16 emulator took 47 ms
 * a frame with it and 32 without, 28 in 1.30 (2026-12-31).
 */
@Composable
internal fun <T> rememberListMotion(list: List<T>, drawn: List<String>, key: (T) -> Any?): ListMotion {
    val moves = rememberListChanged(list, key)
    val before = remember { arrayOf(drawn) }
    val was = before[0]
    val starts = moves || was !== drawn && (was.size > drawn.size || was.indices.any { was[it] != drawn[it] })
    val cover = remember { Cover() }
    SideEffect {
        before[0] = drawn
        if (starts) cover.begun++
    }
    LaunchedEffect(cover.begun) {
        val begun = cover.begun
        if (begun != cover.over) {
            // On the rows' own clock, so the phone's animator scale is in it;
            // longer than their move, which begins a frame or two later.
            animate(0f, 1f, animationSpec = tween(MOVE_MS + LEAVE_MS)) { _, _ -> }
            cover.over = begun
        }
    }
    return ListMotion(moves, covers = starts || cover.begun != cover.over)
}

/** How many times the rows began to cover, and the last that is over. */
private class Cover {
    var begun by mutableIntStateOf(0)
    var over by mutableIntStateOf(0)
}

/**
 * A row or a heading of a list, [content], which moves with the others as
 * [motion] says, and [Covering]. The fade as it goes is always set: a row
 * gone is no longer there to be told.
 */
@Composable
internal fun LazyItemScope.MovingRow(motion: ListMotion, content: @Composable () -> Unit) =
    Covering(
        motion,
        Modifier.animateItem(
            fadeInSpec = if (motion.moves) fading() else null,
            placementSpec = if (motion.moves) moving() else null,
            fadeOutSpec = fading(LEAVE_MS),
        ),
        content,
    )

/**
 * A row, or the words that stand where the last rows were, [content]: on the
 * list's own ground while [motion] says to cover, so what slides over a row
 * that goes hides it, and what slides off one that comes shows it. Deck's and
 * Multitrack's rows have none of their own, and two names were read through
 * each other.
 */
@Composable
internal fun Covering(motion: ListMotion, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.then(if (motion.covers) Modifier.background(MaterialTheme.colorScheme.background) else Modifier)) { content() }
}

/**
 * A row's player as it opens and closes: the waveform's line gives way to it
 * and comes back, while the name and the photo stay where they are.
 */
internal class PlayerOpening(
    private val opening: Transition<Boolean>,
    /** What the player draws. Closing, what it showed last: the recording is
     *  let go at once, and the player ran back to 0:00 and lost its waveform
     *  on its way out. */
    val state: UiState,
    /** What its controls ask of. Closing, nobody: its recording is no longer
     *  the one loaded, and a tap on its waveform would seek another's. */
    val events: RowEvents,
    /** 0 closed, 1 open: for what the look draws around it. */
    val share: Float,
    /** Which opening of this row's player it is: 0 before the first, when
     *  the parts below are drawn plainly. With them ready to open in every
     *  row, a frame of that scroll ([rememberListMotion]) took 32 ms against
     *  28, and 2.4% of its frames were slow against 1%. */
    private val times: Int,
) {
    /** The row's third line, there while the player is not. The gap over it
     *  goes with it: left to the lines' column, the row ended its move with a
     *  jump of as much. */
    @Composable
    internal fun Line(content: @Composable () -> Unit) = Part({ !it }) { Box(Modifier.padding(top = LINES_APART)) { content() } }

    /** The player, under the row's lines: another at every opening. Tapped
     *  again before it had closed, it was the same one, its playhead where the
     *  last seek went and a drag cut short still holding its clock. */
    @Composable
    internal fun Player(content: @Composable () -> Unit) = Part({ it }) { key(times) { content() } }

    /** What stands at the end of the row's name while the player is open. As
     *  tall as it is only once it is: in Multitrack it is taller than the two
     *  lines beside it, and all of it at once pushed the third line down. */
    @Composable
    internal fun Corner(content: @Composable () -> Unit) {
        if (times == 0) return
        opening.AnimatedVisibility(
            visible = { it },
            modifier = Modifier.layout { measurable, constraints ->
                val all = measurable.measure(constraints)
                val height = (all.height * share).roundToInt()
                layout(all.width, height) { all.place(0, (height - all.height) / 2) }
            },
            enter = fadeIn(fading()),
            exit = fadeOut(fading()),
        ) { content() }
    }

    /** A length that is [closed] with the player closed and [open] with it
     *  open. In whole pixels all the way: laid out each rounded by itself, two
     *  that add up were a pixel out from frame to frame, and one that is half
     *  a pixel over at rest (5dp on a 1.5x screen) went under it and jumped
     *  back at the end. */
    @Composable
    @ReadOnlyComposable
    internal fun between(closed: Dp, open: Dp): Dp = with(LocalDensity.current) { lerp(closed.roundToPx(), open.roundToPx(), share).toDp() }

    /** Unfolding downwards from its top edge, as the row's card grows. */
    @Composable
    private fun Part(there: (Boolean) -> Boolean, content: @Composable () -> Unit) {
        if (times > 0) {
            opening.AnimatedVisibility(visible = there, enter = Unfold, exit = Fold) { content() }
        } else if (there(false)) {
            Box { content() }
        }
    }

    private companion object {
        val Unfold: EnterTransition = expandVertically(moving(), expandFrom = Alignment.Top) + fadeIn(fading())
        val Fold: ExitTransition = shrinkVertically(moving(), shrinkTowards = Alignment.Top) + fadeOut(fading())
    }
}

/**
 * The opening of a row's player: open while [shows], in [state], asking
 * [events]. A row first drawn - the list opened, scrolled to, the phone
 * turned - is as it is, with nothing to play out.
 */
@Composable
internal fun rememberPlayerOpening(shows: Boolean, state: UiState, events: RowEvents): PlayerOpening {
    val opening = updateTransition(shows, label = "player")
    val share by opening.animateFloat(transitionSpec = { moving() }, label = "open") { if (it) 1f else 0f }
    val last = remember { LastShown() }
    val closing = last.state.takeIf { !shows && share > 0f }
    val times = if (shows && !last.open) last.times + 1 else last.times
    SideEffect {
        last.state = if (shows) state else closing
        last.open = shows
        last.times = times
    }
    return if (shows || closing == null) {
        PlayerOpening(opening, state, events, share, times)
    } else {
        PlayerOpening(opening, closing.copy(playing = false), RowEvents.None, share, times)
    }
}

/** What a row's player was when last drawn. */
private class LastShown {
    /** Kept only until the player is gone: a state holds both lists whole, and
     *  every row had one of its own from when it was first drawn. */
    var state: UiState? = null
    var open = false
    var times = 0
}

/** 1 where a row is the one playing, 0 where not, and between them on the way:
 *  for its ground. A share, not the colour itself: animated, the colours of
 *  these rows alone would lag behind a change from light to dark. */
@Composable
internal fun playingShare(current: Boolean): Float =
    animateFloatAsState(if (current) 1f else 0f, fading(), label = "playing").value

/** The colour [share] of the way from [from] to [to]: themselves at the ends
 *  - mixed, a colour came back a shade off - and one that is not there, the
 *  other's, clear: Compose's is clear black, and a white card went grey on its
 *  way. */
internal fun mixed(from: Color, to: Color, share: Float): Color = when {
    share <= 0f -> from
    share >= 1f -> to
    else -> lerp(if (from.alpha == 0f) to.copy(alpha = 0f) else from, if (to.alpha == 0f) from.copy(alpha = 0f) else to, share)
}
