package com.commentarymic.app.recording

import android.util.Log
import androidx.core.net.toUri
import com.commentarymic.app.data.db.RecordingDao
import com.commentarymic.app.data.db.RecordingEntity
import com.commentarymic.app.platform.Exporter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val TAG = "RecordingStore"
const val SAVED_IN_APP_STORAGE = "Saved in app storage — choose a folder to move it"

data class PendingTake(val id: String, val file: File, val sidecar: File, val displayName: String)

/**
 * Takes are encoded into app storage (MediaMuxer needs a seekable file), then copied to the user's
 * folder. A failed copy leaves the take playable here, flagged not exported, and retried later.
 */
class RecordingStore(
    val dir: File,
    private val dao: RecordingDao,
    private val exporter: suspend () -> Exporter?,
) {
    suspend fun begin(now: Long, bitrate: Int): PendingTake {
        dir.mkdirs()
        val id = UUID.randomUUID().toString()
        val name = "cm-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        val take = PendingTake(id, File(dir, "$id.m4a"), File(dir, "$id.aac"), name)
        dao.upsert(
            RecordingEntity(
                id = id, displayName = name, fileUri = take.file.toUri().toString(), durationMs = 0,
                fileSizeBytes = 0, createdAt = now, sampleRate = 48_000, channels = 1, codec = "AAC-LC",
                bitrate = bitrate, status = RecordingStatus.RECORDING, exported = false,
            ),
        )
        return take
    }

    suspend fun complete(take: PendingTake, status: RecordingStatus, probe: ProbeResult?): RecordingEntity {
        deleteIfPresent(take.sidecar)
        val row = checkNotNull(dao.get(take.id)) { "No row for take ${take.id}" }.copy(
            status = status,
            durationMs = probe?.durationUs?.div(1_000) ?: 0,
            fileSizeBytes = take.file.length(),
            sampleRate = probe?.sampleRate ?: 48_000,
            channels = probe?.channels ?: 1,
        )
        // The final status lands before the (possibly slow) copy, so a kill mid-export never leaves a
        // finished take looking interrupted.
        dao.upsert(row)
        return if (status == RecordingStatus.COMPLETED || status == RecordingStatus.INCOMPLETE) export(row, take.file) else row
    }

    /** After an encoder failure the sidecar still holds every frame: keep them as an INCOMPLETE take. */
    suspend fun salvage(take: PendingTake, message: String): RecordingEntity? {
        val probe = if (take.sidecar.exists()) remuxAdts(take.sidecar, take.file) else null
        if (probe != null && probe.durationUs >= MIN_RECOVERED_US) return complete(take, RecordingStatus.INCOMPLETE, probe)
        fail(take, message)
        return null
    }

    suspend fun discard(take: PendingTake) {
        deleteFiles(take)
        dao.delete(take.id)
    }

    suspend fun fail(take: PendingTake, message: String) {
        Log.w(TAG, "take ${take.id} failed: $message")
        deleteFiles(take)
        dao.get(take.id)?.let { dao.upsert(it.copy(status = RecordingStatus.FAILED, fileUri = "", fileSizeBytes = 0)) }
    }

    suspend fun retryExports(): Int = dao.notExported().count { row ->
        val file = File(checkNotNull(row.fileUri.toUri().path))
        file.exists() && export(row, file).exported
    }

    /**
     * Copies the take to the user's folder. The row points at the copy before the local file goes, so a
     * kill in between leaves a duplicate, never a row pointing at nothing. Any provider failure — some
     * throw runtime exceptions, not just IOException — keeps the take in app storage.
     */
    private suspend fun export(row: RecordingEntity, file: File): RecordingEntity {
        val exportTo = exporter() ?: return row
        val uri = try {
            exportTo.invoke(file, "${row.displayName}.m4a")
        } catch (e: Exception) {
            Log.w(TAG, "export of ${row.id} failed; kept in app storage", e)
            return row
        }
        val exported = row.copy(fileUri = uri.toString(), exported = true)
        dao.upsert(exported)
        if (!file.delete()) Log.w(TAG, "exported ${row.id} but could not delete the local copy")
        return exported
    }

    private fun deleteFiles(take: PendingTake) {
        deleteIfPresent(take.file)
        deleteIfPresent(take.sidecar)
    }

    private fun deleteIfPresent(file: File) {
        if (!file.delete() && file.exists()) Log.w(TAG, "could not delete ${file.name}")
    }
}
