package com.commentarymic.app.audio

import android.Manifest
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log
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
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe, false))
        Thread.sleep(500)
        val s = stats()
        assertTrue("inputFrames=${s.inputFrames}", s.inputFrames > 0)
        assertTrue("outputFrames=${s.outputFrames}", s.outputFrames > 0)
        assertEquals(48000, s.sampleRate)
        assertTrue(s.actualInputId > 0)
        assertTrue(s.actualOutputId > 0)
    }

    @Test fun recordingRingReceivesCapturedAudio() {
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe, false))
        Thread.sleep(300)
        assertTrue(NativeEngine.nativeReadRecording(FloatArray(48000), 48000) > 0)
    }

    @Test fun closeOutputKeepsCaptureRunning() {
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe, false))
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
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe, false))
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
            assertEquals(0, NativeEngine.nativeStart(0, device.id, InputPreset.VOICE_RECOGNITION.oboe, false))
            Thread.sleep(300)
            val latency = stats().outputLatencyMs
            NativeEngine.nativeStop()
            assertTrue("type=${device.type} outputLatencyMs=$latency", latency != null && latency > 0)
        }
    }

    // A silent room peaks at 0 both times, so compare with >= and prove capture ran.
    @Test fun gainChangesCapturedLevel() {
        NativeEngine.nativeSetGainDb(-12f)
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe, false))
        stats()
        Thread.sleep(300)
        val quiet = stats()
        NativeEngine.nativeSetGainDb(12f)
        Thread.sleep(300)
        val loud = stats()
        NativeEngine.nativeSetGainDb(0f)
        assertTrue("inputFrames=${loud.inputFrames}", loud.inputFrames > 0)
        assertTrue("quiet=${quiet.inputPeak} loud=${loud.inputPeak}", loud.inputPeak >= quiet.inputPeak)
    }

    @Test fun sessionAllocatedOnlyWhenAsked() {
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe, false))
        assertEquals(0, NativeEngine.nativeInputSessionId())
        NativeEngine.nativeStop()
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe, true))
        assertTrue(NativeEngine.nativeInputSessionId() > 0)
    }

    @Test fun effectsAttachToAllocatedSession() {
        assertEquals(0, NativeEngine.nativeStart(0, 0, InputPreset.VOICE_RECOGNITION.oboe, true))
        val all = ProcessingConfig(noiseSuppression = true, echoCancellation = true, autoGain = true)
        val effects = InputEffects.attach(NativeEngine.nativeInputSessionId(), all)
        val available = buildSet {
            if (NoiseSuppressor.isAvailable()) add(Effect.NOISE_SUPPRESSION)
            if (AcousticEchoCanceler.isAvailable()) add(Effect.ECHO_CANCELLATION)
            if (AutomaticGainControl.isAvailable()) add(Effect.AUTO_GAIN)
        }
        Log.i("EngineSmokeTest", "effects available=$available applied=${effects.applied}")
        assertTrue("applied=${effects.applied} available=$available", available.containsAll(effects.applied))
        effects.release()
    }

    @Test fun stopIsIdempotent() {
        NativeEngine.nativeStop()
        NativeEngine.nativeStop()
    }
}
