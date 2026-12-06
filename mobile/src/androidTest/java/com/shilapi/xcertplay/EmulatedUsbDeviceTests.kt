package com.shilapi.xcertplay

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.SystemClock
import com.shilapi.xcertplay.transport.UsbConfigurationSwitch
import com.shilapi.xcertplay.transport.UsbSysfs

/**
 * USB configuration switching against QEMU's usb-net device (0525:a4a2). It has two
 * configurations, and the kernel binds cdc_ether to configuration 1. That is the same kernel
 * situation as an iPhone whose audio configuration is bound to snd-usb-audio and usbhid on a head
 * unit, where the CarPlay configuration switch failed.
 *
 * Start the emulator with: -qemu -device piix3-usb-uhci,id=uhci -device usb-net,bus=uhci.0
 * The first run shows Android's USB permission dialog, which must be accepted.
 */
internal class EmulatedUsbDeviceTests(private val context: Context) {
    private val usbManager = context.getSystemService(UsbManager::class.java)

    /** The emulated device, or null when the emulator was started without it. */
    val device: UsbDevice? = usbManager?.deviceList?.values?.firstOrNull {
        it.vendorId == QEMU_USB_NET_VENDOR && it.productId == QEMU_USB_NET_PRODUCT
    }

    /**
     * Reproduces the head-unit failure: Android's API cannot leave a configuration that a kernel
     * driver is bound to, even after force-claiming and releasing every interface first.
     */
    fun androidApiCannotLeaveKernelBoundConfiguration() = withConnection { connection, device ->
        resetToFirstConfiguration(connection, device)
        for (usbInterface in allInterfaces(device)) {
            if (connection.claimInterface(usbInterface, true)) connection.releaseInterface(usbInterface)
        }
        val selected = connection.setConfiguration(configuration(device, 2))
        val active = UsbSysfs.activeConfiguration(device)
        check(!selected && (active == null || active == 1)) {
            "Android's setConfiguration left the kernel-bound configuration (selected=$selected active=$active); " +
                "the emulator no longer reproduces the head-unit failure"
        }
    }

    /** The fix: detaching kernel drivers lets the switch succeed, and the new interfaces can be claimed. */
    fun switchDetachesKernelDriversAndClaimsNewInterfaces() = withConnection { connection, device ->
        resetToFirstConfiguration(connection, device)
        check(UsbSysfs.activeConfiguration(device) in setOf(null, 1)) { "device did not start in configuration 1" }
        val second = configuration(device, 2)
        val result = UsbConfigurationSwitch.select(connection, device, second)
        check(result.selected && result.reached(2)) { "switch to configuration 2 failed: ${result.report}" }
        // Like NcmUsbBridge: claim the interfaces of the configuration that was just selected.
        for (index in 0 until second.interfaceCount) {
            val usbInterface = second.getInterface(index)
            check(connection.claimInterface(usbInterface, true)) {
                "claim of configuration 2 interface ${usbInterface.id} failed: ${result.report}"
            }
        }
        for (index in 0 until second.interfaceCount) connection.releaseInterface(second.getInterface(index))
        val back = UsbConfigurationSwitch.select(connection, device, configuration(device, 1))
        check(back.selected && back.reached(1)) { "switch back to configuration 1 failed: ${back.report}" }
    }

    /** Selecting the already active configuration (a reconnect) must succeed too. */
    fun switchToActiveConfigurationSucceeds() = withConnection { connection, device ->
        resetToFirstConfiguration(connection, device)
        val result = UsbConfigurationSwitch.select(connection, device, configuration(device, 1))
        check(result.selected && result.reached(1)) { "reselecting configuration 1 failed: ${result.report}" }
    }

    /**
     * Drives the real USBMUX session on the device's CDC data endpoints. Android 8.1 rejected the
     * session's 64 KiB read request outright ("USBMUX read failed" in the car); reads must now time
     * out cleanly and writes must go through. An ARP request to QEMU's user-network gateway must
     * come back as an ARP reply when the emulator gives usb-net a netdev.
     */
    fun usbmuxSessionReadsAndWritesOnThisAndroid() = withConnection { connection, device ->
        resetToFirstConfiguration(connection, device)
        val first = configuration(device, 1)
        val control = (0 until first.interfaceCount).map(first::getInterface).first { it.interfaceClass == 2 }
        val data = (0 until first.interfaceCount).map(first::getInterface)
            .first { it.interfaceClass == 10 && it.endpointCount == 2 }
        check(connection.claimInterface(control, true)) { "claim control failed" }
        check(connection.claimInterface(data, true)) { "claim data failed" }
        check(connection.setInterface(data)) { "setInterface data alt ${data.alternateSetting} failed" }
        val endpoints = (0 until data.endpointCount).map(data::getEndpoint)
        val bulkIn = endpoints.first { it.direction == android.hardware.usb.UsbConstants.USB_DIR_IN }
        val bulkOut = endpoints.first { it.direction == android.hardware.usb.UsbConstants.USB_DIR_OUT }
        // Enable frame delivery: SET_ETHERNET_PACKET_FILTER (directed | broadcast).
        connection.controlTransfer(0x21, 0x43, 0x000c, control.id, null, 0, 1000)
        val session = com.shilapi.xcertplay.transport.Iap2UsbSession(connection, bulkOut, bulkIn)
        drain(session)
        session.write(arpRequest(), 1000)
        val deadline = SystemClock.uptimeMillis() + 3_000
        var reply: ByteArray? = null
        while (reply == null && SystemClock.uptimeMillis() < deadline) {
            val chunk = session.read(500) ?: continue
            if (chunk.size >= 42 && chunk[12] == 0x08.toByte() && chunk[13] == 0x06.toByte() && chunk[21] == 2.toByte()) {
                reply = chunk
            }
        }
        lastRoundTrip = if (reply != null) "ARP reply ${reply.size} bytes" else "no ARP reply (usb-net without netdev?)"
        check(reply != null || !expectNetwork) { lastRoundTrip }
    }

    /** Whether the emulator was started with a netdev behind usb-net (set by the runner). */
    var expectNetwork = false

    /** Outcome of the last USBMUX round trip, for the test log. */
    var lastRoundTrip = "not run"

    private fun drain(session: com.shilapi.xcertplay.transport.Iap2UsbSession) {
        while (session.read(200) != null) Unit
    }

    /** Broadcast ARP "who has 10.0.2.2" from 10.0.2.99 (QEMU user-network gateway). */
    private fun arpRequest(): ByteArray {
        val mac = byteArrayOf(0x02, 0x00, 0x00, 0x00, 0x00, 0x99.toByte())
        val frame = ByteArray(60)
        for (i in 0 until 6) frame[i] = 0xff.toByte()
        mac.copyInto(frame, 6)
        frame[12] = 0x08; frame[13] = 0x06
        frame[14] = 0x00; frame[15] = 0x01; frame[16] = 0x08; frame[17] = 0x00
        frame[18] = 6; frame[19] = 4; frame[20] = 0; frame[21] = 1
        mac.copyInto(frame, 22)
        byteArrayOf(10, 0, 2, 99).copyInto(frame, 28)
        byteArrayOf(10, 0, 2, 2).copyInto(frame, 38)
        return frame
    }

    /** A UsbConfigurationSwitch.select report for the test log. */
    fun describe(): String = device?.let { UsbSysfs.describe(it) } ?: "no emulated USB device"

    private fun resetToFirstConfiguration(connection: UsbDeviceConnection, device: UsbDevice) {
        if (UsbSysfs.activeConfiguration(device) == 1) return
        val result = UsbConfigurationSwitch.select(connection, device, configuration(device, 1))
        check(result.reached(1)) { "could not reset to configuration 1: ${result.report}" }
    }

    private fun withConnection(body: (UsbDeviceConnection, UsbDevice) -> Unit) {
        val device = checkNotNull(device) { "QEMU usb-net device not attached" }
        awaitPermission(device)
        val connection = checkNotNull(usbManager.openDevice(device)) { "openDevice failed" }
        try {
            body(connection, device)
        } finally {
            connection.close()
        }
    }

    private fun awaitPermission(device: UsbDevice) {
        if (usbManager.hasPermission(device)) return
        val intent = PendingIntent.getBroadcast(
            context,
            0,
            Intent("com.shilapi.xcertplay.test.USB_PERMISSION").setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE,
        )
        usbManager.requestPermission(device, intent)
        val deadline = SystemClock.uptimeMillis() + PERMISSION_TIMEOUT_MILLIS
        while (!usbManager.hasPermission(device)) {
            check(SystemClock.uptimeMillis() < deadline) { "USB permission was not granted" }
            Thread.sleep(200)
        }
    }

    private fun configuration(device: UsbDevice, value: Int): UsbConfiguration =
        (0 until device.configurationCount).map(device::getConfiguration).first { it.id == value }

    private fun allInterfaces(device: UsbDevice) =
        (0 until device.configurationCount).map(device::getConfiguration).flatMap { configuration ->
            (0 until configuration.interfaceCount).map(configuration::getInterface)
        }.distinctBy { it.id }

    private companion object {
        const val QEMU_USB_NET_VENDOR = 0x0525
        const val QEMU_USB_NET_PRODUCT = 0xa4a2
        const val PERMISSION_TIMEOUT_MILLIS = 120_000L
    }
}
