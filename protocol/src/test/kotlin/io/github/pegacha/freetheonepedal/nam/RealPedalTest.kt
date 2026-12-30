package io.github.pegacha.freetheonepedal.nam

import io.github.pegacha.freetheonepedal.protocol.PedalLink
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.concurrent.thread
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Test

/** Only with NAM_PORT set, to the serial port of a pedal already running the NAM firmware. Never makes a sound. */
class RealPedalTest {
    private class SerialLink(private val port: String) : PedalLink {
        private var output: FileOutputStream? = null
        override suspend fun open(onBytes: (ByteArray) -> Unit, onLost: () -> Unit) {
            ProcessBuilder("stty", "-F", port, "raw", "-echo", "115200").start().waitFor()
            output = FileOutputStream(port)
            val input = FileInputStream(port)
            thread(isDaemon = true) {
                val buffer = ByteArray(4096)
                try {
                    while (output != null) input.read(buffer).let { if (it > 0) onBytes(buffer.copyOf(it)) }
                } catch (_: Exception) {
                }
                onLost()
            }
        }
        override suspend fun write(bytes: ByteArray) = output!!.write(bytes)
        override suspend fun close() {
            output?.close()
            output = null
        }
    }

    @Test
    fun `loads and plays a capture, silently`() = runBlocking {
        val port = System.getenv("NAM_PORT")
        assumeNotNull(port)
        val client = NamClient(SerialLink(port), this)
        client.connect()
        println("connected: ${client.status.value}")
        val capture = NamCapture.read(File("src/test/resources/a2_example.nam").readBytes())
        val start = System.nanoTime()
        client.load(0, capture, "Example A")
        println("loaded in ${(System.nanoTime() - start) / 1_000_000} ms: ${client.status.value.mode} ${client.status.value.slots}")
        client.load(1, capture, "Example B")
        client.setMode(NamMode.BOTH)
        val bass = NamSettings.amp(0)[2]
        client.setValue(bass.id, bass.toWire(3.5f))
        client.setBypass(true)
        client.setBypass(false)
        for (effect in NamSettings.effects) for (setting in effect.settings) {
            val value = client.status.value.settings[setting.id]
            assertTrue("${effect.name} ${setting.range.label}", value != null && setting.fromWire(value) in setting.range.min..setting.range.max)
        }
        delay(1000)
        println("playing: ${client.status.value}")
        assertEquals(35, client.status.value.settings[bass.id])
        assertEquals(NamMode.BOTH, client.status.value.mode)
        assertEquals("Example B", client.status.value.slots[1].name)
        client.leave()
    }
}
