package io.github.pegacha.freetheonepedal.protocol

/** How many parameters a preset has; see [Effects]. */
const val PARAMETER_COUNT = 109

/** Set by the pedal itself, going by whether the preset's cabinet is in use. Not the user's to change. */
const val CABINET_ACTIVE = 23

/** The longest preset name; the pedal keeps a zero after it. */
const val MAX_NAME_LENGTH = 32

/** A preset's name, tempo and parameters, without its tone model. */
data class PresetDetails(
    val index: Int,
    val name: String,
    val tempo: Float,
    val parameters: List<Float>,
    /** What the preset was tagged with, such as "CLEAN". */
    val character: String?,
) {
    /** Whether the tempo and every parameter the user can change are equal. */
    fun sameSettings(other: PresetDetails): Boolean = tempo == other.tempo &&
        parameters.indices.all { it == CABINET_ACTIVE || parameters[it] == other.parameters[it] }

    companion object {
        fun parse(body: ByteArray): PresetDetails {
            val root = readWhole(body).items(3, "preset")
            return fromHeader(body, root[1].number("index"), root[2].items(4, "preset"))
        }

        internal fun fromHeader(body: ByteArray, index: Int, header: List<Value>): PresetDetails {
            // The first of three sets of parameters is the one that plays.
            val sets = header[2].items(3, "parameters")
            return PresetDetails(
                index = index,
                name = body.text(header[0].items(2, "name")[0].bytes("name")),
                tempo = header[1].items(2, "tempo")[1].real("tempo"),
                parameters = sets[0].items(PARAMETER_COUNT, "parameters").map { it.real("parameter") },
                character = (header[3] as? Value.Group)?.items?.getOrNull(2)?.let { label ->
                    val text = body.text(label.items(2, "character")[0].bytes("character"))
                    text.takeIf { it.isNotEmpty() && it != "None" && it.all { char -> char in ' '..'~' } }
                },
            )
        }
    }
}

/**
 * A whole preset with its tone model: what a backup holds and what can be written to any place
 * on the pedal. The bytes are kept as the pedal sent them.
 */
class Preset private constructor(
    val body: ByteArray,
    val details: PresetDetails,
    val toneModelName: String,
    private val nameField: List<Value>,
) {
    val name: String get() = details.name

    /** The same preset, to be stored at [index]. */
    fun at(index: Int): Preset {
        require(index in 0 until PRESET_COUNT) { "no preset $index" }
        val moved = body.copyOf()
        moved[BANK_AT] = STORED_BANK
        moved[INDEX_AT] = index.toByte()
        return parse(moved)
    }

    fun renamed(name: String): Preset {
        val clean = cleanName(name)
        require(clean.isNotEmpty()) { "empty name" }
        val field = nameField[0].bytes("name")
        val content = ByteArray(field.end - field.contentStart)
        if (clean.length >= content.size) throw LayoutException("name field of ${content.size} bytes")
        clean.toByteArray(Charsets.US_ASCII).copyInto(content)
        // The length has its own number after the text.
        return parse(body.replacing(nameField[1], encodeNumber(clean.length)).also { content.copyInto(it, field.contentStart) })
    }

    /** Equal but for where they are stored and what the pedal fills in by itself. */
    fun sameContent(other: Preset): Boolean = comparable().contentEquals(other.comparable())

    private fun comparable(): ByteArray {
        val out = at(0).body
        val parts = readWhole(out).items(3, "preset")[2].items(4, "preset")
        fun clear(value: Value) {
            when (value) {
                is Value.Bytes -> out.fill(0, value.contentStart, value.end)
                is Value.Real -> out.fill(0, value.start + 1, value.end)
                is Value.Group -> value.items.forEach(::clear)
                is Value.Number -> Unit
            }
        }
        parts[0].items(4, "preset header")[2].items(3, "parameters")
            .forEach { clear(it.items(PARAMETER_COUNT, "parameters")[CABINET_ACTIVE]) }
        // Room for a second tone model: without one, it holds whatever was in the pedal's memory.
        val second = parts[3].items(5, "second tone model")
        if (second[2].number("second tone model") == 0) clear(parts[3])
        return out
    }

    companion object {
        private const val BANK_AT = 2
        private const val INDEX_AT = 3
        private const val STORED_BANK: Byte = 1

        /** The pedal shows plain ASCII. */
        fun cleanName(name: String): String = name.filter { it in ' '..'~' }.trim().take(MAX_NAME_LENGTH).trim()

        /** Throws [LayoutException] for anything but a complete preset, such as a damaged file. */
        fun parse(body: ByteArray): Preset {
            val root = readWhole(body).items(3, "preset")
            // Both are written in place, which needs them to be single bytes there.
            if (root[0].start != BANK_AT || root[0].end != INDEX_AT || root[1].end != INDEX_AT + 1) {
                throw LayoutException("preset number out of place")
            }
            val parts = root[2].items(4, "preset")
            val header = parts[0].items(4, "preset header")
            val model = parts[1].items(5, "tone model")
            val modelData = model[3].bytes("tone model data")
            if (modelData.end - modelData.contentStart < 1000) throw LayoutException("no tone model data")
            return Preset(
                body = body,
                details = PresetDetails.fromHeader(body, root[1].number("index"), header),
                toneModelName = body.text(model[1].items(2, "tone model name")[0].bytes("tone model name")),
                nameField = header[0].items(2, "name").also { it[1].number("name length") },
            )
        }
    }
}
