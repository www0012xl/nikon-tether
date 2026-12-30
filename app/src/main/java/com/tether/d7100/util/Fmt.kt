package com.tether.d7100.util

import java.util.Locale

object Fmt {
    fun bytes(v: Long): String {
        if (v < 0) return "--"
        if (v < 1024) return "$v B"
        val kb = v / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    fun speed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0) return "--"
        return bytes(bytesPerSec) + "/s"
    }

    /** Converts PTP date "YYYYMMDDThhmmss" (optionally with .s fraction / timezone) to a friendly string. */
    fun ptpDate(raw: String): String {
        if (raw.length < 15) return raw
        return try {
            val y = raw.substring(0, 4)
            val mo = raw.substring(4, 6)
            val d = raw.substring(6, 8)
            val h = raw.substring(9, 11)
            val mi = raw.substring(11, 13)
            val s = raw.substring(13, 15)
            "$y-$mo-$d $h:$mi:$s"
        } catch (_: Exception) {
            raw
        }
    }

    fun trimNumber(v: Double, decimals: Int = 1): String {
        return if (Math.abs(v - Math.round(v)) < 0.0001) Math.round(v).toString()
        else String.format(Locale.US, "%.${decimals}f", v)
    }

    /** Shutter speed in seconds -> "1/250 s", "2 s"; "--" when unknown. */
    fun shutter(sec: Double): String = when {
        sec <= 0.0 -> "--"
        sec >= 1.0 -> "${trimNumber(sec, 1)} s"
        else -> "1/${Math.round(1.0 / sec)} s"
    }
}
