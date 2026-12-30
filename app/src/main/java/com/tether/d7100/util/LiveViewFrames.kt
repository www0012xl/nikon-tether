package com.tether.d7100.util

/**
 * Frame extraction for Nikon `GetLiveViewImg` (0x9203).
 *
 * Nikon bodies prefix a proprietary live-view status header (commonly 128 bytes on earlier
 * DSLRs, 384 bytes on newer bodies) to the JPEG, and the USB bulk transfer may append trailing
 * zero padding. We scan for the first plausible JPEG SOI (`FF D8 FF xx`, skipping false markers
 * inside the header), strip the trailing NULs, verify EOI and bound the result size.
 */
object LiveViewFrames {
    /** The status header is at most a few hundred bytes; allow a generous 4 KiB window. */
    const val MAX_HEADER = 4096

    /** Sanity cap for a single JPEG frame (8 MiB). */
    const val MAX_FRAME = 8 * 1024 * 1024

    fun extractJpeg(data: ByteArray): ByteArray? {
        if (data.size < 4 || data.size > MAX_FRAME + MAX_HEADER) return null
        val scanEnd = minOf(data.size - 3, MAX_HEADER + 3)
        var soi = -1
        var i = 0
        while (i < scanEnd) {
            if ((data[i].toInt() and 0xFF) == 0xFF &&
                (data[i + 1].toInt() and 0xFF) == 0xD8 &&
                (data[i + 2].toInt() and 0xFF) == 0xFF
            ) {
                val marker = data[i + 3].toInt() and 0xFF
                if (marker != 0x00 && marker != 0xFF) {
                    soi = i
                    break
                }
            }
            i++
        }
        if (soi < 0) return null

        var end = data.size
        while (end > soi && data[end - 1].toInt() == 0) end--
        if (end - soi < 4) return null

        val endsWithEoi = (data[end - 2].toInt() and 0xFF) == 0xFF && (data[end - 1].toInt() and 0xFF) == 0xD9
        if (!endsWithEoi) {
            // Some bodies leave junk after EOI: fall back to the last EOI in the payload.
            var e = -1
            for (j in end - 2 downTo soi + 1) {
                if ((data[j].toInt() and 0xFF) == 0xFF && (data[j + 1].toInt() and 0xFF) == 0xD9) {
                    e = j + 2
                    break
                }
            }
            if (e < 0) return null
            end = e
        }
        val len = end - soi
        if (len < 4 || len > MAX_FRAME) return null
        return data.copyOfRange(soi, end)
    }
}
