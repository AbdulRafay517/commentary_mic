package com.commentarymic.app.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.audio.EngineStats
import com.commentarymic.app.session.InteractionMode
import com.commentarymic.app.session.SessionState
import com.commentarymic.app.session.SessionUi
import com.commentarymic.app.ui.live.LiveActions
import com.commentarymic.app.ui.live.LiveScreen
import com.commentarymic.app.ui.live.LiveState
import com.commentarymic.app.ui.live.PairHistory
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LiveScreenTest {
    @get:Rule val rule = createComposeRule()

    private val mic = AudioDeviceOption(1, 15, "Built-in mic", isInput = true)
    private val speaker = AudioDeviceOption(2, 2, "Built-in speaker", isInput = false)
    private val calls = mutableListOf<String>()
    private val actions = LiveActions(
        onSelectInput = {}, onSelectOutput = {}, onModeChange = {},
        onStart = { calls += "start" }, onStop = { calls += "stop" }, onToggle = { calls += "toggle" },
        onInvalid = { calls += "invalid" },
    )

    private fun state(state: SessionState, mode: InteractionMode = InteractionMode.HOLD) = LiveState(
        ui = SessionUi(state = state), inputs = listOf(mic), outputs = listOf(speaker), input = mic, output = speaker,
        mode = mode, pairHistory = PairHistory(0, 0), banner = null,
    )

    private fun show(s: LiveState) = rule.setContent { LiveScreen(s, actions) }

    @Test fun pickersDisabledWhileActive() {
        show(state(SessionState.ACTIVE))
        rule.onNodeWithTag("input-picker").assertIsNotEnabled()
        rule.onNodeWithTag("output-picker").assertIsNotEnabled()
    }

    @Test fun pickersEnabledWhenIdle() {
        show(state(SessionState.IDLE))
        rule.onNodeWithTag("input-picker").assertIsEnabled()
        rule.onNodeWithTag("output-picker").assertIsEnabled()
    }

    @Test fun outputLostShowsMessage() {
        show(state(SessionState.OUTPUT_LOST))
        rule.onNodeWithText("Output disconnected — recording continues, monitoring stopped").assertExists()
    }

    // The start-or-stop decision belongs to the controller; the screen must not read stale state.
    @Test fun toggleModeTapsAlwaysToggle() {
        show(state(SessionState.IDLE, InteractionMode.TOGGLE))
        rule.onNodeWithTag("mic-button").performClick()
        rule.onNodeWithTag("mic-button").performClick()
        assertEquals(listOf("toggle", "toggle"), calls)
    }

    @Test fun holdSurvivesFingerDrift() {
        show(state(SessionState.IDLE))
        rule.onNodeWithTag("mic-button").performTouchInput {
            down(center)
            moveBy(Offset(0f, -150f))
        }
        rule.waitForIdle()
        assertEquals(listOf("start"), calls)
        rule.onNodeWithTag("mic-button").performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf("start", "stop"), calls)
    }

    @Test fun missingSelectedDeviceBlocksStart() {
        show(state(SessionState.IDLE, InteractionMode.TOGGLE).copy(output = null))
        rule.onNodeWithText("Not connected").assertExists()
        rule.onNodeWithTag("mic-button").performClick()
        assertEquals(listOf("invalid"), calls)
    }

    @Test fun levelMeterReflectsPeak() {
        val stats = EngineStats.from(LongArray(EngineStats.SIZE).also { it[15] = 500 })
        show(state(SessionState.ACTIVE).copy(ui = SessionUi(state = SessionState.ACTIVE, stats = stats)))
        rule.onNodeWithTag("level-meter").assertRangeInfoEquals(ProgressBarRangeInfo(0.5f, 0f..1f))
    }

    @Test fun bannerShown() {
        show(state(SessionState.IDLE).copy(banner = "Recovered 1 unfinished recording(s)"))
        rule.onNodeWithText("Recovered 1 unfinished recording(s)").assertExists()
    }

    @Test fun pairHintShown() {
        show(state(SessionState.IDLE).copy(pairHistory = PairHistory(3, 1)))
        rule.onNodeWithText("Failed 1 of 3 earlier sessions with this pair").assertExists()
    }
}
