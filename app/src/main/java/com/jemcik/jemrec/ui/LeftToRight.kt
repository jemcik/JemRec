package com.jemcik.jemrec.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import com.jemcik.jemrec.text.whole

/**
 * What runs with time - the player's slider and its times, a bar that moves
 * while something is done - from left to right in Hebrew too, on a screen that
 * is mirrored round it. Material 3's rule for Hebrew by name: timelines, media
 * controls and linear progress keep their direction
 * (m3.material.io/foundations/layout/bidirectionality-rtl, read 2026-12-27).
 * For linear progress it says so of Hebrew alone: a bar in Arabic or Persian
 * would be mirrored, should JemRec have them.
 */
@Composable
internal fun LeftToRight(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/** What is typed into a field, in its own order - in Hebrew "+972" was drawn
 *  "972+" - and at the side where the screen's lines begin. By the line's own
 *  direction and not by [whole]'s marks: what is copied out of a field would
 *  take one along. */
@Composable
internal fun TextStyle.asTyped(): TextStyle = copy(
    textDirection = TextDirection.ContentOrLtr,
    textAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left,
)
