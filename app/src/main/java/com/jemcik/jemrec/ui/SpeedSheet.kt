package com.jemcik.jemrec.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jemcik.jemrec.R
import com.jemcik.jemrec.playback.PlaySpeed
import com.jemcik.jemrec.text.Words
import com.jemcik.jemrec.text.words

/**
 * How recordings are played, from the player's speed button (discussion #194):
 * the speed, and Skip silence under it, as Apple's Voice Memos and Samsung's
 * recorder have the two together. Kept for every recording until changed
 * (PlayedAs). What plays follows at once, heard with the sheet still up, so a
 * choice does not close it.
 */
@Composable
internal fun SpeedSheet(state: UiState, vm: MainViewModel) {
    // Given only what it shows: the state comes three times a second while a
    // recording plays, and is not drawn again for that.
    if (state.choosingSpeed) SpeedSheet(state.playSpeed, state.skipSilence, vm::setPlaySpeed, vm::setSkipSilence, vm::dismissSpeed)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpeedSheet(
    speed: PlaySpeed,
    skipSilence: Boolean,
    onSpeed: (PlaySpeed) -> Unit,
    onSkipSilence: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            Text(
                words(R.string.speed_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() },
            )
            ConnectedChoices(
                PlaySpeed.entries,
                speed,
                ::speedLabel,
                onSpeed,
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                tick = false,
            )
            Column(Modifier.padding(horizontal = 8.dp)) {
                SwitchRow(
                    words(R.string.speed_skip_title),
                    skipSilence,
                    onSkipSilence,
                    summary = words(R.string.speed_skip_about),
                )
            }
        }
    }
}

/** "1.5x", the number as the language writes it. */
internal fun speedLabel(speed: PlaySpeed): String =
    words(R.string.speed_times, java.text.NumberFormat.getNumberInstance(Words.locale).format(speed.times))
