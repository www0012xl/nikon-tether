package com.tether.d7100.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Little-endian reader for PTP datasets. Never throws on truncated data; returns zero values instead. */
class PtpReader(private val data: ByteArray, private var pos: Int = 0) {
    private fun need(n: Int): Boolean = pos + n <= data.size
    fun u8(): Int { if (!need(1)) return 0; return data[pos++].toInt() and 0xFF }
    fun i8(): Int = u8().toByte().toInt()
    fun u16(): Int { if (!need(2)) return 0; val v = (data[pos].toInt() and 0xFF) or ((data[pos + 1].toInt() and 0xFF) shl 8); pos += 2; return v }
    fun i16(): Int = u16().toShort().toInt()
    fun u32(): Long {
        if (!need(4)) return 0
        val v = (data[pos].toLong() and 0xFF) or ((data[pos + 1].toLong() and 0xFF) shl 8) or
            ((data[pos + 2].toLong() and 0xFF) shl 16) or ((data[pos + 3].toLong() and 0xFF) shl 24)
        pos += 4
        return v and 0xFFFFFFFFL
    }
    fun i32(): Int = u32().toInt()
    fun u64(): Long {
        val lo = u32(); val hi = u32()
        return lo or (hi shl 32)
    }
    fun isEnd(): Boolean = pos >= data.size
    fun remaining(): Int = (data.size - pos).coerceAtLeast(0)
    fun skip(n: Int) { pos = (pos + n).coerceAtMost(data.size) }

    /** PTP string: 1-byte character count (including NUL), then UTF-16LE code units. */
    fun string(): String {
        val n = u8()
        if (n == 0) return ""
        if (!need(n * 2)) { pos = data.size; return "" }
        val sb = StringBuilder(n)
        for (i in 0 until n) {
            val c = (data[pos].toInt() and 0xFF) or ((data[pos + 1].toInt() and 0xFF) shl 8)
            pos += 2
            if (c != 0) sb.append(c.toChar())
        }
        return sb.toString()
    }
}

data class PtpDeviceInfo(
    val manufacturer: String,
    val model: String,
    val deviceVersion: String,
    val serialNumber: String,
    val operations: Set<Int>,
    val properties: Set<Int>
)

data class PtpStorageInfo(
    val id: Int,
    val maxCapacity: Long,
    val freeSpace: Long,
    val freeImages: Int,
    val description: String
)

data class PtpObjectInfo(
    val handle: Int,
    val storageId: Int,
    val format: Int,
    val protectionStatus: Int,
    val compressedSize: Long,
    val thumbFormat: Int,
    val thumbCompressedSize: Int,
    val thumbWidth: Int,
    val thumbHeight: Int,
    val imageWidth: Int,
    val imageHeight: Int,
    val parentObject: Int,
    val filename: String,
    val captureDate: String,
    val modificationDate: String
)

data class PtpPropDesc(
    val code: Int,
    val dataType: Int,
    val getSet: Int,
    val currentValue: Any?,
    val formFlag: Int,
    /** FormFlag 2: allowed enumeration values. */
    val enumValues: List<Any?>? = null,
    /** FormFlag 1: numeric range. */
    val minValue: Any? = null,
    val maxValue: Any? = null,
    val stepValue: Any? = null
) {
    /** PTP GetSet field: 0 = readable and writable, 1 = read only. */
    val writable: Boolean get() = getSet == 0
}

/**
 * Blocking PTP session. Not thread-safe by itself: every transaction is serialized on [lock],
 * because USB PTP allows only one outstanding transaction.
 */
class PtpSession(private val transport: PtpUsbTransport) {
    private val lock = Any()
    private var txId = 0

    @Volatile
    var sessionOpen: Boolean = false
        private set

    private fun nextTx(): Int {
        txId += 1
        if (txId >= 0x7FFFFFFF) txId = 1
        return txId
    }

    /** Sends a command and reads the data phase (if any) plus the response. Caller must hold [lock]. */
    private fun cmdPacket(
        opcode: Int,
        params: IntArray,
        timeout: Int = 5000,
        fixedTxId: Int? = null
    ): PtpPacket {
        val id = fixedTxId ?: nextTx()
        transport.writeFully(
            PtpContainer(Ptp.CONTAINER_COMMAND, opcode, id, params).encode(),
            timeout
        )
        var dataPayload: ByteArray? = null
        var guard = 0
        while (guard++ < 16) {
            val p = transport.readPacket(timeout)
            when (p.type) {
                Ptp.CONTAINER_DATA -> if (p.txId == id) dataPayload = p.payload ?: ByteArray(0)
                Ptp.CONTAINER_RESPONSE -> {
                    // ignore a stale response belonging to an earlier aborted transaction
                    if (p.txId != id) continue
                    return PtpPacket(Ptp.CONTAINER_RESPONSE, p.code, p.txId, p.params, dataPayload)
                }
                else -> { /* skip events that some cameras interleave on the bulk pipe */ }
            }
        }
        throw PtpIoException("未收到 PTP 响应（命令 0x%04X）".format(opcode))
    }

    private fun command(
        opcode: Int,
        params: IntArray = IntArray(0),
        timeout: Int = 5000,
        fixedTxId: Int? = null
    ): PtpPacket {
        var attempt = 0
        while (true) {
            val r = synchronized(lock) { cmdPacket(opcode, params, timeout, fixedTxId) }
            if (r.code == Ptp.RC_DEVICE_BUSY && attempt < 2 && opcode != Ptp.OP_INITIATE_CAPTURE) {
                attempt++
                Thread.sleep(150)
                continue
            }
            return r
        }
    }

    /**
     * Standard OpenSession. Per PTP-1.1 the TransactionID of OpenSession SHALL be 0; Nikon bodies
     * (incl. D7100) silently drop an OpenSession sent with any other id — the bulk write is ACKed
     * but no response container ever comes back. All later commands continue from id 1.
     */
    fun openSession(timeoutMs: Int = 8000) {
        txId = 0
        val r = command(Ptp.OP_OPEN_SESSION, intArrayOf(1), timeoutMs, fixedTxId = 0)
        if (r.code == Ptp.RC_SESSION_ALREADY_OPEN) {
            closeSessionQuiet()
            val r2 = command(Ptp.OP_OPEN_SESSION, intArrayOf(1), timeoutMs, fixedTxId = 0)
            if (r2.code != Ptp.RC_OK) {
                throw PtpException("打开 PTP 会话失败：${Ptp.responseName(r2.code)}", r2.code)
            }
        } else if (r.code != Ptp.RC_OK) {
            throw PtpException("打开 PTP 会话失败：${Ptp.responseName(r.code)}", r.code)
        }
        sessionOpen = true
    }

    private fun closeSessionQuiet() {
        try {
            synchronized(lock) { cmdPacket(Ptp.OP_CLOSE_SESSION, IntArray(0), 3000) }
        } catch (_: Throwable) {
        }
        sessionOpen = false
    }

    fun closeSession() = closeSessionQuiet()

    /**
     * Recovery after an aborted / failed transfer. A half-read GetObject leaves the body with a
     * pending data phase: it then answers every new command with NAK (write timeout, 0 bytes), so
     * merely draining the host buffer is not enough. CloseSession aborts the transaction on the
     * camera; after that endpoint halts are cleared, leftover bytes drained and a fresh session is
     * opened with TransactionID 0.
     */
    fun recover(): Boolean {
        synchronized(lock) {
            runCatching { cmdPacket(Ptp.OP_CLOSE_SESSION, IntArray(0), 1500) }
            sessionOpen = false
            runCatching { transport.resetEndpoints() }
            runCatching { transport.drainInput(40) }
            txId = 0
            for (attempt in 0 until 2) {
                try {
                    val r = cmdPacket(Ptp.OP_OPEN_SESSION, intArrayOf(1), 6000, fixedTxId = 0)
                    if (r.code == Ptp.RC_OK || r.code == Ptp.RC_SESSION_ALREADY_OPEN) {
                        sessionOpen = true
                        return true
                    }
                } catch (_: Throwable) {
                }
                runCatching { transport.resetEndpoints() }
                runCatching { transport.drainInput(40) }
                Thread.sleep(180)
            }
            return false
        }
    }

    // ---------------------------------------------------------------- device / storage

    fun getDeviceInfo(timeoutMs: Int = 6000): PtpDeviceInfo {
        val r = command(Ptp.OP_GET_DEVICE_INFO, timeout = timeoutMs)
        if (r.code != Ptp.RC_OK || r.payload == null) {
            throw PtpException("读取相机信息失败：${Ptp.responseName(r.code)}", r.code)
        }
        return parseDeviceInfo(r.payload)
    }

    private fun parseDeviceInfo(data: ByteArray): PtpDeviceInfo {
        val rd = PtpReader(data)
        rd.u16()                 // StandardVersion
        rd.u32()                 // VendorExtensionID
        rd.u16()                 // VendorExtensionVersion
        rd.string()              // VendorExtensionDesc
        rd.u16()                 // FunctionalMode
        val opCount = rd.u32().toInt().coerceIn(0, 4096)
        val ops = HashSet<Int>(opCount)
        repeat(opCount) { ops.add(rd.u16()) }
        val evCount = rd.u32().toInt().coerceIn(0, 2048)
        repeat(evCount) { rd.u16() }
        val propCount = rd.u32().toInt().coerceIn(0, 4096)
        val props = HashSet<Int>(propCount)
        repeat(propCount) { props.add(rd.u16()) }
        val cfCount = rd.u32().toInt().coerceIn(0, 2048)
        repeat(cfCount) { rd.u16() }
        val ifCount = rd.u32().toInt().coerceIn(0, 2048)
        repeat(ifCount) { rd.u16() }
        val manufacturer = rd.string()
        val model = rd.string()
        val version = rd.string()
        val serial = rd.string()
        return PtpDeviceInfo(manufacturer, model, version, serial, ops, props)
    }

    fun getStorageIds(): IntArray {
        val r = command(Ptp.OP_GET_STORAGE_IDS)
        val p = r.payload ?: return IntArray(0)
        val rd = PtpReader(p)
        val n = rd.u32().toInt().coerceIn(0, rd.remaining() / 4)
        return IntArray(n) { rd.u32().toInt() }
    }

    fun getStorageInfo(storageId: Int): PtpStorageInfo {
        val r = command(Ptp.OP_GET_STORAGE_INFO, intArrayOf(storageId))
        if (r.code != Ptp.RC_OK || r.payload == null) {
            throw PtpException("读取存储卡信息失败：${Ptp.responseName(r.code)}", r.code)
        }
        val rd = PtpReader(r.payload)
        rd.u16() // StorageType
        rd.u16() // FilesystemType
        rd.u16() // AccessCapability
        val maxCap = rd.u64()
        val free = rd.u64()
        val freeImages = rd.u32().toInt()
        val desc = rd.string()
        return PtpStorageInfo(storageId, maxCap, free, freeImages, desc)
    }

    // ---------------------------------------------------------------- objects

    fun getObjectHandles(storageId: Int, format: Int = 0, parent: Int = 0): IntArray {
        val r = command(Ptp.OP_GET_OBJECT_HANDLES, intArrayOf(storageId, format, parent), timeout = 15000)
        if (r.code != Ptp.RC_OK) {
            throw PtpException("读取文件列表失败：${Ptp.responseName(r.code)}", r.code)
        }
        val p = r.payload ?: return IntArray(0)
        val rd = PtpReader(p)
        val n = rd.u32().toInt().coerceIn(0, rd.remaining() / 4)
        return IntArray(n) { rd.u32().toInt() }
    }

    fun getObjectInfo(handle: Int): PtpObjectInfo {
        val r = command(Ptp.OP_GET_OBJECT_INFO, intArrayOf(handle))
        if (r.code != Ptp.RC_OK || r.payload == null) {
            throw PtpException("读取文件信息失败：${Ptp.responseName(r.code)}", r.code)
        }
        val rd = PtpReader(r.payload)
        val storageId = rd.u32().toInt()
        val format = rd.u16()
        val protection = rd.u16()
        val size = rd.u32()
        val thumbFormat = rd.u16()
        val thumbSize = rd.u32().toInt()
        val thumbW = rd.u32().toInt()
        val thumbH = rd.u32().toInt()
        val imgW = rd.u32().toInt()
        val imgH = rd.u32().toInt()
        val parent = rd.u32().toInt()
        rd.u16() // AssociationType
        rd.u32() // AssociationDesc
        rd.u32() // SequenceNumber
        val filename = rd.string()
        val captureDate = rd.string()
        val modDate = rd.string()
        return PtpObjectInfo(
            handle = handle,
            storageId = storageId,
            format = format,
            protectionStatus = protection,
            compressedSize = size,
            thumbFormat = thumbFormat,
            thumbCompressedSize = thumbSize,
            thumbWidth = thumbW,
            thumbHeight = thumbH,
            imageWidth = imgW,
            imageHeight = imgH,
            parentObject = parent,
            filename = filename,
            captureDate = captureDate,
            modificationDate = modDate
        )
    }

    fun getThumb(handle: Int): ByteArray? {
        val r = command(Ptp.OP_GET_THUMB, intArrayOf(handle), timeout = 20000)
        if (r.code != Ptp.RC_OK) return null
        val p = r.payload ?: return null
        return if (p.isEmpty()) null else p
    }

    /**
     * Streams the object payload directly into [sink] (called with 16 KiB chunks), reporting progress.
     * Runs the whole data phase while holding the session lock so other transactions cannot interleave.
     */
    fun getObject(handle: Int, onProgress: (Long, Long) -> Unit, sink: (ByteArray, Int) -> Unit) {
        synchronized(lock) {
            var busyRetries = 0
            while (true) {
                val id = nextTx()
                transport.writeFully(
                    PtpContainer(Ptp.CONTAINER_COMMAND, Ptp.OP_GET_OBJECT, id, intArrayOf(handle)).encode(),
                    5000
                )
                val hdr = transport.readHeader(10000)
                if (hdr.type == Ptp.CONTAINER_RESPONSE) {
                    if (hdr.code == Ptp.RC_DEVICE_BUSY && busyRetries < 3) {
                        busyRetries++
                        Thread.sleep(200)
                        continue
                    }
                    throw PtpException("读取文件失败：${Ptp.responseName(hdr.code)}", hdr.code)
                }
                if (hdr.type != Ptp.CONTAINER_DATA) {
                    throw PtpIoException("读取文件时收到意外容器 0x%04X".format(hdr.type))
                }
                if (hdr.length < 12) throw PtpIoException("非法的数据长度 ${hdr.length}")
                // length is an unsigned 32-bit value: a single MOV can exceed 2 GiB
                val total = (hdr.length.toLong() and 0xFFFFFFFFL) - 12L
                val buf = ByteArray(16 * 1024)
                var done = 0L
                onProgress(0L, total)
                while (done < total) {
                    val want = minOf(buf.size.toLong(), total - done).toInt()
                    transport.readFully(buf, 0, want, 15000)
                    sink(buf, want)
                    done += want
                    onProgress(done, total)
                }
                val resp = transport.readPacket(10000)
                if (resp.type == Ptp.CONTAINER_RESPONSE && resp.code != Ptp.RC_OK) {
                    throw PtpException("传输未正常结束：${Ptp.responseName(resp.code)}", resp.code)
                }
                return
            }
        }
    }

    // ---------------------------------------------------------------- device properties

    /**
     * @param singleShot diagnostic probes pass true with a short timeout so an unanswered vendor
     * code costs one bounded wait instead of the default busy-retry loop.
     */
    /** Raw GetDevicePropDesc payload (diagnostics: lets the log show the bytes the body sent). */
    fun getDevicePropDescPayload(code: Int, timeoutMs: Int = 5000): ByteArray? {
        val r = command(Ptp.OP_GET_DEVICE_PROP_DESC, intArrayOf(code), timeoutMs)
        if (r.code != Ptp.RC_OK) return null
        return r.payload
    }

    fun getDevicePropDesc(code: Int, timeoutMs: Int = 5000, singleShot: Boolean = false): PtpPropDesc? {
        val r = if (singleShot) {
            tryOperation(Ptp.OP_GET_DEVICE_PROP_DESC, intArrayOf(code), timeoutMs)
        } else {
            command(Ptp.OP_GET_DEVICE_PROP_DESC, intArrayOf(code), timeoutMs)
        }
        if (r.code != Ptp.RC_OK || r.payload == null) return null
        return parsePropDesc(r.payload)
    }

    companion object {
        /**
         * PTP GetDevicePropDesc dataset (PIMA 15740 §10.5.2):
         *   PropertyCode u16, DataType u16, GetSet u8,
         *   FactoryDefaultValue <dataType>, CurrentValue <dataType>,
         *   FormFlag u8, form (0 = none, 1 = range min/max/step, 2 = enumeration u16 count + values).
         *
         * BUGFIX: earlier releases read only ONE value and treated the first byte of CurrentValue as
         * FormFlag — every descriptor got a bogus current value and no options/range at all, so all
         * live view parameter boxes were dead (no options → not interactive) and MovieRecProhibit
         * Condition came back as nonsense (photo/movie lever never detected).
         */
        fun parsePropDesc(payload: ByteArray): PtpPropDesc? {
            val rd = PtpReader(payload)
            val propCode = rd.u16()
            val dataType = rd.u16()
            val getSet = rd.u8()
            readTypedValue(rd, dataType) // FactoryDefaultValue (unused)
            val value = readTypedValue(rd, dataType) // CurrentValue
            val formFlag = rd.u8()
            var enums: List<Any?>? = null
            var minV: Any? = null
            var maxV: Any? = null
            var stepV: Any? = null
            when (formFlag) {
                1 -> {
                    minV = readTypedValue(rd, dataType)
                    maxV = readTypedValue(rd, dataType)
                    stepV = readTypedValue(rd, dataType)
                }
                2 -> {
                    val n = rd.u16().coerceIn(0, 512)
                    val list = ArrayList<Any?>(n)
                    repeat(n) { list.add(readTypedValue(rd, dataType)) }
                    enums = list
                }
            }
            if (dataType == 0) return null
            return PtpPropDesc(propCode, dataType, getSet, value, formFlag, enums, minV, maxV, stepV)
        }

        internal fun readTypedValue(rd: PtpReader, dataType: Int): Any? = when (dataType) {
            Ptp.DT_INT8 -> rd.i8()
            Ptp.DT_UINT8 -> rd.u8()
            Ptp.DT_INT16 -> rd.i16()
            Ptp.DT_UINT16 -> rd.u16()
            Ptp.DT_INT32 -> rd.i32()
            Ptp.DT_UINT32 -> rd.u32()
            Ptp.DT_INT64 -> rd.u64()
            Ptp.DT_UINT64 -> rd.u64()
            Ptp.DT_STRING -> rd.string()
            else -> null
        }
    }

    /**
     * PTP DeleteObject (0x100B): removes one object from the card (there is no recycle bin, so
     * the caller must have confirmed). A non-OK response throws with a readable message.
     */
    fun deleteObject(handle: Int) {
        val r = command(Ptp.OP_DELETE_OBJECT, intArrayOf(handle), timeout = 8000)
        if (r.code != Ptp.RC_OK) {
            throw PtpException("删除失败：${Ptp.responseName(r.code)}", r.code)
        }
    }

    fun getDevicePropValue(code: Int, dataType: Int): Any? {
        val r = command(Ptp.OP_GET_DEVICE_PROP_VALUE, intArrayOf(code))
        if (r.code != Ptp.RC_OK || r.payload == null) return null
        return readTypedValue(PtpReader(r.payload), dataType)
    }


    /**
     * SetDevicePropValue (0x1016): command container (param = property code) followed by a data-out
     * container carrying the value, then the response. Only values the body described as writable
     * should be sent here.
     */
    fun setDevicePropValue(code: Int, dataType: Int, value: Any?): PtpPacket {
        val payload = encodeTypedValue(dataType, value)
            ?: throw PtpException("不支持写入该属性类型（0x%04X）".format(dataType))
        synchronized(lock) {
            val id = nextTx()
            transport.writeFully(
                PtpContainer(Ptp.CONTAINER_COMMAND, Ptp.OP_SET_DEVICE_PROP_VALUE, id, intArrayOf(code)).encode(),
                5000
            )
            transport.writeFully(
                PtpContainer(Ptp.CONTAINER_DATA, Ptp.OP_SET_DEVICE_PROP_VALUE, id, payload = payload).encode(),
                5000
            )
            var guard = 0
            while (guard++ < 16) {
                val p = transport.readPacket(5000)
                if (p.type == Ptp.CONTAINER_RESPONSE && p.txId == id) return p
            }
            throw PtpIoException("未收到 PTP 响应（SetDevicePropValue 0x%04X）".format(code))
        }
    }

    private fun encodeTypedValue(dataType: Int, value: Any?): ByteArray? {
        val l: Long? = when (value) {
            is Number -> value.toLong()
            is Boolean -> if (value) 1L else 0L
            else -> null
        }
        return when (dataType) {
            Ptp.DT_INT8, Ptp.DT_UINT8 -> l?.let { byteArrayOf(it.toByte()) }
            Ptp.DT_INT16, Ptp.DT_UINT16 -> l?.let { leBytes(it, 2) }
            Ptp.DT_INT32, Ptp.DT_UINT32 -> l?.let { leBytes(it, 4) }
            Ptp.DT_INT64, Ptp.DT_UINT64 -> l?.let { leBytes(it, 8) }
            Ptp.DT_STRING -> value?.toString()?.let { s ->
                val out = ByteArray(1 + (s.length + 1) * 2)
                out[0] = (s.length + 1).toByte()
                var p = 1
                for (c in s) {
                    out[p++] = (c.code and 0xFF).toByte()
                    out[p++] = ((c.code shr 8) and 0xFF).toByte()
                }
                out
            }
            else -> null
        }
    }

    private fun leBytes(v: Long, n: Int) = ByteArray(n) { i -> ((v shr (8 * i)) and 0xFF).toByte() }

    // ---------------------------------------------------------------- capture

    /** Standard PTP InitiateCapture(storageId=0, objectFormat=0). */
    fun initiateCapture(): PtpPacket {
        return command(Ptp.OP_INITIATE_CAPTURE, intArrayOf(0, 0), timeout = 20000)
    }

    /** Sends an arbitrary operation (used for the Nikon vendor shutter fallbacks). */
    fun runOperation(opcode: Int, params: IntArray, timeout: Int = 20000): PtpPacket {
        return command(opcode, params, timeout)
    }

    /**
     * One transaction attempt without the DeviceBusy retry loop — used by live view, where the
     * caller polls at its own pace (a busy response means "frame not ready yet").
     */
    fun tryOperation(opcode: Int, params: IntArray = IntArray(0), timeout: Int = 4000): PtpPacket {
        return synchronized(lock) { cmdPacket(opcode, params, timeout) }
    }

    /** null = not asked yet; false once the body answered Operation/Parameter Not Supported. */
    @Volatile
    var largeThumbSupported: Boolean? = null
        private set

    /**
     * Nikon "large thumbnail" (0x90C4, a JPEG around 1600px). Returns null when the body does not
     * implement it (noted in [largeThumbSupported] so callers stop asking) or on other errors.
     */
    fun getNikonLargeThumb(handle: Int): ByteArray? {
        val r = command(Ptp.OP_NIKON_GET_LARGE_THUMB, intArrayOf(handle), timeout = 20000)
        if (r.code == Ptp.RC_OPERATION_NOT_SUPPORTED || r.code == Ptp.RC_PARAMETER_NOT_SUPPORTED) {
            largeThumbSupported = false
            return null
        }
        if (r.code != Ptp.RC_OK) return null
        val p = r.payload ?: return null
        if (p.size <= 512) return null
        largeThumbSupported = true
        return p
    }

    /**
     * Nikon vendor event queue (0x90C7): u16 event count, then per event u16 code + u32 param1.
     * Sent without busy-retry so polling stays responsive while the camera writes a file.
     */
    fun getNikonEvents(): List<Pair<Int, Int>>? {
        val r = synchronized(lock) { cmdPacket(Ptp.OP_NIKON_GET_EVENT, IntArray(0), 4000) }
        if (r.code != Ptp.RC_OK) return null
        val p = r.payload ?: return emptyList()
        val rd = PtpReader(p)
        val n = rd.u16().coerceIn(0, 64)
        val out = ArrayList<Pair<Int, Int>>(n)
        for (i in 0 until n) {
            val code = rd.u16()
            val param = rd.u32().toInt()
            if (code != 0) out.add(code to param)
        }
        return out
    }
}
