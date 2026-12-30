package io.github.pegacha.freetheonepedal.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PedalClientTest {
    private val pedal = DemoPedal()
    private val kept = mutableListOf<Preset>()
    private val keep: suspend (Preset) -> Unit = { kept += it }

    private fun TestScope.client() = PedalClient(pedal, backgroundScope, now = { currentTime })

    private suspend fun TestScope.connected() = client().also {
        it.connect()
        advanceTimeBy(2000)
    }

    private inline fun <reified T : Throwable> expect(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            throw e
        }
        fail("nothing was thrown")
        throw AssertionError()
    }

    @Test
    fun `connecting reads everything`() = runTest {
        val status = connected().status.value
        assertTrue(status.ready)
        assertEquals("1.3.15", status.firmware)
        assertEquals("Glass Clean", status.active?.name)
        assertEquals("Bedroom Level", status.presets[19]?.name)
        assertEquals(6.5f, status.masterVolume)
    }

    @Test
    fun `a pedal that ignores the first messages still connects`() = runTest {
        pedal.deafFor = 9
        assertTrue(connected().status.value.ready)
    }

    @Test
    fun `a pedal that never answers is given up on`() = runTest {
        pedal.deafFor = Int.MAX_VALUE
        val client = client()
        expect<PedalException> { client.connect() }
        assertEquals(Phase.OFFLINE, client.status.value.phase)
        pedal.deafFor = 0
        client.connect()
        assertTrue(client.status.value.ready)
    }

    @Test
    fun `dragging a knob ends on its last value`() = runTest {
        val client = connected()
        pedal.received.clear()
        for (step in 0..100) {
            client.setValue(ValueKey.parameter(20), step / 10f)
            delay(3)
        }
        assertEquals(10f, client.status.value.active!!.parameters[20])
        advanceTimeBy(500)
        assertEquals(10f, pedal.presets[0].details.parameters[20])
        assertEquals(10f, client.status.value.active!!.parameters[20])
        assertTrue("${pedal.received.size} messages", pedal.received.size < 40)
    }

    @Test
    fun `an edit just before changing preset goes to the right one`() = runTest {
        val client = connected()
        val other = pedal.presets[4].details.parameters
        client.setValue(ValueKey.parameter(20), 9.9f)
        client.selectSlot(Slot.B)
        advanceTimeBy(2000)
        assertEquals(9.9f, pedal.presets[0].details.parameters[20])
        assertEquals(other, pedal.presets[4].details.parameters)
        assertEquals("Plexi Crunch", client.status.value.active?.name)
    }

    @Test
    fun `an edit overtaken by the footswitch is dropped, not misplaced`() = runTest {
        val client = connected()
        val other = pedal.presets[4].details.parameters
        client.setValue(ValueKey.parameter(20), 9.9f)
        pedal.pressFootswitch(Slot.B)
        advanceTimeBy(2000)
        assertEquals(other, pedal.presets[4].details.parameters)
        assertEquals(4, client.status.value.active?.index)
    }

    @Test
    fun `knobs turned on the pedal show`() = runTest {
        val client = connected()
        pedal.turnKnob(21, 1.5f)
        assertEquals(1.5f, client.status.value.active!!.parameters[21])
    }

    @Test
    fun `playing a preset puts it in the slot`() = runTest {
        val client = connected()
        client.play(7, Slot.STOMP)
        assertEquals(7, pedal.state.presetIn(Slot.STOMP))
        assertTrue(pedal.state.stompMode)
        assertEquals("Doom Fuzz", client.status.value.active?.name)
        assertEquals(0, pedal.state.presetIn(Slot.A))
    }

    @Test
    fun `settings changed on the pedal meanwhile are kept`() = runTest {
        val client = connected()
        pedal.pressFootswitch(Slot.B)
        client.changeState { it.withTuningReference(432) }
        assertEquals(432, pedal.state.tuningReference)
        assertEquals(Slot.B, pedal.state.activeSlot)
    }

    @Test
    fun `bypass returns to the slot it came from`() = runTest {
        val client = connected()
        client.selectSlot(Slot.B)
        client.setBypass(true)
        assertTrue(pedal.state.bypass && pedal.state.stompMode)
        client.setBypass(false)
        assertFalse(pedal.state.bypass || pedal.state.stompMode)
        assertEquals(Slot.B, pedal.state.activeSlot)
        assertEquals(10, pedal.state.presetIn(Slot.STOMP))
    }

    @Test
    fun `renaming keeps the rest of the preset and the old one`() = runTest {
        val client = connected()
        val before = pedal.presets[3]
        client.renamePreset(3, "  My née Tone ~ ", keep)
        assertEquals("My ne Tone ~", pedal.presets[3].name)
        assertEquals("My ne Tone ~", client.status.value.presets[3]?.name)
        assertEquals("Chime 30", kept.single().name)
        assertTrue(pedal.presets[3].renamed("Chime 30").sameContent(before))
    }

    @Test
    fun `nothing is written if the old preset can't be kept`() = runTest {
        val client = connected()
        expect<IllegalStateException> { client.writePreset(pedal.presets[1], 2) { error("disk full") } }
        assertEquals("Tweed Growl", pedal.presets[2].name)
        // And the client still works.
        client.selectSlot(Slot.B)
    }

    @Test
    fun `copying onto the preset being played reloads it`() = runTest {
        val client = connected()
        client.writePreset(client.readPreset(5), 0, keep)
        assertEquals("Brown Sound", client.status.value.active?.name)
        assertEquals(0, pedal.presets[0].details.index)
        assertEquals("Demo model 6", pedal.presets[0].toneModelName)
    }

    @Test
    fun `losing the link fails what is waiting and allows connecting again`() = runTest {
        val client = connected()
        pedal.unplug()
        assertEquals(Phase.OFFLINE, client.status.value.phase)
        assertNull(client.status.value.state)
        expect<PedalException> { client.selectSlot(Slot.B) }
        client.connect()
        assertTrue(client.status.value.ready)
    }

    @Test
    fun `a backup file restores what it held`() = runTest {
        val output = ByteArrayOutputStream()
        PresetFile(pedal.presets.withIndex().associate { it.index to it.value }, pedal.state).write(output)
        val file = PresetFile.read(ByteArrayInputStream(output.toByteArray()))
        assertEquals(20, file.presets.size)
        assertTrue(file.presets.getValue(8).body.contentEquals(pedal.presets[8].body))
        assertEquals(pedal.state, file.state)
        assertNotNull(expect<LayoutException> { PresetFile.read(ByteArrayInputStream("not a zip".toByteArray())) })
    }

    @Test
    fun `a damaged preset is refused`() {
        val body = pedal.presets[0].body
        expect<LayoutException> { Preset.parse(body.copyOf(body.size - 1)) }
        expect<LayoutException> { Preset.parse(body + 0) }
    }
}
