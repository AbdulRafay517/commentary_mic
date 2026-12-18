package com.commentarymic.app.ui

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.commentarymic.app.audio.Effect
import com.commentarymic.app.data.settings.AppSettings
import com.commentarymic.app.data.settings.HapticPrefs
import com.commentarymic.app.ui.settings.SettingsActions
import com.commentarymic.app.ui.settings.SettingsScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule val rule = createComposeRule()

    private val gains = mutableListOf<Float>()
    private val actions = SettingsActions(update = {}, setGain = { gains += it }, changeFolder = {}, openDiagnostics = {})

    private fun show(settings: AppSettings = AppSettings(), effects: Set<Effect> = Effect.entries.toSet(), live: Boolean = false) =
        rule.setContent { SettingsScreen(settings, null, effects, rawSupported = true, live = live, actions = actions) }

    @Test fun unavailableEffectIsDisabledWithReason() {
        show(effects = setOf(Effect.NOISE_SUPPRESSION))
        rule.onNodeWithTag("switch-ECHO_CANCELLATION").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Not available on this device", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test fun hapticCategoriesFollowMaster() {
        show(AppSettings(haptics = HapticPrefs(master = false)))
        for (tag in listOf("activation", "deactivation", "warnings", "completion")) {
            rule.onNodeWithTag("switch-haptic-$tag").performScrollTo().assertIsNotEnabled()
        }
    }

    @Test fun gainSliderSnapsToWholeDb() {
        show()
        rule.onNodeWithTag("gain-slider").performScrollTo().performTouchInput { swipeRight() }
        assertTrue(gains.isNotEmpty())
        assertTrue(gains.toString(), gains.all { it == kotlin.math.round(it) && it in -12f..24f })
    }

    @Test fun controlsLockedWhileLive() {
        show(live = true)
        for (tag in listOf("switch-keep-screen-on", "switch-NOISE_SUPPRESSION", "switch-raw", "switch-haptic-master")) {
            rule.onNodeWithTag(tag).performScrollTo().assertIsNotEnabled()
        }
    }
}
