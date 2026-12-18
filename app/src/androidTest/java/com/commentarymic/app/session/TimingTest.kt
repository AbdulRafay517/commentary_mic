package com.commentarymic.app.session

import android.Manifest
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.util.Log
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.commentarymic.app.audio.ProcessingConfig
import com.commentarymic.app.audio.listDevices
import com.commentarymic.app.data.db.AppDatabase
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

private const val RUNS = 10

@RunWith(AndroidJUnit4::class)
class TimingTest {
    @get:Rule val mic: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val db = Room.inMemoryDatabaseBuilder<AppDatabase>(context).setDriver(AndroidSQLiteDriver()).build()
    private val store = RecordingStore(File(context.cacheDir, "timing-takes"), db.recordings()) { null }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val controller = SessionController(context, scope, db.sessions(), store, interruptions = MutableSharedFlow())

    @After fun tearDown() {
        scope.cancel()
        db.close()
    }

    private fun median(xs: List<Long>) = xs.sorted()[xs.size / 2]

    // NFR-05: start < 250 ms (median); NFR-06: finalize < 2 s (median). Thresholds are the spec's, not tunable.
    @Test fun startupAndFinalizeMeetTargets() = runBlocking {
        val request = SessionRequest(
            listDevices(audio, inputs = true).first(), listDevices(audio, inputs = false).first { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER },
            ProcessingConfig(), InteractionMode.TOGGLE, 192_000,
        )
        repeat(RUNS) {
            controller.start(request)
            withTimeout(3_000) { controller.ui.first { it.state == SessionState.ACTIVE } }
            Thread.sleep(2_000)
            controller.stop()
            withTimeout(5_000) { controller.ui.first { it.state == SessionState.COMPLETED || it.state == SessionState.FAILED } }
        }
        val rows = db.sessions().all()
        val startups = rows.map { checkNotNull(it.startupMs) { "startupMs missing in ${it.id}" } }
        val finalizes = rows.map { checkNotNull(it.finalizeMs) { "finalizeMs missing in ${it.id}" } }
        Log.i("TimingTest", "startupMs=${startups.sorted()} finalizeMs=${finalizes.sorted()}")
        assertTrue("median startup ${median(startups)} ms, all $startups", median(startups) < 250)
        assertTrue("median finalize ${median(finalizes)} ms, all $finalizes", median(finalizes) < 2_000)
    }
}
