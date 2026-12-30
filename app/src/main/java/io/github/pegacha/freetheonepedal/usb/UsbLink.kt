package io.github.pegacha.freetheonepedal.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import io.github.pegacha.freetheonepedal.protocol.PedalException
import io.github.pegacha.freetheonepedal.protocol.PedalLink
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A TONEX ONE on the phone's USB port, which it presents as a serial port (CDC ACM) with either firmware. */
class UsbLink(private val context: Context, private val port: PedalPort, private val justAppeared: Boolean = false) : PedalLink {
    private val ports = UsbPorts(context)
    private var session: Session? = null

    override suspend fun open(onBytes: (ByteArray) -> Unit, onLost: () -> Unit) {
        close()
        if (ports.find(port) == null) throw PedalException("No TONEX ONE on the USB port")
        val device = ports.allow(port, justAppeared)
        withContext(Dispatchers.IO) {
            val connection = ports.manager?.openDevice(device) ?: throw PedalException("The pedal can't be opened. Unplug it and plug it in again.")
            session = try {
                Session(device, connection, onBytes, onLost)
            } catch (e: Exception) {
                connection.close()
                throw e
            }
        }
        // The pedal ignores what comes right after its port opens.
        delay(200)
    }

    override suspend fun write(bytes: ByteArray) {
        val open = session ?: throw PedalException("The pedal is not connected")
        withContext(Dispatchers.IO) { open.write(bytes) }
    }

    override suspend fun close() {
        val open = session ?: return
        session = null
        withContext(Dispatchers.IO) { open.close() }
        // Opened again at once, the pedal may not answer.
        delay(300)
    }

    private inner class Session(
        private val device: UsbDevice,
        private val connection: UsbDeviceConnection,
        private val onBytes: (ByteArray) -> Unit,
        private val onLost: () -> Unit,
    ) {
        private val control = find(UsbConstants.USB_CLASS_COMM)
        private val data = find(UsbConstants.USB_CLASS_CDC_DATA)
        private val input = endpoint(UsbConstants.USB_DIR_IN)
        private val output = endpoint(UsbConstants.USB_DIR_OUT)

        @Volatile private var closing = false

        /** Notices the unplugging at once, even with nothing being read. */
        private val unplugged = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val gone = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                if (gone?.deviceName == device.deviceName) lost()
            }
        }
        private val reader: Thread

        init {
            if (!connection.claimInterface(control, true) || !connection.claimInterface(data, true)) {
                throw PedalException("Another app is using the pedal")
            }
            // 115200 baud, 8N1, then DTR and RTS: "someone is listening".
            val lineCoding = byteArrayOf(0x00, 0xC2.toByte(), 0x01, 0x00, 0x00, 0x00, 0x08)
            connection.controlTransfer(0x21, 0x20, 0, control.id, lineCoding, lineCoding.size, 1000)
            connection.controlTransfer(0x21, 0x22, 3, control.id, null, 0, 1000)
            ContextCompat.registerReceiver(
                context, unplugged, IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED), ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            reader = thread(name = "pedal-reader") { read() }
        }

        private fun find(kind: Int): UsbInterface = (0 until device.interfaceCount).map(device::getInterface)
            .firstOrNull { it.interfaceClass == kind }
            ?: throw PedalException("This pedal's USB port isn't one the app understands")

        private fun endpoint(direction: Int): UsbEndpoint = (0 until data.endpointCount).map(data::getEndpoint)
            .first { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == direction }

        /** One packet at a time: with a bigger buffer, an answer of whole packets would wait for the next one. */
        private fun read() {
            val request = UsbRequest()
            try {
                if (!request.initialize(connection, input)) return lost()
                val buffer = ByteBuffer.allocateDirect(input.maxPacketSize)
                while (!closing) {
                    buffer.clear()
                    if (!request.queue(buffer)) return lost()
                    while (true) {
                        try {
                            connection.requestWait(POLL_MILLIS) ?: return lost()
                            break
                        } catch (_: TimeoutException) {
                            if (closing) return
                        }
                    }
                    buffer.flip()
                    if (buffer.hasRemaining()) onBytes(ByteArray(buffer.remaining()).also(buffer::get))
                }
            } catch (_: Exception) {
                // Whatever the driver makes of a cable being pulled.
                lost()
            } finally {
                request.cancel()
                request.close()
            }
        }

        fun write(bytes: ByteArray) {
            var sent = 0
            while (sent < bytes.size) {
                val count = connection.bulkTransfer(output, bytes, sent, minOf(bytes.size - sent, MAX_TRANSFER), 2000)
                if (count <= 0) throw PedalException("The pedal stopped listening")
                sent += count
            }
        }

        private fun lost() {
            if (!closing) onLost()
        }

        fun close() {
            closing = true
            context.unregisterReceiver(unplugged)
            // The connection mustn't close under the reader's request.
            if (Thread.currentThread() != reader) reader.join(2000)
            connection.controlTransfer(0x21, 0x22, 0, control.id, null, 0, 200)
            connection.releaseInterface(data)
            connection.releaseInterface(control)
            connection.close()
        }
    }

    private companion object {
        const val POLL_MILLIS = 200L

        /** What Android up to 8.1 takes at once. */
        const val MAX_TRANSFER = 16 * 1024
    }
}
