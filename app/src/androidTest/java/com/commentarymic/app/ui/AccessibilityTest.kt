package com.commentarymic.app.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.audio.Effect
import com.commentarymic.app.data.db.RecordingEntity
import com.commentarymic.app.data.settings.AppSettings
import com.commentarymic.app.recording.RecordingStatus
import com.commentarymic.app.session.InteractionMode
import com.commentarymic.app.session.SessionState
import com.commentarymic.app.session.SessionUi
import com.commentarymic.app.ui.live.LiveActions
import com.commentarymic.app.ui.live.LiveScreen
import com.commentarymic.app.ui.live.LiveState
import com.commentarymic.app.ui.live.PairHistory
import com.commentarymic.app.ui.onboarding.OnboardingActions
import com.commentarymic.app.ui.onboarding.OnboardingScreen
import com.commentarymic.app.ui.onboarding.OnboardingState
import com.commentarymic.app.ui.onboarding.OnboardingStep
import com.commentarymic.app.ui.recordings.RecordingsActions
import com.commentarymic.app.ui.recordings.RecordingsScreen
import com.commentarymic.app.ui.settings.SettingsActions
import com.commentarymic.app.ui.settings.SettingsScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AccessibilityTest {
    @get:Rule val rule = createComposeRule()

    private val mic = AudioDeviceOption(1, 15, "Built-in mic", isInput = true)
    private val speaker = AudioDeviceOption(2, 2, "Built-in speaker", isInput = false)

    private fun live(state: SessionState = SessionState.IDLE) = LiveState(
        SessionUi(state = state), listOf(mic), listOf(speaker), mic, speaker, InteractionMode.TOGGLE, PairHistory(2, 0), null,
    )

    private val liveActions = LiveActions({}, {}, {}, {}, {}, {}, {})
    private val take = RecordingEntity("a", "cm-a", "file:///a.m4a", 61_000, 2_048, 0, 48_000, 1, "AAC-LC", 192_000, RecordingStatus.COMPLETED, false)

    private val screens: List<@Composable () -> Unit> = listOf(
        { LiveScreen(live(), liveActions) },
        { RecordingsScreen(listOf(take), null, RecordingsActions({}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {})) },
        { SettingsScreen(AppSettings(), "Music", Effect.entries.toSet(), true, false, SettingsActions({}, {}, {}, {})) },
        {
            OnboardingScreen(
                OnboardingState(inputs = listOf(mic), outputs = listOf(speaker), input = mic, output = speaker),
                OnboardingActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
                initialStep = OnboardingStep.DEVICES,
            )
        },
        { AppShell(AppSettings(onboardingDone = true), {}, { Text("Live page") }, { Text("Recordings page") }, { _, _ -> Text("Settings page") }, {}) },
    )

    private fun clickables(): List<SemanticsNodeInteraction> {
        val nodes = rule.onAllNodes(hasClickAction())
        return nodes.fetchSemanticsNodes().indices.map { nodes[it] }
    }

    // setContent may run once per test, so the screen under check is switched through state.
    private fun forEachScreen(check: () -> Unit) {
        val index = mutableIntStateOf(0)
        rule.setContent { screens[index.intValue]() }
        for (i in screens.indices) {
            index.intValue = i
            rule.waitForIdle()
            check()
        }
    }

    @Test fun everyClickableHasLabel() = forEachScreen {
        for (node in clickables()) {
            val config = node.fetchSemanticsNode().config
            val labelled = SemanticsProperties.ContentDescription in config || SemanticsProperties.Text in config
            assertTrue("unlabelled clickable: $config", labelled)
        }
    }

    // Touch bounds include the minimum-interactive padding Material adds around small visuals.
    @Test fun touchTargetsAtLeast48dp() = forEachScreen {
        val min = with(rule.density) { 48.dp.toPx() } - 1f
        for (node in clickables()) {
            val semantics = node.fetchSemanticsNode()
            val bounds = semantics.touchBoundsInRoot
            // Rows below the fold of a lazy list are composed but clipped to nothing by the viewport; they are
            // the same composables as the visible rows checked here.
            if (bounds.isEmpty) continue
            assertTrue("small target ${bounds.width}x${bounds.height}px: ${semantics.config}", bounds.width >= min && bounds.height >= min)
        }
    }

    @Test fun fontScale2DoesNotClipTalkSwitch() {
        rule.setContent { DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) { LiveScreen(live(), liveActions) } }
        rule.onNodeWithTag("mic-button").assertIsDisplayed()
        rule.onNodeWithText("Tap", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Ready").assertIsDisplayed()
    }

    @Test fun stateIsNotColorOnly() {
        rule.setContent { LiveScreen(live(SessionState.ACTIVE), liveActions) }
        rule.onNodeWithText("Live").assertIsDisplayed()
        rule.onNodeWithText("On air", useUnmergedTree = true).assertIsDisplayed()
    }
}
