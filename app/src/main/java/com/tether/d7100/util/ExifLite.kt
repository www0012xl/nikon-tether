package com.tether.d7100.util

import kotlin.math.roundToInt

/**
 * Tiny read-only EXIF reader for the tags the app shows (flash settings first, plus the basic
 * exposure values), and a minimal writer used only to stamp EXIF onto the synthetic demo JPEGs.
 *
 * It walks the TIFF structure inside the first APP1 "Exif" segment of a JPEG. Every read is bounds
 * checked, so a truncated or corrupt file simply yields null instead of throwing.
 */
object ExifLite {

    /** EXIF Flash tag bits 3-4 (flash mode). */
    enum class FlashMode(val label: String) {
        COMPULSORY("强制闪光"),
        SUPPRESSED("强制关闭"),
        AUTO("自动")
    }

    /** Decoded EXIF tag 0x9209 (Flash) bitfield. */
    data class Flash(
        val fired: Boolean = false,
        val noFlashFunction: Boolean = false,
        val redEye: Boolean = false,
        val mode: FlashMode? = null,
        /** true = 回光已检测, false = 回光未检测, null = 相机未启用回光检测 */
        val returnLight: Boolean? = null
    ) {
        val title: String
            get() = when {
                noFlashFunction -> "无闪光功能"
                fired -> "已闪光"
                else -> "未闪光"
            }

        /** e.g. "已闪光 · 强制闪光 · 防红眼 · 回光已检测" */
        val summary: String
            get() = buildList {
                add(title)
                mode?.let { add(it.label) }
                if (redEye) add("防红眼")
                when (returnLight) {
                    true -> add("回光已检测")
                    false -> add("回光未检测")
                    null -> {}
                }
            }.joinToString(" · ")
    }

    /** EXIF fields shown in the viewer detail sheet. Every field may be missing. */
    data class Photo(
        val flash: Flash? = null,
        val lensModel: String? = null,
        val focalLengthMm: Double? = null,
        val fNumber: Double? = null,
        val exposureTimeSec: Double? = null,
        val iso: Int? = null,
        val exposureBiasEv: Double? = null,
        /** EXIF DateTimeOriginal / DateTimeDigitized / DateTime, wall-clock string of the camera. */
        val dateTaken: String? = null
    )

    /**
     * EXIF 2.3 Flash bitfield:
     *  bit 0 fired; bits 1-2 return light (2 = not detected, 3 = detected); bits 3-4 mode
     *  (1 compulsory firing, 2 compulsory suppression, 3 auto); bit 5 no flash function; bit 6 red-eye.
     */
    fun decodeFlash(raw: Int): Flash = Flash(
        fired = (raw and 0x01) != 0,
        returnLight = when ((raw shr 1) and 0x03) {
            2 -> false
            3 -> true
            else -> null
        },
        mode = when ((raw shr 3) and 0x03) {
            1 -> FlashMode.COMPULSORY
            2 -> FlashMode.SUPPRESSED
            3 -> FlashMode.AUTO
            else -> null
        },
        noFlashFunction = (raw and 0x20) != 0,
        redEye = (raw and 0x40) != 0
    )

    /** Inverse of [decodeFlash] (used by the demo JPEG writer). */
    fun encodeFlash(f: Flash): Int {
        var v = 0
        if (f.fired) v = v or 0x01
        v = v or when (f.returnLight) {
            true -> 0x06
            false -> 0x04
            null -> 0
        }
        v = v or when (f.mode) {
            FlashMode.COMPULSORY -> 0x08
            FlashMode.SUPPRESSED -> 0x10
            FlashMode.AUTO -> 0x18
            null -> 0
        }
        if (f.noFlashFunction) v = v or 0x20
        if (f.redEye) v = v or 0x40
        return v
    }

    // ------------------------------------------------------------------ reading

    /** Parses [jpeg]; returns null when it has no EXIF or none of the tags this app shows. */
    fun parse(jpeg: ByteArray): Photo? {
        val base = findExifTiff(jpeg) ?: return null
        return runCatching { parseTiff(jpeg, base) }.getOrNull()
    }

    /** Absolute offset of the TIFF header inside the first APP1 "Exif" segment, or null. */
    private fun findExifTiff(b: ByteArray): Int? {
        if (b.size < 16) return null
        if ((b[0].toInt() and 0xFF) != 0xFF || (b[1].toInt() and 0xFF) != 0xD8) return null
        var pos = 2
        while (pos + 4 <= b.size) {
            if ((b[pos].toInt() and 0xFF) != 0xFF) return null
            val marker = b[pos + 1].toInt() and 0xFF
            // stand-alone markers without a length field
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
                pos += 2
                continue
            }
            // start of scan / end of image: no EXIF segment ahead
            if (marker == 0xDA || marker == 0xD9) return null
            val len = u16be(b, pos + 2) ?: return null
            if (len < 2) return null
            if (marker == 0xE1 && len >= 8 &&
                b[pos + 4] == 'E'.code.toByte() && b[pos + 5] == 'x'.code.toByte() &&
                b[pos + 6] == 'i'.code.toByte() && b[pos + 7] == 'f'.code.toByte() &&
                b[pos + 8] == 0.toByte() && b[pos + 9] == 0.toByte()
            ) return pos + 10
            pos += 2 + len
        }
        return null
    }

    private fun parseTiff(b: ByteArray, base: Int): Photo? {
        if (base + 8 > b.size) return null
        val little = when {
            b[base] == 0x49.toByte() && b[base + 1] == 0x49.toByte() -> true
            b[base] == 0x4D.toByte() && b[base + 1] == 0x4D.toByte() -> false
            else -> return null
        }
        fun u16(off: Int): Int? {
            if (off < 0) return null
            val p = base + off
            if (p + 2 > b.size) return null
            return if (little) {
                (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8)
            } else {
                ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)
            }
        }
        fun u32(off: Int): Long? {
            if (off < 0) return null
            val p = base + off
            if (p + 4 > b.size) return null
            var v = 0L
            if (little) {
                for (i in 0..3) v = v or ((b[p + i].toLong() and 0xFF) shl (8 * i))
            } else {
                for (i in 0..3) v = (v shl 8) or (b[p + i].toLong() and 0xFF)
            }
            return v
        }
        fun i32(off: Int): Int? = u32(off)?.toInt()

        class Entry(val type: Int, val count: Int, val slot: Int)

        fun readIfd(ifdOff: Int): Map<Int, Entry>? {
            if (ifdOff <= 0) return null
            val n = u16(ifdOff) ?: return null
            if (n <= 0 || n > 512) return null
            if (base + ifdOff + 2 + n * 12 > b.size) return null
            val map = HashMap<Int, Entry>(n * 2)
            for (i in 0 until n) {
                val e = ifdOff + 2 + i * 12
                val tag = u16(e) ?: return null
                val type = u16(e + 2) ?: return null
                val count = u32(e + 4)?.toInt() ?: return null
                map[tag] = Entry(type, count, e + 8)
            }
            return map
        }

        fun typeSize(t: Int): Int? = when (t) {
            1, 2, 6, 7 -> 1
            3, 8 -> 2
            4, 9, 11 -> 4
            5, 10, 12 -> 8
            else -> null
        }

        fun unsigned(e: Entry): Long? = when {
            e.type == 3 && e.count == 1 -> u16(e.slot)?.toLong()
            e.type == 4 && e.count == 1 -> u32(e.slot)
            else -> null
        }

        fun rational(e: Entry): Double? {
            if (e.type != 5 && e.type != 10) return null
            if (e.count < 1) return null
            val p = if (typeSize(e.type)!! * e.count <= 4) e.slot else u32(e.slot)?.toInt() ?: return null
            val num = if (e.type == 5) u32(p)?.toDouble() else i32(p)?.toDouble()
            val den = if (e.type == 5) u32(p + 4)?.toDouble() else i32(p + 4)?.toDouble()
            if (num == null || den == null || den == 0.0) return null
            return num / den
        }

        fun ascii(e: Entry): String? {
            if (e.type != 2 || e.count <= 0 || e.count > 512) return null
            val p = if (e.count <= 4) e.slot else u32(e.slot)?.toInt() ?: return null
            if (p < 0 || base + p + e.count > b.size) return null
            val raw = b.copyOfRange(base + p, base + p + e.count)
            return String(raw, Charsets.US_ASCII).trimEnd('\u0000', ' ').trim().ifBlank { null }
        }

        if (u16(2) != 42) return null
        val ifd0Off = u32(4)?.toInt() ?: return null
        val ifd0 = readIfd(ifd0Off) ?: return null
        // the Exif sub-IFD is optional: a camera file can still carry a usable DateTime in IFD0
        val exifOff = ifd0[0x8769]?.let { u32(it.slot)?.toInt() }
        val exif = exifOff?.let { readIfd(it) } ?: emptyMap()

        val photo = Photo(
            flash = exif[0x9209]?.let { e -> if (e.type == 3) u16(e.slot)?.let { decodeFlash(it) } else null },
            lensModel = exif[0xA434]?.let { ascii(it) },
            focalLengthMm = exif[0x920A]?.let { rational(it) },
            fNumber = exif[0x829D]?.let { rational(it) },
            exposureTimeSec = exif[0x829A]?.let { rational(it) },
            iso = exif[0x8827]?.let { unsigned(it)?.toInt() },
            exposureBiasEv = exif[0x9204]?.let { rational(it) },
            dateTaken = exif[0x9003]?.let { ascii(it) }
                ?: exif[0x9004]?.let { ascii(it) }
                ?: ifd0[0x0132]?.let { ascii(it) }
        )
        return if (photo == Photo()) null else photo
    }

    private fun u16be(b: ByteArray, p: Int): Int? {
        if (p < 0 || p + 2 > b.size) return null
        return ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)
    }

    // ------------------------------------------------------------------ writing (demo JPEGs only)

    /** Inserts an APP1 Exif segment right after the SOI marker of [jpeg]. */
    fun inject(jpeg: ByteArray, photo: Photo): ByteArray {
        val tiff = buildTiff(photo)
        val segLen = 2 + 6 + tiff.size // length field itself + "Exif\0\0" + TIFF payload
        val prefix = 2 + 2 + segLen
        val out = ByteArray(prefix + jpeg.size - 2)
        jpeg.copyInto(out, 0, 0, 2)
        out[2] = 0xFF.toByte()
        out[3] = 0xE1.toByte()
        out[4] = (segLen ushr 8).toByte()
        out[5] = (segLen and 0xFF).toByte()
        out[6] = 'E'.code.toByte()
        out[7] = 'x'.code.toByte()
        out[8] = 'i'.code.toByte()
        out[9] = 'f'.code.toByte()
        out[10] = 0
        out[11] = 0
        tiff.copyInto(out, 12)
        jpeg.copyInto(out, prefix, 2, jpeg.size)
        return out
    }

    private fun buildTiff(p: Photo): ByteArray {
        class Item(val tag: Int, val type: Int, val count: Int, val inline: ByteArray?, val payload: ByteArray?)

        val items = ArrayList<Item>()
        fun short(tag: Int, v: Int) {
            items.add(
                Item(
                    tag, 3, 1,
                    byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(), 0, 0),
                    null
                )
            )
        }

        fun ratio(tag: Int, num: Int, den: Int, signed: Boolean = false) {
            items.add(Item(tag, if (signed) 10 else 5, 1, null, le32(num) + le32(den)))
        }

        fun ascii(tag: Int, s: String) {
            val bytes = s.toByteArray(Charsets.US_ASCII) + 0
            items.add(Item(tag, 2, bytes.size, null, bytes))
        }

        p.exposureTimeSec?.let { t ->
            if (t > 0.0) {
                if (t < 1.0) ratio(0x829A, 1, (1.0 / t).roundToInt().coerceAtLeast(1))
                else ratio(0x829A, (t * 10).roundToInt(), 10)
            }
        }
        p.fNumber?.let { ratio(0x829D, (it * 10).roundToInt(), 10) }
        p.iso?.let { short(0x8827, it) }
        p.exposureBiasEv?.let { ratio(0x9204, (it * 1000).roundToInt(), 1000, signed = true) }
        p.flash?.let { short(0x9209, encodeFlash(it)) }
        p.dateTaken?.let { ascii(0x9003, it) }
        p.focalLengthMm?.let { ratio(0x920A, (it * 10).roundToInt(), 10) }
        p.lensModel?.let { ascii(0xA434, it) }
        items.sortBy { it.tag } // TIFF requires ascending tag order inside an IFD

        val ifd0Off = 8
        val ifd0Size = 2 + 12 + 4
        val exifOff = ifd0Off + ifd0Size
        val exifSize = 2 + items.size * 12 + 4
        var dataOff = exifOff + exifSize
        val offsets = IntArray(items.size)
        for (i in items.indices) {
            val pl = items[i].payload ?: continue
            if (pl.size > 4) {
                if (dataOff % 2 != 0) dataOff++
                offsets[i] = dataOff
                dataOff += pl.size
            }
        }
        val tiff = ByteArray(dataOff)
        // TIFF header: little-endian ("II"), magic 42, IFD0 offset
        tiff[0] = 0x49
        tiff[1] = 0x49
        writeU16(tiff, 2, 42)
        writeU32(tiff, 4, ifd0Off)
        // IFD0 holds a single ExifIFD pointer (tag 0x8769)
        writeU16(tiff, ifd0Off, 1)
        writeU16(tiff, ifd0Off + 2, 0x8769)
        writeU16(tiff, ifd0Off + 4, 4)
        writeU32(tiff, ifd0Off + 6, 1)
        writeU32(tiff, ifd0Off + 10, exifOff)
        writeU32(tiff, ifd0Off + 14, 0)
        // Exif IFD
        writeU16(tiff, exifOff, items.size)
        for (i in items.indices) {
            val e = exifOff + 2 + i * 12
            val item = items[i]
            writeU16(tiff, e, item.tag)
            writeU16(tiff, e + 2, item.type)
            writeU32(tiff, e + 4, item.count)
            val inline = item.inline
            val pl = item.payload
            when {
                inline != null -> inline.copyInto(tiff, e + 8)
                pl != null && pl.size <= 4 -> pl.copyInto(tiff, e + 8)
                pl != null -> {
                    writeU32(tiff, e + 8, offsets[i])
                    pl.copyInto(tiff, offsets[i])
                }
            }
        }
        writeU32(tiff, exifOff + 2 + items.size * 12, 0)
        return tiff
    }

    /**
     * Copies every APP1 "Exif" segment of [src] onto [dst] right after its SOI marker, so a
     * re-encoded JPEG (e.g. a filtered copy) keeps the original capture data.
     */
    fun copyExif(src: ByteArray, dst: ByteArray): ByteArray {
        if (dst.size < 4) return dst
        val segs = ArrayList<ByteArray>()
        if (src.size >= 4 && (src[0].toInt() and 0xFF) == 0xFF && (src[1].toInt() and 0xFF) == 0xD8) {
            var pos = 2
            while (pos + 4 <= src.size) {
                if ((src[pos].toInt() and 0xFF) != 0xFF) break
                val marker = src[pos + 1].toInt() and 0xFF
                if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
                    pos += 2
                    continue
                }
                if (marker == 0xDA || marker == 0xD9) break
                val len = u16be(src, pos + 2) ?: break
                if (len < 2) break
                val isExif = marker == 0xE1 && len >= 8 &&
                    src[pos + 4] == 'E'.code.toByte() && src[pos + 5] == 'x'.code.toByte() &&
                    src[pos + 6] == 'i'.code.toByte() && src[pos + 7] == 'f'.code.toByte() &&
                    src[pos + 8] == 0.toByte() && src[pos + 9] == 0.toByte()
                if (isExif) segs.add(src.copyOfRange(pos, pos + 2 + len))
                pos += 2 + len
            }
        }
        if (segs.isEmpty()) return dst
        val extra = segs.sumOf { it.size }
        val out = ByteArray(dst.size + extra)
        dst.copyInto(out, 0, 0, 2)
        var p = 2
        for (s in segs) {
            s.copyInto(out, p)
            p += s.size
        }
        dst.copyInto(out, p, 2, dst.size)
        return out
    }

    private fun writeU16(a: ByteArray, off: Int, v: Int) {
        a[off] = (v and 0xFF).toByte()
        a[off + 1] = ((v shr 8) and 0xFF).toByte()
    }

    private fun writeU32(a: ByteArray, off: Int, v: Int) {
        for (i in 0..3) a[off + i] = ((v shr (8 * i)) and 0xFF).toByte()
    }

    private fun le32(v: Int) = ByteArray(4) { i -> ((v shr (8 * i)) and 0xFF).toByte() }
}
