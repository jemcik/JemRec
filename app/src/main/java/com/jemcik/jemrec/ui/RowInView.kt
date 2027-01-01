package com.jemcik.jemrec.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A row's place in a list of the home screen: its [key] there, the item to
 *  scroll to, how many items the list has, and where its header is. */
internal class Place(val key: Any, val target: Int, val items: Int, val header: Int)

/**
 * The row of [name], a recording, brought into view below the pinned header,
 * unless it is in view already, then [onDone]: for a notification's Play or
 * Share - from a list left scrolled down, the recording played with its player
 * off the screen - and for "All calls with ...", whose list has other rows
 * where the player was. Keyed on the name alone, and let go however it ends -
 * a touch taking the scroll over, the row not drawn - or it waited, and a
 * later change to the list jumped to it while the user was elsewhere.
 * [placeOf] is where the list as it is now has it, null where it does not.
 */
@Composable
internal fun RowBroughtIntoView(name: String?, listState: LazyListState, placeOf: (String) -> Place?, onDone: (String) -> Unit) {
    val place by rememberUpdatedState(placeOf)
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(name) {
        if (name == null) return@LaunchedEffect
        try {
            // Drawn - its window was widened with the link - and laid out as
            // drawn, for the header's height and where the row is now.
            val at = withTimeoutOrNull(2_000) {
                snapshotFlow { place(name) }.filterNotNull().first()
            } ?: return@LaunchedEffect
            withTimeoutOrNull(2_000) { snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it == at.items } }
            val laid = listState.layoutInfo
            val pinned = laid.visibleItemsInfo.firstOrNull { it.index == at.header }?.size ?: 0
            val row = laid.visibleItemsInfo.firstOrNull { it.key == at.key }
            if (row == null || row.offset < pinned || row.offset + row.size > laid.viewportEndOffset) {
                listState.scrollToItem(at.target, -pinned)
            }
            // Its player opens over a third of a second (RowMotion) - and only
            // once the session knows the recording's length, where the list
            // does not: a row at the screen's foot grew past the edge, its
            // controls below it. Followed as it opens, for a few seconds, and
            // left to the user the moment they scroll.
            withTimeoutOrNull(FOLLOW_MS) {
                snapshotFlow { listState.isScrollInProgress to listState.layoutInfo }.first { (scrolling, info) ->
                    if (scrolling) return@first true
                    val grown = info.visibleItemsInfo.firstOrNull { it.key == at.key } ?: return@first false
                    val over = grown.offset + grown.size - info.viewportEndOffset
                    val room = grown.offset - pinned
                    if (over > 0 && room > 0) listState.scrollBy(minOf(over, room).toFloat())
                    false
                }
            }
        } finally {
            done(name)
        }
    }
}

/** How long a row brought into view is followed as its player opens. */
private const val FOLLOW_MS = 3_000L
