package com.tether.d7100

import com.tether.d7100.camera.CameraObject
import com.tether.d7100.camera.ObjectKind
import com.tether.d7100.camera.groupObjects
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupObjectsTest {

    private fun obj(handle: Int, name: String, date: String, kind: ObjectKind, size: Long = 100L) =
        CameraObject(
            handle = handle,
            filename = name,
            formatCode = 0,
            size = size,
            width = 6000,
            height = 4000,
            captureDate = date,
            kind = kind
        )

    @Test
    fun groupsAreMergedAndSortedNewestFirst() {
        val objs = listOf(
            obj(10, "DSC_4800.JPG", "20261230T090000", ObjectKind.JPEG),
            obj(14, "DSC_4802.MOV", "20261230T090200", ObjectKind.VIDEO, 48_000_000L),
            obj(12, "DSC_4801.JPG", "20261230T090100", ObjectKind.JPEG),
            obj(13, "DSC_4801.NEF", "20261230T090100", ObjectKind.RAW, 2500L)
        )
        val groups = groupObjects(objs)
        assertEquals(listOf("DSC_4802", "DSC_4801", "DSC_4800"), groups.map { it.baseName })
        assertEquals(3, groups.size)
        assertTrue(groups[1].hasBoth)
        assertEquals("JPG+RAW", groups[1].badge)
        assertEquals(14, groups[0].primary.handle)
        assertEquals(48_000_000L, groups[0].totalSize)
    }

    @Test
    fun missingCaptureDateFallsBackToHandleOrder() {
        val objs = listOf(
            obj(5, "DSC_0001.JPG", "", ObjectKind.JPEG),
            obj(9, "DSC_0002.JPG", "", ObjectKind.JPEG),
            obj(7, "DSC_0003.JPG", "", ObjectKind.JPEG)
        )
        val groups = groupObjects(objs)
        assertEquals(listOf(9, 7, 5), groups.map { it.primary.handle })
        assertFalse(groups.any { it.hasBoth })
    }

    @Test
    fun videoGroupKeepsVideoBadgeAndFormatLabel() {
        val groups = groupObjects(
            listOf(obj(3, "DSC_4828.MOV", "20261230T092800", ObjectKind.VIDEO, 123L))
        )
        val g = groups.single()
        assertEquals("MOV", g.badge)
        assertEquals("视频", g.formatLabel)
        assertEquals(ObjectKind.VIDEO, g.primary.kind)
    }

    @Test
    fun sameHandleWithDifferentNamesCollapsesToOneShot() {
        // regression: a just-captured object inserted under a placeholder name and then read
        // again from the catalog with its real name used to show the photo twice
        val objs = listOf(
            obj(77, "IMG_77.JPG", "20261231T235500", ObjectKind.JPEG, 8_000_000L),
            obj(77, "DSC_4911.JPG", "20261231T235500", ObjectKind.JPEG, 8_000_000L),
            obj(76, "DSC_4910.JPG", "20261231T235400", ObjectKind.JPEG, 7_000_000L)
        )
        val groups = groupObjects(objs)
        assertEquals(2, groups.size)
        assertEquals(1, groups.count { it.files.any { f -> f.handle == 77 } })
    }
}
