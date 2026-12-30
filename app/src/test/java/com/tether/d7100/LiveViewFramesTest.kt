package com.tether.d7100

import com.tether.d7100.util.LiveViewFrames
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JPEG extraction from the Nikon GetLiveViewImg payload (header + JPEG + padding). */
class LiveViewFramesTest {

    private fun jpeg(len: Int = 40): ByteArray {
        val b = ByteArray(len)
        b[0] = 0xFF.toByte()
        b[1] = 0xD8.toByte()
        b[2] = 0xFF.toByte()
        b[3] = 0xDB.toByte()
        for (i in 4 until len - 2) b[i] = (i and 0x7F).toByte()
        b[len - 2] = 0xFF.toByte()
        b[len - 1] = 0xD9.toByte()
        return b
    }

    @Test
    fun extractsJpegAfterVendorHeader() {
        for (h in intArrayOf(0, 64, 128, 384)) {
            val header = ByteArray(h) { 0x22 }
            val out = LiveViewFrames.extractJpeg(header + jpeg())
            assertNotNull("header $h", out)
            assertArrayEquals("header $h", jpeg(), out)
        }
    }

    @Test
    fun stripsTrailingNulPadding() {
        val padded = ByteArray(128) { 0x11 } + jpeg() + ByteArray(16) { 0 }
        val out = LiveViewFrames.extractJpeg(padded)
        assertNotNull(out)
        assertArrayEquals(jpeg(), out)
    }

    @Test
    fun skipsFalseSoiMarkersInHeader() {
        // 0xFF D8 12 34 is not a JPEG start (marker byte missing); 0xFF D8 FF 00 is stuffing.
        val header = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0x12, 0x34,
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0x00,
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xFF.toByte()
        )
        val out = LiveViewFrames.extractJpeg(header + jpeg() + byteArrayOf(0, 0))
        assertNotNull(out)
        assertArrayEquals(jpeg(), out)
    }

    @Test
    fun trimsJunkAfterEoi() {
        val out = LiveViewFrames.extractJpeg(ByteArray(128) + jpeg() + byteArrayOf(0x55, 0x66, 0x77))
        assertNotNull(out)
        assertArrayEquals(jpeg(), out)
    }

    @Test
    fun rejectsGarbageAndTruncatedFrames() {
        assertNull(LiveViewFrames.extractJpeg(ByteArray(0)))
        assertNull(LiveViewFrames.extractJpeg(ByteArray(128) { 0x11 }))
        assertNull(LiveViewFrames.extractJpeg(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        // SOI present but no EOI at all
        val noEoi = jpeg().copyOf(jpeg().size - 2)
        assertNull(LiveViewFrames.extractJpeg(ByteArray(64) + noEoi))
        // header larger than the 4 KiB scan window is rejected
        val deep = ByteArray(LiveViewFrames.MAX_HEADER + 64) { 0x11 } + jpeg()
        assertNull(LiveViewFrames.extractJpeg(deep))
    }

    @Test
    fun oversizePayloadIsRejectedBeforeScanning() {
        val huge = ByteArray(LiveViewFrames.MAX_FRAME + LiveViewFrames.MAX_HEADER + 1)
        val t0 = System.nanoTime()
        assertNull(LiveViewFrames.extractJpeg(huge))
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("should reject immediately, took ${ms}ms", ms < 200)
    }
}
