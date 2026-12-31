package com.tether.d7100

import com.tether.d7100.camera.CameraObject
import com.tether.d7100.camera.ObjectKind
import com.tether.d7100.camera.captureDay
import com.tether.d7100.camera.groupObjects
import com.tether.d7100.util.PhotoDates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoDatesTest {

    @Test
    fun `parses iso basic with and without fraction`() {
        assertEquals("20261231", PhotoDates.day("20261231T225000"))
        assertEquals("20261231", PhotoDates.day("20261231T225000.0"))
        assertEquals(PhotoDates.epoch("20261231T225000"), PhotoDates.epoch("20261231T225000.0"))
    }

    @Test
    fun `parses separated layouts`() {
        assertEquals("20261231", PhotoDates.day("2026:12:31 22:50:00"))
        assertEquals("20261231", PhotoDates.day("2026-12-31T22:50:00"))
        assertEquals(PhotoDates.epoch("20261231T225000"), PhotoDates.epoch("2026-12-31 22:50:00"))
    }

    @Test
    fun `rejects empty or nonsensical values`() {
        assertNull(PhotoDates.day(""))
        assertNull(PhotoDates.day(null))
        assertNull(PhotoDates.day("00000000T000000"))
        assertNull(PhotoDates.day("20261340T000000"))
        assertNull(PhotoDates.epoch("abc"))
    }

    @Test
    fun `orders newer later`() {
        val a = PhotoDates.epoch("20261230T235959")!!
        val b = PhotoDates.epoch("20261231T000001")!!
        assertTrue(b > a)
    }

    @Test
    fun `pretty formats digits into readable date`() {
        assertEquals("2026-12-31 22:50:00", PhotoDates.pretty("20261231T225000"))
        assertEquals("2026-12-31 22:50:00", PhotoDates.pretty("20261231T225000.0"))
    }

    @Test
    fun `object falls back to modification date when capture date is blank`() {
        val obj = CameraObject(1, "DSC_0001.JPG", 0, 10, 0, 0, "", ObjectKind.JPEG, "20261230T101112")
        assertEquals("20261230", PhotoDates.day(obj.dateRaw))
        val group = groupObjects(listOf(obj)).single()
        assertEquals("20261230", group.captureDay)
    }

    @Test
    fun `grouping sorts newest date first even when handles are out of order`() {
        val old = CameraObject(10, "DSC_0010.JPG", 0, 10, 0, 0, "20261220T100000", ObjectKind.JPEG)
        val fresh = CameraObject(3, "DSC_0003.JPG", 0, 10, 0, 0, "20261231T090000", ObjectKind.JPEG)
        val mid = CameraObject(7, "DSC_0007.JPG", 0, 10, 0, 0, "2026:12:25 12:00:00", ObjectKind.JPEG)
        val out = groupObjects(listOf(old, fresh, mid)).map { it.baseName }
        assertEquals(listOf("DSC_0003", "DSC_0007", "DSC_0010"), out)
    }

    @Test
    fun `objects without usable dates sort after dated ones`() {
        val dated = CameraObject(1, "A.JPG", 0, 10, 0, 0, "20261231T090000", ObjectKind.JPEG)
        val undated = CameraObject(9, "B.JPG", 0, 10, 0, 0, "", ObjectKind.JPEG)
        val out = groupObjects(listOf(undated, dated)).map { it.baseName }
        assertEquals(listOf("A", "B"), out)
        assertNotNull(undated.dateRaw)
        assertEquals("", undated.dateRaw)
    }
}
