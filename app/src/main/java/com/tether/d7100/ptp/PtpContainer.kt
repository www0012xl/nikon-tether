package com.tether.d7100.ptp

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A command / data container to be sent to the camera. */
class PtpContainer(
    val type: Int,
    val code: Int,
    val txId: Int,
    val params: IntArray = IntArray(0),
    val payload: ByteArray? = null
) {
    fun encode(): ByteArray {
        val payloadLen = payload?.size ?: 0
        val total = 12 + params.size * 4 + payloadLen
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(total)
        buf.putShort(type.toShort())
        buf.putShort(code.toShort())
        buf.putInt(txId)
        for (p in params) buf.putInt(p)
        if (payload != null && payloadLen > 0) buf.put(payload)
        return buf.array()
    }
}

/** Header of a container received from the camera. */
data class PtpHeader(
    val length: Int,
    val type: Int,
    val code: Int,
    val txId: Int
) {
    companion object {
        fun parse(bytes: ByteArray): PtpHeader {
            val buf = ByteBuffer.wrap(bytes, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
            return PtpHeader(
                length = buf.int,
                type = buf.short.toInt() and 0xFFFF,
                code = buf.short.toInt() and 0xFFFF,
                txId = buf.int
            )
        }
    }
}

/** Fully received container (response or small data phase). */
class PtpPacket(
    val type: Int,
    val code: Int,
    val txId: Int,
    val params: IntArray,
    val payload: ByteArray?
) {
    companion object {
        fun parse(bytes: ByteArray): PtpPacket {
            require(bytes.size >= 12) { "PTP container shorter than header" }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            buf.int // length
            val type = buf.short.toInt() and 0xFFFF
            val code = buf.short.toInt() and 0xFFFF
            val tx = buf.int
            return if (type == Ptp.CONTAINER_DATA) {
                // Data containers carry no parameters: everything after the header is payload.
                val payload = if (bytes.size > 12) bytes.copyOfRange(12, bytes.size) else ByteArray(0)
                PtpPacket(type, code, tx, IntArray(0), payload)
            } else {
                val paramCount = (bytes.size - 12) / 4
                val params = IntArray(paramCount) { buf.int }
                PtpPacket(type, code, tx, params, null)
            }
        }
    }
}
