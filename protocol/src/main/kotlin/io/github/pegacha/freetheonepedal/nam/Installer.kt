package io.github.pegacha.freetheonepedal.nam

import io.github.pegacha.freetheonepedal.nam.PedalFlash.Companion.GROUP
import io.github.pegacha.freetheonepedal.nam.PedalFlash.Companion.SECTOR
import io.github.pegacha.freetheonepedal.nam.PedalFlash.Companion.SECTORS
import io.github.pegacha.freetheonepedal.protocol.PedalException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** What an installed firmware consists of: the program, and the selector that starts it. */
class Installation(firmware: RamFirmware, private val selector: ByteArray, demo: ByteArray? = null) {
    private val originalHash = demo?.let(::hash) ?: ORIGINAL_HASH
    private val originalSum = demo?.let(NamCapture::checksum) ?: ORIGINAL_SUM

    /** The program as the selector wants it: a header, then the code. Fills its place on the pedal. */
    val image: ByteArray = run {
        val code = firmware.code.copyOf((firmware.code.size + 3) / 4 * 4)
        require(32 + code.size <= PLACE_SECTORS * SECTOR)
        val out = ByteBuffer.allocate(PLACE_SECTORS * SECTOR).order(ByteOrder.LITTLE_ENDIAN)
        val build = ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest(code)).order(ByteOrder.LITTLE_ENDIAN).getInt()
        listOf(0x494D414E, 1, RamFirmware.BASE, code.size, NamCapture.checksum(code), 0, build).forEach(out::putInt)
        out.putInt(NamCapture.checksum(out.array().copyOf(28))).put(code)
        while (out.hasRemaining()) out.put(BLANK)
        out.array()
    }
    val imageSectors: List<ByteArray> = List(PLACE_SECTORS) { image.copyOfRange(it * SECTOR, (it + 1) * SECTOR) }
    private val imageSums = imageSectors.map(NamCapture::checksum)
    private val selectorSum = demo?.let { NamCapture.checksum(bootSector(it)) } ?: SELECTOR_SUM

    private fun hash(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

    fun isOriginal(boot: ByteArray) = hash(boot) == originalHash

    /** The boot sector as IK made it, from one that has the selector; null if it isn't one the app knows. */
    fun originalOf(boot: ByteArray): ByteArray? = boot.copyOf().also {
        ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(4, IK_VECTORS)
        it.fill(BLANK, HEADER_END)
    }.takeIf(::isOriginal)

    /** IK's boot sector with the selector in the empty part, and started first. */
    fun bootSector(original: ByteArray): ByteArray {
        require(isOriginal(original) && selector.size <= SETTINGS_AT - SELECTOR_AT)
        return original.copyOf().also {
            val out = ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN)
            out.putInt(4, BOOT_ADDRESS + SELECTOR_AT)
            selector.copyInto(it, SELECTOR_AT)
            // NAM by default, two tries, its two places and their size, where it runs, where IK's is.
            listOf(0x3143534E, 1, 2, 0x60FC0000, 0x60FE0000, 0x20000, RamFirmware.BASE, IK_VECTORS, 0xFFFFAAAA.toInt(), 0, 0, 0, 0, 0, 0)
                .forEachIndexed { index, word -> out.putInt(SETTINGS_AT + 4 * index, word) }
            out.putInt(SETTINGS_AT + 60, NamCapture.checksum(it.copyOfRange(SETTINGS_AT, SETTINGS_AT + 60)))
        }
    }

    /** What the pedal says of its flash ([NamStatus.flash]), next to this. Null while unknown. */
    fun state(sums: Map<Int, Int>): InstalledState? {
        val boot = sums[BOOT] ?: return null
        val same = imageSums.withIndex().all { (index, sum) -> (sums[PLACE + index] ?: return null) == sum }
        return when (boot) {
            originalSum -> InstalledState.NONE
            selectorSum -> if (same) InstalledState.CURRENT else InstalledState.OLDER
            else -> InstalledState.UNKNOWN
        }
    }

    companion object {
        const val BOOT = 0x001
        const val PLACE = 0xFC0
        const val PLACE_SECTORS = 32
        const val COPY = 0xFE0

        /** Where the installed firmware keeps its captures and settings; it may write there at any time. */
        val KEPT = 0x180..0x18F
        const val BLANK: Byte = -1
        private const val HEADER_END = 0x468
        private const val SELECTOR_AT = 0x500
        private const val SETTINGS_AT = 0xF00
        private const val BOOT_ADDRESS = 0x60001000
        private const val IK_VECTORS = 0x60002000

        /** IK's boot sector, the same on every pedal seen so far. */
        private const val ORIGINAL_HASH = "ea2f5463be695db2644bdf5ccaab0ca6bcc46b6ad4f4bc2e9e8f74d63568470d"
        private const val ORIGINAL_SUM = 0x4F4A6243
        private const val SELECTOR_SUM = 0x5F7FCEAF
    }
}

enum class InstalledState { NONE, OLDER, CURRENT, UNKNOWN }

/**
 * Installs the NAM firmware next to IK's, or takes it out again. Whatever happens, the pedal's chip can
 * still be reached with the footswitch held while plugging in; a copy of IK's boot sector stays on the pedal
 * for that.
 */
class Installer(private val flash: PedalFlash, private val installation: Installation) {

    /** Everything on the pedal: 16 MB. */
    suspend fun backUp(to: OutputStream, onProgress: (Float) -> Unit) {
        for (sector in 0 until SECTORS) {
            to.write(flash.read(sector))
            if (sector % GROUP == 0) onProgress(sector.toFloat() / SECTORS)
        }
    }

    suspend fun install(onProgress: (Float) -> Unit) = change(onProgress) { original ->
        val image = installation.imageSectors.mapIndexed { index, content -> Installation.PLACE + index to content }
        // The boot sector last: until then, the pedal starts as before.
        image + (Installation.BOOT to installation.bootSector(original))
    }

    /** The program stays, but nothing starts it. */
    suspend fun remove(onProgress: (Float) -> Unit) = change(onProgress) { original -> listOf(Installation.BOOT to original) }

    private suspend fun change(onProgress: (Float) -> Unit, contents: (ByteArray) -> List<Pair<Int, ByteArray>>) {
        val start = flash.read(0)
        if (String(start, 0, 4, Charsets.ISO_8859_1) != "FCFB") throw PedalException("The pedal's memory can't be read properly. Nothing was changed.")
        val boot = flash.read(Installation.BOOT)
        val copy = flash.read(Installation.COPY)
        val original = listOf(boot, copy).firstNotNullOfOrNull(installation::originalOf)
            ?: throw PedalException("This pedal starts in a way the app doesn't know. Nothing was changed.")
        // Blank, or a copy that wasn't finished: flash only goes from ones to zeros.
        val free = copy.indices.all { copy[it].toInt() and original[it].toInt() == original[it].toInt() }
        if (!free) throw PedalException("Something else is where the NAM firmware goes. Nothing was changed.")
        if (!copy.contentEquals(original)) {
            val first = flash.read(Installation.PLACE)
            val ours = first.all { it == Installation.BLANK } || String(first, 0, 4, Charsets.ISO_8859_1) == "NAMI"
            if (!ours) throw PedalException("Something else is where the NAM firmware goes. Nothing was changed.")
        }

        val before = sums { onProgress(0.4f * it) }
        val untouched = copy.all { it == Installation.BLANK } && installation.isOriginal(boot)
        if (untouched && Installation.KEPT.any { before[it] != BLANK_SUM }) {
            val slot = flash.read(Installation.PLACE)
            if (slot.all { it == Installation.BLANK }) throw PedalException("Something else is where the NAM firmware keeps its settings. Nothing was changed.")
        }
        // The checksum of a boot sector doesn't tell which firmware its selector prefers.
        val known = mapOf(Installation.BOOT to boot, Installation.COPY to copy)
        val wanted = (listOf(Installation.COPY to original) + contents(original)).filter { (sector, content) ->
            known[sector]?.contentEquals(content)?.not() ?: (before[sector] != NamCapture.checksum(content))
        }
        if (wanted.isNotEmpty()) flash.unlock()
        wanted.forEachIndexed { index, (sector, content) ->
            flash.write(sector, content)
            onProgress(0.4f + 0.2f * (index + 1) / wanted.size)
        }
        val expected = before.toMutableList().also { for ((sector, content) in wanted) it[sector] = NamCapture.checksum(content) }
        val after = sums { onProgress(0.6f + 0.4f * it) }
        val changed = after.indices.filter { it !in Installation.KEPT && after[it] != expected[it] && !isUnsteady(it) }
        if (changed.isNotEmpty()) throw PedalException("Something is wrong with the pedal's memory (${changed.joinToString { PedalFlash.hex(it) }}). Keep it plugged in and try again.")
    }

    private suspend fun sums(onProgress: (Float) -> Unit): List<Int> = (0 until SECTORS step GROUP).flatMap {
        onProgress(it.toFloat() / SECTORS)
        flash.sums(it)
    }

    /** Where IK's firmware was cut off while writing, a sector can read differently every time. */
    private suspend fun isUnsteady(sector: Int): Boolean {
        val group = sector / GROUP * GROUP
        return List(4) { flash.sums(group)[sector - group] }.distinct().size > 1
    }

    private companion object {
        val BLANK_SUM = NamCapture.checksum(ByteArray(SECTOR) { Installation.BLANK })
    }
}
