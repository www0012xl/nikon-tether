package com.tether.d7100

import com.tether.d7100.util.ExifLite
import com.tether.d7100.util.ExifLite.Flash
import com.tether.d7100.util.ExifLite.FlashMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * EXIF flash decoding (tag 0x9209 bitfield) and the tiny JPEG/EXIF reader used by the detail sheet.
 */
class ExifLiteTest {

    // ---- minimal JPEG shell: SOI + [segments] + SOS + EOI
    private fun shell(vararg segments: ByteArray): ByteArray {
        val out = ArrayList<Byte>()
        out += 0xFF.toByte(); out += 0xD8.toByte()
        segments.forEach { out.addAll(it.toList()) }
        out += 0xFF.toByte(); out += 0xDA.toByte(); out += 0x00; out += 0x02
        out += 0xFF.toByte(); out += 0xD9.toByte()
        return out.toByteArray()
    }

    private fun app0(): ByteArray {
        val payload = ByteArray(14) { if (it == 0) 'J'.code.toByte() else if (it == 1) 'F'.code.toByte() else 0 }
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), 0xE0.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte()) + payload
    }

    @Test
    fun flashBitfieldDecoding() {
        // 0x0000: flash did not fire, nothing else known
        val off = ExifLite.decodeFlash(0x0000)
        assertFalse(off.fired)
        assertNull(off.mode)
        assertNull(off.returnLight)
        assertFalse(off.redEye)
        assertEquals("未闪光", off.summary)

        // 0x0009: fired, compulsory flash mode
        val fill = ExifLite.decodeFlash(0x0009)
        assertTrue(fill.fired)
        assertEquals(FlashMode.COMPULSORY, fill.mode)
        assertNull(fill.returnLight)
        assertEquals("已闪光 · 强制闪光", fill.summary)

        // 0x000F: fired, compulsory, return light detected
        val full = ExifLite.decodeFlash(0x000F)
        assertEquals(true, full.returnLight)
        assertEquals("已闪光 · 强制闪光 · 回光已检测", full.summary)

        // 0x005F: fired, auto, red-eye, return detected
        val autoRed = ExifLite.decodeFlash(0x005F)
        assertTrue(autoRed.fired)
        assertTrue(autoRed.redEye)
        assertEquals(FlashMode.AUTO, autoRed.mode)
        assertEquals("已闪光 · 自动 · 防红眼 · 回光已检测", autoRed.summary)

        // 0x0010: did not fire, compulsory flash suppression
        val suppressed = ExifLite.decodeFlash(0x0010)
        assertFalse(suppressed.fired)
        assertEquals(FlashMode.SUPPRESSED, suppressed.mode)

        // 0x0018: did not fire, auto mode
        val autoOff = ExifLite.decodeFlash(0x0018)
        assertFalse(autoOff.fired)
        assertEquals(FlashMode.AUTO, autoOff.mode)
        assertNull(autoOff.returnLight)

        // 0x000D: fired, compulsory, return light NOT detected
        assertEquals(false, ExifLite.decodeFlash(0x000D).returnLight)

        // 0x0020: no flash function at all
        val none = ExifLite.decodeFlash(0x0020)
        assertTrue(none.noFlashFunction)
        assertEquals("无闪光功能", none.title)
    }

    @Test
    fun encodeMatchesDecode() {
        val raws = intArrayOf(0x0000, 0x0009, 0x000F, 0x0019, 0x001D, 0x001F, 0x005F, 0x0010, 0x0018, 0x000D, 0x0020, 0x0041)
        for (raw in raws) {
            val f = ExifLite.decodeFlash(raw)
            val back = ExifLite.encodeFlash(f)
            assertEquals("roundtrip of 0x%04X".format(raw), raw, back)
            assertEquals(f, ExifLite.decodeFlash(back))
        }
    }

    @Test
    fun injectThenParseRoundTrip() {
        val photo = ExifLite.Photo(
            flash = ExifLite.decodeFlash(0x005F),
            lensModel = "AF-S DX NIKKOR 18-140mm f/3.5-5.6G ED VR",
            focalLengthMm = 70.0,
            fNumber = 4.5,
            exposureTimeSec = 1.0 / 250,
            iso = 400,
            exposureBiasEv = -0.3
        )
        val jpeg = ExifLite.inject(shell(), photo)
        // injected bytes are still a valid JPEG: SOI, then APP1
        assertEquals(0xFF, jpeg[0].toInt() and 0xFF)
        assertEquals(0xD8, jpeg[1].toInt() and 0xFF)
        assertEquals(0xFF, jpeg[2].toInt() and 0xFF)
        assertEquals(0xE1, jpeg[3].toInt() and 0xFF)

        val parsed = ExifLite.parse(jpeg)
        assertNotNull(parsed)
        parsed!!
        assertEquals(photo.flash, parsed.flash)
        assertEquals(photo.lensModel, parsed.lensModel)
        assertEquals(70.0, parsed.focalLengthMm!!, 1e-6)
        assertEquals(4.5, parsed.fNumber!!, 1e-6)
        assertEquals(1.0 / 250, parsed.exposureTimeSec!!, 1e-9)
        assertEquals(400, parsed.iso)
        assertEquals(-0.3, parsed.exposureBiasEv!!, 1e-6)
    }

    @Test
    fun parseFindsExifAfterOtherSegments() {
        val photo = ExifLite.Photo(flash = ExifLite.decodeFlash(0x000F))
        val injected = ExifLite.inject(shell(), photo)
        // rebuild with the APP1 moved behind an APP0 (JFIF) segment
        val app1 = injected.copyOfRange(2, injected.size) // APP1 … SOS/EOI
        // extract just the APP1 segment to put APP0 first
        val len = ((app1[2].toInt() and 0xFF) shl 8) or (app1[3].toInt() and 0xFF)
        val app1Seg = app1.copyOfRange(0, 2 + len)
        val rest = app1.copyOfRange(2 + len, app1.size)
        val jpeg = shell(app0(), app1Seg, rest)
        val parsed = ExifLite.parse(jpeg)
        assertNotNull(parsed)
        assertEquals(true, parsed!!.flash?.fired)
        assertEquals(FlashMode.COMPULSORY, parsed.flash?.mode)
    }

    @Test
    fun parseBigEndianTiff() {
        // "MM" TIFF: IFD0 (1 entry: ExifIFD ptr) -> ExifIFD (1 entry: Flash = 0x000F)
        val tiff = byteArrayOf(
            0x4D, 0x4D, 0x00, 0x2A, 0x00, 0x00, 0x00, 0x08,
            0x00, 0x01,
            0x87.toByte(), 0x69, 0x00, 0x04, 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x1A,
            0x00, 0x00, 0x00, 0x00,
            0x00, 0x01,
            0x92.toByte(), 0x09, 0x00, 0x03, 0x00, 0x00, 0x00, 0x01, 0x00, 0x0F, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00
        )
        val len = 2 + 6 + tiff.size
        val app1 = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), (len and 0xFF).toByte()) +
            "Exif".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0) + tiff
        val parsed = ExifLite.parse(shell(app1))
        assertNotNull(parsed)
        assertEquals("已闪光 · 强制闪光 · 回光已检测", parsed!!.flash?.summary)
    }

    @Test
    fun garbageAndTruncatedInputYieldNullWithoutThrowing() {
        assertNull(ExifLite.parse(ByteArray(0)))
        assertNull(ExifLite.parse(byteArrayOf(1, 2, 3, 4, 5)))
        assertNull(ExifLite.parse(shell())) // plain JPEG, no APP1
        val injected = ExifLite.inject(shell(), ExifLite.Photo(flash = Flash(fired = true), iso = 100))
        // truncated inside the EXIF block
        assertNull(ExifLite.parse(injected.copyOfRange(0, 30)))
        // corrupted TIFF magic
        val bad = injected.copyOf()
        bad[13] = 0x99.toByte()
        assertNull(ExifLite.parse(bad))
        // corrupt entry count (0x7F entries far beyond the buffer) must not crash
        val bad2 = injected.copyOf()
        bad2[38] = 0x7F
        assertNull(ExifLite.parse(bad2))
    }

    @Test
    fun dateTakenIsParsedFromExif() {
        val jpeg = ExifLite.inject(
            shell(app0()),
            ExifLite.Photo(iso = 200, dateTaken = "2026:12:31 22:50:01")
        )
        val p = ExifLite.parse(jpeg)
        assertNotNull(p)
        assertEquals("2026:12:31 22:50:01", p!!.dateTaken)
        assertEquals(200, p.iso)
    }

}
