package com.tether.d7100

import com.tether.d7100.util.ExifLite
import com.tether.d7100.util.FilterPreset
import com.tether.d7100.util.FilterSpec
import com.tether.d7100.util.PhotoFilters
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Colour-matrix maths behind the viewer's filter presets and the EXIF copy for exported copies. */
class PhotoFilterTest {

    private fun apply(m: FloatArray, r: Float, g: Float, b: Float): FloatArray {
        fun row(i: Int) = m[i * 5] * r + m[i * 5 + 1] * g + m[i * 5 + 2] * b + m[i * 5 + 4]
        return floatArrayOf(row(0), row(1), row(2))
    }

    @Test
    fun originalIsIdentity() {
        val m = PhotoFilters.matrixOf(FilterSpec())
        assertArrayEquals(
            floatArrayOf(
                1f, 0f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f, 0f,
                0f, 0f, 1f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            ),
            m,
            1e-5f
        )
    }

    @Test
    fun monochromePresetProducesEqualChannels() {
        val mono = PhotoFilters.presets.first { it.id == "mono" }
        val out = apply(PhotoFilters.matrixOf(FilterSpec(preset = mono)), 200f, 100f, 50f)
        assertEquals(out[0], out[1], 0.01f)
        assertEquals(out[1], out[2], 0.01f)
    }

    @Test
    fun vividIncreasesChromaSpread() {
        val orig = apply(PhotoFilters.matrixOf(FilterSpec()), 180f, 120f, 100f)
        val vivid = PhotoFilters.presets.first { it.id == "vivid" }
        val v = apply(PhotoFilters.matrixOf(FilterSpec(preset = vivid)), 180f, 120f, 100f)
        assertTrue((v[0] - v[2]) > (orig[0] - orig[2]))
    }

    @Test
    fun warmthShiftsRedUpAndBlueDown() {
        val warm = apply(PhotoFilters.matrixOf(FilterSpec(preset = FilterPreset("w", "w", warmth = 0.5f))), 128f, 128f, 128f)
        assertTrue(warm[0] > 128f && warm[2] < 128f)
        val cool = apply(PhotoFilters.matrixOf(FilterSpec(preset = FilterPreset("c", "c", warmth = -0.5f))), 128f, 128f, 128f)
        assertTrue(cool[0] < 128f && cool[2] > 128f)
    }

    @Test
    fun brightnessAdjustmentLiftsAllChannels() {
        val base = apply(PhotoFilters.matrixOf(FilterSpec()), 100f, 100f, 100f)
        val up = apply(PhotoFilters.matrixOf(FilterSpec(brightness = 0.5f)), 100f, 100f, 100f)
        assertTrue(up[0] > base[0] && up[1] > base[1] && up[2] > base[2])
    }

    @Test
    fun contrastPivotsAroundMidGrey() {
        val mid = apply(PhotoFilters.matrixOf(FilterSpec(contrast = 0.5f)), 128f, 128f, 128f)
        assertEquals(128f, mid[0], 1.0f)
        assertEquals(128f, mid[1], 1.0f)
        val dark = apply(PhotoFilters.matrixOf(FilterSpec(contrast = 0.5f)), 60f, 60f, 60f)
        assertTrue(dark[0] < 60f)
    }

    @Test
    fun identityOnlyForUntouchedOriginal() {
        assertTrue(FilterSpec().isIdentity)
        assertFalse(FilterSpec(brightness = 0.1f).isIdentity)
        assertFalse(FilterSpec(preset = PhotoFilters.presets[1]).isIdentity)
    }

    @Test
    fun copyExifKeepsOriginalBlockInExportedCopy() {
        val tiny = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val src = ExifLite.inject(tiny, ExifLite.Photo(flash = ExifLite.decodeFlash(0x000F), iso = 400))
        // a re-encoded JPEG: SOI + APP0 + EOI
        val dst = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(),
            0xFF.toByte(), 0xE0.toByte(), 0x00, 0x04, 0x00, 0x00,
            0xFF.toByte(), 0xD9.toByte()
        )
        val out = ExifLite.copyExif(src, dst)
        assertTrue(out.size > dst.size)
        val parsed = ExifLite.parse(out)
        assertNotNull(parsed)
        assertEquals(400, parsed!!.iso)
        assertEquals("已闪光 · 强制闪光 · 回光已检测", parsed.flash?.summary)
    }

    @Test
    fun presetsHaveUniqueIdsAndNewFilmLooks() {
        val ids = PhotoFilters.presets.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(
            ids.containsAll(listOf("sepia", "monoFilm", "cyanFilm", "cinema", "sunset"))
        )
    }

    @Test
    fun sepiaIsMonochromeButWarm() {
        val sepia = PhotoFilters.presets.first { it.id == "sepia" }
        val out = apply(PhotoFilters.matrixOf(FilterSpec(preset = sepia)), 128f, 128f, 128f)
        assertTrue(out[0] > out[2])
    }

    @Test
    fun cyanFilmCoolsMidGrey() {
        val cyan = PhotoFilters.presets.first { it.id == "cyanFilm" }
        val out = apply(PhotoFilters.matrixOf(FilterSpec(preset = cyan)), 128f, 128f, 128f)
        assertTrue(out[2] > out[0])
    }

    @Test
    fun cinemaPresetExpandsTonalSpread() {
        val cinema = PhotoFilters.presets.first { it.id == "cinema" }
        val dark = apply(PhotoFilters.matrixOf(FilterSpec(preset = cinema)), 60f, 60f, 60f)
        val bright = apply(PhotoFilters.matrixOf(FilterSpec(preset = cinema)), 200f, 200f, 200f)
        assertTrue((bright[0] - dark[0]) > 140f)
    }
}
