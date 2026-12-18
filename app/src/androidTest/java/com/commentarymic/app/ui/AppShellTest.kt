package com.commentarymic.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.audio.Effect
import com.commentarymic.app.data.settings.AppSettings
import com.commentarymic.app.data.settings.ThemeMode
import com.commentarymic.app.session.InteractionMode
import com.commentarymic.app.session.SessionUi
import com.commentarymic.app.ui.live.LiveActions
import com.commentarymic.app.ui.live.LiveScreen
import com.commentarymic.app.ui.live.LiveState
import com.commentarymic.app.ui.live.PairHistory
import com.commentarymic.app.ui.recordings.RecordingsActions
import com.commentarymic.app.ui.recordings.RecordingsScreen
import com.commentarymic.app.ui.settings.SettingsActions
import com.commentarymic.app.ui.settings.SettingsScreen
import com.commentarymic.app.ui.theme.CommentaryMicTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppShellTest {
    @get:Rule val rule = createComposeRule()

    private val calls = mutableListOf<String>()
    private val gains = mutableListOf<Float>()

    private fun show(
        done: Boolean = true,
        swipeEnabled: Boolean = true,
        live: @Composable (Dp) -> Unit = { Text("Live screen", Modifier.testTag("live")) },
        settingsScreen: @Composable (Dp, () -> Unit) -> Unit = { _, openDiagnostics ->
            Button(onClick = openDiagnostics, modifier = Modifier.testTag("settings")) { Text("Open diagnostics") }
        },
        recordings: @Composable (Dp) -> Unit = { Text("Recordings screen", Modifier.testTag("recordings")) },
    ) = rule.setContent {
        AppShell(
            settings = AppSettings(onboardingDone = done),
            onboarding = { Box(Modifier.testTag("onboarding")) },
            live = live,
            recordings = recordings,
            settingsScreen = settingsScreen,
            diagnostics = { back -> Button(onClick = back, modifier = Modifier.testTag("diagnostics")) { Text("Back") } },
            swipeEnabled = swipeEnabled,
        )
    }

    private val holdToTalk: @Composable (Dp) -> Unit = { inset ->
        val mic = AudioDeviceOption(1, 15, "Built-in mic", isInput = true)
        val speaker = AudioDeviceOption(2, 2, "Built-in speaker", isInput = false)
        LiveScreen(
            LiveState(SessionUi(), listOf(mic), listOf(speaker), mic, speaker, InteractionMode.HOLD, PairHistory(0, 0), null),
            LiveActions({}, {}, {}, { calls += "start" }, { calls += "stop" }, {}, {}),
            bottomInset = inset,
        )
    }

    @Test fun onboardingShownUntilDone() {
        show(done = false)
        rule.onNodeWithTag("onboarding").assertExists()
        rule.onNodeWithText("Recordings").assertDoesNotExist()
    }

    @Test fun tabsSwitchContent() {
        show()
        rule.onNodeWithTag("live").assertIsDisplayed()
        rule.onNodeWithText("Live").assertIsSelected().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        rule.onNodeWithText("Recordings").assertIsNotSelected().performClick()
        rule.onNodeWithTag("recordings").assertIsDisplayed()
        rule.onNodeWithText("Recordings").assertIsSelected()
        rule.onNodeWithTag("live").assertDoesNotExist()
    }

    @Test fun tappingRecordingsAndSettingsTabsSlidesBothPages() {
        show(
            recordings = { inset ->
                RecordingsScreen(
                    items = emptyList(),
                    player = null,
                    actions = RecordingsActions({}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {}),
                    modifier = Modifier.fillMaxSize().testTag("recordings-page"),
                    bottomInset = inset,
                )
            },
            settingsScreen = { inset, openDiagnostics ->
                Box(Modifier.fillMaxSize().testTag("settings-page")) {
                    SettingsScreen(
                        AppSettings(), null, Effect.entries.toSet(), rawSupported = true, live = false,
                        actions = SettingsActions({}, {}, {}, openDiagnostics),
                        bottomInset = inset,
                    )
                }
            },
        )
        rule.onNodeWithText("Recordings").performClick()
        rule.onNodeWithTag("recordings-page").assertIsDisplayed()
        rule.onNodeWithText("Recordings").assertIsSelected()

        for (tab in listOf("Settings", "Recordings")) {
            rule.mainClock.autoAdvance = false
            try {
                rule.onNodeWithText(tab).performClick()
                rule.mainClock.advanceTimeBy(128)
                rule.onNodeWithTag("recordings-page").assertIsDisplayed()
                rule.onNodeWithTag("settings-page").assertIsDisplayed()
            } finally {
                rule.mainClock.autoAdvance = true
            }
            rule.onNodeWithText(tab).assertIsSelected()
        }
    }

    @Test fun swipeChangesPageBothWays() {
        show()
        rule.onNodeWithTag("pager").performTouchInput { swipeLeft() }
        rule.onNodeWithTag("recordings").assertIsDisplayed()
        rule.onNodeWithText("Recordings").assertIsSelected()
        rule.onNodeWithTag("pager").performTouchInput { swipeRight() }
        rule.onNodeWithTag("live").assertIsDisplayed()
        rule.onNodeWithText("Live").assertIsSelected()
    }

    @Test fun swipeLockedDuringHold() {
        show(swipeEnabled = false)
        rule.onNodeWithTag("pager").performTouchInput { swipeLeft() }
        rule.onNodeWithTag("live").assertIsDisplayed()
        rule.onNodeWithText("Live").assertIsSelected()
    }

    @Test fun gainSliderDragKeepsPage() {
        show(settingsScreen = { inset, _ ->
            SettingsScreen(
                AppSettings(), null, Effect.entries.toSet(), rawSupported = true, live = false,
                actions = SettingsActions(update = {}, setGain = { gains += it }, changeFolder = {}, openDiagnostics = {}),
                bottomInset = inset,
            )
        })
        rule.onNodeWithText("Settings").performClick()
        // Put the gain row in the body of the page, above the floating bar.
        rule.onNodeWithTag("settings-list").performScrollToIndex(8)
        val slider = rule.onNodeWithTag("gain-slider")
        slider.assertIsDisplayed()
        slider.performTouchInput { swipeRight(startX = width * 0.2f, endX = width * 0.8f) }
        rule.onNodeWithText("Settings").assertIsSelected()
        slider.performTouchInput { swipeLeft(startX = width * 0.8f, endX = width * 0.2f) }
        rule.waitForIdle()
        assertTrue("slider never moved", gains.size > 1)
        rule.onNodeWithTag("gain-slider").assertIsDisplayed()
        rule.onNodeWithText("Settings").assertIsSelected()
    }

    // The talk key consumes its whole gesture, so a sideways drift is still a hold and never a page swipe.
    @Test fun holdDriftingSidewaysNeverChangesPage() {
        show(live = holdToTalk)
        rule.onNodeWithTag("mic-button").performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(-60f, 0f)) }
        }
        rule.waitForIdle()
        assertEquals(listOf("start"), calls)
        rule.onNodeWithTag("mic-button").assertIsDisplayed()
        rule.onNodeWithText("Live").assertIsSelected()
        rule.onNodeWithTag("mic-button").performTouchInput { up() }
        rule.waitForIdle()
        assertEquals(listOf("start", "stop"), calls)
        rule.onNodeWithText("Live").assertIsSelected()
    }

    // Leaving Live through the bar takes the talk key off screen; the hold must end rather than run unseen.
    @Test fun leavingLiveEndsHold() {
        show(live = holdToTalk)
        val key = rule.onNodeWithTag("mic-button").fetchSemanticsNode().boundsInRoot.center
        val tab = rule.onNodeWithText("Recordings").fetchSemanticsNode().boundsInRoot.center
        rule.onRoot().performTouchInput {
            down(0, key)
            down(1, tab)
            up(1)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("recordings").assertIsDisplayed()
        assertEquals(listOf("start", "stop"), calls)
    }

    @Test fun diagnosticsBackReturnsToSettings() {
        show()
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("Open diagnostics").performClick()
        rule.onNodeWithTag("diagnostics").assertIsDisplayed()
        rule.onNodeWithText("Back").performClick()
        rule.onNodeWithTag("settings").assertIsDisplayed()
    }

    @Test fun darkModeAppliesDarkScheme() {
        var background = Color.White
        rule.setContent { CommentaryMicTheme(ThemeMode.DARK) { background = MaterialTheme.colorScheme.background } }
        rule.waitForIdle()
        assertTrue("luminance=${background.luminance()}", background.luminance() < 0.2f)
    }
}
