package com.commentarymic.app.session

import com.commentarymic.app.platform.START_MIN_FREE_BYTES
import com.commentarymic.app.platform.STOP_FREE_BYTES
import com.commentarymic.app.platform.canStartRecording
import com.commentarymic.app.session.InterruptionAction.MARK_INCOMPLETE
import com.commentarymic.app.session.InterruptionAction.STOP_AND_FINALIZE
import com.commentarymic.app.session.InterruptionAction.WARN_AND_CONTINUE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterruptionsTest {
    @Test fun callStopsAndFinalizes() = assertEquals(STOP_AND_FINALIZE, actionFor(Interruption.CallStarted))

    @Test fun permanentFocusLossStops() = assertEquals(STOP_AND_FINALIZE, actionFor(Interruption.FocusLost))

    @Test fun transientLossOnlyWarns() = assertEquals(WARN_AND_CONTINUE, actionFor(Interruption.FocusLostTransient))

    @Test fun silencedCaptureMarksIncomplete() = assertEquals(MARK_INCOMPLETE, actionFor(Interruption.CaptureSilenced))

    @Test fun startRefusedUnder50MiB() {
        assertFalse(canStartRecording(START_MIN_FREE_BYTES - 1))
        assertTrue(canStartRecording(START_MIN_FREE_BYTES))
    }

    @Test fun lowStorageStopsAndFinalizes() =
        assertEquals(STOP_AND_FINALIZE, actionFor(Interruption.LowStorage(STOP_FREE_BYTES - 1)))

    @Test fun messagesMatchSpecCopy() {
        assertEquals("Phone call — recording stopped and saved", messageFor(Interruption.CallStarted))
        assertEquals("Storage almost full — recording stopped and saved", messageFor(Interruption.LowStorage(0)))
        assertEquals("Another app took over audio — recording stopped and saved", messageFor(Interruption.FocusLost))
        assertEquals("Another app is playing sound — monitoring may be interrupted", messageFor(Interruption.FocusLostTransient))
        assertEquals("Android muted the microphone — this part of the recording is silent", messageFor(Interruption.CaptureSilenced))
    }
}
