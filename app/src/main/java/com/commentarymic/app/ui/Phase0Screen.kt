package com.commentarymic.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.audio.InputPreset
import com.commentarymic.app.session.RouteCheck
import com.commentarymic.app.session.SessionState
import com.commentarymic.app.session.SessionUi
import java.io.File
import java.util.Locale

enum class InteractionMode { HOLD, TOGGLE }

data class RecordingItem(val file: File, val durationMs: Long?) // null = invalid/unreadable

/** Everything the user picks before a session, plus the recordings list. */
data class Selection(
    val inputs: List<AudioDeviceOption> = emptyList(),
    val outputs: List<AudioDeviceOption> = emptyList(),
    val input: AudioDeviceOption? = null,
    val output: AudioDeviceOption? = null,
    val preset: InputPreset = InputPreset.VOICE_RECOGNITION,
    val mode: InteractionMode = InteractionMode.HOLD,
    val recordings: List<RecordingItem> = emptyList(),
    val permissionMessage: String? = null,
)

data class Phase0Actions(
    val onSelectInput: (AudioDeviceOption) -> Unit,
    val onSelectOutput: (AudioDeviceOption) -> Unit,
    val onSelectPreset: (InputPreset) -> Unit,
    val onModeChange: (InteractionMode) -> Unit,
    val onStart: () -> Unit,
    val onStop: () -> Unit,
    val onPlay: (File) -> Unit,
)

private const val OUTPUT_LOST_COPY = "Output disconnected — recording continues, monitoring stopped"
private val startable = setOf(SessionState.IDLE, SessionState.COMPLETED, SessionState.FAILED)
private val live = setOf(SessionState.PREPARING, SessionState.ACTIVE, SessionState.OUTPUT_LOST)

@Composable
fun Phase0Screen(
    ui: SessionUi,
    selection: Selection,
    actions: Phase0Actions,
    modifier: Modifier = Modifier,
) {
    val recordings = selection.recordings
    val unlocked = ui.state in startable // FR-13: routing is locked for the whole session
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Picker("Microphone", selection.input?.label ?: "No input available", selection.inputs, { it.label },
                    actions.onSelectInput, unlocked, "input-picker")
                Picker("Speaker", selection.output?.label ?: "No output available", selection.outputs, { it.label },
                    actions.onSelectOutput, unlocked, "output-picker")
                Picker("Processing", presetLabel(selection.preset), InputPreset.entries, ::presetLabel,
                    actions.onSelectPreset, unlocked, "preset-picker")
                ModeSelector(selection.mode, actions.onModeChange, unlocked)
            }
        }
        item { TalkSwitch(ui.state, selection.mode, actions.onStart, actions.onStop) }
        item { StatusCard(ui.copy(message = ui.message ?: selection.permissionMessage)) }
        item { Text("Recordings", style = MaterialTheme.typography.titleMedium) }
        if (recordings.isEmpty()) {
            item {
                Text("No recordings yet", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(recordings, key = { it.file.path }) { rec ->
            ListItem(
                supportingContent = { Text(rec.durationMs?.let(::formatDuration) ?: "Can't be played") },
                modifier = Modifier.clickable(enabled = rec.durationMs != null) { actions.onPlay(rec.file) },
            ) { Text(rec.file.nameWithoutExtension) }
        }
    }
}

@Composable
private fun <T> Picker(
    label: String,
    current: String,
    options: List<T>,
    name: (T) -> String,
    onSelect: (T) -> Unit,
    enabled: Boolean,
    tag: String,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { open = true },
            enabled = enabled && options.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().testTag(tag),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.labelMedium)
                Text(current, style = MaterialTheme.typography.bodyLarge)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(name(option)) }, onClick = {
                    open = false
                    onSelect(option)
                })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModeSelector(mode: InteractionMode, onChange: (InteractionMode) -> Unit, enabled: Boolean) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        InteractionMode.entries.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == mode,
                onClick = { onChange(option) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index, InteractionMode.entries.size),
                label = { Text(if (option == InteractionMode.HOLD) "Hold to talk" else "Tap to toggle") },
            )
        }
    }
}

// The one loud element: a broadcast-style talk key that reads as "on air" across a room.
@Composable
private fun TalkSwitch(state: SessionState, mode: InteractionMode, onStart: () -> Unit, onStop: () -> Unit) {
    val isLive = state in live
    val colors = MaterialTheme.colorScheme
    val toggle = { toggleSession(state, onStart, onStop) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(176.dp)
                .border(BorderStroke(if (isLive) 6.dp else 2.dp, if (isLive) colors.error else colors.outlineVariant), CircleShape)
                .padding(10.dp)
                .background(if (isLive) colors.errorContainer else colors.primaryContainer, CircleShape)
                .testTag("mic-button")
                .semantics {
                    role = Role.Button
                    contentDescription = talkDescription(mode, isLive)
                    // Screen-reader users can't press and hold, so expose a toggle action too.
                    onClick(label = if (isLive) "Stop" else "Start") { toggle(); true }
                }
                .then(talkGesture(mode, onStart, onStop, toggle)),
        ) {
            Text(
                talkLabel(mode, isLive),
                style = MaterialTheme.typography.headlineSmall,
                color = if (isLive) colors.onErrorContainer else colors.onPrimaryContainer,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(stateLabel(state), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

private fun toggleSession(state: SessionState, onStart: () -> Unit, onStop: () -> Unit) = when (state) {
    in startable -> onStart()
    in live -> onStop()
    else -> Unit // stopping/finalizing: ignore taps
}

private fun talkGesture(mode: InteractionMode, onStart: () -> Unit, onStop: () -> Unit, toggle: () -> Unit): Modifier =
    if (mode == InteractionMode.HOLD) {
        // Consume every change until all fingers lift, so a scrolling parent can never steal the
        // hold (FR-04); finally guarantees the stop even if the gesture is cancelled.
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false).consume()
                onStart()
                try {
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                } finally {
                    onStop()
                }
            }
        }
    } else {
        Modifier.clickable(onClick = toggle)
    }

private fun talkDescription(mode: InteractionMode, isLive: Boolean): String = when {
    mode == InteractionMode.HOLD -> "Microphone, hold to talk"
    isLive -> "Microphone, tap to stop"
    else -> "Microphone, tap to start"
}

private fun talkLabel(mode: InteractionMode, isLive: Boolean): String = when {
    isLive -> "On air"
    mode == InteractionMode.HOLD -> "Hold"
    else -> "Tap"
}

@Composable
private fun StatusCard(ui: SessionUi) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val message = ui.message ?: OUTPUT_LOST_COPY.takeIf { ui.state == SessionState.OUTPUT_LOST }
            message?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
            }
            StatusRow("Elapsed", formatDuration(ui.elapsedMs))
            StatusRow("Route", routeLabel(ui.route))
            ui.input?.let { StatusRow("Mic", it.label) }
            ui.output?.let { StatusRow("Speaker", it.label) }
            val stats = ui.stats
            StatusRow("Latency (estimate)", stats?.estimatedLatencyMs?.let { "%.1f ms".format(Locale.US, it) } ?: "Unknown")
            if (stats != null) {
                StatusRow("Monitoring gaps", "${stats.underrunFrames} frames")
                StatusRow("Monitoring trimmed", "${stats.trimmedFrames} frames")
                StatusRow("Recording dropped", "${stats.recordOverflowFrames} frames")
            }
            ui.lastStatus?.let { StatusRow("Last recording", it.name.lowercase().replaceFirstChar(Char::titlecase)) }
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
    }
}

private fun stateLabel(state: SessionState): String = when (state) {
    SessionState.IDLE -> "Ready"
    SessionState.PREPARING -> "Opening devices…"
    SessionState.ACTIVE -> "Live"
    SessionState.OUTPUT_LOST -> "Recording, speaker disconnected"
    SessionState.INPUT_LOST -> "Microphone disconnected"
    SessionState.STOPPING -> "Stopping…"
    SessionState.FINALIZING -> "Saving recording…"
    SessionState.COMPLETED -> "Saved"
    SessionState.FAILED -> "Not saved"
}

private fun routeLabel(route: RouteCheck?): String = when (route) {
    null -> "Not started"
    RouteCheck.Verified -> "Verified"
    RouteCheck.Unconfirmed -> "Unconfirmed — Android did not report the device"
    is RouteCheck.Mismatch -> "Mismatch"
}

private fun presetLabel(preset: InputPreset): String = when (preset) {
    InputPreset.VOICE_RECOGNITION -> "Light (voice recognition)"
    InputPreset.UNPROCESSED -> "Raw (unprocessed)"
    InputPreset.VOICE_COMMUNICATION -> "Call-style (echo + noise + gain)"
    InputPreset.CAMCORDER -> "Camcorder"
    InputPreset.GENERIC -> "Generic"
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    return "%02d:%02d".format(Locale.US, totalSeconds / 60, totalSeconds % 60)
}
