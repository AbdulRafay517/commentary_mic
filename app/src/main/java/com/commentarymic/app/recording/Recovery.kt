package com.commentarymic.app.recording

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaMuxer
import android.util.Log
import androidx.core.net.toUri
import com.commentarymic.app.data.db.RecordingDao
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

private const val TAG = "Recovery"
/** Below this a recovered take is noise, not audio worth keeping (matches MIN_RECORDING_FRAMES). */
const val MIN_RECOVERED_US = 100_000L

data class RecoveryReport(val recovered: Int, val failed: Int, val exported: Int)

/** Copies every AAC frame of an ADTS sidecar into a fresh M4A. Null when nothing playable comes out. */
fun remuxAdts(sidecar: File, out: File): ProbeResult? {
    val extractor = MediaExtractor()
    var muxer: MediaMuxer? = null
    return try {
        extractor.setDataSource(sidecar.path)
        if (extractor.trackCount == 0) return null
        extractor.selectTrack(0)
        val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
        val track = mux.addTrack(extractor.getTrackFormat(0))
        mux.start()
        val buffer = ByteBuffer.allocate(64 * 1024)
        val info = MediaCodec.BufferInfo()
        while (true) {
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            info.set(0, size, extractor.sampleTime, MediaCodec.BUFFER_FLAG_KEY_FRAME)
            mux.writeSampleData(track, buffer, info)
            extractor.advance()
        }
        mux.stop()  // throws when no sample was written
        probeM4a(out)
    } catch (e: IOException) {
        Log.w(TAG, "could not read ${sidecar.name}", e)
        null
    } catch (e: IllegalStateException) {
        Log.w(TAG, "could not remux ${sidecar.name}", e)
        null
    } catch (e: IllegalArgumentException) {
        Log.w(TAG, "unsupported sidecar ${sidecar.name}", e)
        null
    } finally {
        extractor.release()
        muxer?.release()
    }
}

/**
 * A take still PREPARING or RECORDING at launch was cut off by a crash or kill. Whatever is playable —
 * the MP4 itself, or the sidecar rebuilt into one — is kept as INCOMPLETE, never COMPLETED (NFR-03);
 * a take with nothing playable is marked FAILED.
 */
suspend fun recoverInterrupted(dao: RecordingDao, store: RecordingStore): RecoveryReport {
    var recovered = 0
    var failed = 0
    for (row in dao.inStatus(listOf(RecordingStatus.PREPARING, RecordingStatus.RECORDING))) {
        val file = File(checkNotNull(row.fileUri.toUri().path))
        val sidecar = File(file.parentFile, "${row.id}.aac")
        // A take killed after its MP4 was finalized (during the folder copy) is already playable; only an
        // unfinalized one needs rebuilding from the sidecar.
        val probe = probeM4a(file)?.takeIf { it.durationUs >= MIN_RECOVERED_US }
            ?: if (sidecar.exists()) remuxAdts(sidecar, file) else null
        deleteQuietly(sidecar)
        if (probe != null && probe.durationUs >= MIN_RECOVERED_US) {
            dao.upsert(
                row.copy(
                    status = RecordingStatus.INCOMPLETE, durationMs = probe.durationUs / 1_000,
                    fileSizeBytes = file.length(), sampleRate = probe.sampleRate, channels = probe.channels,
                ),
            )
            recovered++
        } else {
            deleteQuietly(file)
            dao.upsert(row.copy(status = RecordingStatus.FAILED, fileUri = "", fileSizeBytes = 0))
            failed++
        }
    }
    return RecoveryReport(recovered, failed, store.retryExports())
}

fun recoveryMessage(report: RecoveryReport): String? =
    report.recovered.takeIf { it > 0 }?.let { "Recovered $it unfinished recording(s)" }

private fun deleteQuietly(file: File) {
    if (!file.delete() && file.exists()) Log.w(TAG, "could not delete ${file.name}")
}
