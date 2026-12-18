package com.commentarymic.app.audio

object NativeEngine {
    init {
        System.loadLibrary("commentarymic")
    }

    external fun nativeOboeVersion(): String

    /** 0 = OK, otherwise a negative oboe::Result. Device id 0 means the system default. */
    external fun nativeStart(inputDeviceId: Int, outputDeviceId: Int, inputPreset: Int, allocateSession: Boolean): Int

    /** Software gain, clamped natively to [-12, +24] dB. Lock-free; safe while running. */
    external fun nativeSetGainDb(db: Float)

    /** The input stream's audio session id for android.media.audiofx, or 0 when none was allocated. */
    external fun nativeInputSessionId(): Int

    external fun nativeStop()

    /** Closes the output stream only; capture and recording continue. */
    external fun nativeCloseOutput()

    /** Non-blocking drain of the recording ring; returns frames copied into [dst]. */
    external fun nativeReadRecording(dst: FloatArray, maxFrames: Int): Int

    external fun nativeStats(out: LongArray)
}

enum class InputPreset(val oboe: Int) {
    VOICE_RECOGNITION(6),
    UNPROCESSED(9),
    VOICE_COMMUNICATION(7),
    CAMCORDER(5),
    GENERIC(1),
}

data class EngineStats(
    val inputFrames: Long,
    val outputFrames: Long,
    val underrunFrames: Long,
    val trimmedFrames: Long,
    val recordOverflowFrames: Long,
    val inputXRuns: Long,
    val outputXRuns: Long,
    val actualInputId: Int,
    val actualOutputId: Int,
    val sampleRate: Int,
    val inputLatencyMs: Double?,
    val outputLatencyMs: Double?,
    val playbackQueueFrames: Int,
    val inputLost: Boolean,
    val outputLost: Boolean,
    val outputOpen: Boolean,
    val recordRingPeakFrames: Long,
    val inputPeak: Float,
    val inputBurstFrames: Int,
    val outputBurstFrames: Int,
) {
    val estimatedLatencyMs: Double?
        get() {
            val input = inputLatencyMs ?: return null
            val output = outputLatencyMs ?: return null
            val queueMs = if (sampleRate > 0) playbackQueueFrames * 1000.0 / sampleRate else 0.0
            return input + queueMs + output
        }

    companion object {
        const val SIZE = 18

        fun from(a: LongArray): EngineStats {
            fun micros(v: Long): Double? = if (v < 0) null else v / 1000.0
            val flags = a[13]
            return EngineStats(
                inputFrames = a[0],
                outputFrames = a[1],
                underrunFrames = a[2],
                trimmedFrames = a[3],
                recordOverflowFrames = a[4],
                inputXRuns = a[5],
                outputXRuns = a[6],
                actualInputId = a[7].toInt(),
                actualOutputId = a[8].toInt(),
                sampleRate = a[9].toInt(),
                inputLatencyMs = micros(a[10]),
                outputLatencyMs = micros(a[11]),
                playbackQueueFrames = a[12].toInt(),
                inputLost = flags and 1L != 0L,
                outputLost = flags and 2L != 0L,
                outputOpen = flags and 4L != 0L,
                recordRingPeakFrames = a[14],
                inputPeak = a[15] / 1000f,
                inputBurstFrames = a[16].toInt(),
                outputBurstFrames = a[17].toInt(),
            )
        }
    }
}
