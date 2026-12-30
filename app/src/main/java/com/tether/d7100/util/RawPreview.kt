package com.tether.d7100.util

import java.nio.ByteOrder

/**
 * Extracts the embedded JPEG preview from a Nikon NEF (TIFF container) without developing the RAW data.
 * Falls back to scanning for the largest JPEG stream if the TIFF structure cannot be walked.
 */
object RawPreview {

    fun extractJpeg(bytes: ByteArray): ByteArray? {
        return extractFromTiff(bytes) ?: scanLargestJpeg(bytes)
    }

    private fun readU16(b: ByteArray, off: Int, order: ByteOrder): Int {
        return if (order == ByteOrder.LITTLE_ENDIAN) {
            (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
        } else {
            ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)
        }
    }

    private fun readI32(b: ByteArray, off: Int, order: ByteOrder): Int {
        return if (order == ByteOrder.LITTLE_ENDIAN) {
            (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
                ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)
        } else {
            ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
                ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)
        }
    }

    private fun extractFromTiff(bytes: ByteArray): ByteArray? {
        if (bytes.size < 16) return null
        val le = bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte()
        val be = bytes[0] == 'M'.code.toByte() && bytes[1] == 'M'.code.toByte()
        if (!le && !be) return null
        val order = if (le) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        if (readU16(bytes, 2, order) != 42) return null

        val candidates = ArrayList<Pair<Int, Int>>()
        val queue = ArrayDeque<Int>()
        queue.add(readI32(bytes, 4, order))
        val visited = HashSet<Int>()
        var guard = 0

        while (queue.isNotEmpty() && guard++ < 64) {
            val off = queue.removeFirst()
            if (off <= 0 || off + 2 > bytes.size || !visited.add(off)) continue
            val n = readU16(bytes, off, order)
            if (n == 0 || n > 1024) continue

            var jpegOff = -1
            var jpegLen = -1
            for (i in 0 until n) {
                val e = off + 2 + i * 12
                if (e + 12 > bytes.size) break
                val tag = readU16(bytes, e, order)
                val count = readI32(bytes, e + 4, order)
                val valuePos = e + 8
                when (tag) {
                    0x0201 -> jpegOff = readI32(bytes, valuePos, order)
                    0x0202 -> jpegLen = readI32(bytes, valuePos, order)
                    0x014A, 0x8769 -> { // SubIFDs, ExifIFD
                        if (count == 1) {
                            queue.add(readI32(bytes, valuePos, order))
                        } else if (count in 2..16) {
                            val arrOff = readI32(bytes, valuePos, order)
                            for (k in 0 until count) {
                                val pos = arrOff + k * 4
                                if (pos + 4 <= bytes.size) queue.add(readI32(bytes, pos, order))
                            }
                        }
                    }
                }
            }
            if (jpegOff > 0 && jpegLen > 1024 && jpegOff.toLong() + jpegLen <= bytes.size) {
                candidates.add(jpegOff to jpegLen)
            }
            val nextPos = off + 2 + n * 12
            if (nextPos + 4 <= bytes.size) {
                val next = readI32(bytes, nextPos, order)
                if (next > 0) queue.add(next)
            }
        }

        val best = candidates.maxByOrNull { it.second } ?: return null
        return validJpeg(bytes, best.first, best.second)
    }

    private fun validJpeg(bytes: ByteArray, off: Int, len: Int): ByteArray? {
        if (off < 0 || len < 2 || off + len > bytes.size) return null
        if (bytes[off] != 0xFF.toByte() || bytes[off + 1] != 0xD8.toByte()) return null
        return bytes.copyOfRange(off, off + len)
    }

    private fun scanLargestJpeg(b: ByteArray): ByteArray? {
        var bestStart = -1
        var bestEnd = -1
        var i = 0
        while (i < b.size - 3) {
            if (b[i] == 0xFF.toByte() && b[i + 1] == 0xD8.toByte() && b[i + 2] == 0xFF.toByte()) {
                var j = i + 2
                var eoi = -1
                while (j < b.size - 1) {
                    if (b[j] == 0xFF.toByte() && b[j + 1] == 0xD9.toByte()) { eoi = j; break }
                    j++
                }
                if (eoi > 0) {
                    if (eoi - i > bestEnd - bestStart) {
                        bestStart = i
                        bestEnd = eoi + 2
                    }
                    i = eoi + 2
                    continue
                }
            }
            i++
        }
        if (bestStart < 0) return null
        return b.copyOfRange(bestStart, bestEnd)
    }
}
