package com.commentarymic.app.recording

import android.net.Uri
import androidx.core.net.toUri
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.commentarymic.app.data.db.AppDatabase
import com.commentarymic.app.platform.Exporter
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import kotlin.math.PI
import kotlin.math.sin

@RunWith(AndroidJUnit4::class)
class RecordingStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder<AppDatabase>(context).setDriver(AndroidSQLiteDriver()).build()
    private val root = File(context.cacheDir, "store-test").apply { deleteRecursively(); mkdirs() }
    private val dir = File(root, "takes").apply { mkdirs() }
    private val tree = File(root, "tree").apply { mkdirs() }

    private val copyInto: Exporter = { file, name -> File(tree, name).also { file.copyTo(it) }.let(Uri::fromFile) }
    private val broken: Exporter = { _, _ -> throw IOException("gone") }

    @After fun cleanUp() {
        db.close()
        root.deleteRecursively()
    }

    private fun store(exporter: () -> Exporter?) = RecordingStore(dir, db.recordings()) { exporter() }

    private fun fakeTake(take: PendingTake) = take.file.writeBytes(ByteArray(1_024) { it.toByte() })

    @Test fun completedTakeIsExportedAndLocalFileRemoved() = runTest {
        val store = store { copyInto }
        val take = store.begin(now = 1_000, bitrate = 192_000).also(::fakeTake)
        val row = store.complete(take, RecordingStatus.COMPLETED, null)
        assertTrue(row.exported)
        assertTrue(row.fileUri, row.fileUri.startsWith("file://$tree"))
        assertFalse(take.file.exists())
        assertEquals(row, db.recordings().get(take.id))
    }

    @Test fun exportFailureKeepsTakeInAppStorage() = runTest {
        val store = store { broken }
        val take = store.begin(now = 1_000, bitrate = 192_000).also(::fakeTake)
        val row = store.complete(take, RecordingStatus.COMPLETED, null)
        assertFalse(row.exported)
        assertEquals(take.file.toUri().toString(), row.fileUri)
        assertTrue(take.file.exists())
        assertEquals(RecordingStatus.COMPLETED, row.status)
    }

    @Test fun noFolderKeepsTakeInAppStorage() = runTest {
        val store = store { null }
        val take = store.begin(now = 1_000, bitrate = 192_000).also(::fakeTake)
        val row = store.complete(take, RecordingStatus.INCOMPLETE, null)
        assertFalse(row.exported)
        assertEquals(take.file.toUri().toString(), row.fileUri)
        assertTrue(take.file.exists())
    }

    @Test fun retryExportsMovesPendingTakes() = runTest {
        var exporter: Exporter? = broken
        val store = store { exporter }
        val take = store.begin(now = 1_000, bitrate = 192_000).also(::fakeTake)
        store.complete(take, RecordingStatus.COMPLETED, null)
        exporter = copyInto
        assertEquals(1, store.retryExports())
        assertTrue(checkNotNull(db.recordings().get(take.id)).exported)
        assertFalse(take.file.exists())
    }

    // Some providers throw runtime exceptions from DocumentsContract, not IOException.
    @Test fun exportRuntimeExceptionKeepsTake() = runTest {
        val store = store { { _, _ -> throw IllegalStateException("provider bug") } }
        val take = store.begin(now = 1_000, bitrate = 192_000).also(::fakeTake)
        val row = store.complete(take, RecordingStatus.COMPLETED, null)
        assertFalse(row.exported)
        assertTrue(take.file.exists())
        assertEquals(RecordingStatus.COMPLETED, checkNotNull(db.recordings().get(take.id)).status)
    }

    // A kill during a long copy must find the take already COMPLETED, not RECORDING.
    @Test fun statusIsWrittenBeforeExport() = runTest {
        var seenDuringExport: RecordingStatus? = null
        lateinit var id: String
        val store = store {
            { file, name ->
                seenDuringExport = db.recordings().get(id)?.status
                copyInto(file, name)
            }
        }
        val take = store.begin(now = 1_000, bitrate = 192_000).also(::fakeTake)
        id = take.id
        store.complete(take, RecordingStatus.COMPLETED, null)
        assertEquals(RecordingStatus.COMPLETED, seenDuringExport)
    }

    @Test fun salvageRebuildsTakeFromSidecar() = runTest {
        val store = store { null }
        val take = store.begin(now = 1_000, bitrate = 192_000)
        val recorder = AacRecorder(take.file, 48_000, sidecar = take.sidecar).apply { start() }
        val bytes = ByteArray(960 * 2) { (it % 50).toByte() }
        repeat(50) { recorder.encode(bytes, bytes.size) }
        recorder.abort()  // an encoder failure: the MP4 is dropped, the sidecar kept
        val row = checkNotNull(store.salvage(take, "codec died"))
        assertEquals(RecordingStatus.INCOMPLETE, row.status)
        assertTrue(checkNotNull(probeM4a(take.file)).durationUs > 500_000)
    }

    @Test fun discardRemovesRowAndFiles() = runTest {
        val store = store { copyInto }
        val take = store.begin(now = 1_000, bitrate = 192_000).also(::fakeTake)
        store.discard(take)
        assertNull(db.recordings().get(take.id))
        assertFalse(take.file.exists())
        assertFalse(take.sidecar.exists())
    }

    @Test fun sidecarIsDeletedAfterSuccessfulFinish() {
        val file = File(dir, "tone.m4a")
        val sidecar = File(dir, "tone.aac")
        val recorder = AacRecorder(file, 48_000, sidecar = sidecar).apply { start() }
        val chunk = FloatArray(960)
        val bytes = ByteArray(960 * 2)
        var n = 0
        repeat(50) {
            for (i in chunk.indices) chunk[i] = (0.5 * sin(2 * PI * 440 * (n + i) / 48_000)).toFloat()
            n += chunk.size
            floatToPcm16(chunk, chunk.size, bytes)
            recorder.encode(bytes, bytes.size)
        }
        recorder.finish()
        assertFalse(sidecar.exists())
        val probe = checkNotNull(probeM4a(file))
        assertTrue("durationUs=${probe.durationUs}", probe.durationUs in 900_000L..1_100_000L)
    }
}
