package com.commentarymic.app.haptics

import com.commentarymic.app.data.settings.HapticPrefs
import com.commentarymic.app.haptics.HapticEvent.INVALID_OPERATION
import com.commentarymic.app.haptics.HapticEvent.MICROPHONE_ACTIVATED
import com.commentarymic.app.haptics.HapticEvent.OUTPUT_DISCONNECTED
import com.commentarymic.app.haptics.HapticEvent.RECORDING_SAVED
import com.commentarymic.app.haptics.HapticEvent.TOGGLE_ACTIVATED
import com.commentarymic.app.haptics.HapticEvent.TOGGLE_DEACTIVATED
import com.commentarymic.app.haptics.HapticEvent.INPUT_DISCONNECTED
import com.commentarymic.app.session.InteractionMode.HOLD
import com.commentarymic.app.session.InteractionMode.TOGGLE
import com.commentarymic.app.session.SessionState.ACTIVE
import com.commentarymic.app.session.SessionState.COMPLETED
import com.commentarymic.app.session.SessionState.FAILED
import com.commentarymic.app.session.SessionState.FINALIZING
import com.commentarymic.app.session.SessionState.IDLE
import com.commentarymic.app.session.SessionState.INPUT_LOST
import com.commentarymic.app.session.SessionState.OUTPUT_LOST
import com.commentarymic.app.session.SessionState.PREPARING
import com.commentarymic.app.session.SessionState.STOPPING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticsTest {
    @Test fun holdStartIsMicActivated() = assertEquals(MICROPHONE_ACTIVATED, hapticFor(IDLE, PREPARING, HOLD))

    @Test fun toggleStartAfterSaveIsToggleActivated() = assertEquals(TOGGLE_ACTIVATED, hapticFor(COMPLETED, PREPARING, TOGGLE))

    @Test fun toggleStopIsToggleDeactivated() = assertEquals(TOGGLE_DEACTIVATED, hapticFor(ACTIVE, STOPPING, TOGGLE))

    @Test fun outputLossWarns() = assertEquals(OUTPUT_DISCONNECTED, hapticFor(ACTIVE, OUTPUT_LOST, TOGGLE))

    @Test fun inputLossWarns() = assertEquals(INPUT_DISCONNECTED, hapticFor(OUTPUT_LOST, INPUT_LOST, TOGGLE))

    @Test fun saveIsSubtleSuccess() = assertEquals(RECORDING_SAVED, hapticFor(FINALIZING, COMPLETED, HOLD))

    @Test fun failedSaveIsSilent() = assertNull(hapticFor(FINALIZING, FAILED, HOLD))

    @Test fun masterOffSilencesAll() = assertTrue(HapticEvent.entries.none { shouldPlay(it, HapticPrefs(master = false)) })

    @Test fun warningsCategoryGatesInvalid() = assertFalse(shouldPlay(INVALID_OPERATION, HapticPrefs(warnings = false)))

    @Test fun defaultsPlayEverything() = assertTrue(HapticEvent.entries.all { shouldPlay(it, HapticPrefs()) })
}
