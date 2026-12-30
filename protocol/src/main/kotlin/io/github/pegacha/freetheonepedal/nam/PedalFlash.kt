package io.github.pegacha.freetheonepedal.nam

import io.github.pegacha.freetheonepedal.protocol.PedalException
import io.github.pegacha.freetheonepedal.protocol.PedalLink
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The pedal's flash, in sectors of 4 KB, through the NAM firmware running in its memory. That firmware
 * only writes where the NAM firmware goes, and to the boot sector only what it knows.
 */
class PedalFlash(private val link: PedalLink) {
    private sealed interface Answer
    private class Line(val text: String) : Answer
    private class Data(val bytes: ByteArray) : Answer

    private var answers = Channel<Answer>(Channel.UNLIMITED)
    private val line = StringBuilder()
    private var data: ByteArrayOutputStream? = null

    /** False if the running firmware can't do this yet; it stays open. */
    suspend fun open(): Boolean {
        answers = Channel(Channel.UNLIMITED)
        data = null
        line.clear()
        val mine = answers
        link.open(::received) { mine.close() }
        link.write("!O0!sMT0".toByteArray())
        link.write("!JM000".toByteArray())
        return withTimeoutOrNull(3000) { line("FLM 000 ") } != null
    }

    suspend fun close() = link.close()

    /** Leaves the USB port and starts as [how] says. */
    suspend fun restart(how: Restart) {
        link.write(how.command.toByteArray())
        delay(100)
        link.close()
    }

    enum class Restart(internal val command: String) {
        /** As with the next power-up. */
        PLAIN("!O0!q"),
        INSTALLED("!O0!sBTN"),
        ORIGINAL("!O0!sBTT"),
    }

    /** The checksums of 16 sectors. */
    suspend fun sums(first: Int): List<Int> {
        val answer = ask("!JM${hex(first)}", "FLM ${hex(first)} ")
        val sums = answer.split(' ').drop(2).mapNotNull { it.toLongOrNull(16)?.toInt() }
        return sums.takeIf { it.size == GROUP } ?: throw PedalException("The pedal couldn't read its memory. Nothing was changed by that.")
    }

    suspend fun read(sector: Int): ByteArray {
        repeat(TRIES) {
            val sum = ask("!JR${hex(sector)}", "FLD ${hex(sector)} ").substringAfterLast(' ').toLongOrNull(16)?.toInt()
            if (sum != null) {
                val bytes = withTimeoutOrNull(PATIENCE) { next { (it as? Data)?.bytes } }
                if (bytes != null && NamCapture.checksum(bytes) == sum) return bytes
                data = null
            }
        }
        throw PedalException("The pedal couldn't read its memory. Try again.")
    }

    /** Has to come before the first [write]. */
    suspend fun unlock() {
        if (ask("!JUNAM", "FLU ") != "FLU 000 ok") throw PedalException("The pedal can't write to its memory. Nothing was changed.")
    }

    /** The pedal reads back what it wrote. */
    suspend fun write(sector: Int, content: ByteArray) {
        require(content.size == SECTOR)
        val about = "FLW ${hex(sector)} "
        var answer = ""
        repeat(TRIES) {
            answer = ask("!JW${hex(sector)}", about)
            if (answer == about + "ready") {
                val packet = ByteBuffer.allocate(4 + SECTOR).order(ByteOrder.LITTLE_ENDIAN).putInt(NamCapture.checksum(content)).put(content).array()
                link.write(packet)
                answer = withTimeoutOrNull(PATIENCE) { line(about) } ?: throw PedalException("The pedal doesn't answer")
            }
            when (answer.removePrefix(about)) {
                "ok" -> return
                "crc", "timeout" -> Unit
                else -> throw PedalException("The pedal didn't take it (${answer.removePrefix(about)})")
            }
        }
        throw PedalException("The pedal didn't take it (${answer.removePrefix(about)})")
    }

    private suspend fun ask(command: String, start: String): String {
        link.write(command.toByteArray())
        return withTimeoutOrNull(PATIENCE) { line(start) } ?: throw PedalException("The pedal doesn't answer")
    }

    private suspend fun line(start: String): String = next { answer -> (answer as? Line)?.text?.takeIf { it.startsWith(start) } }

    private suspend fun <T : Any> next(wanted: (Answer) -> T?): T {
        try {
            while (true) wanted(answers.receive())?.let { return it }
        } catch (_: ClosedReceiveChannelException) {
            throw PedalException("The pedal was unplugged")
        }
    }

    private fun received(bytes: ByteArray) {
        for (byte in bytes) {
            val taking = data
            if (taking != null) {
                taking.write(byte.toInt())
                if (taking.size() == SECTOR) {
                    data = null
                    answers.trySend(Data(taking.toByteArray()))
                }
            } else if (byte == '\n'.code.toByte()) {
                val text = line.toString().trim()
                line.clear()
                if (text.startsWith("FLD ") && !text.endsWith(" failed")) data = ByteArrayOutputStream(SECTOR)
                if (text.startsWith("FL")) answers.trySend(Line(text))
            } else if (line.length < 1024) {
                line.append((byte.toInt() and 0xFF).toChar())
            }
        }
    }

    companion object {
        const val SECTOR = 4096
        const val SECTORS = 4096
        const val GROUP = 16
        private const val TRIES = 3
        private const val PATIENCE = 12_000L
        internal fun hex(sector: Int) = "%03x".format(sector)
    }
}
