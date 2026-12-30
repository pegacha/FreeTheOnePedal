package io.github.pegacha.freetheonepedal.nam

import io.github.pegacha.freetheonepedal.protocol.LayoutException
import io.github.pegacha.freetheonepedal.protocol.PedalException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The USB reports of the loader in the pedal's chip. */
interface LoaderReports {
    /** [report] starts with its number. */
    fun write(report: ByteArray)

    /** The next answer, starting with its number, or null if none comes in time. */
    fun read(timeoutMillis: Int): ByteArray?
}

/** A firmware file (ELF) made to run from the pedal's memory. */
class RamFirmware private constructor(private val entry: Int, val code: ByteArray, private val memorySize: Int) {

    /** What tells the chip's loader where the program starts. */
    val startTable: ByteArray
        get() = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            listOf(TABLE_TAG, entry, 0, 0, TABLE + 0x20, TABLE, 0, 0, BASE, (memorySize + 15) and 15.inv(), 0).forEach(::putInt)
        }.array()

    companion object {
        const val BASE = 0x20000000
        const val TABLE = 0x2001D000
        private const val TABLE_TAG = 0x412000D1
        private const val ARM = 40

        fun parse(elf: ByteArray): RamFirmware {
            val data = ByteBuffer.wrap(elf).order(ByteOrder.LITTLE_ENDIAN)
            fun check(ok: Boolean) {
                if (!ok) throw LayoutException("not a firmware for this pedal")
            }
            check(elf.size >= 52 && data.getInt(0) == 0x464C457F && elf[4] == 1.toByte() && elf[5] == 1.toByte() && data.getShort(18).toInt() == ARM)
            val entry = data.getInt(0x18)
            val headers = data.getInt(0x1C)
            val headerSize = data.getShort(0x2A).toInt()
            val count = data.getShort(0x2C).toInt()
            check(headers > 0 && headerSize >= 32 && count >= 0 && headers.toLong() + headerSize.toLong() * count <= elf.size)
            val start = (0 until count).map { headers + it * headerSize }
                .filter { data.getInt(it) == 1 && data.getInt(it + 8) == BASE }
                .also { check(it.size == 1) }.single()
            val offset = data.getInt(start + 4)
            val size = data.getInt(start + 16)
            val memory = data.getInt(start + 20)
            check(size in 1..memory && memory <= TABLE - BASE && offset >= 0 && offset.toLong() + size <= elf.size)
            check(entry and 1 == 1 && entry - 1 >= BASE && entry - 1 < BASE + size)
            return RamFirmware(entry, elf.copyOfRange(offset, offset + size), memory)
        }
    }
}

/**
 * Starts a firmware from the pedal's memory through the loader in its chip (NXP's Serial Download
 * Protocol). It only writes to memory that is empty again without power: what is stored on the pedal
 * stays as it is.
 */
class Loader(private val reports: LoaderReports) {

    fun start(firmware: RamFirmware) {
        writeMemory(RamFirmware.BASE, firmware.code)
        writeMemory(RamFirmware.TABLE, firmware.startTable)
        command(JUMP, RamFirmware.TABLE, 0)
        // The chip hands over this last answer before it starts the program. Some never do.
        reports.read(250)
    }

    private fun writeMemory(address: Int, data: ByteArray) {
        command(WRITE_FILE, address, data.size)
        for (start in data.indices step CHUNK) {
            val report = ByteArray(1 + CHUNK)
            report[0] = 2
            data.copyInto(report, 1, start, minOf(start + CHUNK, data.size))
            reports.write(report)
        }
        answer()
        val result = answer()
        if (result.size < 5 || (1..4).any { result[it] != WRITTEN }) throw PedalException("The pedal's loader refused the firmware. Unplug the pedal and plug it in again.")
    }

    private fun answer(): ByteArray = reports.read(3000)
        ?: throw PedalException("The pedal's loader doesn't answer. Unplug the pedal and plug it in again.")

    private fun command(code: Byte, address: Int, size: Int) {
        val report = ByteBuffer.allocate(17)
        report.put(1).put(code).put(code).putInt(address).put(0).putInt(size)
        reports.write(report.array())
    }

    companion object {
        /** Makes IK's firmware restart into the chip's loader. A power cycle undoes it. */
        val ENTER = byteArrayOf(
            0x7E, 0xB9.toByte(), 0x03, 0x01, 0x82.toByte(), 0x03, 0x00, 0x80.toByte(), 0x0B, 0x01,
            0xB9.toByte(), 0x01, 0x01, 0x5E, 0x38, 0x7E,
        )
        private const val WRITE_FILE: Byte = 0x04
        private const val JUMP: Byte = 0x0B
        private const val CHUNK = 1024
        private const val WRITTEN: Byte = 0x88.toByte()
    }
}
