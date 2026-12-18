package com.commentarymic.app.data

import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.commentarymic.app.data.db.AppDatabase
import com.commentarymic.app.data.db.RecordingEntity
import com.commentarymic.app.data.db.SessionEntity
import com.commentarymic.app.recording.RecordingStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseTest {
    private val db = Room.inMemoryDatabaseBuilder<AppDatabase>(InstrumentationRegistry.getInstrumentation().targetContext)
        .setDriver(AndroidSQLiteDriver())
        .build()

    @After fun close() = db.close()

    private fun rec(id: String, createdAt: Long, status: RecordingStatus = RecordingStatus.COMPLETED, exported: Boolean = false) =
        RecordingEntity(id, "$id.m4a", "file:///$id.m4a", 1_000, 10, createdAt, 48_000, 1, "aac", 192_000, status, exported)

    private fun session(id: String, inName: String, finalState: String, startedAt: Long) = SessionEntity(
        id = id, startedAt = startedAt, endedAt = startedAt + 1, inputType = 15, inputName = inName, outputType = 2,
        outputName = "Speaker", interactionMode = "TOGGLE", finalState = finalState, route = "Verified",
        outputLostAt = null, inputLostAt = null, recordingId = null, estimatedLatencyMs = null, underrunFrames = 0,
        trimmedFrames = 0, recordOverflowFrames = 0, recordRingPeakFrames = 0, inputXRuns = 0, appliedEffects = "",
        startupMs = null, finalizeMs = null,
    )

    @Test fun upsertAndObserveNewestFirst() = runTest {
        db.recordings().upsert(rec("a", 1))
        db.recordings().upsert(rec("b", 2))
        assertEquals(listOf("b", "a"), db.recordings().observeAll().first().map { it.id })
    }

    @Test fun inStatusFindsInterruptedTakes() = runTest {
        db.recordings().upsert(rec("live", 1, RecordingStatus.RECORDING))
        db.recordings().upsert(rec("done", 2, RecordingStatus.COMPLETED))
        val found = db.recordings().inStatus(listOf(RecordingStatus.PREPARING, RecordingStatus.RECORDING))
        assertEquals(listOf("live"), found.map { it.id })
    }

    @Test fun notExportedSkipsFailed() = runTest {
        db.recordings().upsert(rec("ok", 1, RecordingStatus.COMPLETED))
        db.recordings().upsert(rec("bad", 2, RecordingStatus.FAILED))
        db.recordings().upsert(rec("shipped", 3, RecordingStatus.COMPLETED, exported = true))
        assertEquals(listOf("ok"), db.recordings().notExported().map { it.id })
    }

    @Test fun outcomesFilterByDevicePair() = runTest {
        db.sessions().upsert(session("1", "Mic A", "COMPLETED", 1))
        db.sessions().upsert(session("2", "Mic A", "FAILED", 2))
        db.sessions().upsert(session("3", "Mic B", "COMPLETED", 3))
        assertEquals(listOf("FAILED", "COMPLETED"), db.sessions().outcomes(15, "Mic A", 2, "Speaker"))
    }
}
