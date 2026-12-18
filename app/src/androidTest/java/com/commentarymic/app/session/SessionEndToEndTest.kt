package com.commentarymic.app.session

import android.Manifest
import android.content.Context
import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.commentarymic.app.audio.InputPreset
import com.commentarymic.app.audio.listDevices
import com.commentarymic.app.recording.probeM4a
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SessionEndToEndTest {
    @get:Rule val mic: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    @Test fun defaultRouteSessionCompletes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(context, scope)
        try {
            controller.start(
                listDevices(audio, inputs = true).first(),
                listDevices(audio, inputs = false).first(),
                InputPreset.VOICE_RECOGNITION,
            )
            withTimeout(1_000) { controller.ui.first { it.state == SessionState.ACTIVE } }
            Thread.sleep(2_000)
            controller.stop()
            val done = withTimeout(3_000) { controller.ui.first { it.state == SessionState.COMPLETED } }

            val probe = checkNotNull(probeM4a(checkNotNull(done.lastRecording)))
            assertTrue("durationUs=${probe.durationUs}", probe.durationUs >= 1_500_000)
            val report = File(context.getExternalFilesDir(null), "route-report.jsonl").readLines().last()
            assertEquals("COMPLETED", JSONObject(report).getString("finalState"))
        } finally {
            scope.cancel()
        }
    }

    // Two taps before the UI recomposes: the second must still stop the session.
    @Test fun doubleToggleStops() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(context, scope)
        try {
            val input = listDevices(audio, inputs = true).first()
            val output = listDevices(audio, inputs = false).first()
            controller.toggle(input, output, InputPreset.VOICE_RECOGNITION)
            controller.toggle(input, output, InputPreset.VOICE_RECOGNITION)
            val done = withTimeoutOrNull(5_000) {
                controller.ui.first { it.state == SessionState.COMPLETED || it.state == SessionState.FAILED }
            }
            assertTrue("still ${controller.ui.value.state}, stop tap lost", done != null)
        } finally {
            scope.cancel()
        }
    }
}
