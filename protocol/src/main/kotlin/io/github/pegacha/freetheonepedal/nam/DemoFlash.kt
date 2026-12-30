package io.github.pegacha.freetheonepedal.nam

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

/** The flash of a pretend pedal, which answers and refuses as the firmware's flash_install.h does. Things can be made to go wrong with it. */
class DemoFlash {
    private val sectors = HashMap<Int, ByteArray>()

    /** Laid out as IK's, with made-up content. */
    val original: ByteArray = ByteArray(PedalFlash.SECTOR) { Installation.BLANK }.also {
        Random(1).nextBytes(it)
        ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(4, 0x60002000)
        it.fill(Installation.BLANK, 0x468)
    }

    /** Loses power after so many sectors, with the next one half written. */
    var writesLeft = Int.MAX_VALUE

    /** Whatever is sent next arrives damaged, so many times. */
    var garbled = 0

    /** What it says instead of "ok". */
    var failure: String? = null
    val written = mutableListOf<Int>()
    private var open = false
    private var taking: Int? = null

    init {
        sectors[0] = ByteArray(PedalFlash.SECTOR).also { "FCFB".toByteArray().copyInto(it) }
        sectors[Installation.BOOT] = original
        for (sector in 0x200 until 0x220) sectors[sector] = ByteArray(PedalFlash.SECTOR).also(Random(sector.toLong())::nextBytes)
    }

    operator fun get(sector: Int): ByteArray = sectors[sector] ?: BLANK
    operator fun set(sector: Int, content: ByteArray) {
        sectors[sector] = content.copyOf()
    }

    fun all(): Map<Int, List<Byte>> = (0 until PedalFlash.SECTORS).filter { sectors[it] != null && !this[it].contentEquals(BLANK) }.associateWith { this[it].toList() }

    /** Whether it would start the NAM firmware. */
    val startsNam: Boolean get() = !this[Installation.BOOT].contentEquals(original) && String(this[Installation.PLACE], 0, 4, Charsets.ISO_8859_1) == "NAMI"

    val expectsData: Boolean get() = taking != null

    fun restarted() {
        open = false
        taking = null
        writesLeft = Int.MAX_VALUE
    }

    /** [command] is the letter and three digits. Null: it lost power. */
    fun obey(command: String): ByteArray? {
        val digits = command.drop(1)
        val sector = digits.toIntOrNull(16)
        return when {
            command == "UNAM" -> { open = true; line("FLU 000 ok") }
            sector == null -> ByteArray(0)
            command[0] == 'M' -> line("FLM $digits " + (sector until sector + PedalFlash.GROUP).joinToString(" ") { "%08x".format(NamCapture.checksum(this[it])) })
            command[0] == 'R' -> {
                val content = this[sector]
                val sent = if (garbled > 0) content.copyOf().also { garbled--; it[9] = (it[9] + 1).toByte() } else content
                line("FLD $digits %08x".format(NamCapture.checksum(content))) + sent
            }
            command[0] == 'W' && open -> { taking = sector; line("FLW $digits ready") }
            command[0] == 'W' -> line("FLW $digits locked")
            else -> ByteArray(0)
        }
    }

    fun take(packet: ByteArray): ByteArray? {
        val sector = taking ?: return ByteArray(0)
        taking = null
        val content = packet.copyOfRange(4, packet.size)
        val sum = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN).getInt()
        val allowed = when (sector) {
            in Installation.PLACE until Installation.PLACE + Installation.PLACE_SECTORS -> true
            Installation.COPY -> content.contentEquals(original)
            Installation.BOOT -> content.contentEquals(original) || this[Installation.COPY].contentEquals(original)
            else -> false
        }
        val result = when {
            garbled > 0 -> { garbled--; "crc" }
            NamCapture.checksum(content) != sum -> "crc"
            !allowed -> "refused"
            failure != null -> failure!!
            writesLeft-- <= 0 -> {
                this[sector] = ByteArray(PedalFlash.SECTOR) { if (it < 1000) content[it] else Installation.BLANK }
                return null
            }
            else -> {
                this[sector] = content
                written += sector
                "ok"
            }
        }
        return line("FLW ${PedalFlash.hex(sector)} $result")
    }

    private fun line(text: String) = "$text\r\n".toByteArray()

    private companion object {
        val BLANK = ByteArray(PedalFlash.SECTOR) { Installation.BLANK }
    }
}
