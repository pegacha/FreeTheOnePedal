package io.github.pegacha.freetheonepedal.usb

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import io.github.pegacha.freetheonepedal.nam.Loader
import io.github.pegacha.freetheonepedal.nam.LoaderReports
import io.github.pegacha.freetheonepedal.nam.RamFirmware
import io.github.pegacha.freetheonepedal.protocol.PedalException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Starts a firmware through the loader in the pedal's chip, which is a HID device like a keyboard. */
class UsbLoader(private val context: Context) {

    suspend fun start(firmware: RamFirmware, justAppeared: Boolean) {
        val ports = UsbPorts(context)
        val device = ports.allow(PedalPort.LOADER, justAppeared)
        withContext(Dispatchers.IO) {
            val connection = ports.manager?.openDevice(device) ?: throw PedalException("The pedal's loader can't be opened. Unplug the pedal and plug it in again.")
            try {
                val hid = (0 until device.interfaceCount).map(device::getInterface).firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_HID }
                val input = hid?.let { (0 until it.endpointCount).map(it::getEndpoint).firstOrNull { end -> end.direction == UsbConstants.USB_DIR_IN } }
                if (hid == null || input == null || !connection.claimInterface(hid, true)) throw PedalException("The pedal's loader can't be used on this phone")
                Loader(Reports(connection, hid, input)).start(firmware)
                connection.releaseInterface(hid)
            } finally {
                connection.close()
            }
        }
    }

    private class Reports(private val connection: UsbDeviceConnection, private val hid: UsbInterface, private val input: UsbEndpoint) : LoaderReports {
        private val buffer = ByteArray(input.maxPacketSize.coerceAtLeast(65))

        override fun write(report: ByteArray) {
            // SET_REPORT, of an output report.
            val sent = connection.controlTransfer(0x21, 0x09, 0x0200 or report[0].toInt(), hid.id, report, report.size, 2000)
            if (sent != report.size) throw PedalException("The pedal's loader stopped listening. Unplug the pedal and plug it in again.")
        }

        override fun read(timeoutMillis: Int): ByteArray? {
            // One report can take two packets; a short one ends it.
            val count = connection.bulkTransfer(input, buffer, buffer.size, timeoutMillis)
            return if (count > 0) buffer.copyOf(count) else null
        }
    }
}
