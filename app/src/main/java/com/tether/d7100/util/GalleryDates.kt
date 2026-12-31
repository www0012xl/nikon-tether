package com.tether.d7100.util

import com.tether.d7100.camera.ShotGroup
import com.tether.d7100.camera.captureDay

/** One date heading plus the shots that fall under it (already newest-first). */
data class GallerySection(val title: String, val groups: List<ShotGroup>)

const val UNKNOWN_DATE_TITLE = "日期未知"

/** "20261230" -> "2026年12月30日" */
fun formatDayTitle(yyyymmdd: String?): String {
    val d = yyyymmdd?.takeIf { it.length == 8 } ?: return UNKNOWN_DATE_TITLE
    val y = d.substring(0, 4).toIntOrNull() ?: return UNKNOWN_DATE_TITLE
    val m = d.substring(4, 6).toIntOrNull() ?: return UNKNOWN_DATE_TITLE
    val day = d.substring(6, 8).toIntOrNull() ?: return UNKNOWN_DATE_TITLE
    return "${y}年${m}月${day}日"
}

/** "202612" -> "2026年12月" */
fun formatMonthTitle(yyyymm: String?): String {
    val d = yyyymm?.takeIf { it.length == 6 } ?: return UNKNOWN_DATE_TITLE
    val y = d.substring(0, 4).toIntOrNull() ?: return UNKNOWN_DATE_TITLE
    val m = d.substring(4, 6).toIntOrNull() ?: return UNKNOWN_DATE_TITLE
    return "${y}年${m}月"
}

/**
 * Splits the already time-sorted shots into day or month sections. The order of [groups] is
 * preserved, so headings come out newest-first; shots without a usable date collect at the end.
 */
fun gallerySections(groups: List<ShotGroup>, byMonth: Boolean): List<GallerySection> {
    val out = ArrayList<GallerySection>()
    val unknown = ArrayList<ShotGroup>()
    var curKey: String? = null
    var curTitle = ""
    var curList = ArrayList<ShotGroup>()
    for (g in groups) {
        val day = g.captureDay
        if (day == null) {
            unknown.add(g)
            continue
        }
        val key: String
        val title: String
        if (byMonth) {
            val ym = day.take(6)
            key = ym
            title = formatMonthTitle(ym)
        } else {
            key = day
            title = formatDayTitle(day)
        }
        if (key != curKey) {
            if (curKey != null) out.add(GallerySection(curTitle, curList))
            curKey = key
            curTitle = title
            curList = ArrayList()
        }
        curList.add(g)
    }
    if (curKey != null) out.add(GallerySection(curTitle, curList))
    if (unknown.isNotEmpty()) out.add(GallerySection(UNKNOWN_DATE_TITLE, unknown))
    return out
}
