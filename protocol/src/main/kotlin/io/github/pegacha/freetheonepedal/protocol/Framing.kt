package io.github.pegacha.freetheonepedal.protocol

import java.io.ByteArrayOutputStream

/** CRC-16/X-25, the checksum at the end of every frame. */
internal fun crc16(data: ByteArray, length: Int = data.size): Int {
    var crc = 0xFFFF
    for (i in 0 until length) {
        crc = crc xor (data[i].toInt() and 0xFF)
        repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0x8408 else crc ushr 1 }
    }
    return crc.inv() and 0xFFFF
}

private const val FLAG = 0x7E
private const val ESCAPE = 0x7D
private const val ESCAPE_XOR = 0x20

/** Wraps a payload for the wire: flag, escaped payload and checksum, flag. */
fun frame(payload: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(payload.size + payload.size / 16 + 8)
    fun put(value: Int) {
        if (value == FLAG || value == ESCAPE) {
            out.write(ESCAPE)
            out.write(value xor ESCAPE_XOR)
        } else {
            out.write(value)
        }
    }
    val crc = crc16(payload)
    out.write(FLAG)
    payload.forEach { put(it.toInt() and 0xFF) }
    put(crc and 0xFF)
    put(crc ushr 8)
    out.write(FLAG)
    return out.toByteArray()
}

/**
 * Turns the byte stream back into payloads. Chunks can split a frame anywhere, or hold several.
 * Frames with a bad checksum are dropped: whoever is waiting for them times out and asks again.
 */
class Deframer {
    private val content = ByteArrayOutputStream()
    private var inFrame = false
    private var escaped = false

    fun add(chunk: ByteArray): List<ByteArray> {
        val payloads = mutableListOf<ByteArray>()
        for (byte in chunk) {
            val value = byte.toInt() and 0xFF
            when {
                value == FLAG -> {
                    if (inFrame && !escaped) take()?.let(payloads::add)
                    // One flag can end a frame and start the next.
                    reset(inFrame = true)
                }
                !inFrame -> Unit
                value == ESCAPE -> escaped = true
                else -> {
                    content.write(if (escaped) value xor ESCAPE_XOR else value)
                    escaped = false
                    if (content.size() > MAX_FRAME) reset(inFrame = false)
                }
            }
        }
        return payloads
    }

    fun clear() = reset(inFrame = false)

    private fun reset(inFrame: Boolean) {
        content.reset()
        escaped = false
        this.inFrame = inFrame
    }

    private fun take(): ByteArray? {
        val bytes = content.toByteArray()
        if (bytes.size < 3) return null
        val length = bytes.size - 2
        val sent = (bytes[length].toInt() and 0xFF) or ((bytes[length + 1].toInt() and 0xFF) shl 8)
        return if (sent == crc16(bytes, length)) bytes.copyOf(length) else null
    }

    private companion object {
        /** A whole preset is about 30 KB. */
        const val MAX_FRAME = 256 * 1024
    }
}
