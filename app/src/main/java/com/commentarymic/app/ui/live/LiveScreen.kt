package com.commentarymic.app.ui.live

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.session.InteractionMode
import com.commentarymic.app.session.RouteCheck
import com.commentarymic.app.session.SessionState
import com.commentarymic.app.session.SessionUi
import java.util.Locale

data class PairHistory(val sessions: Int, val failures: Int)

fun pairHint(h: PairHistory): String? = when {
    h.sessions == 0 -> null
    h.failures == 0 -> "Worked in ${h.sessions} earlier session(s)"
    else -> "Failed ${h.failures} of ${h.sessions} earlier sessions with this pair"
}

data class LiveState(
    val ui: SessionUi,
    val inputs: List<AudioDeviceOption>,
    val outputs: List<AudioDeviceOption>,
    val input: AudioDeviceOption?,   // null: the saved device is not connected, so nothing may start
    val output: AudioDeviceOption?,
    val mode: InteractionMode,
    val pairHistory: PairHistory,
    val banner: String?,
)

data class LiveActions(
    val onSelectInput: (AudioDeviceOption) -> Unit,
    val onSelectOutput: (AudioDeviceOption) -> Unit,
    val onModeChange: (InteractionMode) -> Unit,
    val onStart: () -> Unit,
    val onStop: () -> Unit,
    val onToggle: () -> Unit,
    val onInvalid: () -> Unit,
)

private const val OUTPUT_LOST_COPY = "Output disconnected — recording continues, monitoring stopped"
private val startable = setOf(SessionState.IDLE, SessionState.COMPLETED, SessionState.FAILED)
private val live = setOf(SessionState.PREPARING, SessionState.ACTIVE, SessionState.OUTPUT_LOST)
private val tabular = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun LiveScreen(state: LiveState, actions: LiveActions, modifier: Modifier = Modifier, bottomInset: Dp = 0.dp) {
    val ui = state.ui
    val unlocked = ui.state in startable // FR-13: routing is locked for the whole session
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(20.dp).padding(bottom = bottomInset),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        state.banner?.let { Banner(it) }
        DevicePicker("Microphone", state.input, state.inputs, actions.onSelectInput, unlocked, "input-picker")
        DevicePicker("Speaker", state.output, state.outputs, actions.onSelectOutput, unlocked, "output-picker")
        pairHint(state.pairHistory)?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ModeSelector(state.mode, actions.onModeChange, unlocked)
        TalkSwitch(ui, state.mode, ready = state.input != null && state.output != null, actions = actions)
        Meter(ui)
        StatusCard(ui)
    }
}

@Composable
private fun Banner(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun DevicePicker(
    label: String,
    current: AudioDeviceOption?,
    options: List<AudioDeviceOption>,
    onSelect: (AudioDeviceOption) -> Unit,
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
                if (current == null) {
                    Text("Not connected", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                } else {
                    Text(current.label, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(option.label) }, onClick = {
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
private fun TalkSwitch(ui: SessionUi, mode: InteractionMode, ready: Boolean, actions: LiveActions) {
    val state = ui.state
    val isLive = state in live
    val colors = MaterialTheme.colorScheme
    val (start, stop, toggle) = talkHandlers(canAct = ready || isLive, actions)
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
                .talkGesture(mode, start, stop, toggle),
        ) {
            Text(
                talkLabel(mode, isLive),
                textAlign = TextAlign.Center,  // at large font scales the label wraps inside the key, centred
                style = MaterialTheme.typography.headlineSmall,
                color = if (isLive) colors.onErrorContainer else colors.onPrimaryContainer,
            )
        }
        Text(stateLabel(state, saved = ui.lastRecordingId != null), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

private data class TalkHandlers(val start: () -> Unit, val stop: () -> Unit, val toggle: () -> Unit)

// A missing device only blocks starting; a live session can always be stopped.
private fun talkHandlers(canAct: Boolean, a: LiveActions): TalkHandlers =
    if (canAct) TalkHandlers(a.onStart, a.onStop, a.onToggle) else TalkHandlers(a.onInvalid, {}, a.onInvalid)

private fun Modifier.talkGesture(mode: InteractionMode, onStart: () -> Unit, onStop: () -> Unit, toggle: () -> Unit): Modifier =
    if (mode == InteractionMode.HOLD) {
        // Consume every change until all fingers lift, so a scrolling parent can never steal the
        // hold (FR-04); finally guarantees the stop even if the gesture is cancelled.
        pointerInput(onStart, onStop) {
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
        clickable(onClick = toggle)
    }

@Composable
private fun Meter(ui: SessionUi) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Input level", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(formatDuration(ui.elapsedMs), style = MaterialTheme.typography.titleMedium.merge(tabular))
        }
        LinearProgressIndicator(
            progress = { ui.stats?.inputPeak ?: 0f },
            modifier = Modifier.fillMaxWidth().height(10.dp).testTag("level-meter"),
        )
    }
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
            StatusRow("Route", routeLabel(ui.route))
            val stats = ui.stats
            StatusRow("Latency (estimate)", stats?.estimatedLatencyMs?.let { "%.1f ms".format(Locale.US, it) } ?: "Unknown")
            if (stats != null) {
                StatusRow("Monitoring gaps", "${stats.underrunFrames} frames")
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

private fun stateLabel(state: SessionState, saved: Boolean): String = when (state) {
    SessionState.IDLE -> "Ready"
    SessionState.PREPARING -> "Opening devices…"
    SessionState.ACTIVE -> "Live"
    SessionState.OUTPUT_LOST -> "Recording, speaker disconnected"
    SessionState.INPUT_LOST -> "Microphone disconnected"
    SessionState.STOPPING -> "Stopping…"
    SessionState.FINALIZING -> "Saving recording…"
    SessionState.COMPLETED -> if (saved) "Saved" else "Ready"  // a route test ends COMPLETED with nothing kept
    SessionState.FAILED -> "Not saved"
}

private fun routeLabel(route: RouteCheck?): String = when (route) {
    null -> "Not started"
    RouteCheck.Verified -> "Verified"
    RouteCheck.Unconfirmed -> "Unconfirmed — Android did not report the device"
    is RouteCheck.Mismatch -> "Mismatch"
}

fun formatDuration(ms: Long): String {
    val totalSeconds = ms / 1000
    return "%02d:%02d".format(Locale.US, totalSeconds / 60, totalSeconds % 60)
}
