package com.tether.d7100.camera

import com.tether.d7100.ptp.Ptp
import com.tether.d7100.ptp.PtpObjectInfo
import com.tether.d7100.util.Fmt
import com.tether.d7100.util.PhotoDates

/** One "shot": a JPEG and/or RAW pair with the same base name, plus optional video. */
data class ShotGroup(
    val key: String,
    val baseName: String,
    val jpg: CameraObject? = null,
    val raw: CameraObject? = null,
    val video: CameraObject? = null,
    val other: CameraObject? = null
) {
    val primary: CameraObject get() = jpg ?: raw ?: video ?: other!!
    val hasJpg: Boolean get() = jpg != null
    val hasRaw: Boolean get() = raw != null
    val hasBoth: Boolean get() = hasJpg && hasRaw
    val files: List<CameraObject> get() = listOfNotNull(jpg, raw, video, other)
    val totalSize: Long get() = files.sumOf { it.size }
    val badge: String get() = if (hasBoth) "JPG+RAW" else primary.kind.badge
    val formatLabel: String
        get() = when {
            hasBoth -> "JPG + RAW"
            hasJpg -> "JPEG"
            hasRaw -> "Nikon NEF · RAW"
            video != null -> "视频"
            else -> "其它"
        }
}

/**
 * Collapses camera objects into shots: objects sharing a base name (DSC_0001.JPG + DSC_0001.NEF)
 * become one group. Order follows the newest object first.
 */
fun groupObjects(objects: List<CameraObject>): List<ShotGroup> {
    class Holder(val base: String) {
        var jpg: CameraObject? = null
        var raw: CameraObject? = null
        var video: CameraObject? = null
        var other: CameraObject? = null
    }

    val map = LinkedHashMap<String, Holder>()
    fun put(obj: CameraObject) {
        val base = obj.filename.substringBeforeLast('.').ifBlank { obj.filename }
        var key = base.lowercase()
        var h = map.getOrPut(key) { Holder(base) }
        val taken = when (obj.kind) {
            ObjectKind.JPEG -> h.jpg != null
            ObjectKind.RAW -> h.raw != null
            ObjectKind.VIDEO -> h.video != null
            ObjectKind.OTHER -> h.other != null
        }
        if (taken) {
            key = key + "#" + obj.handle
            h = map.getOrPut(key) { Holder(base) }
        }
        when (obj.kind) {
            ObjectKind.JPEG -> h.jpg = h.jpg ?: obj
            ObjectKind.RAW -> h.raw = h.raw ?: obj
            ObjectKind.VIDEO -> h.video = h.video ?: obj
            ObjectKind.OTHER -> h.other = h.other ?: obj
        }
    }
    // a file can only ever belong to one shot: guard against a handle appearing twice
    for (obj in objects.distinctBy { it.handle }) put(obj)
    // newest shot first: sort by the parsed capture time (any PTP date layout, with the
    // modification date as fallback), then by object handle for shots without a usable date
    fun timeKey(g: ShotGroup): Long =
        g.files.mapNotNull { PhotoDates.epoch(it.dateRaw) }.maxOrNull() ?: Long.MIN_VALUE

    return map.map { (key, h) -> ShotGroup(key, h.base, h.jpg, h.raw, h.video, h.other) }
        .sortedWith(
            compareByDescending<ShotGroup> { timeKey(it) }
                .thenByDescending { g -> g.files.maxOf { it.handle } }
                .thenBy { it.baseName }
        )
}

enum class SaveMode(val label: String) {
    JPG_ONLY("仅保存 JPG"),
    RAW_ONLY("仅保存 RAW"),
    BOTH("JPG + RAW 都保存");

    companion object {
        fun fromKey(key: String?): SaveMode = entries.firstOrNull { it.name == key } ?: JPG_ONLY
    }
}

/** Expands the selected shot groups into the exact files to transfer for [mode]. */
fun objectsForSave(groups: List<ShotGroup>, mode: SaveMode): List<CameraObject> {
    val out = ArrayList<CameraObject>()
    for (g in groups) {
        when (mode) {
            SaveMode.JPG_ONLY -> g.jpg?.let { out.add(it) }
            SaveMode.RAW_ONLY -> g.raw?.let { out.add(it) }
            SaveMode.BOTH -> {
                g.jpg?.let { out.add(it) }
                g.raw?.let { out.add(it) }
            }
        }
        g.video?.let { out.add(it) }
        g.other?.let { out.add(it) }
    }
    return out
}

enum class ObjectKind(val label: String, val badge: String) {
    JPEG("JPEG", "JPG"),
    RAW("RAW", "NEF"),
    VIDEO("视频", "MOV"),
    OTHER("其它", "FILE")
}

fun kindFromFilename(name: String): ObjectKind {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "jpg", "jpeg" -> ObjectKind.JPEG
        "nef", "nrw", "dng", "cr2", "arw" -> ObjectKind.RAW
        "mov", "mp4", "avi", "mkv", "mts" -> ObjectKind.VIDEO
        else -> ObjectKind.OTHER
    }
}

data class CameraObject(
    val handle: Int,
    val filename: String,
    val formatCode: Int,
    val size: Long,
    val width: Int,
    val height: Int,
    val captureDate: String,
    val kind: ObjectKind,
    /** PTP modification date (fallback when the body leaves the capture date blank). */
    val modDate: String = ""
) {
    /** Best usable date string for this object: capture date, else modification date. */
    val dateRaw: String get() = captureDate.takeIf { PhotoDates.day(it) != null } ?: modDate
}

/** PTP object format codes seen from Nikon bodies (ObjectKind is derived from these when the
 *  body leaves the filename blank, which the D7100 does in PTP mode). */
private fun kindFromFormat(format: Int): ObjectKind? = when (format) {
    Ptp.OFC_EXIF_JPEG, 0x3800 -> ObjectKind.JPEG
    // Nikon NEF: some firmware reports 0xB101+, others the generic "undefined" format 0x3000
    0xB101, 0xB102, 0xB103, 0xB104, 0xB105, 0xB106, 0x3000 -> ObjectKind.RAW
    0x300A, 0x300B, 0x300C, 0x300D -> ObjectKind.VIDEO // AVI / MP4 / QuickTime MOV
    else -> null
}

fun PtpObjectInfo.toCameraObject(): CameraObject? {
    // Skip associations / folders
    if (format == Ptp.OFC_ASSOCIATION) return null
    val fmtKind = kindFromFormat(format)
    val rawName = filename.trim()
    // D7100 (firmware V1.02) returns an EMPTY filename in GetObjectInfo. Build a stable name
    // from the capture time + format instead of the old "IMG_<handle>" placeholder: a JPG and
    // its RAW sibling from one shot share the second, so they now share a base name and collapse
    // into a single JPG+RAW gallery item instead of showing up as two identical "其它" photos.
    val name: String = if (rawName.isNotBlank()) rawName else {
        val stamp = captureDate.filter(Char::isDigit).take(14).takeIf { it.length >= 8 }
            ?: handle.toString()
        val ext = when (fmtKind) {
            ObjectKind.JPEG -> ".JPG"
            ObjectKind.RAW -> ".NEF"
            ObjectKind.VIDEO -> ".MOV"
            else -> ""
        }
        "IMG_$stamp$ext"
    }
    val kind = if (rawName.isNotBlank()) {
        val byName = kindFromFilename(rawName)
        if (byName == ObjectKind.OTHER && fmtKind != null) fmtKind else byName
    } else {
        fmtKind ?: ObjectKind.OTHER
    }
    return CameraObject(
        handle = handle,
        filename = name,
        formatCode = format,
        size = compressedSize,
        width = imageWidth,
        height = imageHeight,
        captureDate = captureDate,
        kind = kind,
        modDate = modificationDate
    )
}

data class LensState(
    val focalLengthMm: Double? = null,
    val fNumber: Double? = null,
    val exposureTimeSec: Double? = null,
    val iso: Int? = null,
    val exposureBiasEv: Double? = null,
    val exposureProgram: Int? = null,
    val battery: Int? = null,
    /** Raw PTP FlashMode (0x500C) value, null when the body does not report it. */
    val flashMode: Int? = null,
    /** Inferred mounted lens (from live focal/aperture) and a generation counter that bumps on every swap. */
    val lensSpec: LensSpec? = null,
    val lensGeneration: Int = 0,
    val supportedProps: Set<Int> = emptySet()
) {
    val hasLensData: Boolean
        get() = focalLengthMm != null || fNumber != null || exposureTimeSec != null || iso != null

    val hasFlashData: Boolean
        get() = flashMode != null

    val flashModeText: String?
        get() = Ptp.flashModeLabel(flashMode)

    val flashModeDesc: String?
        get() = Ptp.flashModeDesc(flashMode)

    /** True when a flash mode is reported and it is not "flash off" (0x0002). */
    val flashActive: Boolean
        get() = flashMode != null && flashMode != 0x0002

    val focalText: String?
        get() = focalLengthMm?.let { Fmt.trimNumber(it, 1) }

    val apertureText: String?
        get() = fNumber?.let { "f/${Fmt.trimNumber(it, 1)}" }

    val shutterText: String?
        get() = exposureTimeSec?.let { Fmt.shutter(it) }

    val isoText: String?
        get() = iso?.let { "ISO $it" }

    /** P/A/S/M derived from PTP ExposureProgramMode (values 1-4); unknown values are not shown. */
    val modeText: String?
        get() = when (exposureProgram) {
            1 -> "M"
            2 -> "P"
            3 -> "A"
            4 -> "S"
            else -> null
        }

    val biasText: String?
        get() = exposureBiasEv?.let {
            if (it > 0) String.format(java.util.Locale.US, "+%.1f EV", it)
            else String.format(java.util.Locale.US, "%.1f EV", it)
        }
}

/** Lifetime totals of files saved to the phone gallery (persisted across sessions). */
data class SavedTotals(val files: Int = 0, val bytes: Long = 0L)

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connecting(val message: String) : ConnectionState
    data class Connected(val model: String, val manufacturer: String, val serial: String) : ConnectionState
    data class Failed(val message: String) : ConnectionState

    val isConnected: Boolean get() = this is Connected
}

sealed interface CatalogState {
    data object Idle : CatalogState
    data class Loading(val done: Int, val total: Int) : CatalogState
    data class Loaded(val count: Int) : CatalogState
    data class Error(val message: String) : CatalogState
}

sealed interface CaptureState {
    data object Idle : CaptureState
    data object Busy : CaptureState
    data class Captured(val handle: Int, val filename: String) : CaptureState
    data class Error(val message: String) : CaptureState
}

enum class TransferState { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

data class TransferItem(
    val handle: Int,
    val filename: String,
    val kind: ObjectKind,
    val total: Long,
    val transferred: Long = 0L,
    val state: TransferState = TransferState.QUEUED,
    val speedBps: Long = 0L,
    val error: String? = null,
    val savedName: String? = null,
    val savedLocation: String? = null,
    val startedAt: Long = 0L
) {
    val progress: Float
        get() = if (total <= 0) 0f else (transferred.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)

    val isActive: Boolean get() = state == TransferState.QUEUED || state == TransferState.RUNNING
}

/** Numeric range the body reports for a setting (PTP FormFlag 1). */
data class SettingRange(val min: Double, val max: Double, val step: Double)

/** One body setting read from a standard PTP device property. */
data class CameraSetting(
    val code: Int,
    val label: String,
    val valueText: String,
    val rawValue: Any?,
    /** Choices when the body describes the property as an enumeration (or a standard series). */
    val options: List<SettingOption> = emptyList(),
    /** True when the body marks the property writable and it can be changed from the phone. */
    val editable: Boolean = false,
    /** Numeric limits for step-wise adjustment; null for enumerated properties. */
    val range: SettingRange? = null
)

data class SettingOption(val value: Any?, val label: String, val selected: Boolean)

/** yyyyMMdd of the newest file in the shot, or null when the camera gave no usable date. */
val ShotGroup.captureDay: String?
    get() = files.mapNotNull { f -> PhotoDates.day(f.dateRaw) }.maxOrNull()
