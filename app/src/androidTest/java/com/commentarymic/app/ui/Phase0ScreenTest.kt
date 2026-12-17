package com.commentarymic.app.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.session.SessionState
import com.commentarymic.app.session.SessionUi
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Phase0ScreenTest {
    @get:Rule val rule = createComposeRule()

    private val mic = AudioDeviceOption(1, 15, "Built-in mic", isInput = true)
    private val speaker = AudioDeviceOption(2, 2, "Built-in speaker", isInput = false)
    private val calls = mutableListOf<String>()
    private val actions = Phase0Actions(
        onSelectInput = {}, onSelectOutput = {}, onSelectPreset = {}, onModeChange = {},
        onStart = { calls += "start" }, onStop = { calls += "stop" }, onPlay = {},
    )

    private fun selection(mode: InteractionMode) = Selection(
        inputs = listOf(mic), outputs = listOf(speaker), input = mic, output = speaker, mode = mode,
    )

    private fun show(state: SessionState, mode: InteractionMode = InteractionMode.HOLD) = rule.setContent {
        Phase0Screen(ui = SessionUi(state = state), selection = selection(mode), actions = actions)
    }

    @Test fun pickersDisabledWhileActive() {
        show(SessionState.ACTIVE)
        rule.onNodeWithTag("input-picker").assertIsNotEnabled()
        rule.onNodeWithTag("output-picker").assertIsNotEnabled()
    }

    @Test fun pickersEnabledWhenIdle() {
        show(SessionState.IDLE)
        rule.onNodeWithTag("input-picker").assertIsEnabled()
        rule.onNodeWithTag("output-picker").assertIsEnabled()
    }

    @Test fun outputLostShowsMessage() {
        show(SessionState.OUTPUT_LOST)
        rule.onNodeWithText("Output disconnected — recording continues, monitoring stopped").assertExists()
    }

    @Test fun toggleModeTapCallsStartThenStop() {
        var state by mutableStateOf(SessionState.IDLE)
        rule.setContent {
            Phase0Screen(ui = SessionUi(state = state), selection = selection(InteractionMode.TOGGLE), actions = actions)
        }
        rule.onNodeWithTag("mic-button").performClick()
        state = SessionState.ACTIVE
        rule.waitForIdle()
        rule.onNodeWithTag("mic-button").performClick()
        assertEquals(listOf("start", "stop"), calls)
    }

    @Test fun holdSurvivesFingerDriftInScrollableList() {
        val many = (1..30).map { RecordingItem(java.io.File("/sdcard/cm-$it.m4a"), 1_000L) }
        rule.setContent {
            Phase0Screen(
                ui = SessionUi(state = SessionState.IDLE),
                selection = selection(InteractionMode.HOLD).copy(recordings = many),
                actions = actions,
            )
        }
        rule.onNodeWithTag("mic-button").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, -150f))
        }
        rule.waitForIdle()
        assertEquals(listOf("start"), calls)
        rule.onNodeWithTag("mic-button").performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf("start", "stop"), calls)
    }

    @Test fun emptyRecordingsShowsEmptyState() {
        show(SessionState.IDLE)
        rule.onNodeWithText("No recordings yet").assertExists()
    }
}
