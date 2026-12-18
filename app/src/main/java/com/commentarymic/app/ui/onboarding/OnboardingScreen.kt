package com.commentarymic.app.ui.onboarding

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.session.InteractionMode

enum class OnboardingStep { WELCOME, MICROPHONE, NOTIFICATIONS, DEVICES, FOLDER, MODE, TEST }

/** Android 12 has no notification permission to ask for, so that step disappears below API 33. */
fun nextStep(step: OnboardingStep, sdk: Int): OnboardingStep? {
    val next = OnboardingStep.entries.getOrNull(step.ordinal + 1) ?: return null
    return if (next == OnboardingStep.NOTIFICATIONS && sdk < Build.VERSION_CODES.TIRAMISU) nextStep(next, sdk) else next
}

data class OnboardingState(
    val micGranted: Boolean = false,
    val micDenied: Boolean = false,
    val notificationsGranted: Boolean = false,
    val inputs: List<AudioDeviceOption> = emptyList(),
    val outputs: List<AudioDeviceOption> = emptyList(),
    val input: AudioDeviceOption? = null,
    val output: AudioDeviceOption? = null,
    val folderName: String? = null,
    val mode: InteractionMode = InteractionMode.HOLD,
    val testRunning: Boolean = false,
    val inputLevel: Float = 0f,
)

data class OnboardingActions(
    val requestMic: () -> Unit,
    val requestNotifications: () -> Unit,
    val openAppSettings: () -> Unit,
    val pickFolder: () -> Unit,
    val selectInput: (AudioDeviceOption) -> Unit,
    val selectOutput: (AudioDeviceOption) -> Unit,
    val selectMode: (InteractionMode) -> Unit,
    val startTest: () -> Unit,
    val stopTest: () -> Unit,
    val finish: () -> Unit,
)

@Composable
fun OnboardingScreen(
    state: OnboardingState,
    actions: OnboardingActions,
    initialStep: OnboardingStep = OnboardingStep.WELCOME,
    sdk: Int = Build.VERSION.SDK_INT,
) {
    var step by rememberSaveable { mutableStateOf(initialStep) }
    val advance = { nextStep(step, sdk)?.let { step = it } ?: actions.finish() }
    val visible = OnboardingStep.entries.filter { it != OnboardingStep.NOTIFICATIONS || sdk >= Build.VERSION_CODES.TIRAMISU }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            "Step ${visible.indexOf(step) + 1} of ${visible.size}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            StepBody(step, state, actions)
        }
        StepButtons(step, state, actions, advance)
    }
}

@Composable
private fun StepBody(step: OnboardingStep, state: OnboardingState, actions: OnboardingActions) {
    when (step) {
        OnboardingStep.WELCOME -> Heading(
            "Talk over live sound",
            "Commentary Mic sends your voice to the speaker or headphones you choose, and records every take on this phone.",
        )
        OnboardingStep.MICROPHONE -> {
            Heading("Allow the microphone", "Needed to hear you. Audio stays on this phone.")
            if (state.micDenied && !state.micGranted) {
                Text("Microphone permission is required to start a session.", color = MaterialTheme.colorScheme.error)
            }
        }
        OnboardingStep.NOTIFICATIONS -> Heading(
            "Show a session notification",
            "When you leave the app during a session, the notification keeps the microphone on and gives you a Stop button.",
        )
        OnboardingStep.DEVICES -> {
            Heading("Pick your microphone and speaker", "You can change these on the Live tab before each session.")
            DeviceChoice("Microphone", state.inputs, state.input, actions.selectInput)
            DeviceChoice("Speaker", state.outputs, state.output, actions.selectOutput)
        }
        OnboardingStep.FOLDER -> {
            Heading(
                "Choose where recordings go",
                "Finished takes are copied to this folder. Skip to keep them in the app for now; you can choose a folder later in Settings.",
            )
            state.folderName?.let { Text("Saving to $it", style = MaterialTheme.typography.bodyLarge) }
        }
        OnboardingStep.MODE -> {
            Heading("How do you want to talk?", "Hold keeps the mic open only while your finger is down. Toggle keeps it open until you tap again.")
            Choice("Hold to talk", state.mode == InteractionMode.HOLD) { actions.selectMode(InteractionMode.HOLD) }
            Choice("Tap to toggle", state.mode == InteractionMode.TOGGLE) { actions.selectMode(InteractionMode.TOGGLE) }
        }
        OnboardingStep.TEST -> {
            Heading("Check your route", "Start a 3-second test and speak. The meter should move, and you should hear yourself. The test is not saved.")
            LinearProgressIndicator(progress = { state.inputLevel }, modifier = Modifier.fillMaxWidth().height(12.dp))
        }
    }
}

@Composable
private fun StepButtons(step: OnboardingStep, state: OnboardingState, actions: OnboardingActions, advance: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
        when (step) {
            OnboardingStep.MICROPHONE -> MicButtons(state, actions, advance)
            OnboardingStep.NOTIFICATIONS ->
                SkippableButtons(state.notificationsGranted, "Allow notifications", actions.requestNotifications, advance)
            OnboardingStep.FOLDER -> SkippableButtons(state.folderName != null, "Choose folder", actions.pickFolder, advance)
            OnboardingStep.TEST -> TestButtons(state, actions)
            else -> Button(onClick = advance) { Text("Continue") }
        }
    }
}

@Composable
private fun MicButtons(state: OnboardingState, actions: OnboardingActions, advance: () -> Unit) {
    when {
        state.micGranted -> Unit
        state.micDenied -> OutlinedButton(onClick = actions.openAppSettings) { Text("Open settings") }
        else -> OutlinedButton(onClick = actions.requestMic) { Text("Allow microphone") }
    }
    Button(onClick = advance, enabled = state.micGranted) { Text("Continue") }
}

@Composable
private fun SkippableButtons(done: Boolean, askLabel: String, ask: () -> Unit, advance: () -> Unit) {
    TextButton(onClick = advance) { Text("Skip") }
    if (done) Button(onClick = advance) { Text("Continue") } else Button(onClick = ask) { Text(askLabel) }
}

@Composable
private fun TestButtons(state: OnboardingState, actions: OnboardingActions) {
    if (state.testRunning) {
        OutlinedButton(onClick = actions.stopTest) { Text("Stop test") }
    } else {
        OutlinedButton(onClick = actions.startTest, enabled = state.micGranted) { Text("Start test") }
    }
    Button(onClick = actions.finish, enabled = !state.testRunning) { Text("Start using Commentary Mic") }
}

@Composable
private fun Heading(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.headlineMedium)
    Text(body, style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun DeviceChoice(
    label: String,
    options: List<AudioDeviceOption>,
    selected: AudioDeviceOption?,
    onSelect: (AudioDeviceOption) -> Unit,
) {
    Text(label, style = MaterialTheme.typography.titleMedium)
    Column(Modifier.selectableGroup()) {
        if (options.isEmpty()) Text("None available", color = MaterialTheme.colorScheme.onSurfaceVariant)
        options.forEach { Choice(it.label, it.id == selected?.id) { onSelect(it) } }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, onClick = onClick, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
    }
}
