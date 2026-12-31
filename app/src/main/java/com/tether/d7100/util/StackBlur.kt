package com.tether.d7100.util

/**
 * Small, fast blur (three separable box passes approximate a Gaussian) on ARGB pixel arrays.
 * Used to turn a downscaled photo into a smooth frosted-glass backdrop; pure JVM math (no
 * Android classes) so it is unit-tested directly. Channels are accumulated in float so repeated
 * passes neither darken nor band the image the way integer truncation does.
 */
object StackBlur {

    /** Returns a blurred copy of [src] (length >= w*h) with [radius] measured in pixels of that bitmap. */
    fun blur(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
        if (w <= 0 || h <= 0 || src.size < w * h) return src.copyOf()
        val n = w * h
        val r = radius.coerceAtLeast(1).coerceAtMost(maxOf(1, minOf(w, h) - 1))
        val a = FloatArray(n)
        val rc = FloatArray(n)
        val g = FloatArray(n)
        val b = FloatArray(n)
        for (i in 0 until n) {
            val c = src[i]
            a[i] = ((c ushr 24) and 0xFF).toFloat()
            rc[i] = ((c shr 16) and 0xFF).toFloat()
            g[i] = ((c shr 8) and 0xFF).toFloat()
            b[i] = (c and 0xFF).toFloat()
        }
        repeat(3) {
            boxBlur(a, w, h, r)
            boxBlur(rc, w, h, r)
            boxBlur(g, w, h, r)
            boxBlur(b, w, h, r)
        }
        val out = IntArray(n)
        for (i in 0 until n) {
            val av = a[i].toInt().coerceIn(0, 255)
            val rv = rc[i].toInt().coerceIn(0, 255)
            val gv = g[i].toInt().coerceIn(0, 255)
            val bv = b[i].toInt().coerceIn(0, 255)
            out[i] = (av shl 24) or (rv shl 16) or (gv shl 8) or bv
        }
        return out
    }

    /** Separable box blur (horizontal + vertical) in place on a single channel plane. */
    private fun boxBlur(p: FloatArray, w: Int, h: Int, r: Int) {
        val win = (2 * r + 1).toFloat()
        val tmp = FloatArray(w * h)
        // horizontal
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (i in -r..r) sum += p[row + i.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                tmp[row + x] = sum / win
                val out = p[row + (x - r).coerceIn(0, w - 1)]
                val inn = p[row + (x + r + 1).coerceIn(0, w - 1)]
                sum += inn - out
            }
        }
        // vertical
        for (x in 0 until w) {
            var sum = 0f
            for (i in -r..r) sum += tmp[i.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                p[y * w + x] = sum / win
                val out = tmp[(y - r).coerceIn(0, h - 1) * w + x]
                val inn = tmp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                sum += inn - out
            }
        }
    }
}
