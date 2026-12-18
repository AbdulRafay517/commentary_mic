package com.commentarymic.app.ui

import com.commentarymic.app.ui.onboarding.OnboardingStep
import com.commentarymic.app.ui.onboarding.nextStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnboardingStepTest {
    @Test fun notificationsSkippedBelow33() = assertEquals(OnboardingStep.DEVICES, nextStep(OnboardingStep.MICROPHONE, 32))

    @Test fun notificationsAskedFrom33() = assertEquals(OnboardingStep.NOTIFICATIONS, nextStep(OnboardingStep.MICROPHONE, 33))

    @Test fun lastStepEnds() = assertNull(nextStep(OnboardingStep.TEST, 36))
}
