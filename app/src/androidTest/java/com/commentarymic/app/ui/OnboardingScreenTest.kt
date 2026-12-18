package com.commentarymic.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.commentarymic.app.ui.onboarding.OnboardingActions
import com.commentarymic.app.ui.onboarding.OnboardingScreen
import com.commentarymic.app.ui.onboarding.OnboardingState
import com.commentarymic.app.ui.onboarding.OnboardingStep
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnboardingScreenTest {
    @get:Rule val rule = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = OnboardingActions(
        requestMic = { calls += "mic" }, requestNotifications = { calls += "notifications" },
        openAppSettings = { calls += "settings" }, pickFolder = { calls += "folder" },
        selectInput = {}, selectOutput = {}, selectMode = {},
        startTest = { calls += "startTest" }, stopTest = { calls += "stopTest" }, finish = { calls += "finish" },
    )

    private fun show(step: OnboardingStep, state: OnboardingState = OnboardingState()) =
        rule.setContent { OnboardingScreen(state, actions, initialStep = step) }

    @Test fun micStepBlocksUntilGranted() {
        show(OnboardingStep.MICROPHONE, OnboardingState(micGranted = false))
        rule.onNodeWithText("Continue").assertIsNotEnabled()
    }

    @Test fun deniedMicOffersSettings() {
        show(OnboardingStep.MICROPHONE, OnboardingState(micGranted = false, micDenied = true))
        rule.onNodeWithText("Microphone permission is required to start a session.").assertIsDisplayed()
        rule.onNodeWithText("Open settings").performClick()
        assertEquals(listOf("settings"), calls)
    }

    @Test fun folderStepCanBeSkipped() {
        show(OnboardingStep.FOLDER)
        rule.onNodeWithText("Skip").performClick()
        rule.onNodeWithText("How do you want to talk?").assertIsDisplayed()
        assertEquals(emptyList<String>(), calls)
    }

    @Test fun finishMarksOnboardingDone() {
        show(OnboardingStep.TEST)
        rule.onNodeWithText("Start using Commentary Mic").performClick()
        assertEquals(listOf("finish"), calls)
    }
}
