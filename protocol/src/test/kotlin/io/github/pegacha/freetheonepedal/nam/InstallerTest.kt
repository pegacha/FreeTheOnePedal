package io.github.pegacha.freetheonepedal.nam

import io.github.pegacha.freetheonepedal.protocol.PedalException
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeNotNull
import org.junit.Test

class InstallerTest {
    private val assets = File("../app/src/main/assets")
    private val firmware = RamFirmware.parse(File(assets, "nam.elf").readBytes())
    private val selector = File(assets, "selector.bin").readBytes()
    private val pedal = DemoFlash()
    private val installation = Installation(firmware, selector, pedal.original)

    private suspend fun <T> on(block: suspend (Installer) -> T): T {
        pedal.restarted()
        return running(block)
    }

    private suspend fun <T> running(block: suspend (Installer) -> T): T {
        val flash = PedalFlash(DemoNam(flash = pedal))
        assertTrue(flash.open())
        return block(Installer(flash, installation)).also { flash.close() }
    }

    private suspend fun problem(block: suspend () -> Unit): String {
        try {
            block()
        } catch (e: PedalException) {
            return e.message!!
        }
        fail("went through")
        return ""
    }

    private fun sums() = (0 until PedalFlash.SECTORS).associateWith { NamCapture.checksum(pedal[it]) }

    @Test
    fun `installs, updates and removes, and touches nothing else`() = runTest {
        val before = pedal.all()
        assertEquals(InstalledState.NONE, installation.state(sums()))
        on { it.install {} }
        assertEquals(InstalledState.CURRENT, installation.state(sums()))
        val mine = setOf(Installation.BOOT, Installation.COPY) + (Installation.PLACE until Installation.PLACE + Installation.PLACE_SECTORS)
        assertEquals("the boot sector is the last", Installation.BOOT, pedal.written.last())
        assertTrue(pedal.written.all { it in mine })
        assertEquals(before - mine, pedal.all() - mine)
        assertArrayEquals(installation.image, (0 until 32).fold(ByteArray(0)) { all, index -> all + pedal[Installation.PLACE + index] })

        pedal.written.clear()
        on { it.install {} }
        assertEquals("nothing to do", emptyList<Int>(), pedal.written)
        pedal[Installation.PLACE + 3] = ByteArray(PedalFlash.SECTOR)
        pedal[Installation.KEPT.first] = ByteArray(PedalFlash.SECTOR)
        assertEquals(InstalledState.OLDER, installation.state(sums()))
        on { it.install {} }
        assertEquals("only what differs", listOf(Installation.PLACE + 3), pedal.written)

        on { it.remove {} }
        assertArrayEquals(pedal.original, pedal[Installation.BOOT])
        assertEquals(InstalledState.NONE, installation.state(sums()))
        on { it.install {} }
        assertTrue(pedal.startsNam)
    }

    @Test
    fun `without the copy, the original comes out of the changed sector`() = runTest {
        // As installed with the tools of tonex-one-cfw.
        on { it.install {} }
        pedal[Installation.COPY] = ByteArray(PedalFlash.SECTOR) { -1 }
        on { it.remove {} }
        assertArrayEquals(pedal.original, pedal[Installation.BOOT])
        assertArrayEquals(pedal.original, pedal[Installation.COPY])
    }

    @Test
    fun `power can go at any sector`() = runTest {
        for (removing in listOf(false, true)) {
            var cut = 0
            while (true) {
                val before = pedal[Installation.BOOT]
                pedal.restarted()
                pedal.writesLeft = cut++
                val done = try {
                    running { if (removing) it.remove {} else it.install {} }
                    true
                } catch (e: PedalException) {
                    assertEquals("The pedal was unplugged", e.message)
                    false
                }
                if (done) break
                val boot = pedal[Installation.BOOT]
                assertTrue(boot.contentEquals(before) || pedal[Installation.COPY].contentEquals(pedal.original))
                // Both ways out work from wherever it stopped.
                val left = (Installation.PLACE..Installation.COPY).associateWith { pedal[it] } + (Installation.BOOT to boot)
                on { it.remove {} }
                assertArrayEquals(pedal.original, pedal[Installation.BOOT])
                left.forEach { (sector, content) -> pedal[sector] = content }
                on { it.install {} }
                assertTrue(pedal.startsNam)
                left.forEach { (sector, content) -> pedal[sector] = content }
            }
            assertEquals(!removing, pedal.startsNam)
            assertTrue(cut > 1)
            on { it.install {} }
        }
    }

    @Test
    fun `an unknown pedal stays as it is`() = runTest {
        suspend fun refused(vararg changes: Pair<Int, ByteArray>) {
            val old = changes.map { (sector, _) -> sector to pedal[sector] }
            changes.forEach { (sector, content) -> pedal[sector] = content }
            assertTrue("Nothing was changed" in problem { on { it.install {} } })
            assertEquals(emptyList<Int>(), pedal.written)
            old.forEach { (sector, content) -> pedal[sector] = content }
        }
        val other = ByteArray(PedalFlash.SECTOR) { it.toByte() }
        refused(0 to ByteArray(PedalFlash.SECTOR) { 0xDD.toByte() })
        refused(Installation.BOOT to pedal.original.copyOf().also { it[100]++ })
        refused(Installation.COPY to other)
        refused(Installation.PLACE to other)
        refused(Installation.KEPT.last to other)
        on { it.install {} }
    }

    @Test
    fun `failures are told, and a damaged transfer is repeated`() = runTest {
        pedal.failure = "erase"
        assertEquals("The pedal didn't take it (erase)", problem { on { it.install {} } })
        assertArrayEquals(pedal.original, pedal[Installation.BOOT])
        pedal.failure = null
        pedal.garbled = 2
        on { it.install {} }
        assertTrue(pedal.startsNam)
        pedal.garbled = 100
        assertEquals("The pedal couldn't read its memory. Try again.", problem { on { it.remove {} } })
    }

    @Test
    fun `a backup is everything on the pedal`() = runTest {
        val file = ByteArrayOutputStream()
        pedal.garbled = 1
        on { it.backUp(file) {} }
        val content = file.toByteArray()
        assertEquals(1 shl 24, content.size)
        for (sector in 0 until PedalFlash.SECTORS) {
            assertTrue(content.copyOfRange(sector * PedalFlash.SECTOR, (sector + 1) * PedalFlash.SECTOR).contentEquals(pedal[sector]))
        }
    }

    @Test
    fun `an unknown boot sector has no original`() = assertNull(installation.originalOf(ByteArray(PedalFlash.SECTOR)))

    /** With BOOT_SECTORS set to a folder with a real pedal's sectors, which aren't ours to publish, made by the tools of tonex-one-cfw. */
    @Test
    fun `real sectors come out as with the firmware's own tools`() {
        val folder = System.getenv("BOOT_SECTORS")
        assumeNotNull(folder)
        val real = Installation(firmware, selector)
        val original = File(folder, "original.bin").readBytes()
        val changed = File(folder, "nam.bin").readBytes()
        assertArrayEquals(changed, real.bootSector(original))
        assertArrayEquals(original, real.originalOf(changed))
        val image = File(folder, "nam-a.bin").readBytes()
        assertArrayEquals(image, real.image.copyOf(image.size))
        assertTrue(real.image.drop(image.size).all { it == Installation.BLANK })
        fun state(boot: ByteArray) = real.state(mapOf(1 to NamCapture.checksum(boot)) + real.imageSectors.mapIndexed { i, s -> Installation.PLACE + i to NamCapture.checksum(s) })
        assertEquals(listOf(InstalledState.NONE, InstalledState.CURRENT), listOf(state(original), state(changed)))
        assertEquals("dd626b387f6321b026271e7b5a073fdeda185d5897041f85cf0bc4fae4c85dfa", MessageDigest.getInstance("SHA-256").digest(selector).joinToString("") { "%02x".format(it) })
    }
}
