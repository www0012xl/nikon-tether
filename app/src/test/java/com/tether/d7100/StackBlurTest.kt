package com.tether.d7100

import com.tether.d7100.util.StackBlur
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StackBlurTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int) =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun blurKeepsDimensionsAndAlpha() {
        val w = 32
        val h = 24
        val src = IntArray(w * h) { i ->
            if (i == 12 * w + 16) argb(255, 255, 255, 255) else argb(255, 0, 0, 0)
        }
        val out = StackBlur.blur(src, w, h, 4)
        assertEquals(w * h, out.size)
        assertTrue(out.all { ((it ushr 24) and 0xFF) == 255 })
    }

    @Test
    fun impulseIsSpreadToItsNeighbours() {
        val w = 32
        val h = 24
        val src = IntArray(w * h) { _ -> argb(255, 0, 0, 0) }
        src[12 * w + 16] = argb(255, 255, 255, 255)
        val out = StackBlur.blur(src, w, h, 2)
        val center = out[12 * w + 16]
        val neighbour = out[12 * w + 19]
        val far = out[0]
        val centerR = (center shr 16) and 0xFF
        val neighbourR = (neighbour shr 16) and 0xFF
        val farR = (far shr 16) and 0xFF
        assertTrue("centre should be dimmed, was $centerR", centerR in 1..254)
        assertTrue("neighbour should pick up light, was $neighbourR", neighbourR > 0)
        assertEquals("far corner stays black", 0, farR)
        assertTrue("centre brighter than neighbour", centerR > neighbourR)
    }

    @Test
    fun flatImageIsUnchanged() {
        val w = 16
        val h = 16
        val c = argb(255, 40, 120, 200)
        val src = IntArray(w * h) { c }
        val out = StackBlur.blur(src, w, h, 6)
        assertTrue(out.all { it == c })
    }

    @Test
    fun radiusIsClampedInsteadOfCrashing() {
        val w = 3
        val h = 2
        val src = IntArray(w * h) { argb(255, 10, 20, 30) }
        val out = StackBlur.blur(src, w, h, 999)
        assertEquals(w * h, out.size)
        assertEquals(argb(255, 10, 20, 30), out[0])
        // degenerate sizes never throw
        assertTrue(StackBlur.blur(IntArray(0), 0, 0, 3).isEmpty())
    }

    @Test
    fun blurPreservesOverallBrightness() {
        val w = 40
        val h = 40
        val src = IntArray(w * h) { i ->
            val v = (i % w) * 255 / (w - 1)
            argb(255, v, v, v)
        }
        val out = StackBlur.blur(src, w, h, 5)
        val sumIn = src.sumOf { (it shr 16) and 0xFF }
        val sumOut = out.sumOf { (it shr 16) and 0xFF }
        assertTrue("avg brightness should survive blur", kotlin.math.abs(sumIn - sumOut) < w * h)
    }
}
