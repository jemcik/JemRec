package com.jemcik.jemrec.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jemcik.jemrec.R
import com.jemcik.jemrec.recordings.Recording
import com.jemcik.jemrec.recordings.Trash
import com.jemcik.jemrec.text.counted
import com.jemcik.jemrec.text.dotted
import com.jemcik.jemrec.text.whole
import com.jemcik.jemrec.text.words

/**
 * Recently deleted: what is in the trash, a way back out for each, and for
 * all of them at once - Restore all, and Delete all for good.
 *
 * No play button: playing a trashed recording means restoring it first,
 * which is one tap. At first there was no delete-for-good either, by choice -
 * deleting is the step this screen exists to take back, and time empties it
 * (see Trash). The user asked for both buttons (2026-10-23); Delete all for
 * good asks first, saying it cannot be undone, as it is the one step here
 * that cannot be.
 */
@Composable
fun TrashScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    if (state.confirmingEmptyTrash) EmptyTrashDialog(state.trashed.size, vm)
    val drawn = remember(state.trashed) { state.trashed.map { it.uri.toString() } }
    val motion = rememberListMotion(state.trashed, drawn) { it.uri }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item {
            Text(
                if (state.trashed.isEmpty()) {
                    words(R.string.trash_empty, Trash.DAYS)
                } else {
                    words(R.string.trash_text, Trash.DAYS)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            if (state.trashed.isNotEmpty()) {
                Row(
                    Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = { haptics.tap(); vm.restoreAll() }, enabled = !state.busy) {
                        Text(words(R.string.trash_restore_all))
                    }
                    // Live while the app checks: it only asks, and the yes
                    // waits its turn (DELETE_FOR_GOOD, QUEUED), as home's
                    // Delete does (review, 2026-11-18).
                    TextButton(
                        onClick = { haptics.tap(); vm.askEmptyTrash() },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text(words(R.string.trash_delete_all)) }
                }
            }
        }
        // By its uri: two copies of one name are two rows here.
        itemsIndexed(state.trashed, key = { _, recording -> recording.uri.toString() }) { index, recording ->
            MovingRow(motion) {
                Column {
                    if (index > 0) HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CallerAvatar(caller = recording.caller, photo = recording.callerPhoto)
                        Column(Modifier.weight(1f)) {
                            Text(
                                whole(recording.caller ?: recording.whenLabel),
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                dotted(
                                    listOfNotNull(
                                        recording.whenLabel.takeIf { recording.caller != null },
                                        recording.durationLabel,
                                        goesIn(recording),
                                    ),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                // Three lines: on one, at 360 dp, "goes in 14 days" -
                                // what this screen is for - was cut to "goes in 14 d...";
                                // on two, in Multitrack and for a call of over an
                                // hour, so were Spanish, Italian, Portuguese and
                                // Ukrainian (OneLineTest, 2026-12-25).
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(
                            onClick = { haptics.tap(); vm.restore(recording) },
                            enabled = !state.busy,
                        ) { Text(words(R.string.trash_restore)) }
                    }
                }
            }
        }
    }
}

/** Delete all for good's question. The count again in the sentence, as the
 *  home list's delete has it: this is the last point at which it is read. */
@Composable
private fun EmptyTrashDialog(count: Int, vm: MainViewModel) {
    val haptics = LocalHapticFeedback.current
    AlertDialog(
        onDismissRequest = vm::cancelEmptyTrash,
        title = { Text(if (count == 1) words(R.string.trash_ask_one) else counted(R.plurals.trash_ask_many, count)) },
        text = {
            Text(
                if (count == 1) {
                    words(R.string.trash_ask_one_text)
                } else {
                    counted(R.plurals.trash_ask_many_text, count)
                }
            )
        },
        confirmButton = {
            TextButton(
                onClick = { haptics.confirm(); vm.confirmEmptyTrash() },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(words(R.string.trash_ask_yes)) }
        },
        dismissButton = { TextButton(onClick = vm::cancelEmptyTrash) { Text(words(R.string.trash_ask_cancel)) } },
    )
}

/** "goes in 12 days", or "goes today" on the last one. */
private fun goesIn(recording: Recording): String? {
    val expires = recording.expiresAtMillis ?: return null
    val day = 24L * 60 * 60 * 1000
    val left = expires - System.currentTimeMillis()
    // Rounded up: with 2.5 days left it goes in 3, not 2.
    val days = if (left <= 0) 0L else (left + day - 1) / day
    // Non-breaking spaces: wrapped, it moves to the next line whole, not as
    // "goes in 14" over "days".
    return when {
        days <= 0L -> words(R.string.trash_goes_today)
        days == 1L -> words(R.string.trash_goes_tomorrow)
        else -> counted(R.plurals.trash_goes_in, days.toInt())
    }
}
