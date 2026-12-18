package com.commentarymic.app.ui.diagnostics

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.commentarymic.app.audio.EngineStats
import com.commentarymic.app.data.db.SessionEntity
import com.commentarymic.app.session.SessionUi
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DiagnosticsScreen(ui: SessionUi, recent: List<SessionEntity>, onShare: () -> Unit, back: () -> Unit) {
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = back) { Text("Back") }
            Text("Diagnostics", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onShare, enabled = recent.isNotEmpty()) { Text("Share report") }
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { LiveCounters(ui.stats) }
            item { Text("Recent sessions", style = MaterialTheme.typography.titleMedium) }
            if (recent.isEmpty()) item { Text("No sessions yet", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(recent, key = { it.id }) { SessionCard(it) }
        }
    }
}

@Composable
private fun LiveCounters(stats: EngineStats?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Engine", style = MaterialTheme.typography.titleMedium)
            if (stats == null) {
                Text("No session has run since the app started", color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Line("Sample rate", "${stats.sampleRate} Hz")
            Line("Input / output device id", "${stats.actualInputId} / ${stats.actualOutputId}")
            Line("Burst in / out", "${stats.inputBurstFrames} / ${stats.outputBurstFrames} frames")
            Line("Input latency", ms(stats.inputLatencyMs))
            Line("Output latency", ms(stats.outputLatencyMs))
            Line("Estimated end-to-end", ms(stats.estimatedLatencyMs))
            Line("Frames in / out", "${stats.inputFrames} / ${stats.outputFrames}")
            Line("Playback queue", "${stats.playbackQueueFrames} frames")
            Line("Monitoring gaps", "${stats.underrunFrames} frames")
            Line("Monitoring trimmed", "${stats.trimmedFrames} frames")
            Line("Recording dropped", "${stats.recordOverflowFrames} frames")
            Line("Record buffer peak", "${stats.recordRingPeakFrames} frames")
            Line("XRuns in / out", "${stats.inputXRuns} / ${stats.outputXRuns}")
            Line("Output open", if (stats.outputOpen) "Yes" else "No")
            Line("Lost in / out", "${stats.inputLost} / ${stats.outputLost}")
        }
    }
}

@Composable
private fun SessionCard(s: SessionEntity) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.startedAt)),
                style = MaterialTheme.typography.titleSmall,
            )
            Line("Pair", "${s.inputName.ifBlank { "type ${s.inputType}" }} → ${s.outputName.ifBlank { "type ${s.outputType}" }}")
            Line("Result", s.finalState ?: "Unknown")
            Line("Route", s.route ?: "Unknown")
            Line("Latency", ms(s.estimatedLatencyMs))
            Line("Gaps / dropped", "${s.underrunFrames} / ${s.recordOverflowFrames} frames")
            Line("Startup / finalize", "${s.startupMs?.let { "$it ms" } ?: "—"} / ${s.finalizeMs?.let { "$it ms" } ?: "—"}")
        }
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun ms(v: Double?): String = v?.let { "%.1f ms".format(Locale.US, it) } ?: "Unknown"
