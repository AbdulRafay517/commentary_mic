package com.commentarymic.app.recording

const val RECORDING_CHUNK_FRAMES = 960 // 20 ms at 48 kHz

/**
 * Drains the recording ring until stopped, then keeps draining until it is empty so nothing
 * captured before the stop is lost. [isStopping] is sampled before each read for that reason.
 */
fun runRecordingLoop(
    read: (FloatArray) -> Int,
    write: (FloatArray, Int) -> Unit,
    isStopping: () -> Boolean,
    idleSleep: () -> Unit,
) {
    val buffer = FloatArray(RECORDING_CHUNK_FRAMES)
    while (true) {
        val stopping = isStopping()
        val frames = read(buffer)
        when {
            frames > 0 -> write(buffer, frames)
            stopping -> return
            else -> idleSleep()
        }
    }
}
