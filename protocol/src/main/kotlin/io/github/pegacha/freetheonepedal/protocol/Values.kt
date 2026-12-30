package io.github.pegacha.freetheonepedal.protocol

import java.io.ByteArrayOutputStream

/** Bytes from the pedal, or from a file, that don't have the layout this app knows. */
class LayoutException(message: String) : Exception(message)

/**
 * One value of the pedal's encoding, with where it sits in the bytes, so that it can be
 * replaced without touching anything else.
 *
 * `B9 n` struct, `BA n` array, `BC n` bytes, `88` float, `80` u8, `81` u16, `82` u32,
 * and anything below `80` is the number itself.
 */
internal sealed interface Value {
    val start: Int
    val end: Int

    data class Number(override val start: Int, override val end: Int, val value: Int) : Value
    data class Real(override val start: Int, override val end: Int, val value: Float) : Value

    /** [contentStart] is where the bytes themselves begin, after the tag and length. */
    data class Bytes(override val start: Int, override val end: Int, val contentStart: Int) : Value
    data class Group(override val start: Int, override val end: Int, val items: List<Value>) : Value
}

internal class ValueReader(private val data: ByteArray, var position: Int = 0) {

    fun number(): Int {
        val tag = byte()
        return when (tag) {
            in 0..0x7F -> tag
            0x80 -> byte()
            0x81 -> byte() or (byte() shl 8)
            0x82 -> byte() or (byte() shl 8) or (byte() shl 16) or (byte() shl 24)
            else -> throw LayoutException("unknown tag 0x${tag.toString(16)} at ${position - 1}")
        }
    }

    fun value(depth: Int = 0): Value {
        if (depth > MAX_DEPTH) throw LayoutException("nested too deep")
        val start = position
        return when (peek()) {
            0x88 -> {
                position++
                val bits = byte() or (byte() shl 8) or (byte() shl 16) or (byte() shl 24)
                Value.Real(start, position, Float.fromBits(bits))
            }
            0xB9, 0xBA -> {
                position++
                val count = number()
                // Every item takes at least one byte.
                if (count !in 0..data.size - position) throw LayoutException("group of $count at $start")
                Value.Group(start, position, List(count) { value(depth + 1) }).copy(end = position)
            }
            0xBC -> {
                position++
                val length = number()
                if (length !in 0..data.size - position) throw LayoutException("$length bytes at $start")
                val contentStart = position
                position += length
                Value.Bytes(start, position, contentStart)
            }
            else -> {
                val number = number()
                Value.Number(start, position, number)
            }
        }
    }

    private fun peek(): Int =
        if (position < data.size) data[position].toInt() and 0xFF else throw LayoutException("ends too early")

    private fun byte(): Int = peek().also { position++ }

    private companion object {
        const val MAX_DEPTH = 16
    }
}

/** Reads [data] as one value that uses every byte. */
internal fun readWhole(data: ByteArray): Value {
    val reader = ValueReader(data)
    val value = reader.value()
    if (reader.position != data.size) throw LayoutException("${data.size - reader.position} bytes left over")
    return value
}

internal fun Value.items(count: Int, what: String): List<Value> =
    (this as? Value.Group)?.items?.takeIf { it.size == count } ?: throw LayoutException("$what isn't a group of $count")

internal fun Value.number(what: String): Int =
    (this as? Value.Number)?.value ?: throw LayoutException("$what isn't a number")

internal fun Value.real(what: String): Float =
    (this as? Value.Real)?.value ?: throw LayoutException("$what isn't a decimal number")

internal fun Value.bytes(what: String): Value.Bytes =
    this as? Value.Bytes ?: throw LayoutException("$what isn't text")

/** Text ends at its first zero; what follows is leftover memory. */
internal fun ByteArray.text(value: Value.Bytes): String {
    var end = value.contentStart
    while (end < value.end && this[end] != 0.toByte()) end++
    return String(this, value.contentStart, end - value.contentStart, Charsets.ISO_8859_1).trim()
}

internal fun encodeNumber(value: Int): ByteArray = when (value) {
    in 0..0x7F -> bytes(value)
    in 0x80..0xFF -> bytes(0x80, value)
    in 0x100..0xFFFF -> bytes(0x81, value, value shr 8)
    else -> bytes(0x82, value, value shr 8, value shr 16, value shr 24)
}

internal fun encodeReal(value: Float): ByteArray {
    val bits = value.toRawBits()
    return bytes(0x88, bits, bits shr 8, bits shr 16, bits shr 24)
}

internal fun encodeBytes(content: ByteArray): ByteArray = bytes(0xBC) + encodeNumber(content.size) + content

internal fun encodeGroup(tag: Int, items: List<ByteArray>): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(tag)
    out.write(encodeNumber(items.size))
    items.forEach(out::write)
    return out.toByteArray()
}

internal fun struct(vararg items: ByteArray) = encodeGroup(0xB9, items.toList())
internal fun array(items: List<ByteArray>) = encodeGroup(0xBA, items)

internal fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

/** A copy with one value's bytes swapped for [replacement]. */
internal fun ByteArray.replacing(value: Value, replacement: ByteArray): ByteArray =
    copyOfRange(0, value.start) + replacement + copyOfRange(value.end, size)
