package com.commentarymic.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.commentarymic.app.audio.Effect
import com.commentarymic.app.data.settings.AppSettings
import com.commentarymic.app.data.settings.BITRATE_CHOICES
import com.commentarymic.app.data.settings.HapticPrefs
import com.commentarymic.app.data.settings.ThemeMode
import com.commentarymic.app.session.InteractionMode
import kotlin.math.roundToInt

private const val NOT_AVAILABLE = "Not available on this device"
private const val MIN_GAIN = -12f
private const val MAX_GAIN = 24f

data class SettingsActions(
    val update: ((AppSettings) -> AppSettings) -> Unit,
    val setGain: (Float) -> Unit,
    val changeFolder: () -> Unit,
    val openDiagnostics: () -> Unit,
)

/** Every change applies to the next session; while one runs, nothing here can change (FR-13). */
@Composable
fun SettingsScreen(
    settings: AppSettings,
    folderName: String?,
    effectAvailability: Set<Effect>,
    rawSupported: Boolean,
    live: Boolean,
    actions: SettingsActions,
    bottomInset: Dp = 0.dp,
) {
    val on = !live
    val update = actions.update
    LazyColumn(
        modifier = Modifier.testTag("settings-list"),
        contentPadding = PaddingValues(bottom = 24.dp + bottomInset),
    ) {
        item { Section("Session") }
        item {
            Choice("Talk control", InteractionMode.entries, settings.interactionMode, on, { modeLabel(it) }) { m ->
                update { it.copy(interactionMode = m) }
            }
        }
        item {
            SwitchRow("Keep screen on during a session", null, settings.keepScreenOn, on, "switch-keep-screen-on") { v ->
                update { it.copy(keepScreenOn = v) }
            }
        }

        item { Section("Recording") }
        item {
            ListItem(
                headlineContent = { Text("Folder") },
                supportingContent = { Text(folderName ?: "None — recordings stay in the app") },
                trailingContent = { TextButton(onClick = actions.changeFolder, enabled = on) { Text("Change") } },
            )
        }
        item {
            Choice("Quality", BITRATE_CHOICES, settings.bitrate, on, { "${it / 1000} kbps" }) { b -> update { it.copy(bitrate = b) } }
        }

        item { Section("Processing") }
        item { EffectRow("Noise suppression", Effect.NOISE_SUPPRESSION, settings, effectAvailability, on, update) }
        item { EffectRow("Echo cancellation", Effect.ECHO_CANCELLATION, settings, effectAvailability, on, update) }
        item { EffectRow("Auto gain", Effect.AUTO_GAIN, settings, effectAvailability, on, update) }
        item {
            SwitchRow(
                "Raw microphone", if (rawSupported) "Skips Android's own voice processing" else NOT_AVAILABLE,
                settings.processing.raw, on && rawSupported, "switch-raw",
            ) { v -> update { it.copy(processing = it.processing.copy(raw = v)) } }
        }
        item { GainRow(settings.processing.gainDb, on, actions.setGain) }

        item { Section("Haptics") }
        item { HapticRows(settings.haptics, on) { h -> update { it.copy(haptics = h) } } }

        item { Section("Appearance") }
        item {
            Choice("Theme", ThemeMode.entries, settings.theme, true, { themeLabel(it) }) { t -> update { it.copy(theme = t) } }
        }

        item { Section("About") }
        item {
            ListItem(
                headlineContent = { Text("Diagnostics") },
                supportingContent = { Text("Session history, latency and routes") },
                trailingContent = { TextButton(onClick = actions.openDiagnostics) { Text("Open") } },
            )
        }
        item { ListItem(headlineContent = { Text("Version") }, supportingContent = { Text(appVersion()) }) }
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        Modifier.padding(start = 16.dp, top = 24.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

// The whole row is the toggle, so screen readers announce the switch with its title (NFR-07).
@Composable
private fun SwitchRow(title: String, subtitle: String?, checked: Boolean, enabled: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = { Switch(checked, onCheckedChange = null, enabled = enabled) },
        modifier = Modifier
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .testTag(tag),
    )
}

@Composable
private fun EffectRow(
    title: String,
    effect: Effect,
    settings: AppSettings,
    available: Set<Effect>,
    enabled: Boolean,
    update: ((AppSettings) -> AppSettings) -> Unit,
) {
    val p = settings.processing
    val checked = when (effect) {
        Effect.NOISE_SUPPRESSION -> p.noiseSuppression
        Effect.ECHO_CANCELLATION -> p.echoCancellation
        Effect.AUTO_GAIN -> p.autoGain
    }
    val supported = effect in available
    SwitchRow(title, if (supported) null else NOT_AVAILABLE, checked && supported, enabled && supported, "switch-${effect.name}") { v ->
        update {
            it.copy(
                processing = when (effect) {
                    Effect.NOISE_SUPPRESSION -> it.processing.copy(noiseSuppression = v)
                    Effect.ECHO_CANCELLATION -> it.processing.copy(echoCancellation = v)
                    Effect.AUTO_GAIN -> it.processing.copy(autoGain = v)
                },
            )
        }
    }
}

@Composable
private fun GainRow(gainDb: Float, enabled: Boolean, setGain: (Float) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("Microphone gain: ${"%+d".format(gainDb.roundToInt())} dB", style = MaterialTheme.typography.bodyLarge)
        Slider(
            value = gainDb,
            onValueChange = { setGain(it.roundToInt().toFloat()) },
            valueRange = MIN_GAIN..MAX_GAIN,
            steps = (MAX_GAIN - MIN_GAIN).toInt() - 1,  // one stop per whole dB
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().testTag("gain-slider"),
        )
    }
}

@Composable
private fun HapticRows(h: HapticPrefs, enabled: Boolean, onChange: (HapticPrefs) -> Unit) {
    Column {
        SwitchRow("Haptic feedback", null, h.master, enabled, "switch-haptic-master") { onChange(h.copy(master = it)) }
        val sub = enabled && h.master
        SwitchRow("Mic on", null, h.activation, sub, "switch-haptic-activation") { onChange(h.copy(activation = it)) }
        SwitchRow("Mic off", null, h.deactivation, sub, "switch-haptic-deactivation") { onChange(h.copy(deactivation = it)) }
        SwitchRow("Warnings", null, h.warnings, sub, "switch-haptic-warnings") { onChange(h.copy(warnings = it)) }
        SwitchRow("Recording saved", null, h.completion, sub, "switch-haptic-completion") { onChange(h.copy(completion = it)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(title: String, options: List<T>, selected: T, enabled: Boolean, label: (T) -> String, onSelect: (T) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 8.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { i, option ->
                SegmentedButton(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    enabled = enabled,
                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    label = { Text(label(option)) },
                )
            }
        }
    }
}

private fun modeLabel(m: InteractionMode) = if (m == InteractionMode.HOLD) "Hold to talk" else "Tap to toggle"

private fun themeLabel(t: ThemeMode) = when (t) {
    ThemeMode.SYSTEM -> "System"
    ThemeMode.LIGHT -> "Light"
    ThemeMode.DARK -> "Dark"
}

@Composable
private fun appVersion(): String {
    val context = LocalContext.current
    return context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
}
