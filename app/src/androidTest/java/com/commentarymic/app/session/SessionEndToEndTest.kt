package com.commentarymic.app.session

import android.Manifest
import android.content.Context
import android.media.AudioManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.core.net.toUri
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.commentarymic.app.audio.ProcessingConfig
import com.commentarymic.app.audio.listDevices
import com.commentarymic.app.data.db.AppDatabase
import com.commentarymic.app.recording.RecordingStore
import com.commentarymic.app.recording.probeM4a
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SessionEndToEndTest {
    @get:Rule val mic: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val db = Room.inMemoryDatabaseBuilder<AppDatabase>(context).setDriver(AndroidSQLiteDriver()).build()

    private val store = RecordingStore(File(context.cacheDir, "e2e-takes"), db.recordings()) { null }

    @After fun closeDb() = db.close()

    private fun request(mode: InteractionMode) = SessionRequest(
        input = listDevices(audio, inputs = true).first(),
        output = listDevices(audio, inputs = false).first(),
        processing = ProcessingConfig(),
        mode = mode,
        bitrate = 192_000,
    )

    @Test fun defaultRouteSessionCompletes() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(context, scope, db.sessions(), store)
        try {
            controller.start(request(InteractionMode.HOLD))
            withTimeout(1_000) { controller.ui.first { it.state == SessionState.ACTIVE } }
            Thread.sleep(2_000)
            controller.stop()
            val done = withTimeout(3_000) { controller.ui.first { it.state == SessionState.COMPLETED } }

            val take = checkNotNull(db.recordings().get(checkNotNull(done.lastRecordingId)))
            val probe = checkNotNull(probeM4a(File(checkNotNull(take.fileUri.toUri().path))))
            assertTrue("durationUs=${probe.durationUs}", probe.durationUs >= 1_500_000)
            val row = db.sessions().all().single()
            assertEquals("COMPLETED", row.finalState)
            assertNotNull(row.recordingId)
        } finally {
            scope.cancel()
        }
    }

    // Two taps before the UI recomposes: the second must still stop the session.
    @Test fun doubleToggleStops() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val controller = SessionController(context, scope, db.sessions(), store)
        try {
            val request = request(InteractionMode.TOGGLE)
            controller.toggle(request)
            controller.toggle(request)
            val done = withTimeoutOrNull(5_000) {
                controller.ui.first { it.state == SessionState.COMPLETED || it.state == SessionState.FAILED }
            }
            assertTrue("still ${controller.ui.value.state}, stop tap lost", done != null)
        } finally {
            scope.cancel()
        }
    }
}
