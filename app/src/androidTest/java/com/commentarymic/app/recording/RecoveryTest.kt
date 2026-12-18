package com.commentarymic.app.recording

import androidx.core.net.toUri
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.commentarymic.app.data.db.AppDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class RecoveryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder<AppDatabase>(context).setDriver(AndroidSQLiteDriver()).build()
    private val dir = File(context.cacheDir, "recovery-test").apply { deleteRecursively(); mkdirs() }
    private val store = RecordingStore(dir, db.recordings()) { null }

    @After fun cleanUp() {
        db.close()
        dir.deleteRecursively()
    }

    private fun toneRecorder(take: PendingTake, seconds: Int): AacRecorder {
        val recorder = AacRecorder(take.file, 48_000, sidecar = take.sidecar).apply { start() }
        val chunk = FloatArray(960)
        val bytes = ByteArray(960 * 2)
        var n = 0
        repeat(seconds * 50) {
            for (i in chunk.indices) chunk[i] = (0.5 * sin(2 * PI * 440 * (n + i) / 48_000)).toFloat()
            n += chunk.size
            floatToPcm16(chunk, chunk.size, bytes)
            recorder.encode(bytes, bytes.size)
        }
        return recorder
    }

    /** A process kill: the MP4 never gets its index (abort drops it) but the sidecar survives. */
    private fun abandonedTake(take: PendingTake, seconds: Int) = toneRecorder(take, seconds).abort()

    @Test fun interruptedTakeIsRecoveredAsIncomplete() = runTest {
        val take = store.begin(now = 1_000, bitrate = 192_000)
        abandonedTake(take, seconds = 2)
        val report = recoverInterrupted(db.recordings(), store)
        val row = checkNotNull(db.recordings().get(take.id))
        assertEquals(RecoveryReport(recovered = 1, failed = 0, exported = 0), report)
        assertEquals(RecordingStatus.INCOMPLETE, row.status)
        assertTrue("durationMs=${row.durationMs}", row.durationMs in 1_800L..2_200L)
        assertTrue(probeM4a(File(checkNotNull(row.fileUri.toUri().path))) != null)
        assertFalse(take.sidecar.exists())
    }

    @Test fun unrecoverableTakeIsMarkedFailed() = runTest {
        val take = store.begin(now = 1_000, bitrate = 192_000)
        take.file.writeBytes(ByteArray(64))  // a muxer that never wrote its moov box
        val report = recoverInterrupted(db.recordings(), store)
        assertEquals(1, report.failed)
        assertEquals(RecordingStatus.FAILED, checkNotNull(db.recordings().get(take.id)).status)
        assertFalse(take.file.exists())
        assertFalse(take.sidecar.exists())
    }

    // Killed during the folder copy: the MP4 is final, the sidecar already gone; the take must survive.
    @Test fun finalizedTakeWithoutSidecarIsKept() = runTest {
        val take = store.begin(now = 1_000, bitrate = 192_000)
        toneRecorder(take, seconds = 1).finish()
        assertFalse(take.sidecar.exists())
        val report = recoverInterrupted(db.recordings(), store)
        assertEquals(1, report.recovered)
        assertEquals(RecordingStatus.INCOMPLETE, checkNotNull(db.recordings().get(take.id)).status)
        assertTrue(take.file.exists())
    }

    @Test fun completedTakesAreUntouched() = runTest {
        val take = store.begin(now = 1_000, bitrate = 192_000)
        take.file.writeBytes(ByteArray(1_024))
        val done = store.complete(take, RecordingStatus.COMPLETED, null)
        assertEquals(RecoveryReport(0, 0, 0), recoverInterrupted(db.recordings(), store))
        assertEquals(done, db.recordings().get(take.id))
        assertTrue(take.file.exists())
    }

    @Test fun recoveryNeverYieldsCompleted() = runTest {
        val good = store.begin(now = 1_000, bitrate = 192_000).also { abandonedTake(it, seconds = 1) }
        val empty = store.begin(now = 2_000, bitrate = 192_000)
        val tiny = store.begin(now = 3_000, bitrate = 192_000).also { it.sidecar.writeBytes(adtsHeader(0, 48_000, 1)) }
        recoverInterrupted(db.recordings(), store)
        for (take in listOf(good, empty, tiny)) {
            assertNotEquals(take.id, RecordingStatus.COMPLETED, checkNotNull(db.recordings().get(take.id)).status)
        }
    }
}
