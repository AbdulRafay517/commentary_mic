package com.commentarymic.app.audio

import android.Manifest
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EngineSmokeTest {
    @get:Rule val mic: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    private fun stats(): EngineStats =
        LongArray(EngineStats.SIZE).also { NativeEngine.nativeStats(it) }.let(EngineStats::from)

    @After fun tearDown() = NativeEngine.nativeStop()

    @Test fun defaultDevicesCaptureAndPlay() {
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe))
        Thread.sleep(500)
        val s = stats()
        assertTrue("inputFrames=${s.inputFrames}", s.inputFrames > 0)
        assertTrue("outputFrames=${s.outputFrames}", s.outputFrames > 0)
        assertEquals(48000, s.sampleRate)
        assertTrue(s.actualInputId > 0)
        assertTrue(s.actualOutputId > 0)
    }

    @Test fun recordingRingReceivesCapturedAudio() {
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe))
        Thread.sleep(300)
        assertTrue(NativeEngine.nativeReadRecording(FloatArray(48000), 48000) > 0)
    }

    @Test fun closeOutputKeepsCaptureRunning() {
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe))
        Thread.sleep(200)
        NativeEngine.nativeCloseOutput()
        val before = stats().inputFrames
        Thread.sleep(300)
        val after = stats()
        assertTrue("before=$before after=${after.inputFrames}", after.inputFrames > before)
        assertFalse(after.outputOpen)
        assertFalse(after.inputLost)
    }

    @Test fun stoppingDoesNotCountMonitoringGaps() {
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe))
        Thread.sleep(1_000)
        NativeEngine.nativeStop()
        val s = stats()
        assertTrue("underrunFrames=${s.underrunFrames}", s.underrunFrames < 2_400) // < 50 ms
    }

    // Every open output must report a latency, falling back to its buffer when it has no timestamps.
    @Test fun everyBuiltInOutputReportsLatency() {
        val audio = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val builtIns = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
            it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE || it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
        }
        assertTrue(builtIns.isNotEmpty())
        for (device in builtIns) {
            assertEquals(0, NativeEngine.nativeStart(0, device.id, InputPreset.VOICE_RECOGNITION.oboe))
            Thread.sleep(300)
            val latency = stats().outputLatencyMs
            NativeEngine.nativeStop()
            assertTrue("type=${device.type} outputLatencyMs=$latency", latency != null && latency > 0)
        }
    }

    @Test fun stopIsIdempotent() {
        NativeEngine.nativeStop()
        NativeEngine.nativeStop()
    }
}
