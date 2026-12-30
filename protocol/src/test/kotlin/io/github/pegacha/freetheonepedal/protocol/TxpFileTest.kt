package io.github.pegacha.freetheonepedal.protocol

import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class TxpFileTest {
    private val sample get() = javaClass.getResourceAsStream("/made_up.txp")!!.readBytes()

    /** Presets that aren't ours to pass on. The comparison with the editor is skipped without them, see README.md. */
    private fun private(name: String) = File("private/$name").also { assumeTrue("no $it", it.exists()) }.readBytes()

    /** Compares what both mean, passing over the leftover memory after the end of each text. */
    private fun assertSame(path: String, a: ByteArray, x: Value, b: ByteArray, y: Value) {
        when {
            x is Value.Group && y is Value.Group -> {
                assertEquals(path, x.items.size, y.items.size)
                x.items.indices.forEach { assertSame("$path.$it", a, x.items[it], b, y.items[it]) }
            }
            x is Value.Number && y is Value.Number -> assertEquals(path, x.value, y.value)
            x is Value.Real && y is Value.Real -> assertTrue("$path: ${x.value} ${y.value}", abs(x.value - y.value) == 0f)
            x is Value.Bytes && y is Value.Bytes -> {
                assertEquals(path, x.end - x.contentStart, y.end - y.contentStart)
                val size = x.end - x.contentStart
                when {
                    size == 16 || size > 1000 -> Unit // compared apart
                    else -> assertEquals(path, a.text(x), b.text(y))
                }
            }
            else -> throw AssertionError("$path: $x $y")
        }
    }

    private fun ByteArray.content(value: Value) = value.bytes("").let { copyOfRange(it.contentStart, it.end) }

    @Test
    fun `a file becomes what the editor uploads for it`() {
        val upload = private("uk100_upload.bin").let { it.copyOfRange(11, it.size) }
        val imported = TxpFile.read(private("uk100.txp")).at(19).body
        assertEquals(upload.size, imported.size)
        val theirs = readWhole(upload)
        val ours = readWhole(imported)
        assertSame("preset", upload, theirs, imported, ours)

        fun model(root: Value) = (((root as Value.Group).items[2] as Value.Group).items[1] as Value.Group).items
        assertArrayEquals(upload.content(model(theirs)[0]), imported.content(model(ours)[0]))
        val theirData = upload.content(model(theirs)[3])
        val ourData = imported.content(model(ours)[3])
        // The amp and the cabinet, to the last bit.
        assertArrayEquals(theirData.copyOfRange(44, 5240), ourData.copyOfRange(44, 5240))
        assertArrayEquals(theirData.copyOfRange(5416, 13608), ourData.copyOfRange(5416, 13608))
        // The texts, each with its length.
        for ((at, size) in listOf(4 to 33, 5240 to 9, 5260 to 33, 5300 to 65, 5376 to 33, 13608 to 17, 13632 to 17, 13656 to 33, 13696 to 65)) {
            val lengthAt = at + (size + 3) / 4 * 4
            assertEquals("length at $at", theirData[lengthAt], ourData[lengthAt])
            val length = ourData[lengthAt].toInt()
            assertArrayEquals("text at $at", theirData.copyOfRange(at, at + length + 1), ourData.copyOfRange(at, at + length + 1))
        }
        for (at in listOf(0, 5256, 5372)) assertEquals("number at $at", theirData[at], ourData[at])
    }

    @Test
    fun `the sample is the one made here`() = assertArrayEquals(madeUpTxp(), sample)

    @Test
    fun `another file keeps its own settings and origin`() {
        val preset = TxpFile.read(sample)
        assertEquals("Made Up Lead", preset.name)
        assertEquals("Made Up Lead", preset.toneModelName)
        assertEquals("DRIVE", preset.details.character)
        assertEquals(120f, preset.details.tempo)
        assertEquals(5f, preset.details.parameters[Effects.gain.index])
        assertEquals(300f, preset.details.parameters[12])
        assertEquals(360f, preset.details.parameters[90])
        val model = ((readWhole(preset.body) as Value.Group).items[2] as Value.Group).items[1] as Value.Group
        assertEquals(3, model.items[2].number("type"))
        val data = preset.body.content(model.items[3])
        assertEquals("drive, no pedal, 2x12", listOf(1, 0, 1), listOf(data[0], data[5256], data[5372]).map { it.toInt() })
        assertEquals(listOf(0, 0), (model.items[4] as Value.Group).items.take(2).map { it.number("made by") })
        assertEquals("", preset.body.text((((model.items[4] as Value.Group).items[8]) as Value.Group).items[0].bytes("maker")))
    }

    @Test
    fun `an imported file goes to a pedal and comes back the same`() = runTest {
        val pedal = DemoPedal()
        val client = PedalClient(pedal, backgroundScope)
        client.connect()
        val imported = TxpFile.read(sample)
        val kept = mutableListOf<Preset>()
        client.writePreset(imported, 6) { kept += it }
        val stored = client.readPreset(6)
        assertTrue(stored.sameContent(imported))
        assertFalse("the pedal changes parts by itself", stored.body.contentEquals(imported.at(6).body))
        // A changed setting or tone model still shows.
        assertFalse(stored.renamed("Other").sameContent(imported))
        assertFalse(Preset.parse(stored.body.copyOf().also { it[0x2000]++ }).sameContent(imported))
        assertEquals("Modern Tight", kept.single().name)
    }

    @Test
    fun `anything else is refused`() {
        val good = sample
        for (bad in listOf(
            ByteArray(0),
            "hello".toByteArray(),
            "8.AAAAAAAAAAA".toByteArray(),
            good.copyOf(good.size - 100),
            good.copyOf().also { it[10] = '!'.code.toByte() },
            good.copyOf().also { it[6] = if (it[6] == 'A'.code.toByte()) 'B'.code.toByte() else 'A'.code.toByte() },
        )) {
            assertThrows(LayoutException::class.java) { TxpFile.read(bad) }
        }
    }
}
