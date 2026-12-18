package com.commentarymic.app.recording

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class AacRecorderTest {
    private val dir: File = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir

    @Test fun encodesTwoSecondSineToValidM4a() {
        val file = File(dir, "sine.m4a").apply { delete() }
        val recorder = AacRecorder(file, 48000).apply { start() }
        val chunk = FloatArray(960)
        val bytes = ByteArray(960 * 2)
        var n = 0
        repeat(100) {
            for (i in chunk.indices) chunk[i] = (0.5 * sin(2 * PI * 440 * (n + i) / 48000)).toFloat()
            n += chunk.size
            floatToPcm16(chunk, chunk.size, bytes)
            recorder.encode(bytes, bytes.size)
        }
        assertEquals(96000L, recorder.finish().framesEncoded)

        val probe = checkNotNull(probeM4a(file)) { "probe failed" }
        assertEquals("audio/mp4a-latm", probe.mime)
        assertEquals(48000, probe.sampleRate)
        assertEquals(1, probe.channels)
        assertTrue("durationUs=${probe.durationUs}", probe.durationUs in 1_900_000L..2_100_000L)
    }

    @Test fun zeroFramesFinishesWithoutCrashAndDeletesFile() {
        val file = File(dir, "empty.m4a").apply { delete() }
        val recorder = AacRecorder(file, 48000).apply { start() }
        assertEquals(0L, recorder.finish().framesEncoded)
        assertFalse(file.exists())
    }

    @Test fun abortReleasesAndDeletesPartialFile() {
        val file = File(dir, "partial.m4a").apply { delete() }
        val recorder = AacRecorder(file, 48000).apply { start() }
        val bytes = ByteArray(960 * 2)
        repeat(10) { recorder.encode(bytes, bytes.size) }
        recorder.abort()
        recorder.abort() // idempotent
        assertFalse(file.exists())
    }

    @Test fun failedStartCanBeAborted() {
        val file = File(dir, "missing-dir/x.m4a")
        val recorder = AacRecorder(file, 48000)
        assertTrue(runCatching { recorder.start() }.isFailure)
        recorder.abort() // must not throw: the codec created before the muxer failed is released
        assertFalse(file.exists())
    }

    @Test fun bitrateIsClampedToEncoderRange() {
        val recorder = AacRecorder(File(dir, "rate.m4a"), 48000)
        assertTrue("actualBitRate=${recorder.actualBitRate}", recorder.actualBitRate in 1..320_000)
    }
}
