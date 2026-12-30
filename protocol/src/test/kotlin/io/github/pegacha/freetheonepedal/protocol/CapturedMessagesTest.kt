package io.github.pegacha.freetheonepedal.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Against messages captured from real pedals. */
class CapturedMessagesTest {

    private fun captured(name: String) = Message.parse(javaClass.getResourceAsStream("/${name}_payload.bin")!!.readBytes())!!
    private fun hex(text: String) = text.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()
    private val state get() = PedalState.parse(captured("state").body)

    @Test
    fun `requests are byte for byte those of the reference projects`() {
        assertArrayEquals(hex("7E B9 03 00 82 04 00 80 0B 01 B9 02 02 0B 17 8C 7E"), frame(Requests.hello()))
        assertArrayEquals(hex("7E B9 03 00 82 06 00 80 0B 03 B9 02 81 06 03 0B 44 66 7E"), frame(Requests.state()))
        assertArrayEquals(hex("7E B9 03 81 00 03 82 06 00 80 0B 03 B9 04 0B 01 00 00 C8 27 7E"), frame(Requests.presetDetails(0)))
        assertArrayEquals(hex("B9 03 81 09 03 82 0A 00 80 0B 03 B9 04 02 00 15 88 33 33 03 41"), Requests.setValue(ValueKey.parameter(21), 8.2f))
        assertArrayEquals(hex("B9 03 81 0D 03 82 05 00 80 0B 03 B9 03 03 00 00"), Requests.masterVolume())
        val body = state.body
        assertArrayEquals(hex("B9 03 81 06 03 82 9B 00 80 0B 03") + body, Requests.setState(body))
        assertArrayEquals(hex("B9 03 81 03 03 82 94 76 80 0B 03"), Requests.setPreset(ByteArray(30356)).copyOf(11))
    }

    @Test
    fun `the answer to hello has the firmware version`() {
        val payload = Deframer().add(
            hex(
                "7E B9 03 02 2B 0B B9 07 00 80 C7 B9 03 02 01 00 B9 03 01 03 0F BC 14 6B 8D C2 72 D6 FA 9B 73 06 " +
                    "A3 3D D9 08 13 CD 0E FD 09 78 36 82 1B 45 0F 00 00 F0 F3 7E",
            ),
        ).single()
        val message = Message.parse(payload)!!
        assertEquals(Message.HELLO, message.type)
        assertEquals("1.3.15", parseFirmware(message.body))
    }

    @Test
    fun `the state is understood whole`() {
        val state = state
        assertEquals(Slot.B, state.activeSlot)
        assertEquals(listOf(0, 12, 10), Slot.entries.map(state::presetIn))
        assertEquals(12, state.activePreset)
        assertEquals(440, state.tuningReference)
        assertEquals(53.05f, state.tempo, 0.01f)
        assertEquals(0f, state.inputTrim, 0f)
        assertTrue(state.directMonitor)
        assertFalse(state.stompMode || state.bypass || state.cabBypass || state.tunerThru || state.tempoFromPreset)
        assertEquals(LedColor(17, 0, 0), state.colors[0])
        assertEquals(LedColor(159, 255, 0), state.colors[6])
    }

    @Test
    fun `changing the state touches only what was asked`() {
        val before = state
        fun changedBytes(after: PedalState): Int {
            assertEquals(before.body.size, after.body.size)
            return before.body.indices.count { before.body[it] != after.body[it] }
        }
        assertEquals(1, changedBytes(before.withActiveSlot(Slot.A)))
        assertEquals(2, changedBytes(before.withActiveSlot(Slot.STOMP)))
        assertEquals(1, changedBytes(before.withPreset(Slot.STOMP, 19)))
        assertEquals(19, before.withPreset(Slot.STOMP, 19).presetIn(Slot.STOMP))
        assertEquals(442, before.withTuningReference(442).tuningReference)
        assertEquals(15f, before.withInputTrim(99f).inputTrim, 0f)
        assertEquals(before, before.withActiveSlot(Slot.A).withActiveSlot(Slot.B))
        assertEquals(before, before.withColors(before.colors))
    }

    @Test
    fun `colours can take a different number of bytes`() {
        val before = state
        val after = before.withColor(0, LedColor(255, 128, 127))
        assertEquals(before.body.size + 2, after.body.size)
        assertEquals(LedColor(255, 128, 127), after.colors[0])
        assertEquals(before, after.withColor(0, before.colors[0]))
        assertEquals(before.tempo, after.tempo, 0f)
    }

    @Test
    fun `leaving stomp mode turns bypass off`() {
        val bypassed = state.withActiveSlot(Slot.STOMP).withBypass(true)
        assertTrue(bypassed.bypass && bypassed.stompMode)
        val back = bypassed.withActiveSlot(Slot.A)
        assertFalse(back.bypass || back.stompMode)
    }

    @Test
    fun `a state with anything extra is refused`() {
        assertThrows(LayoutException::class.java) { PedalState.parse(state.body + 0) }
        assertThrows(LayoutException::class.java) { PedalState.parse(state.body.copyOf(150)) }
    }

    @Test
    fun `preset details are understood`() {
        val details = PresetDetails.parse(captured("preset_details").body)
        assertEquals(12, details.index)
        assertEquals("Clean Amp", details.name)
        assertEquals("CLEAN", details.character)
        assertEquals(120f, details.tempo, 0f)
        assertEquals(PARAMETER_COUNT, details.parameters.size)
        assertEquals(6f, details.parameters[Effects.gain.index], 0f)
        assertEquals("Plate", Effects.all.single { it.id == Effect.Id.REVERB }.currentModel(details.parameters)?.name)
    }

    @Test
    fun `a real preset's values are within the ranges offered`() {
        val values = PresetDetails.parse(captured("preset_details").body).parameters
        for (effect in Effects.all) {
            for (parameter in effect.parameters + effect.models.flatMap { it.parameters }) {
                val value = values[parameter.index]
                when (parameter) {
                    is Parameter.Range -> assertTrue("${effect.name} $parameter: $value", value in parameter.min..parameter.max)
                    is Parameter.Choice -> assertTrue("$parameter: $value", value.toInt() in parameter.options.indices)
                    is Parameter.Switch -> assertTrue("$parameter: $value", value == 0f || value == 1f)
                }
            }
        }
    }

    @Test
    fun `no parameter is used twice`() {
        val used = Effects.all.flatMap { effect ->
            listOfNotNull(effect.enable, effect.post, effect.model) + effect.parameters +
                effect.models.flatMap { it.parameters + listOfNotNull(it.sync, it.division) }
        }.map { it.index }
        assertEquals(used.size, used.toSet().size)
        // All but three: 19 and 23, unknown, and 25, the VIR cabinet.
        assertEquals((0 until PARAMETER_COUNT).toSet() - setOf(19, 23, 25), used.toSet())
    }

    @Test
    fun `the master volume is told apart from parameters`() {
        val value = SingleValue.parse(captured("param_changed").body)
        assertEquals(ValueKey.MasterVolume, value.key)
        assertEquals(6.5f, value.value, 0f)
    }

    @Test
    fun `frames survive being split, joined and damaged`() {
        val payload = ByteArray(600) { it.toByte() }
        val wire = frame(payload)
        val deframer = Deframer()
        assertArrayEquals(payload, wire.toList().chunked(7).flatMap { deframer.add(it.toByteArray()) }.single())
        assertEquals(2, deframer.add(wire + wire).size)
        // One flag shared by two frames.
        assertEquals(2, deframer.add(wire + wire.copyOfRange(1, wire.size)).size)
        val damaged = wire.copyOf().also { it[100] = (it[100] + 1).toByte() }
        assertArrayEquals(payload, deframer.add(damaged + wire).single())
    }

    @Test
    fun `random bytes never do worse than fail to parse`() {
        val random = java.util.Random(1)
        val real = captured("preset_details").body
        repeat(3000) {
            val broken = real.copyOf()
            repeat(3) { broken[random.nextInt(broken.size)] = random.nextInt().toByte() }
            try {
                PresetDetails.parse(broken)
            } catch (_: LayoutException) {
            }
        }
        assertNull(Message.parse(byteArrayOf()))
        assertNull(Message.parse(byteArrayOf(0xB9.toByte(), 3)))
    }
}
