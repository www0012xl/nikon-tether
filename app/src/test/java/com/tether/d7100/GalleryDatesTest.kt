package com.tether.d7100

import com.tether.d7100.camera.CameraObject
import com.tether.d7100.camera.ObjectKind
import com.tether.d7100.camera.ShotGroup
import com.tether.d7100.ptp.Ptp
import com.tether.d7100.util.UNKNOWN_DATE_TITLE
import com.tether.d7100.util.formatDayTitle
import com.tether.d7100.util.formatMonthTitle
import com.tether.d7100.util.gallerySections
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryDatesTest {

    private fun shot(handle: Int, date: String): ShotGroup {
        val obj = CameraObject(
            handle = handle,
            filename = "DSC_%04d.JPG".format(handle),
            formatCode = Ptp.OFC_EXIF_JPEG,
            size = 1_000_000,
            width = 6000,
            height = 4000,
            captureDate = date,
            kind = ObjectKind.JPEG
        )
        return ShotGroup(key = "dsc_%04d".format(handle), baseName = "DSC_%04d".format(handle), jpg = obj)
    }

    @Test
    fun dayTitlesAreChineseWithoutLeadingZeros() {
        assertEquals("2026年12月30日", formatDayTitle("20261230"))
        assertEquals("2026年1月5日", formatDayTitle("20260105"))
        assertEquals(UNKNOWN_DATE_TITLE, formatDayTitle(null))
        assertEquals(UNKNOWN_DATE_TITLE, formatDayTitle("202612"))
        assertEquals(UNKNOWN_DATE_TITLE, formatDayTitle("abcdefgh"))
    }

    @Test
    fun monthTitlesAreChinese() {
        assertEquals("2026年12月", formatMonthTitle("202612"))
        assertEquals("2026年1月", formatMonthTitle("202601"))
        assertEquals(UNKNOWN_DATE_TITLE, formatMonthTitle("2026"))
        assertEquals(UNKNOWN_DATE_TITLE, formatMonthTitle(null))
    }

    @Test
    fun dayGroupingKeepsNewestFirstAndSplitsOnDateChange() {
        val groups = listOf(
            shot(5, "20261230T101530"),
            shot(4, "20261230T090000"),
            shot(3, "20261229T235959"),
            shot(2, "20261001T120000")
        )
        val secs = gallerySections(groups, byMonth = false)
        assertEquals(listOf("2026年12月30日", "2026年12月29日", "2026年10月1日"), secs.map { it.title })
        assertEquals(listOf(5, 4), secs[0].groups.map { it.primary.handle })
        assertEquals(listOf(3), secs[1].groups.map { it.primary.handle })
        assertEquals(listOf(2), secs[2].groups.map { it.primary.handle })
    }

    @Test
    fun monthGroupingMergesDaysOfTheSameMonth() {
        val groups = listOf(
            shot(5, "20261230T101530"),
            shot(4, "20261229T090000"),
            shot(3, "20261102T000000"),
            shot(2, "20251130T235959")
        )
        val secs = gallerySections(groups, byMonth = true)
        assertEquals(listOf("2026年12月", "2026年11月", "2025年11月"), secs.map { it.title })
        assertEquals(listOf(5, 4), secs[0].groups.map { it.primary.handle })
        assertEquals(listOf(3), secs[1].groups.map { it.primary.handle })
        assertEquals(listOf(2), secs[2].groups.map { it.primary.handle })
    }

    @Test
    fun undatedShotsCollectInATrailingUnknownSection() {
        val groups = listOf(
            shot(3, "20261230T101530"),
            shot(2, ""),
            shot(1, "20261229T101530")
        )
        val day = gallerySections(groups, byMonth = false)
        assertEquals(listOf("2026年12月30日", "2026年12月29日", UNKNOWN_DATE_TITLE), day.map { it.title })
        assertEquals(listOf(2), day.last().groups.map { it.primary.handle })

        val month = gallerySections(groups, byMonth = true)
        assertEquals(listOf("2026年12月", UNKNOWN_DATE_TITLE), month.map { it.title })
        assertEquals(listOf(2), month.last().groups.map { it.primary.handle })
    }

    @Test
    fun emptyInputProducesNoSections() {
        assertTrue(gallerySections(emptyList(), byMonth = false).isEmpty())
        assertTrue(gallerySections(emptyList(), byMonth = true).isEmpty())
    }

    @Test
    fun sectionTotalsMatchInputSize() {
        val groups = (1..10).map { shot(it, "202612%02dT120000".format((it % 3) + 28)) }
        val secs = gallerySections(groups, byMonth = false)
        assertEquals(groups.size, secs.sumOf { it.groups.size })
    }
}
