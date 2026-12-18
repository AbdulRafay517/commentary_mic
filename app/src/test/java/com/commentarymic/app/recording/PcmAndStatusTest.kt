package com.commentarymic.app.recording

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class PcmAndStatusTest {
    private fun sample(x: Float): Int {
        val out = ByteArray(2)
        floatToPcm16(floatArrayOf(x), 1, out)
        return (out[0].toInt() and 0xFF) or (out[1].toInt() shl 8)
    }

    @Test fun fullScalePositive() = assertEquals(32767, sample(1f))
    @Test fun fullScaleNegative() = assertEquals(-32767, sample(-1f))
    @Test fun silence() = assertEquals(0, sample(0f))
    @Test fun clipsAboveOne() = assertEquals(32767, sample(1.5f))
    @Test fun clipsBelowMinusOne() = assertEquals(-32767, sample(-2f))

    @Test fun littleEndianByteOrder() {
        val out = ByteArray(2)
        floatToPcm16(floatArrayOf(0.5f), 1, out)
        assertArrayEquals(byteArrayOf(0x00, 0x40), out)
    }

    @Test fun cleanRecordingIsCompleted() =
        assertEquals(RecordingStatus.COMPLETED, recordingStatus(48000, TakeIntegrity(), null))

    @Test fun overflowIsIncomplete() =
        assertEquals(RecordingStatus.INCOMPLETE, recordingStatus(48000, TakeIntegrity(overflowFrames = 1), null))

    @Test fun inputLossIsIncomplete() =
        assertEquals(RecordingStatus.INCOMPLETE, recordingStatus(48000, TakeIntegrity(inputLost = true), null))

    @Test fun zeroFramesIsFailed() =
        assertEquals(RecordingStatus.FAILED, recordingStatus(0, TakeIntegrity(), null))

    @Test fun errorIsFailed() =
        assertEquals(RecordingStatus.FAILED, recordingStatus(48000, TakeIntegrity(), IOException()))

    @Test fun inputXRunIsIncomplete() =
        assertEquals(RecordingStatus.INCOMPLETE, recordingStatus(48000, TakeIntegrity(inputXRuns = 1), null))

    @Test fun takeShorterThanMinimumIsFailed() =
        assertEquals(RecordingStatus.FAILED, recordingStatus(MIN_RECORDING_FRAMES - 1, TakeIntegrity(), null))

    @Test fun takeAtMinimumIsCompleted() =
        assertEquals(RecordingStatus.COMPLETED, recordingStatus(MIN_RECORDING_FRAMES, TakeIntegrity(), null))

    @Test fun silencedTakeIsIncomplete() =
        assertEquals(RecordingStatus.INCOMPLETE, recordingStatus(48_000, TakeIntegrity(silenced = true), null))
}
