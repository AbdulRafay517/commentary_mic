package com.commentarymic.app.recording

import kotlin.math.roundToInt

/** Converts float samples to 16-bit little-endian PCM, clipping to [-1, 1]. */
fun floatToPcm16(src: FloatArray, frames: Int, dst: ByteArray) {
    for (i in 0 until frames) {
        val s = (src[i].coerceIn(-1f, 1f) * 32767f).roundToInt()
        dst[2 * i] = (s and 0xFF).toByte()
        dst[2 * i + 1] = (s shr 8).toByte()
    }
}
