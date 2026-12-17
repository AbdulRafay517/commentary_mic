package com.commentarymic.app.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingLoopTest {
    @Test fun drainsRemainingAfterStop() {
        var chunks = 3
        var written = 0
        runRecordingLoop(
            read = { if (chunks-- > 0) 10 else 0 },
            write = { _, n -> written += n },
            isStopping = { true },
            idleSleep = {},
        )
        assertEquals(30, written)
    }

    @Test fun sleepsWhenIdle() {
        var sleeps = 0
        runRecordingLoop(
            read = { 0 },
            write = { _, _ -> },
            isStopping = { sleeps >= 2 },
            idleSleep = { sleeps++ },
        )
        assertTrue("sleeps=$sleeps", sleeps >= 2)
    }
}
