package com.commentarymic.app.recording

private val SAMPLE_RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
private const val AAC_LC_PROFILE = 1  // object type 2, minus one
private const val HEADER_BYTES = 7

/** 7-byte ADTS header (no CRC) for one raw AAC-LC frame of [frameBytes]; lets a crashed take be remuxed. */
fun adtsHeader(frameBytes: Int, sampleRate: Int, channels: Int): ByteArray {
    val rateIndex = SAMPLE_RATES.indexOf(sampleRate)
    require(rateIndex >= 0) { "No ADTS sample-rate index for $sampleRate Hz" }
    val length = frameBytes + HEADER_BYTES
    return byteArrayOf(
        0xFF.toByte(),
        0xF1.toByte(),  // MPEG-4, layer 0, no CRC
        ((AAC_LC_PROFILE shl 6) or (rateIndex shl 2) or (channels shr 2)).toByte(),
        (((channels and 3) shl 6) or (length shr 11)).toByte(),
        ((length shr 3) and 0xFF).toByte(),
        (((length and 7) shl 5) or 0x1F).toByte(),  // buffer fullness 0x7FF = VBR
        0xFC.toByte(),
    )
}
