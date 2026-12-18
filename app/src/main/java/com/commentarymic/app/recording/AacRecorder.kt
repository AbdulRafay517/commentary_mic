package com.commentarymic.app.recording

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.io.IOException

private const val MIME_AAC = MediaFormat.MIMETYPE_AUDIO_AAC
private const val TIMEOUT_US = 10_000L
private const val EOS_DEADLINE_MS = 5_000L

/** 100 ms at 48 kHz: anything shorter is an accidental tap, not a take. */
const val MIN_RECORDING_FRAMES = 4_800L

data class EncodeResult(val framesEncoded: Long, val durationUs: Long, val bitRate: Int)

data class ProbeResult(val durationUs: Long, val sampleRate: Int, val channels: Int, val mime: String)

enum class RecordingStatus { PREPARING, RECORDING, COMPLETED, INCOMPLETE, FAILED }

/** Anything that dropped, silenced or cut audio. A take with any of these is never COMPLETED (NFR-03). */
data class TakeIntegrity(
    val overflowFrames: Long = 0,
    val inputXRuns: Long = 0,
    val inputLost: Boolean = false,
    val silenced: Boolean = false,
) {
    val damaged: Boolean get() = overflowFrames > 0 || inputXRuns > 0 || inputLost || silenced
}

fun recordingStatus(framesEncoded: Long, integrity: TakeIntegrity, error: Throwable?): RecordingStatus =
    when {
        error != null || framesEncoded < MIN_RECORDING_FRAMES -> RecordingStatus.FAILED
        integrity.damaged -> RecordingStatus.INCOMPLETE
        else -> RecordingStatus.COMPLETED
    }

fun probeM4a(file: File): ProbeResult? {
    if (!file.exists()) return null
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(file.path)
        (0 until extractor.trackCount)
            .map { extractor.getTrackFormat(it) }
            .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
            ?.let {
                ProbeResult(
                    durationUs = it.getLong(MediaFormat.KEY_DURATION),
                    sampleRate = it.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                    channels = it.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                    mime = it.getString(MediaFormat.KEY_MIME).orEmpty(),
                )
            }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } finally {
        extractor.release()
    }
}

/** AAC-LC/M4A encoder. Not thread-safe: call start/encode/finish from one worker thread. */
class AacRecorder(
    private val file: File,
    private val sampleRate: Int,
    private val channelCount: Int = 1,
    requestedBitRate: Int = 192_000,
    private val sidecar: File? = null,
) {
    private val encoderInfo: MediaCodecInfo? = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .firstOrNull { info -> info.isEncoder && info.supportedTypes.any { it.equals(MIME_AAC, ignoreCase = true) } }

    val actualBitRate: Int = encoderInfo
        ?.getCapabilitiesForType(MIME_AAC)?.audioCapabilities?.bitrateRange
        ?.clamp(requestedBitRate) ?: requestedBitRate

    private lateinit var codec: MediaCodec
    private lateinit var muxer: MediaMuxer
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var muxerStarted = false
    private var framesQueued = 0L
    private var released = false
    private var sidecarOut: FileOutputStream? = null

    private val bytesPerFrame = 2 * channelCount

    fun start() {
        val name = encoderInfo?.name
            ?: throw IllegalStateException("No AAC-LC encoder for $sampleRate Hz/$channelCount ch")
        val format = MediaFormat.createAudioFormat(MIME_AAC, sampleRate, channelCount).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, actualBitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }
        codec = MediaCodec.createByCodecName(name).apply {
            configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            start()
        }
        try {
            muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            sidecarOut = sidecar?.let { FileOutputStream(it) }
        } catch (e: IOException) {
            abort()
            throw e
        }
    }

    fun encode(pcm16: ByteArray, byteCount: Int) {
        var offset = 0
        while (offset < byteCount) {
            val index = codec.dequeueInputBuffer(TIMEOUT_US)
            if (index >= 0) {
                val buffer = checkNotNull(codec.getInputBuffer(index))
                val n = minOf(byteCount - offset, buffer.remaining()) / bytesPerFrame * bytesPerFrame
                buffer.put(pcm16, offset, n)
                codec.queueInputBuffer(index, 0, n, presentationUs(), 0)
                framesQueued += n / bytesPerFrame
                offset += n
            }
            drain(endOfStream = false)
        }
    }

    fun finish(): EncodeResult {
        if (framesQueued == 0L) {
            release()
            deleteSidecar()
            deleteFile()
            return EncodeResult(0, 0, actualBitRate)
        }
        try {
            val deadline = System.currentTimeMillis() + EOS_DEADLINE_MS
            var index: Int
            do {
                index = codec.dequeueInputBuffer(TIMEOUT_US)
                if (index < 0) drain(endOfStream = false)
                check(index >= 0 || System.currentTimeMillis() < deadline) { "AAC encoder accepted no end-of-stream buffer" }
            } while (index < 0)
            codec.queueInputBuffer(index, 0, 0, presentationUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(endOfStream = true)
            muxer.stop()
        } catch (e: Exception) {
            abort()
            throw e
        }
        release()
        deleteSidecar()  // the MP4 is final, so the crash-recovery copy has done its job
        return EncodeResult(framesQueued, presentationUs(), actualBitRate)
    }

    /** Releases whatever was created and deletes the unfinished file. Safe after any failure; idempotent. */
    fun abort() {
        if (!released) {
            released = true
            if (::codec.isInitialized) {
                try {
                    codec.stop()
                } catch (_: IllegalStateException) {
                    // Codec already stopped or in its error state; release() below still frees it.
                }
                codec.release()
            }
            if (::muxer.isInitialized) muxer.release()
            closeSidecar()
        }
        deleteFile()
    }

    private fun release() {
        released = true
        codec.stop()
        codec.release()
        muxer.release()
        closeSidecar()
    }

    // The sidecar file itself stays: after a crash it is the only playable copy (see Recovery).
    private fun closeSidecar() {
        try {
            sidecarOut?.close()
        } catch (_: IOException) {
            // Nothing more can be written; the bytes already written are what recovery gets.
        }
        sidecarOut = null
    }

    /** Header + raw frame in one gathering write, so they land adjacent; not atomic, so a kill mid-write can still leave a torn last frame; recovery keeps only what the extractor can parse. */
    private fun appendAdts(buffer: ByteBuffer, size: Int) {
        val out = sidecarOut ?: return
        out.channel.write(arrayOf(ByteBuffer.wrap(adtsHeader(size, sampleRate, channelCount)), buffer.duplicate()))
    }

    private fun deleteFile() {
        if (!file.delete() && file.exists()) throw IOException("Could not delete unfinished recording ${file.name}")
    }

    private fun deleteSidecar() {
        if (sidecar != null && !sidecar.delete() && sidecar.exists()) throw IOException("Could not delete ${sidecar.name}")
    }

    private fun presentationUs(): Long = framesQueued * 1_000_000L / sampleRate

    private fun drain(endOfStream: Boolean) {
        val deadline = System.currentTimeMillis() + EOS_DEADLINE_MS
        while (true) {
            val index = codec.dequeueOutputBuffer(info, if (endOfStream) TIMEOUT_US else 0)
            when {
                index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) return
                    check(System.currentTimeMillis() < deadline) { "AAC encoder did not signal end of stream" }
                }
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                }
                index >= 0 -> {
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!isConfig && info.size > 0 && muxerStarted) {
                        val buffer = checkNotNull(codec.getOutputBuffer(index))
                        buffer.position(info.offset).limit(info.offset + info.size)
                        appendAdts(buffer, info.size)
                        muxer.writeSampleData(track, buffer, info)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }
}
