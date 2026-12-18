package com.commentarymic.app.recording

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AdtsTest {
    // 256-byte payload + 7-byte header = 263: length bits 0b0_0000_1000_0011_1 spread over bytes 3–5.
    @Test fun headerFor48kMono() = assertArrayEquals(
        byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x4C, 0x40, 0x20, 0xFF.toByte(), 0xFC.toByte()),
        adtsHeader(256, 48_000, 1),
    )

    @Test fun unsupportedRateThrows() {
        assertThrows(IllegalArgumentException::class.java) { adtsHeader(10, 12_345, 1) }
    }
}
