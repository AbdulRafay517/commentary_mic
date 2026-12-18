package com.commentarymic.app.session

import android.Manifest
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.commentarymic.app.audio.ProcessingConfig
import com.commentarymic.app.audio.listDevices
import com.commentarymic.app.data.db.AppDatabase
import com.commentarymic.app.platform.START_MIN_FREE_BYTES
import com.commentarymic.app.platform.STOP_FREE_BYTES
import com.commentarymic.app.recording.RecordingStatus
import com.commentarymic.app.recording.RecordingStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class InterruptionEndToEndTest {
    @get:Rule val mic: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val db = Room.inMemoryDatabaseBuilder<AppDatabase>(context).setDriver(AndroidSQLiteDriver()).build()
    private val store = RecordingStore(File(context.cacheDir, "interruption-takes"), db.recordings()) { null }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val interruptions = MutableSharedFlow<Interruption>(extraBufferCapacity = 4)
    @Volatile private var free = 1L shl 40
    private val controller = SessionController(
        context, scope, db.sessions(), store, interruptions = interruptions, freeSpace = { free },
    )

    @After fun tearDown() {
        controller.stop()
        runBlocking { withTimeout(5_000) { controller.ui.first { it.state !in live } } }
        scope.cancel()
        db.close()
    }

    private val live = setOf(SessionState.PREPARING, SessionState.ACTIVE, SessionState.OUTPUT_LOST, SessionState.STOPPING, SessionState.FINALIZING)

    private fun builtInSpeaker() =
        listDevices(audio, inputs = false).first { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

    private fun startActive() = runBlocking {
        controller.toggle(
            SessionRequest(
                listDevices(audio, inputs = true).first(), builtInSpeaker(),
                ProcessingConfig(), InteractionMode.TOGGLE, 192_000,
            ),
        )
        withTimeout(3_000) { controller.ui.first { it.state == SessionState.ACTIVE } }
        Thread.sleep(1_000)
    }

    @Test fun callStartedStopsAndFinalizes() = runBlocking {
        startActive()
        interruptions.emit(Interruption.CallStarted)
        val done = withTimeout(4_000) { controller.ui.first { it.state == SessionState.COMPLETED } }
        assertEquals("Phone call — recording stopped and saved", done.message)
        assertNotNull(db.recordings().get(checkNotNull(done.lastRecordingId)))
    }

    @Test fun silencedThenStopIsIncomplete() = runBlocking {
        startActive()
        interruptions.emit(Interruption.CaptureSilenced)
        Thread.sleep(300)
        controller.stop()
        val done = withTimeout(4_000) { controller.ui.first { it.state == SessionState.COMPLETED } }
        assertEquals(RecordingStatus.INCOMPLETE, done.lastStatus)
    }

    // Review Focus 3: the controller's own once-a-second check stops the take before the muxer can fail.
    @Test fun lowStorageStopsAndFinalizes() = runBlocking {
        startActive()
        free = STOP_FREE_BYTES - 1
        val done = withTimeout(4_000) { controller.ui.first { it.state == SessionState.COMPLETED } }
        assertEquals("Storage almost full — recording stopped and saved", done.message)
        assertNotNull(db.recordings().get(checkNotNull(done.lastRecordingId)))
    }

    @Test fun startRefusedUnder50MiB() = runBlocking {
        free = START_MIN_FREE_BYTES - 1
        controller.toggle(
            SessionRequest(
                listDevices(audio, inputs = true).first(), builtInSpeaker(),
                ProcessingConfig(), InteractionMode.TOGGLE, 192_000,
            ),
        )
        val done = withTimeout(2_000) { controller.ui.first { it.state == SessionState.FAILED } }
        assertEquals("Not enough free storage to record (need 50 MB)", done.message)
    }

    @Test fun transientLossKeepsSessionLive() = runBlocking {
        startActive()
        interruptions.emit(Interruption.FocusLostTransient)
        Thread.sleep(500)
        val ui = controller.ui.value
        assertEquals(SessionState.ACTIVE, ui.state)
        assertEquals("Another app is playing sound — monitoring may be interrupted", ui.message)
    }
}
