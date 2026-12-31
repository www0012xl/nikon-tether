package com.tether.d7100

import com.tether.d7100.ptp.Ptp
import com.tether.d7100.ptp.PtpContainer
import com.tether.d7100.ptp.PtpPacket
import com.tether.d7100.ptp.PtpReader
import com.tether.d7100.ptp.PtpSession
import com.tether.d7100.util.Fmt
import com.tether.d7100.util.RawPreview
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PtpParsingTest {

    @Test
    fun commandContainerEncodingLayout() {
        val bytes = PtpContainer(Ptp.CONTAINER_COMMAND, Ptp.OP_GET_OBJECT_INFO, 7, intArrayOf(42)).encode()
        assertEquals(16, bytes.size)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(16, buf.int)
        assertEquals(Ptp.CONTAINER_COMMAND, buf.short.toInt())
        assertEquals(Ptp.OP_GET_OBJECT_INFO, buf.short.toInt())
        assertEquals(7, buf.int)
        assertEquals(42, buf.int)
    }

    @Test
    fun dataContainerIsPayloadNotParams() {
        val payload = byteArrayOf(1, 2, 3, 4, 5, 6, 7)
        val total = 12 + payload.size
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(total)
        buf.putShort(Ptp.CONTAINER_DATA.toShort())
        buf.putShort(0x1008.toShort())
        buf.putInt(3)
        buf.put(payload)
        val p = PtpPacket.parse(buf.array())
        assertEquals(Ptp.CONTAINER_DATA, p.type)
        assertEquals(0, p.params.size)
        assertArrayEquals(payload, p.payload)
    }

    @Test
    fun responseContainerKeepsParams() {
        val buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(16)
        buf.putShort(Ptp.CONTAINER_RESPONSE.toShort())
        buf.putShort(Ptp.RC_OK.toShort())
        buf.putInt(9)
        buf.putInt(0x1234)
        val p = PtpPacket.parse(buf.array())
        assertEquals(Ptp.RC_OK, p.code)
        assertEquals(1, p.params.size)
        assertEquals(0x1234, p.params[0])
    }

    @Test
    fun ptpStringPlaysBackUcs2WithNul() {
        // "AB\0"
        val data = byteArrayOf(3, 'A'.code.toByte(), 0, 'B'.code.toByte(), 0, 0, 0)
        assertEquals("AB", PtpReader(data).string())
        assertEquals("", PtpReader(byteArrayOf(0)).string())
    }

    @Test
    fun signedExposureBiasIsSignExtended() {
        // -100 as little-endian int16 => -0.1 EV after /1000
        val rd = PtpReader(byteArrayOf(0x9C.toByte(), 0xFF.toByte()))
        assertEquals(-100, rd.i16())
    }

    @Test
    fun exposureAndApertureScaling() {
        // 1/125 s expressed in 0.1 ms units = 80
        val shutter = 80.0 / 10000.0
        assertEquals(125L, Math.round(1.0 / shutter))
        // f/2.8 encoded as 280
        assertEquals(2.8, 280.0 / 100.0, 1e-9)
    }

    @Test
    fun nefEmbeddedJpegIsExtractedFromTiffIfd() {
        val jpeg = ByteArray(2048)
        jpeg[0] = 0xFF.toByte(); jpeg[1] = 0xD8.toByte()
        jpeg[2046] = 0xFF.toByte(); jpeg[2047] = 0xD9.toByte()
        val jpegOff = 64
        val total = jpegOff + jpeg.size
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('I'.code.toByte()); buf.put('I'.code.toByte())
        buf.putShort(42)
        buf.putInt(8) // IFD0 offset
        // IFD0: 2 entries
        buf.position(8)
        buf.putShort(2)
        buf.putShort(0x0201); buf.putShort(4); buf.putInt(1); buf.putInt(jpegOff)
        buf.putShort(0x0202); buf.putShort(4); buf.putInt(1); buf.putInt(jpeg.size)
        buf.putInt(0) // next IFD
        buf.position(jpegOff)
        buf.put(jpeg)
        val out = RawPreview.extractJpeg(buf.array())
        assertArrayEquals(jpeg, out)
    }

    @Test
    fun rawPreviewFallsBackToScanningForLargestJpeg() {
        val big = ByteArray(40).also {
            it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte()
            it[38] = 0xFF.toByte(); it[39] = 0xD9.toByte()
        }
        val small = ByteArray(12).also {
            it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte()
            it[10] = 0xFF.toByte(); it[11] = 0xD9.toByte()
        }
        val blob = ByteArray(5) + small + ByteArray(3) + big + ByteArray(4)
        val out = RawPreview.extractJpeg(blob)
        assertArrayEquals(big, out)
        assertNull(RawPreview.extractJpeg(ByteArray(32)))
    }

    @Test
    fun formattingHelpers() {
        assertEquals("5.0 MB", Fmt.bytes(5 * 1024 * 1024L))
        assertEquals("2026-12-30 09:08:07", Fmt.ptpDate("20261230T090807"))
        assertEquals("2.8", Fmt.trimNumber(2.8, 1))
        assertEquals("50", Fmt.trimNumber(50.0, 1))
    }

    // ---- GetDevicePropDesc dataset (PropertyCode, DataType, GetSet, FactoryDefault, Current, FormFlag, form)

    private fun le16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
    private fun le32(v: Long) = byteArrayOf(
        (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
        ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte()
    )

    @Test
    fun propDescEnumReadsCurrentValueAndChoices() {
        // 0x500D ExposureTime: UINT32, rw, factory 400, current 40 (1/250 s), enum [40, 50, 80]
        val payload = le16(0x500D) + le16(0x0006) + byteArrayOf(0) +
            le32(400) + le32(40) + byteArrayOf(2) + le16(3) + le32(40) + le32(50) + le32(80)
        val d = PtpSession.parsePropDesc(payload)!!
        assertEquals(0x500D, d.code)
        assertEquals(0x0006, d.dataType)
        assertEquals(true, d.writable)
        assertEquals(40L, (d.currentValue as Number).toLong())
        assertEquals(listOf(40L, 50L, 80L), d.enumValues?.map { (it as Number).toLong() })
    }

    @Test
    fun propDescRangeSkipsFactoryDefault() {
        // 0x5007 FNumber: UINT16, rw, factory 560, current 350, range 0..2200 step 50
        val payload = le16(0x5007) + le16(0x0004) + byteArrayOf(0) +
            le16(560) + le16(350) + byteArrayOf(1) + le16(0) + le16(2200) + le16(50)
        val d = PtpSession.parsePropDesc(payload)!!
        assertEquals(350, d.currentValue)
        assertEquals(0, d.minValue)
        assertEquals(2200, d.maxValue)
        assertEquals(50, d.stepValue)
    }

    @Test
    fun PropMovieProhibitDescYieldsOpticalValue() {
        // 0xD0A4 MovieRecProhibitCondition: UINT32, ro, value 0x2000 (bit 13 = photo lever)
        val payload = le16(0xD0A4) + le16(0x0006) + byteArrayOf(1) +
            le32(0) + le32(0x2000) + byteArrayOf(0)
        val d = PtpSession.parsePropDesc(payload)!!
        assertEquals(0x2000L, (d.currentValue as Number).toLong())
        assertEquals(false, d.writable)
    }
}
