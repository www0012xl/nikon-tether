package com.tether.d7100.ptp

/**
 * PTP (Picture Transfer Protocol) constants used against a Nikon D7100 over USB.
 * Values follow the PTP-1.1 / MTP specification.
 */
object Ptp {
    // Container types
    const val CONTAINER_COMMAND = 1
    const val CONTAINER_DATA = 2
    const val CONTAINER_RESPONSE = 3
    const val CONTAINER_EVENT = 4

    // Operation codes
    const val OP_GET_DEVICE_INFO = 0x1001
    const val OP_OPEN_SESSION = 0x1002
    const val OP_CLOSE_SESSION = 0x1003
    const val OP_GET_STORAGE_IDS = 0x1004
    const val OP_GET_STORAGE_INFO = 0x1005
    const val OP_GET_OBJECT_HANDLES = 0x1007
    const val OP_GET_OBJECT_INFO = 0x1008
    const val OP_GET_OBJECT = 0x1009
    const val OP_GET_THUMB = 0x100A
    const val OP_DELETE_OBJECT = 0x100B
    const val OP_DEVICE_READY = 0x100C
    const val OP_INITIATE_CAPTURE = 0x100E
    const val OP_GET_DEVICE_PROP_DESC = 0x1014
    const val OP_GET_DEVICE_PROP_VALUE = 0x1015
    const val OP_SET_DEVICE_PROP_VALUE = 0x1016

    // Nikon vendor operations (codes from libgphoto2 ptp.h; behaviour verified on Nikon bodies)
    const val OP_NIKON_CAPTURE_IN_SDRAM = 0x90C0
    const val OP_NIKON_AF_DRIVE = 0x90C1
    const val OP_NIKON_CHANGE_CAMERA_MODE = 0x90C2
    const val OP_NIKON_GET_LARGE_THUMB = 0x90C4
    const val OP_NIKON_GET_EVENT = 0x90C7
    const val OP_NIKON_DEVICE_READY = 0x90C8
    const val OP_NIKON_START_LIVE_VIEW = 0x9201
    const val OP_NIKON_END_LIVE_VIEW = 0x9202
    const val OP_NIKON_GET_LIVE_VIEW_IMG = 0x9203
    const val OP_NIKON_CAPTURE_REC_IN_MEDIA = 0x9207
    const val OP_NIKON_START_MOVIE_REC = 0x920A
    const val OP_NIKON_END_MOVIE_REC = 0x920B
    const val OP_NIKON_CHANGE_APP_MODE = 0x9435

    // Nikon event queue codes
    const val EVENT_OBJECT_ADDED = 0x4002
    const val EVENT_OBJECT_ADDED_ALT = 0x400D
    const val EVENT_OBJECT_ADDED_SDRAM = 0xC101

    // Capture parameter for Nikon capture ops: skip autofocus / focus first
    const val NIKON_AF_NONE = 0xFFFFFFFF.toInt()
    const val NIKON_AF_FIRST = 0xFFFFFFFE.toInt()
    const val NIKON_MEDIA_CARD = 0
    const val NIKON_MEDIA_SDRAM = 1

    // Response codes
    const val RC_OK = 0x2001
    const val RC_GENERAL_ERROR = 0x2002
    const val RC_SESSION_NOT_OPEN = 0x2003
    const val RC_INVALID_TRANSACTION_ID = 0x2004
    const val RC_OPERATION_NOT_SUPPORTED = 0x2005
    const val RC_PARAMETER_NOT_SUPPORTED = 0x2006
    const val RC_INCOMPLETE_TRANSFER = 0x2007
    const val RC_INVALID_STORAGE_ID = 0x2008
    const val RC_INVALID_OBJECT_HANDLE = 0x2009
    const val RC_STORE_NOT_AVAILABLE = 0x2013
    const val RC_ACCESS_DENIED = 0x200F
    const val RC_DEVICE_BUSY = 0x2019
    const val RC_SESSION_ALREADY_OPEN = 0x201E
    const val RC_CAPTURE_ALREADY_TERMINATED = 0x201C
    const val RC_NO_THUMBNAIL = 0x2012

    // Nikon vendor response codes
    const val RC_NIKON_HARDWARE_ERROR = 0xA001
    const val RC_NIKON_OUT_OF_FOCUS = 0xA002
    const val RC_NIKON_CHANGE_CAMERA_MODE_FAILED = 0xA003
    const val RC_NIKON_INVALID_STATUS = 0xA004
    const val RC_NIKON_NOT_LIVE_VIEW = 0xA00B

    // Device property codes (PTP standard)
    const val PROP_BATTERY_LEVEL = 0x5001
    const val PROP_FNUMBER = 0x5007
    const val PROP_FOCAL_LENGTH = 0x5008
    const val PROP_FOCUS_MODE = 0x500A
    const val PROP_METERING_MODE = 0x500B
    const val PROP_FLASH_MODE = 0x500C
    const val PROP_EXPOSURE_TIME = 0x500D
    const val PROP_EXPOSURE_INDEX = 0x500F
    const val PROP_EXPOSURE_BIAS = 0x5010
    const val PROP_EXPOSURE_PROGRAM = 0x500E
    const val PROP_WHITE_BALANCE = 0x5005
    const val PROP_IMAGE_SIZE = 0x5003

    /** Nikon LiveViewProhibitCondition (u32 bitfield): 0 = live view allowed. */
    const val PROP_NIKON_LIVE_VIEW_PROHIBIT = 0xD1A4

    /** Nikon MovieRecProhibitionCondition (bitfield): 0 = movie recording allowed. */
    const val PROP_NIKON_MOVIE_PROHIBIT = 0xD0A4

    /** Nikon ApplicationMode (uint8): must be 1 before StartMovieRecInCard on many bodies. */
    const val PROP_NIKON_APPLICATION_MODE = 0xD1F0

    // PTP data types
    const val DT_INT8 = 0x0001
    const val DT_UINT8 = 0x0002
    const val DT_INT16 = 0x0003
    const val DT_UINT16 = 0x0004
    const val DT_INT32 = 0x0005
    const val DT_UINT32 = 0x0006
    const val DT_INT64 = 0x0007
    const val DT_UINT64 = 0x0008
    const val DT_STRING = 0xFFFF

    // Object format codes
    const val OFC_ASSOCIATION = 0x3001
    const val OFC_EXIF_JPEG = 0x3801

    const val NIKON_VENDOR_ID = 0x04B0

    /**
     * PTP-1.1 FlashMode (0x500C) value -> Chinese label; unknown values return null.
     * 0x0001 automatic, 0x0002 flash off, 0x8001 fill flash, 0x8002 red-eye auto,
     * 0x8003 red-eye fill, 0x8004 external sync.
     */
    fun flashModeLabel(value: Int?): String? = when (value) {
        null -> null
        // standard PTP FlashMode (0x500C): auto / off / fill / red-eye auto / red-eye fill / ext sync
        0x0000 -> "自动闪光"
        0x0001 -> "自动闪光"
        0x0002 -> "闪光关闭"
        0x0003 -> "强制闪光"
        0x0004 -> "防红眼自动"
        0x0005 -> "防红眼补光"
        0x0006 -> "外接同步"
        // Nikon vendor bit pattern seen on DSLRs
        0x8001 -> "强制闪光"
        0x8002 -> "防红眼自动"
        0x8003 -> "防红眼补光"
        0x8004 -> "外接同步"
        0x8005 -> "慢速同步"
        0x8006 -> "后帘同步"
        0x8007 -> "关闭"
        0x8008 -> "自动闪光"
        0x8009 -> "自动慢速同步"
        // never leave the card blank: show the raw code the body reported
        else -> "闪光模式 0x%04X".format(value)
    }

    /** One-line explanation shown under the flash mode on the camera home card. */
    fun flashModeDesc(value: Int?): String? = when (value) {
        0x0000, 0x0001, 0x8008 -> "光线不足时机身闪光灯自动闪光"
        0x0002, 0x8007 -> "闪光灯已关闭"
        0x0003, 0x8001 -> "每次拍摄机身闪光灯都会闪光"
        0x0004, 0x8002 -> "弱光自动闪光，并预闪减轻红眼"
        0x0005, 0x8003 -> "预闪减轻红眼后补光"
        0x0006, 0x8004 -> "由外接同步端子触发闪光"
        0x8005 -> "慢速快门时自动补光"
        0x8006 -> "在快门即将关闭时闪光"
        0x8009 -> "自动闪光并配慢速快门"
        else -> null
    }

    fun responseName(code: Int): String = when (code) {
        RC_OK -> "OK"
        RC_GENERAL_ERROR -> "常规错误"
        RC_SESSION_NOT_OPEN -> "会话未打开"
        RC_INVALID_TRANSACTION_ID -> "事务 ID 无效"
        RC_OPERATION_NOT_SUPPORTED -> "相机不支持该操作"
        RC_PARAMETER_NOT_SUPPORTED -> "参数不支持"
        RC_INCOMPLETE_TRANSFER -> "传输不完整"
        RC_INVALID_STORAGE_ID -> "存储介质无效"
        RC_INVALID_OBJECT_HANDLE -> "文件句柄无效"
        RC_STORE_NOT_AVAILABLE -> "存储介质不可用"
        RC_ACCESS_DENIED -> "访问被拒绝（相机可能处于回放/菜单模式）"
        RC_DEVICE_BUSY -> "相机忙"
        RC_SESSION_ALREADY_OPEN -> "会话已打开"
        RC_NO_THUMBNAIL -> "没有缩略图"
        RC_NIKON_HARDWARE_ERROR -> "相机硬件错误"
        RC_NIKON_OUT_OF_FOCUS -> "未合焦"
        RC_NIKON_CHANGE_CAMERA_MODE_FAILED -> "切换相机控制模式失败"
        RC_NIKON_INVALID_STATUS -> "当前相机状态不允许该操作"
        RC_NIKON_NOT_LIVE_VIEW -> "实时取景未开启"
        else -> "0x%04X".format(code)
    }
}

class PtpException(message: String, val responseCode: Int = 0) : Exception(message)

class PtpIoException(message: String, cause: Throwable? = null) : Exception(message, cause)
