package io.github.pegacha.freetheonepedal.protocol

import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Reads the presets the TONEX editor exports as `.txp`, giving them the form the pedal stores.
 * Everything is taken over as the file has it, including who made the tone model.
 *
 * The file is text: a length, a dot and JUCE's own base64 of Blowfish-encrypted fixed-size
 * fields. Where each one goes was checked against the editor's upload of the same preset.
 */
object TxpFile {

    /** Throws [LayoutException] for anything but a preset this app can carry over completely. */
    fun read(file: ByteArray): Preset {
        val content = decrypt(decode(file))
        if (content.size < SIZE || !content.startsWith(PRESET_MARK, 0) || !content.startsWith(MODEL_MARK, 0x19)) {
            throw LayoutException("this isn't a TONEX preset")
        }
        return Fields(content).preset()
    }

    private class Fields(private val data: ByteArray) {

        fun preset(): Preset {
            val type = int(MODEL_TYPE)
            if (type != AMP_AND_CAB && type != PEDAL_AMP_AND_CAB) {
                // Other kinds keep their tone model in a layout no available file shows.
                throw LayoutException("it holds a kind of tone model ($type) the app can't import yet: only an amp with its cabinet, with or without a pedal")
            }
            val header = struct(
                text(0x6D98, 33),
                array(listOf(encodeReal(0f), encodeReal(real(BASE_PARAMETERS)))),
                array(listOf(BASE_PARAMETERS + 4, HARDWARE_A, HARDWARE_B).map(::parameters)),
                struct(*tags.map { (at, size) -> text(at, size) }.toTypedArray()),
            )
            val model = struct(
                encodeBytes(identifier()),
                text(0x34AD, 33),
                encodeNumber(type),
                encodeBytes(modelData()),
                struct(
                    encodeNumber(flag(0x36)), // made by a user
                    encodeNumber(flag(0x3A)), // made by IK
                    encodeNumber(0),
                    text(0x3B, 17), text(0x50, 17), // the editor's picture of the amp
                    text(0x34EF, 11), text(0x34CE, 33), text(0x34FA, 65), text(0x353B, 65),
                ),
            )
            val noModel = struct(
                encodeBytes(ByteArray(16)), noText(33), encodeNumber(0), encodeBytes(ByteArray(MODEL_DATA_SIZE)),
                struct(bytes(0), bytes(0), bytes(0), noText(17), noText(17), noText(11), noText(33), noText(65), noText(65)),
            )
            return Preset.parse(struct(bytes(1), bytes(0), struct(header, model, bytes(0), noModel)))
        }

        /** One set of parameters, from the file's order to the pedal's. */
        private fun parameters(start: Int): ByteArray {
            val values = FloatArray(PARAMETER_COUNT)
            // In every upload seen; the file has nothing for them, nor do the published tables.
            values[23] = 1f
            fileOrder.forEachIndexed { position, index ->
                if (index != null) {
                    val at = start + position * 4
                    values[index] = if (index in wholeNumbers) int(at).toFloat() else real(at)
                }
            }
            if (values.any { !it.isFinite() }) throw LayoutException("damaged parameters")
            return array(values.map(::encodeReal))
        }

        /** The tone model as the pedal's memory has it: text fields each followed by their length. */
        private fun modelData(): ByteArray {
            val out = ByteArray(MODEL_DATA_SIZE)
            fun copy(from: Int, size: Int, to: Int) = data.copyInto(out, to, from, from + size)
            fun copyText(from: Int, size: Int, to: Int) {
                val length = textLength(from, size)
                copy(from, length, to)
                // Aligned to four bytes.
                out[to + (size + 3) / 4 * 4] = length.toByte()
            }
            // The model's character: all 20 presets of a real pedal agree.
            out[0] = maxOf(characters.indexOf(words(0x357C, 33)), 0).toByte()
            // These two are read from fewer examples: whether there is a pedal in front, and the
            // cabinet's size, of which only 4X12 is certain. They describe; the sound is elsewhere.
            out[5256] = if (textLength(0x35BE, 33) > 0) 1 else 0
            out[5372] = maxOf(cabinets.indexOf(words(0x3629, 10)), 0).toByte()
            copyText(0x359D, 33, 4) // amp
            copy(0x61, AMP_SIZE, 44)
            copyText(0x35DF, 9, 5240) // pickup
            copyText(0x35BE, 33, 5260) // pedal
            copyText(0x35E8, 65, 5300) // web page
            copyText(0x3633, 33, 5376) // cabinet
            copy(0x61 + AMP_SIZE, CAB_SIZE, 5416)
            copyText(0x3654, 17, 13608) // microphones
            copyText(0x3665, 17, 13632)
            copyText(0x3676, 33, 13656) // preamp
            copyText(0x3697, 65, 13696) // about the cabinet
            return out
        }

        /** Four numbers in the file, each the other way round from the pedal's. */
        private fun identifier() = ByteArray(16) { data[0x26 + (it xor 3)] }

        /** Leaves room for the zero at the end: a field or two is longer in the file. */
        private fun textLength(at: Int, size: Int): Int = (0 until size - 1).firstOrNull { data[at + it] == 0.toByte() } ?: (size - 1)

        private fun text(at: Int, size: Int): ByteArray {
            val length = textLength(at, size)
            return struct(encodeBytes(data.copyOfRange(at, at + length).copyOf(size)), encodeNumber(length))
        }

        private fun words(at: Int, size: Int) = String(data, at, textLength(at, size), Charsets.ISO_8859_1).trim().uppercase()

        private fun noText(size: Int) = struct(encodeBytes(ByteArray(size)), bytes(0))

        private fun int(at: Int) = (0..3).fold(0) { sum, i -> sum or ((data[at + i].toInt() and 0xFF) shl (8 * i)) }
        private fun real(at: Int) = Float.fromBits(int(at))
        private fun flag(at: Int) = if (data[at] != 0.toByte()) 1 else 0
    }

    private fun decode(file: ByteArray): ByteArray {
        val text = String(file, Charsets.ISO_8859_1).trimEnd('\u0000', '\r', '\n', ' ')
        val dot = text.indexOf('.')
        val size = text.take(maxOf(dot, 0)).toIntOrNull() ?: throw LayoutException("this isn't a TONEX preset")
        val out = ByteArrayOutputStream()
        var bits = 0
        var count = 0
        for (at in dot + 1 until text.length) {
            val value = ALPHABET.indexOf(text[at])
            if (value < 0) throw LayoutException("this isn't a TONEX preset")
            bits = bits or (value shl count)
            count += 6
            if (count >= 8) {
                out.write(bits)
                bits = bits ushr 8
                count -= 8
            }
        }
        if (out.size() != size || size % 8 != 0) throw LayoutException("the file is incomplete")
        return out.toByteArray()
    }

    private fun decrypt(data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("Blowfish/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(KEY, "Blowfish"))
        return cipher.doFinal(data.wordsSwapped()).wordsSwapped()
    }

    /** JUCE feeds the cipher little-endian words, where Java's takes big-endian ones. */
    private fun ByteArray.wordsSwapped() = ByteArray(size) { this[it xor 3] }

    private fun ByteArray.startsWith(mark: ByteArray, at: Int) = mark.indices.all { this[at + it] == mark[it] }

    private val PRESET_MARK = ".txp\u0000".toByteArray()
    private val MODEL_MARK = ".txm\u0000".toByteArray()

    /** The same in every copy of the editor. */
    private val KEY = "532b3c9a-5d45-4b9e-86d2-56cbc18daaca\u0000".toByteArray()
    private const val ALPHABET = ".ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+"

    private const val MODEL_TYPE = 0x22
    private const val AMP_AND_CAB = 3
    private const val PEDAL_AMP_AND_CAB = 4

    private const val AMP_SIZE = 5196
    private const val CAB_SIZE = 8192
    private const val MODEL_DATA_SIZE = 13768

    private const val BASE_PARAMETERS = 0x6F70
    private const val HARDWARE_A = 0x7124
    private const val HARDWARE_B = 0x72D4
    private const val SIZE = HARDWARE_B + 108 * 4

    private val characters = listOf("CLEAN", "DRIVE", "HI-GAIN")
    private val cabinets = listOf("4X12", "2X12", "1X12")

    /** Author, date, character, instrument and so on, and the description. */
    private val tags = listOf(
        0x6DB9 to 33, 0x6DDA to 11, 0x6DE5 to 33, 0x6E06 to 33, 0x6E27 to 33, 0x6E48 to 33, 0x6E69 to 33,
        0x6E8A to 33, 0x6EAB to 33, 0x6ECC to 33, 0x6EED to 33, 0x6F0E to 33, 0x6F2F to 65,
    )

    /** The pedal's number for each of the file's parameters; null for one that isn't used. */
    private val fileOrder: List<Int?> =
        listOf(18, 22, 20, 21, 34, 35) + // amp
            listOf(10, 11, 12, 13, 14, 15, 16, 17) + // EQ
            (5..9) + // compressor
            (0..4) + // gate
            (36..108) + // reverb, modulation and delay
            listOf(null, 24, 25, 27, 28, 29, 30, 31, 32, 33, 26) // cabinet

    /** Kept as integers in the file: switches, choices and the like. */
    private val wholeNumbers = setOf(
        0, 1, 5, 6, 10, 18, 24, 25, 27, 30, 36, 37, 38,
        63, 64, 65, 66, 67, 71, 72, 77, 78, 82, 83, 88, 89,
        94, 95, 96, 97, 98, 101, 103, 104, 107,
    )
}
