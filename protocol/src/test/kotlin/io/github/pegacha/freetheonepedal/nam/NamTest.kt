package io.github.pegacha.freetheonepedal.nam

import io.github.pegacha.freetheonepedal.protocol.LayoutException
import io.github.pegacha.freetheonepedal.protocol.PedalException
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NamTest {
    private val example = NamTest::class.java.classLoader!!.getResourceAsStream("a2_example.nam")!!.readBytes()
    private val elf = File("../app/src/main/assets/nam.elf").readBytes()

    @Test
    fun `an A2 file becomes the same bytes as with the firmware's own tool`() {
        val capture = NamCapture.read(example)
        assertEquals(7484, capture.payload.size)
        // Both from capture_protocol.py in tonex-one-cfw, given the same file.
        assertEquals(0x5AAD39E2, NamCapture.checksum(capture.payload))
        assertEquals(0x4786100F, NamCapture.checksum(capture.description("A2")))
    }

    @Test
    fun `files the pedal can't run are refused, saying why`() {
        fun problem(text: String) = assertThrows(LayoutException::class.java) { NamCapture.read(text.toByteArray()) }.message!!
        assertEquals("not a NAM file", problem("TXP"))
        assertEquals("not a NAM file", problem("[1,2]"))
        assertEquals("not a NAM file", problem("""{"name":"x"}"""))
        assertTrue("A2-Lite" in problem("""{"architecture":"LSTM","config":{},"weights":[],"sample_rate":48000}"""))
        assertTrue("48 kHz" in problem(example.decodeToString().replace("48000", "44100")))
        assertTrue("too heavy" in problem("""{"architecture":"WaveNet","config":{"layers":[{"channels":8}]},"weights":[]}"""))
    }

    @Test
    fun `the start table is the one the firmware's own loader writes`() {
        val firmware = RamFirmware.parse(elf)
        assertEquals(105764, firmware.code.size)
        val table = ByteBuffer.wrap(firmware.startTable).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(
            listOf(0x412000D1, 0x20000401, 0, 0, 0x2001D020, 0x2001D000, 0, 0, 0x20000000, 118400, 0),
            List(11) { table.getInt() },
        )
        assertThrows(LayoutException::class.java) { RamFirmware.parse(example) }
        assertThrows(LayoutException::class.java) { RamFirmware.parse(elf.copyOf(5000)) }
    }

    private class Reports(answers: List<ByteArray>) : LoaderReports {
        val written = mutableListOf<ByteArray>()
        private val left = ArrayDeque(answers)
        override fun write(report: ByteArray) {
            written += report
        }
        override fun read(timeoutMillis: Int) = left.removeFirstOrNull()
    }

    private val hab = byteArrayOf(3, 0x56, 0x78, 0x78, 0x56)
    private val done = byteArrayOf(4) + ByteArray(64) { 0x88.toByte() }

    @Test
    fun `the loader only ever writes to memory`() {
        val firmware = RamFirmware.parse(elf)
        val reports = Reports(listOf(hab, done, hab, done, hab))
        Loader(reports).start(firmware)
        val commands = reports.written.filter { it[0] == 1.toByte() }.map { it.copyOf(12).toList() }
        fun bytes(vararg values: Int) = values.map { it.toByte() }
        assertEquals(
            listOf(
                bytes(1, 4, 4, 0x20, 0, 0, 0, 0, 0, 1, 0x9D, 0x24),
                bytes(1, 4, 4, 0x20, 1, 0xD0, 0, 0, 0, 0, 0, 44),
                bytes(1, 0x0B, 0x0B, 0x20, 1, 0xD0, 0, 0, 0, 0, 0, 0),
            ),
            commands,
        )
        val data = reports.written.filter { it[0] == 2.toByte() }
        assertTrue(data.all { it.size == 1025 })
        val sent = data.dropLast(1).flatMap { it.drop(1) }.take(firmware.code.size).toByteArray()
        assertArrayEquals(firmware.code, sent)
    }

    @Test
    fun `a loader that refuses or stays silent is noticed before the jump`() {
        for (answers in listOf(emptyList(), listOf(hab, byteArrayOf(4, 0, 0, 0, 0)))) {
            val reports = Reports(answers)
            assertThrows(PedalException::class.java) { Loader(reports).start(RamFirmware.parse(elf)) }
            assertFalse(reports.written.any { it[0] == 1.toByte() && it[1] == 0x0B.toByte() })
        }
    }

    private fun connected(block: suspend TestScope.(NamClient, DemoNam) -> Unit) = runTest {
        val pedal = DemoNam()
        val client = NamClient(pedal, backgroundScope)
        client.connect()
        block(client, pedal)
    }

    @Test
    fun `starts silent with the pedal's controls on, and never asks to store anything`() = connected { client, pedal ->
        val status = client.status.value
        assertTrue(status.ready)
        assertFalse(status.sound)
        assertNull(status.mode)
        assertEquals(-12f, status.volume)
        assertEquals("!O0", pedal.commands.first { it.startsWith("!O") })
        assertTrue("!sCT1" in pedal.commands && "!z999" in pedal.commands)
        client.load(0, NamCapture.read(example), "One")
        client.setSound(true)
        assertTrue(client.status.value.sound)
        assertFalse(pedal.commands.any { it.startsWith("!sPS") || it.startsWith("!sBT") && it != "!sBTS" })
    }

    @Test
    fun `coming back to a playing pedal doesn't interrupt it`() = connected { client, pedal ->
        client.load(0, NamCapture.read(example), "One")
        client.disconnect()
        pedal.commands.clear()
        client.connect()
        assertEquals("One", client.status.value.slots[0].name)
        assertFalse(pedal.commands.any { it.startsWith("!O") || it.startsWith("!~") })
    }

    @Test
    fun `the first capture plays, the second waits to be chosen`() = connected { client, _ ->
        client.load(1, NamCapture.read(example), "Größe with a name much longer than fits")
        assertEquals("Gr??e with a name much longer th", client.status.value.slots[1].name)
        assertEquals(NamMode.B, client.status.value.mode)
        assertThrows(PedalException::class.java) { kotlinx.coroutines.runBlocking { client.setMode(NamMode.BOTH) } }
        client.load(0, NamCapture.read(example), "Two")
        assertEquals(NamMode.B, client.status.value.mode)
        client.setMode(NamMode.BOTH)
        assertEquals(NamMode.BOTH, client.status.value.mode)
    }

    @Test
    fun `a moved slider sends its last value`() = connected { client, pedal ->
        val bass = NamSettings.amp(0)[2]
        listOf(-1f, -2f, -3.5f).forEach { client.setValue(bass.id, bass.toWire(it)) }
        assertEquals(-3.5f, bass.fromWire(client.status.value.settings.getValue(bass.id)))
        advanceTimeBy(200)
        assertEquals("!#12ffdd", pedal.commands.last { it.startsWith("!#") })
    }

    @Test
    fun `cabinets come out as with the firmware's own tool`() {
        for (name in listOf("mono48", "stereo44")) {
            fun file(end: String) = NamTest::class.java.classLoader!!.getResourceAsStream("cab_$name.$end")!!.readBytes()
            val expected = ByteBuffer.wrap(file("nir")).order(ByteOrder.LITTLE_ENDIAN)
            val made = ByteBuffer.wrap(Cabinet.read(file("wav")).payload("Cab")).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(expected.capacity(), made.capacity())
            for (at in 0 until 40 step 4) assertEquals(expected.getInt(at), made.getInt(at))
            for (at in 40 until made.capacity() step 4) assertEquals(expected.getFloat(at), made.getFloat(at), 2e-6f)
        }
        assertThrows(LayoutException::class.java) { Cabinet.read(example) }
    }

    @Test
    fun `a capture goes in and out`() = connected { client, _ ->
        client.load(1, NamCapture.read(example), "Mine")
        assertEquals("Mine", client.status.value.slots[1].name)
        client.remove(1)
        assertNull(client.status.value.slots[1].name)
    }

    @Test
    fun `both captures can be made as loud`() = connected { client, _ ->
        client.load(0, NamCapture.read(example), "Quiet")
        assertNull(client.matchingLevels())
        val louder = example.decodeToString().replace(Regex("\"loudness\":\\s*-[0-9.]+"), "\"loudness\": -12.5")
        client.load(1, NamCapture.read(louder.toByteArray()), "Loud")
        val quiet = client.status.value.slots[0].loudness!!
        assertEquals(-12.5f, client.status.value.slots[1].loudness!!, 0.01f)
        val levels = client.matchingLevels()!!
        assertEquals(0f, levels[0], 0f)
        assertEquals(quiet + 12.5f, levels[1], 0.01f)
        client.setLevels(levels)
        assertEquals(NamSettings.level(1).toWire(levels[1]), client.status.value.settings[0x18])
        assertEquals(0, client.status.value.settings[0x10])
    }

    @Test
    fun `a cabinet goes in and out`() = connected { client, _ ->
        val wav = NamTest::class.java.classLoader!!.getResourceAsStream("cab_mono48.wav")!!.readBytes()
        client.loadCabinet(1, Cabinet.read(wav), "V30")
        assertEquals(listOf(null, "V30"), client.status.value.slots.map { it.cabinet })
        client.setCabinetOn(true)
        assertEquals(1, client.status.value.settings[NamSettings.CABINET])
        client.removeCabinet(1)
        assertNull(client.status.value.slots[1].cabinet)
    }

    @Test
    fun `the tuner tells what it hears`() = connected { client, _ ->
        client.setTuner(true)
        assertTrue(client.status.value.tuning)
        assertEquals(81.9f, client.status.value.pitch)
        client.setTuner(false)
        assertFalse(client.status.value.tuning)
        val note = Note.of(81.9f, 440f)
        assertEquals("E" to 2, note.name to note.octave)
        assertEquals(-10.7f, note.cents, 0.1f)
    }

    @Test
    fun `the phone finds the same pitch`() {
        for (hz in listOf(30.87f, 82.41f, 110f, 146.8f, 196f, 246.9f, 331f, 659.3f)) {
            val finder = PitchFinder()
            finder.hear(FloatArray(12000) { i -> listOf(0.3f, 1f, 0.5f).withIndex().sumOf { (k, a) -> 0.05 * a * kotlin.math.sin(2 * Math.PI * hz * (k + 1) * i / 48000) }.toFloat() })
            assertEquals(hz, finder.find()!!, hz * 0.0006f)
        }
        assertNull(PitchFinder().apply { hear(FloatArray(12000)) }.find())
    }

    @Test
    fun `as loud as the playing allows`() {
        val loudest = Loudest()
        var level = 0f
        var now = 0L
        var highest = -120f
        // [bare] is the peak without output level and knob.
        fun play(bare: Float, volume: Float, times: Int) = repeat(times) {
            now += 50
            val output = minOf(0f, bare + level + volume)
            highest = maxOf(highest, output)
            loudest.hear(output, volume, level, now)?.let {
                assertTrue(it <= level + 1)
                level = it
                loudest.settle(now)
            }
        }
        play(-70f, 6f, 200)
        assertEquals("hum isn't playing", 0f, level, 0f)
        assertEquals(0f, loudest.progress, 0f)
        play(-20f, 0f, 20)
        assertEquals(0.15f, loudest.progress, 0.01f)
        assertEquals(0f, level, 0f)
        play(-20f, 0f, 60)
        assertTrue("${loudest.progress}", loudest.progress in 0.35f..0.9f)
        play(-20f, 0f, 200)
        assertEquals("room for the knob is kept", 12f, level, 0.1f)
        assertEquals(1f, loudest.progress, 0f)
        play(-20f, 6f, 200)
        assertEquals(-2f, highest, 0.1f)
        assertEquals(12f, level, 0.1f)
        play(-30f, 6f, 200)
        assertEquals("softer playing isn't lifted", 12f, level, 0.1f)
        play(-15f, 6f, 20)
        assertTrue("$level", level in 5f..7.1f)
        loudest.restart(now)
        play(-28f, 6f, 400)
        assertEquals(18f, level, 0f)
    }

    @Test
    fun `finds the input gain from playing`() = connected { client, pedal ->
        suspend fun find(guitar: Int): Pair<Int, List<Float>> {
            val progress = mutableListOf<Float>()
            pedal.guitar = guitar
            val found = backgroundScope.async { client.findInputGain { progress += it } }
            while (!found.isCompleted) {
                delay(50)
                pedal.meter()
            }
            return found.await() to progress
        }
        client.setSound(true)
        assertEquals(0, client.status.value.inputGain)
        // Peaks at -22 dB.
        val (gain, progress) = find(0x0A0000)
        assertEquals(12, gain)
        assertEquals(12, client.status.value.inputGain)
        assertEquals(1f, progress.last(), 0f)
        assertEquals(progress.sorted(), progress)
        assertTrue(client.status.value.sound)
        assertEquals("!W0462", pedal.commands.last { it.startsWith("!W") })
        // Much hotter: it clips, and comes down until it doesn't. 0x700000 is -1.2 dB without gain.
        assertEquals(-6, find(0x700000).first)
        client.setInputGain(0)
        assertEquals("!W0422", pedal.commands.last { it.startsWith("!W") })
        // Hum isn't playing.
        pedal.guitar = 0x1000
        val waiting = backgroundScope.async { client.findInputGain {} }
        repeat(300) { delay(50); pedal.meter() }
        assertFalse(waiting.isCompleted)
        waiting.cancel()
        assertEquals(0, client.status.value.inputGain)
    }

    @Test
    fun `drops the tuning and tells the load`() = connected { client, pedal ->
        assertEquals(0, client.status.value.settings[NamSettings.DROP])
        client.setValue(NamSettings.DROP, 2)
        delay(200)
        assertEquals("!#620002", pedal.commands.last { it.startsWith("!#") })
        assertEquals(2, client.status.value.settings[NamSettings.DROP])
        assertEquals(2, client.sceneSettings()[NamSettings.DROP])
        client.measureLoad()
        assertEquals(37 to 43, client.status.value.load)
    }

    @Test
    fun `each capture has its own effects`() = runBlocking {
        val ids = NamSettings.effects.filter { it.switch != NamSettings.CABINET }.flatMap { effect -> effect.settings.map { it.id } + effect.switch } + NamSettings.EQ_POSITION
        assertEquals(51, ids.toSet().size)
        for (id in ids) {
            assertEquals(true, NamSettings.isEffect(id) && NamSettings.isEffect(NamSettings.twin(id)))
            assertEquals(id, NamSettings.base(NamSettings.twin(id)))
        }
        for (id in listOf(0x10, 0x1C, 0x58, 0x5B, 0x60, 0x62, 0x66)) assertEquals(false, NamSettings.isEffect(id))

        // Saved when both shared theirs: neither changes. Then only B.
        val new = NamClient(DemoNam(), this).apply { connect() }
        new.applySettings(mapOf(0x20 to 1, 0x21 to -48))
        assertEquals(listOf(1, 1, -48, -48), listOf(0x20, 0x90, 0x21, 0x91).map { new.status.value.settings[it] })
        new.applySettings(mapOf(0x20 to 1, 0x90 to 0))
        assertEquals(listOf(1, 0), listOf(0x20, 0x90).map { new.status.value.settings[it] })
        val own = NamSettings.effects(1, new.status.value.settings.keys)
        assertEquals(listOf(0x90, 0x91), own.first().let { listOf(it.switch, it.settings.first().id) })
        assertEquals(NamSettings.CABINET, own.first { it.name == "Cabinet" }.switch)
        new.disconnect()

        // An older firmware has one set, for both.
        val old = NamClient(DemoNam(shared = true), this).apply { connect() }
        old.applySettings(mapOf(0x20 to 1, 0x90 to 0))
        assertEquals(1, old.status.value.settings[0x20])
        assertEquals(null, old.status.value.settings[0x90])
        assertEquals(0x20, NamSettings.effects(1, old.status.value.settings.keys).first().switch)
        old.disconnect()
    }

    @Test
    fun `sets the gate just above the noise`() = connected { client, pedal ->
        suspend fun find(slot: Int, guitar: (Int) -> Int): Pair<Int, List<Float>> {
            val progress = mutableListOf<Float>()
            val found = backgroundScope.async { client.findGate(slot) { progress += it } }
            var reading = 0
            while (!found.isCompleted) {
                delay(50)
                pedal.guitar = guitar(reading++)
                pedal.meter()
            }
            return found.await() to progress
        }
        // Peaks at -66 dB, a little up and down, with a click. It closes at 6 below, and has 2 to spare.
        val (threshold, progress) = find(0) { if (it == 60) 0x100000 else 0x1060 - it % 7 * 100 }
        assertEquals(-58, threshold)
        assertEquals(listOf(1, -58), listOf(0x20, 0x21).map { client.status.value.settings[it] })
        assertEquals(listOf(0, -60), listOf(0x90, 0x91).map { client.status.value.settings[it] })
        assertEquals(progress.sorted(), progress)
        assertEquals(1f, progress.last(), 0f)
        // For B, after some playing: only what follows it counts.
        val (other, again) = find(1) { if (it in 30..50) 0x200000 else 0x2100 }
        assertEquals(-51, other)
        assertEquals(2, again.count { it == 0f })
        assertEquals(listOf(-58, 1, -51), listOf(0x21, 0x90, 0x91).map { client.status.value.settings[it] })
        // As far as it goes.
        assertEquals(-20, find(0) { 0x0A0000 }.first)
        assertEquals(-90, find(0) { 0 }.first)
    }

    @Test
    fun `asks again if the pedal missed the first question`() = runTest {
        val pedal = DemoNam(installed = true).apply { deafTo = 2 }
        val client = NamClient(pedal, backgroundScope)
        client.connect()
        assertTrue(client.status.value.ready)
        assertEquals(3, pedal.commands.count { it == "!sCTS" } - 1)
        val deaf = NamClient(DemoNam().apply { deafTo = 1000 }, backgroundScope)
        assertEquals("The pedal didn't answer", runCatching { deaf.connect() }.exceptionOrNull()?.message)
    }
}
