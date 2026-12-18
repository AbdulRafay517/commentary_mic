package com.commentarymic.app.ui.recordings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.commentarymic.app.data.db.RecordingEntity
import com.commentarymic.app.recording.RecordingStatus
import com.commentarymic.app.ui.live.formatDuration
import java.text.DateFormat
import java.util.Date

data class PlayerState(val id: String, val name: String, val positionMs: Long, val durationMs: Long, val playing: Boolean)

data class RecordingsActions(
    val onPlay: (RecordingEntity) -> Unit,
    val onPause: () -> Unit,
    val onResume: () -> Unit,
    val onSeek: (Long) -> Unit,
    val onClosePlayer: () -> Unit,
    val onRename: (RecordingEntity, String) -> Unit,
    val onDelete: (RecordingEntity) -> Unit,
    val onShare: (RecordingEntity) -> Unit,
    val onMove: (RecordingEntity) -> Unit,
)

@Composable
fun RecordingsScreen(
    items: List<RecordingEntity>,
    player: PlayerState?,
    actions: RecordingsActions,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    if (items.isEmpty()) {
        Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                "No recordings yet. Hold the mic on the Live tab to make one.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp + bottomInset)) {
        items(items, key = { it.id }) { row ->
            RecordingRow(row, actions)
            HorizontalDivider()
        }
    }
    player?.let { Player(it, actions) }
}

@Composable
private fun RecordingRow(row: RecordingEntity, actions: RecordingsActions) {
    val menu = remember { mutableStateOf(false) }
    val confirmDelete = remember { mutableStateOf(false) }
    val renaming = remember { mutableStateOf(false) }
    val inProgress = isInProgress(row)
    val playable = !inProgress && row.status != RecordingStatus.FAILED && row.fileUri.isNotEmpty()
    ListItem(
        headlineContent = { Text(row.displayName) },
        supportingContent = {
            Column {
                val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(row.createdAt))
                Text("$date · ${formatDuration(row.durationMs)} · ${formatSize(row.fileSizeBytes)}")
                statusLabel(row)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (playable && !row.exported) {
                    TextButton(onClick = { actions.onMove(row) }, contentPadding = PaddingValues(0.dp)) { Text("Move to folder") }
                }
            }
        },
        leadingContent = {
            if (playable) {
                FilledTonalButton(
                    onClick = { actions.onPlay(row) },
                    modifier = Modifier.semantics { contentDescription = "Play ${row.displayName}" },
                ) { Text("Play") }
            }
        },
        trailingContent = trailing@{
            if (inProgress) return@trailing
            Box {
                IconButton(onClick = { menu.value = true }, modifier = Modifier.semantics { contentDescription = "More actions for ${row.displayName}" }) {
                    Text("⋮", style = MaterialTheme.typography.titleLarge)
                }
                DropdownMenu(expanded = menu.value, onDismissRequest = { menu.value = false }) {
                    if (playable) {
                        DropdownMenuItem(text = { Text("Rename") }, onClick = { menu.value = false; renaming.value = true })
                        DropdownMenuItem(text = { Text("Share") }, onClick = { menu.value = false; actions.onShare(row) })
                    }
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu.value = false; confirmDelete.value = true })
                }
            }
        },
    )
    if (confirmDelete.value) {
        AlertDialog(
            onDismissRequest = { confirmDelete.value = false },
            title = { Text("Delete recording?") },
            text = { Text("${row.displayName} will be removed from this phone and its folder.") },
            confirmButton = { TextButton(onClick = { confirmDelete.value = false; actions.onDelete(row) }) { Text("Delete forever") } },
            dismissButton = { TextButton(onClick = { confirmDelete.value = false }) { Text("Keep") } },
        )
    }
    if (renaming.value) RenameDialog(row.displayName, onDone = { renaming.value = false }) { actions.onRename(row, it) }
}

@Composable
private fun RenameDialog(current: String, onDone: () -> Unit, onRename: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    val valid = text.isNotBlank() && '/' !in text
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Rename recording") },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true, isError = !valid,
                supportingText = { if (!valid) Text("Use a name without /") },
            )
        },
        confirmButton = { TextButton(onClick = { onRename(text); onDone() }, enabled = valid) { Text("Rename") } },
        dismissButton = { TextButton(onClick = onDone) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Player(state: PlayerState, actions: RecordingsActions) {
    ModalBottomSheet(onDismissRequest = actions.onClosePlayer) {
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(state.name, style = MaterialTheme.typography.titleLarge)
            Slider(
                value = state.positionMs.toFloat(),
                onValueChange = { actions.onSeek(it.toLong()) },
                valueRange = 0f..state.durationMs.coerceAtLeast(1).toFloat(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${formatDuration(state.positionMs)} / ${formatDuration(state.durationMs)}")
                FilledTonalButton(onClick = { if (state.playing) actions.onPause() else actions.onResume() }) {
                    Text(if (state.playing) "Pause" else "Play")
                }
            }
        }
    }
}

