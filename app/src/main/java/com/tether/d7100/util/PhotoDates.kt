package com.tether.d7100.util

import java.util.Calendar
import java.util.TimeZone

/**
 * Lenient parser for the date strings cameras return in PTP ObjectInfo (capture / modification
 * date). Bodies are inconsistent: most send ISO-8601 basic `20261231T225000` (sometimes with a
 * fractional part `.0`), some send `2026:12:31 22:50:00` or `2026-12-31T22:50:00`. Everything is
 * reduced to the digit stream first, so separators never matter.
 */
object PhotoDates {

    /** Digit stream of a raw PTP date, or "" when there is none. */
    private fun digits(raw: String?): String = raw?.filter(Char::isDigit) ?: ""

    /** `yyyyMMdd` (8 digits) when the string carries a plausible calendar date, else null. */
    fun day(raw: String?): String? {
        val d = digits(raw)
        if (d.length < 8) return null
        val y = d.substring(0, 4).toIntOrNull() ?: return null
        val mo = d.substring(4, 6).toIntOrNull() ?: return null
        val da = d.substring(6, 8).toIntOrNull() ?: return null
        if (y !in 1980..2100 || mo !in 1..12 || da !in 1..31) return null
        return d.substring(0, 8)
    }

    /** `yyyyMM` when the string carries a plausible date, else null. */
    fun month(raw: String?): String? = day(raw)?.substring(0, 6)

    /**
     * Sortable timestamp (seconds since epoch, UTC math so only the relative order matters).
     * Uses the digits as written by the body — the camera's own clock is the reference, so no
     * phone-timezone shifting is applied. Returns null when the string is unusable.
     */
    fun epoch(raw: String?): Long? {
        val d = digits(raw)
        if (d.length < 8) return null
        val y = d.substring(0, 4).toIntOrNull() ?: return null
        val mo = d.substring(4, 6).toIntOrNull() ?: return null
        val da = d.substring(6, 8).toIntOrNull() ?: return null
        if (y !in 1980..2100 || mo !in 1..12 || da !in 1..31) return null
        val h = if (d.length >= 10) d.substring(8, 10).toIntOrNull()?.coerceIn(0, 23) ?: 0 else 0
        val mi = if (d.length >= 12) d.substring(10, 12).toIntOrNull()?.coerceIn(0, 59) ?: 0 else 0
        val s = if (d.length >= 14) d.substring(12, 14).toIntOrNull()?.coerceIn(0, 59) ?: 0 else 0
        val ms = if (d.length >= 17) d.substring(14, 17).toIntOrNull() ?: 0 else 0
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.clear()
        cal.set(y, mo - 1, da, h, mi, s)
        return cal.timeInMillis / 1000L * 1000L + ms
    }

    /** `2026-12-31 22:50:00` for display, falling back to the raw string. */
    fun pretty(raw: String?): String {
        val d = digits(raw)
        if (d.length < 14) return raw.orEmpty()
        return try {
            "${d.substring(0, 4)}-${d.substring(4, 6)}-${d.substring(6, 8)} " +
                "${d.substring(8, 10)}:${d.substring(10, 12)}:${d.substring(12, 14)}"
        } catch (_: Exception) {
            raw.orEmpty()
        }
    }
}
