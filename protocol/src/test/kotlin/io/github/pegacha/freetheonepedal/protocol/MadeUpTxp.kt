package io.github.pegacha.freetheonepedal.protocol

import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/** A `.txp` with nobody's work in it: its tone model is noise. [main] writes it for the tests to read. */
fun madeUpTxp(): ByteArray {
    val data = ByteArray(29832)
    fun text(at: Int, text: String) = text.toByteArray().copyInto(data, at)
    fun int(at: Int, value: Int) = (0..3).forEach { data[at + it] = (value ushr (8 * it)).toByte() }
    fun real(at: Int, value: Float) = int(at, value.toRawBits())

    text(0, ".txp")
    text(0x19, ".txm")
    int(0x22, 3) // an amp with its cabinet
    for (i in 0 until 16) data[0x26 + i] = (i * 17 + 1).toByte()
    for (i in 0 until (5196 + 8192) / 4) real(0x61 + i * 4, ((i * 7919L % 2001) - 1000) / 4000f)
    text(0x34AD, "Made Up Lead")
    text(0x357C, "Drive")
    text(0x359D, "Made Up Amp")
    text(0x35DF, "Bridge")
    text(0x3629, "2x12")
    text(0x3633, "Made Up Cabinet")
    text(0x6D98, "Made Up Lead")
    text(0x6DDA, "2026-12-30")
    text(0x6DE5, "DRIVE")
    val parameters = 0x6F70
    real(parameters, 120f) // tempo
    for (set in listOf(parameters + 4, 0x7124, 0x72D4)) {
        real(set + 2 * 4, 5f) // gain
        real(set + 8 * 4, 300f)
        real(set + 78 * 4, 360f)
    }

    // The cipher takes little-endian words, where Java's takes big-endian ones.
    fun ByteArray.swapped() = ByteArray(size) { this[it xor 3] }
    val cipher = Cipher.getInstance("Blowfish/ECB/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec("532b3c9a-5d45-4b9e-86d2-56cbc18daaca\u0000".toByteArray(), "Blowfish"))
    val hidden = cipher.doFinal(data.swapped()).swapped()

    // JUCE's own base64: the lowest bits first.
    val alphabet = ".ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+"
    return buildString {
        append(hidden.size).append('.')
        for (start in 0 until hidden.size * 8 step 6) {
            append(alphabet[(0..5).sumOf { val bit = start + it; if (bit / 8 < hidden.size) ((hidden[bit / 8].toInt() shr (bit % 8)) and 1) shl it else 0 }])
        }
    }.toByteArray()
}

fun main(args: Array<String>) = File(args.single()).writeBytes(madeUpTxp())
