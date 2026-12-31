package com.tether.d7100.ptp

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Raw bulk/interrupt transfer layer for PTP over USB.
 * Android's [android.hardware.usb.UsbDeviceConnection.bulkTransfer] is capped at 16 KiB per call on
 * many devices, so every transfer is chunked.
 */
class PtpUsbTransport(
    private val usbManager: UsbManager,
    val device: UsbDevice
) {
    private var connection: android.hardware.usb.UsbDeviceConnection? = null
    private var usbInterface: UsbInterface? = null
    private var epIn: UsbEndpoint? = null
    private var epOut: UsbEndpoint? = null
    private var epIntr: UsbEndpoint? = null

    // Bulk IN reads always post a large URB and keep the leftovers here. Requesting only the
    // bytes we need (e.g. 12) is dangerous: if the camera's packet is larger than the request
    // the URB completes with -EOVERFLOW, bulkTransfer returns -1 immediately and the data is
    // lost (this is exactly the "write ACKed, read failed in 11 ms" seen on a real D7100).
    private val rxBuf = ByteArray(RX_BUF)
    private var rxPos = 0
    private var rxLen = 0

    val isOpen: Boolean get() = connection != null

    /** One-line summary of the chosen interface / endpoints, for the diagnostic log. */
    val summary: String
        get() {
            val itf = usbInterface ?: return "未打开"
            val a = epIn
            val b = epOut
            val c = epIntr
            return buildString {
                append("接口 #").append(itf.id)
                append(" class=").append(itf.interfaceClass)
                append('/').append(itf.interfaceSubclass)
                append('/').append(itf.interfaceProtocol)
                append(" IN=0x%02X(%d)".format(a?.address ?: 0, a?.maxPacketSize ?: 0))
                append(" OUT=0x%02X(%d)".format(b?.address ?: 0, b?.maxPacketSize ?: 0))
                if (c != null) append(" INTR=0x%02X(%d)".format(c.address, c.maxPacketSize))
            }
        }

    fun open(recover: Boolean = false) {
        val conn = usbManager.openDevice(device)
            ?: throw PtpIoException("无法打开 USB 设备（未授权或被其他应用占用）")

        var chosen: UsbInterface? = null
        var inEp: UsbEndpoint? = null
        var outEp: UsbEndpoint? = null
        var intrEp: UsbEndpoint? = null

        // Prefer the standard Still Image (PTP) interface; fall back to any interface with a bulk
        // IN + bulk OUT pair.
        for (pass in 0..1) {
            for (i in 0 until device.interfaceCount) {
                val itf = device.getInterface(i)
                if (pass == 0 && itf.interfaceClass != UsbConstants.USB_CLASS_STILL_IMAGE) continue
                val a = findEndpoint(itf, UsbConstants.USB_ENDPOINT_XFER_BULK, UsbConstants.USB_DIR_IN) ?: continue
                val b = findEndpoint(itf, UsbConstants.USB_ENDPOINT_XFER_BULK, UsbConstants.USB_DIR_OUT) ?: continue
                chosen = itf; inEp = a; outEp = b
                intrEp = findEndpoint(itf, UsbConstants.USB_ENDPOINT_XFER_INT, UsbConstants.USB_DIR_IN)
                break
            }
            if (chosen != null) break
        }
        if (chosen == null || inEp == null || outEp == null) {
            conn.close()
            throw PtpIoException("设备没有可用的 PTP 批量端点（接口数 ${device.interfaceCount}）")
        }
        if (!conn.claimInterface(chosen, true)) {
            conn.close()
            throw PtpIoException("无法占用 PTP 接口（可能被其他应用占用）")
        }
        connection = conn
        usbInterface = chosen
        epIn = inEp
        epOut = outEp
        epIntr = intrEp
        rxPos = 0
        rxLen = 0

        // NOTE: never call connection.setInterface() here. On real bodies (verified on Nikon) a
        // SET_INTERFACE makes the PTP endpoints stop working: the first bulk OUTs are ACKed and
        // then every write is NAKed (-1) and reads time out forever — it looks like a dead camera
        // or cable and only a replug recovers it. The correct sequence is exactly
        //   openDevice -> claimInterface -> write command -> read reply
        // with nothing in between.
        //
        // [recover] is used by retry attempts after an aborted transaction: the camera may still
        // hold an unread response in its IN pipe (it then NAKs every new OUT), so halt is cleared
        // and stale IN data is swallowed before the first command.
        if (recover) {
            clearHalt(inEp)
            clearHalt(outEp)
            drainInput(timeoutMs = 120)
            drainInterrupt()
        }
    }

    private fun findEndpoint(itf: UsbInterface, type: Int, direction: Int): UsbEndpoint? {
        for (i in 0 until itf.endpointCount) {
            val ep = itf.getEndpoint(i)
            if (ep.type == type && ep.direction == direction) return ep
        }
        return null
    }

    private fun requireConn(): android.hardware.usb.UsbDeviceConnection =
        connection ?: throw PtpIoException("USB 连接未打开")

    fun writeFully(data: ByteArray, timeout: Int = 5000) {
        val conn = requireConn()
        val ep = epOut ?: throw PtpIoException("OUT 端点缺失")
        var off = 0
        while (off < data.size) {
            val chunk = minOf(CHUNK, data.size - off)
            val n = conn.bulkTransfer(ep, data, off, chunk, timeout)
            if (n <= 0) {
                throw PtpIoException(
                    "USB 写入失败（超时或端点错误，ep 0x%02X 已写 %d/%d）".format(ep.address, off, data.size)
                )
            }
            off += n
        }
    }

    /**
     * Reads exactly [len] bytes from the bulk IN endpoint. Every bulk transfer is posted with the
     * full [rxBuf] buffer; whatever exceeds the requested slice stays buffered for the next call.
     */
    fun readFully(dst: ByteArray, off: Int, len: Int, timeout: Int) {
        val conn = requireConn()
        val ep = epIn ?: throw PtpIoException("IN 端点缺失")
        var got = 0
        var retriedAfterHalt = false
        while (got < len) {
            if (rxPos >= rxLen) {
                val t0 = SystemClock.elapsedRealtime()
                val n = conn.bulkTransfer(ep, rxBuf, 0, rxBuf.size, timeout)
                if (n < 0) {
                    val ms = SystemClock.elapsedRealtime() - t0
                    if (ms < 150 && !retriedAfterHalt) {
                        // The endpoint refused the read instantly (STALL, not a timeout): clear the
                        // halt once and try one more short read before giving up.
                        retriedAfterHalt = true
                        clearHalt(ep)
                        val n2 = conn.bulkTransfer(ep, rxBuf, 0, rxBuf.size, minOf(timeout, 2500))
                        if (n2 > 0) {
                            rxPos = 0
                            rxLen = n2
                        } else {
                            throw PtpIoException(
                                "USB 读取立即失败（端点 STALL，已清 halt 重试仍失败，ep 0x%02X，${ms} ms）".format(ep.address)
                            )
                        }
                    } else {
                        val why = if (ms < 150) "立即失败（端点 STALL 或数据溢出）" else "超时"
                        throw PtpIoException(
                            "USB 读取$why（ep 0x%02X 已读 %d/%d 字节，${ms} ms）".format(ep.address, got, len)
                        )
                    }
                } else if (n == 0) {
                    throw PtpIoException("USB 读取返回 0 字节（ep 0x%02X）".format(ep.address))
                } else {
                    rxPos = 0
                    rxLen = n
                }
            }
            val c = minOf(len - got, rxLen - rxPos)
            System.arraycopy(rxBuf, rxPos, dst, off + got, c)
            rxPos += c
            got += c
        }
    }

    /** Reads exactly the 12-byte container header. */
    fun readHeader(timeout: Int = 5000): PtpHeader {
        val buf = ByteArray(12)
        readFully(buf, 0, 12, timeout)
        return PtpHeader.parse(buf)
    }

    /** Reads a complete container (header + params/payload). */
    fun readPacket(timeout: Int = 5000): PtpPacket {
        val header = readHeader(timeout)
        if (header.length < 12) throw PtpIoException("收到非法 PTP 容器长度 ${header.length}")
        val total = header.length
        val bytes = ByteArray(total)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(header.length)
        b.putShort(header.type.toShort())
        b.putShort(header.code.toShort())
        b.putInt(header.txId)
        if (total > 12) readFully(bytes, 12, total - 12, timeout)
        return PtpPacket.parse(bytes)
    }

    private fun clearHalt(ep: UsbEndpoint) {
        val conn = connection ?: return
        try {
            // bmRequestType 0x02 (endpoint recipient, host→device), bRequest 0x01 = CLEAR_FEATURE,
            // wValue 0 = ENDPOINT_HALT, wIndex = endpoint address
            conn.controlTransfer(0x02, 0x01, 0, ep.address, null, 0, 1000)
        } catch (_: Throwable) {
        }
    }

    /** Clears halt on both bulk endpoints after an aborted transfer. */
    fun resetEndpoints() {
        epIn?.let { clearHalt(it) }
        epOut?.let { clearHalt(it) }
    }

    /** Discards whatever is left in the IN endpoint after an abort. */
    fun drainInput(timeoutMs: Int = 60) {
        val conn = connection ?: return
        val ep = epIn ?: return
        rxPos = 0
        rxLen = 0
        val buf = ByteArray(CHUNK)
        var rounds = 0
        // A half-read GetObject can leave a whole frame (several MB) in the IN pipe; keep
        // swallowing until the endpoint goes quiet (a NAK/timeout ends the loop).
        while (rounds++ < 1024) {
            val n = try {
                conn.bulkTransfer(ep, buf, 0, buf.size, timeoutMs)
            } catch (_: Throwable) {
                -1
            }
            if (n <= 0) break
        }
    }

    /** Best-effort read of a pending interrupt event (camera "device ready" notifications). */
    private fun drainInterrupt() {
        val conn = connection ?: return
        val ep = epIntr ?: return
        val buf = ByteArray(maxOf(ep.maxPacketSize, 16))
        var rounds = 0
        while (rounds++ < 4) {
            val n = try {
                conn.bulkTransfer(ep, buf, 0, buf.size, 30)
            } catch (_: Throwable) {
                -1
            }
            if (n <= 0) break
        }
    }

    fun close() {
        val conn = connection ?: return
        try {
            usbInterface?.let { conn.releaseInterface(it) }
        } catch (_: Throwable) {
        }
        try {
            conn.close()
        } catch (_: Throwable) {
        }
        connection = null
        usbInterface = null
        epIn = null
        epOut = null
        epIntr = null
        rxPos = 0
        rxLen = 0
    }

    companion object {
        private const val CHUNK = 16 * 1024
        private const val RX_BUF = 16 * 1024
    }
}
