package com.commentarymic.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.commentarymic.app.data.settings.AppSettings
import com.commentarymic.app.data.settings.ThemeMode
import com.commentarymic.app.ui.theme.CommentaryMicTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppShellTest {
    @get:Rule val rule = createComposeRule()

    private fun show(done: Boolean) = rule.setContent {
        AppShell(
            settings = AppSettings(onboardingDone = done),
            onboarding = { Box(Modifier.testTag("onboarding")) },
            live = { Text("Live screen", Modifier.testTag("live")) },
            recordings = { Text("Recordings screen", Modifier.testTag("recordings")) },
            settingsScreen = { openDiagnostics ->
                Button(onClick = openDiagnostics, modifier = Modifier.testTag("settings")) { Text("Open diagnostics") }
            },
            diagnostics = { back -> Button(onClick = back, modifier = Modifier.testTag("diagnostics")) { Text("Back") } },
        )
    }

    @Test fun onboardingShownUntilDone() {
        show(done = false)
        rule.onNodeWithTag("onboarding").assertExists()
        rule.onNodeWithText("Recordings").assertDoesNotExist()
    }

    @Test fun tabsSwitchContent() {
        show(done = true)
        rule.onNodeWithTag("live").assertIsDisplayed()
        rule.onNodeWithText("Recordings").performClick()
        rule.onNodeWithTag("recordings").assertIsDisplayed()
    }

    @Test fun diagnosticsBackReturnsToSettings() {
        show(done = true)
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
