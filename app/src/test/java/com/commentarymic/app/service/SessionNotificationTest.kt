package com.commentarymic.app.service

import com.commentarymic.app.audio.AudioDeviceOption
import com.commentarymic.app.session.SessionState
import com.commentarymic.app.session.SessionUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionNotificationTest {
    private val ui = SessionUi(
        input = AudioDeviceOption(1, 15, "Built-in mic", isInput = true),
        output = AudioDeviceOption(2, 2, "Speaker", isInput = false),
        activeSinceWall = 1_700_000_000_000,
    )

    @Test fun activeShowsOnAirWithChronometer() {
        val c = checkNotNull(notificationContent(ui.copy(state = SessionState.ACTIVE)))
        assertEquals("On air", c.title)
        assertEquals("Built-in mic → Speaker", c.text)
        assertNull(c.shortCriticalText)
        assertEquals(1_700_000_000_000, c.chronometerBase)
        assertTrue(c.showStop)
        assertFalse(c.warning)
    }

    @Test fun outputLostWarnsAndKeepsStop() {
        val c = checkNotNull(notificationContent(ui.copy(state = SessionState.OUTPUT_LOST)))
        assertEquals("Recording — speaker disconnected", c.title)
        assertEquals("Monitoring stopped. Recording continues.", c.text)
        assertEquals("REC", c.shortCriticalText)
        assertTrue(c.warning)
        assertTrue(c.showStop)
    }

    @Test fun finalizingHasNoStop() {
        for (state in listOf(SessionState.STOPPING, SessionState.FINALIZING)) {
            val c = checkNotNull(notificationContent(ui.copy(state = state)))
            assertEquals("Saving recording…", c.title)
            assertEquals("Speaker", c.text)
            assertEquals("", c.shortCriticalText)
            assertFalse(c.showStop)
        }
    }

    @Test fun terminalStatesHaveNoNotification() {
        for (state in listOf(SessionState.COMPLETED, SessionState.FAILED, SessionState.IDLE)) {
            assertNull(state.name, notificationContent(ui.copy(state = state)))
        }
    }
}
