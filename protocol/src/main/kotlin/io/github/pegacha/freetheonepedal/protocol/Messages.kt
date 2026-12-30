package io.github.pegacha.freetheonepedal.protocol

/** A message from the pedal: `B9 03`, its type, its size, a number of unknown meaning, and the body. */
class Message(val type: Int, val body: ByteArray) {
    companion object {
        const val HELLO = 0x02
        const val PRESET = 0x0303
        const val PRESET_DETAILS = 0x0304
        const val STATE = 0x0306
        const val SINGLE_VALUE = 0x0309

        /** Null if the header isn't one of the pedal's, or its size isn't the body's. */
        fun parse(payload: ByteArray): Message? = try {
            val reader = ValueReader(payload, 2)
            if (payload.size < 2 || payload[0] != 0xB9.toByte() || payload[1] != 3.toByte()) {
                null
            } else {
                val type = reader.number()
                val size = reader.number()
                reader.number()
                if (payload.size - reader.position == size) Message(type, payload.copyOfRange(reader.position, payload.size)) else null
            }
        } catch (_: LayoutException) {
            null
        }
    }
}

/** What the app can ask of the pedal. Each is a payload, still to be [frame]d. */
internal object Requests {

    /** Wakes the pedal's serial port; without it a freshly opened port ignores everything. */
    fun hello() = command(type = 0, body = bytes(0xB9, 0x02, 0x02, 0x0B), last = 1)

    fun state() = command(type = 0, body = bytes(0xB9, 0x02, 0x81, 0x06, 0x03, 0x0B))

    fun setState(body: ByteArray) = command(Message.STATE, body)

    /** The name, all parameters and the labels of a stored preset; 2 KB. */
    fun presetDetails(index: Int) = command(0x0300, bytes(0xB9, 0x04, 0x0B, 0x01, index, 0x00))

    /** A stored preset whole, with its tone model; 30 KB. */
    fun preset(index: Int) = command(0x0300, bytes(0xB9, 0x04, 0x0B, 0x01, index, 0x01))

    fun setPreset(body: ByteArray) = command(Message.PRESET, body)

    fun setValue(key: ValueKey, value: Float) =
        command(Message.SINGLE_VALUE, bytes(0xB9, 0x04, key.group, 0x00, key.index) + encodeReal(value))

    fun masterVolume() = command(0x030D, bytes(0xB9, 0x03, 0x03, 0x00, 0x00))

    private fun command(type: Int, body: ByteArray, last: Int = 3): ByteArray =
        bytes(0xB9, 0x03) + encodeNumber(type) + bytes(0x82, body.size, body.size shr 8, 0x80, 0x0B, last) + body
}

/** One value that can be set on its own, without sending the whole state or preset. */
data class ValueKey(val group: Int, val index: Int) {
    companion object {
        /** The active preset's own tempo, used when the tempo source is the preset. */
        val PresetTempo = ValueKey(1, 1)
        val MasterVolume = ValueKey(3, 0)
        fun parameter(index: Int) = ValueKey(2, index)
    }
}

/** A single value the pedal reports: a knob turned on it, or the answer to a request. */
internal data class SingleValue(val key: ValueKey, val value: Float) {
    companion object {
        fun parse(body: ByteArray): SingleValue {
            val items = readWhole(body).items(4, "value")
            return SingleValue(ValueKey(items[0].number("group"), items[2].number("index")), items[3].real("value"))
        }
    }
}

/** The firmware version in the pedal's answer to hello, such as "1.3.15". */
internal fun parseFirmware(body: ByteArray): String? = try {
    // Seven items; only the start of them is understood, so the rest isn't read.
    val reader = ValueReader(body, 2)
    reader.number()
    reader.number()
    reader.value()
    reader.value().items(3, "firmware").joinToString(".") { it.number("firmware").toString() }
} catch (_: LayoutException) {
    null
}
