package io.github.pegacha.freetheonepedal.usb

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import io.github.pegacha.freetheonepedal.protocol.PedalException
import kotlinx.coroutines.delay

/** What a TONEX ONE is on the USB port, which depends on the firmware it is running. */
enum class PedalPort(val vendor: Int, val product: Int) {
    /** IK's firmware. */
    ORIGINAL(0x1963, 0x00D1),

    /** The NAM firmware. */
    NAM(0xCAFE, 0x4007),

    /** The loader in its chip, between the two. */
    LOADER(0x1FC9, 0x0135),
}

/** Finds the pedal on the phone's USB port and gets Android's permission for it. */
class UsbPorts(private val context: Context) {
    val manager: UsbManager? = context.getSystemService(UsbManager::class.java)

    fun find(port: PedalPort): UsbDevice? =
        manager?.deviceList?.values?.firstOrNull { it.vendorId == port.vendor && it.productId == port.product }

    /** What is plugged in, if anything. */
    val current: PedalPort? get() = PedalPort.entries.firstOrNull { find(it) != null }

    fun isAllowed(port: PedalPort): Boolean = find(port)?.let { manager?.hasPermission(it) } == true

    /** Waits for the pedal to appear as [port]. */
    suspend fun await(port: PedalPort, timeoutMillis: Long): UsbDevice? {
        repeat((timeoutMillis / STEP).toInt()) {
            find(port)?.let { return it }
            delay(STEP)
        }
        return find(port)
    }

    /**
     * Gets permission to open [port]. The pedal is a new device to Android after each change of
     * firmware. With [justAppeared], Android's own question about it gets a moment to come first,
     * so that the user isn't asked twice.
     */
    suspend fun allow(port: PedalPort, justAppeared: Boolean): UsbDevice {
        var asked = false
        var waited = 0L
        while (waited < PATIENCE) {
            val device = find(port) ?: throw PedalException("The pedal is gone from the USB port")
            if (manager?.hasPermission(device) == true) return device
            if (!asked && (!justAppeared || waited >= GRACE)) {
                asked = true
                // The answer isn't read from the intent, so it needn't be mutable, nor heard by anyone.
                val answer = PendingIntent.getBroadcast(context, 0, Intent(PERMISSION).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)
                manager?.requestPermission(device, answer)
            }
            delay(STEP)
            waited += STEP
        }
        throw PedalException("Android needs your permission to use the pedal")
    }

    private companion object {
        const val PERMISSION = "io.github.pegacha.freetheonepedal.USB_PERMISSION"
        const val STEP = 100L
        const val GRACE = 12_000L
        const val PATIENCE = 45_000L
    }
}
