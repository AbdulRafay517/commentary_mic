package com.commentarymic.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessingTest {
    @Test fun rawUsesUnprocessedWhenSupported() =
        assertEquals(InputPreset.UNPROCESSED, inputPresetFor(ProcessingConfig(raw = true), true))

    @Test fun rawFallsBackWhenUnsupported() =
        assertEquals(InputPreset.VOICE_RECOGNITION, inputPresetFor(ProcessingConfig(raw = true), false))

    @Test fun defaultIsVoiceRecognition() =
        assertEquals(InputPreset.VOICE_RECOGNITION, inputPresetFor(ProcessingConfig(), true))

    @Test fun noEffectsNeedsNoSession() = assertFalse(needsSession(ProcessingConfig(gainDb = 6f)))

    @Test fun anyEffectNeedsSession() = assertTrue(needsSession(ProcessingConfig(echoCancellation = true)))

    @Test fun statsDecodeNewFields() {
        val s = EngineStats.from(LongArray(EngineStats.SIZE).also { it[14] = 4800; it[15] = 500; it[16] = 1104; it[17] = 192 })
        assertEquals(4800L, s.recordRingPeakFrames)
        assertEquals(0.5f, s.inputPeak, 1e-6f)
        assertEquals(1104, s.inputBurstFrames)
        assertEquals(192, s.outputBurstFrames)
    }
}
