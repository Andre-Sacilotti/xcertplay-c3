package com.shilapi.xcertplay.transport

import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection

/**
 * Switches a USB device to another configuration even while kernel drivers are bound to the
 * active one.
 *
 * Some head-unit kernels pick an iPhone's USB-audio configuration and bind snd-usb-audio and usbhid
 * to it (iPod playback); the kernel then refuses SETCONFIGURATION with EBUSY. Android's
 * claimInterface/releaseInterface cannot free those interfaces, because releaseInterface
 * reconnects the kernel driver, so the drivers are detached with a raw USBDEVFS_DISCONNECT first.
 * sysfs, when readable, confirms the switch.
 */
object UsbConfigurationSwitch {
    class Result(
        /** Active configuration read back from sysfs; null when sysfs is unreadable. */
        val active: Int?,
        /** Whether the last SETCONFIGURATION call succeeded. */
        val selected: Boolean,
        /** One line for the session log. */
        val report: String,
    ) {
        /** Whether the device is in configuration [value], by sysfs or, without it, by the call result. */
        fun reached(value: Int): Boolean = active == value || (active == null && selected)
    }

    fun select(
        connection: UsbDeviceConnection,
        device: UsbDevice,
        configuration: UsbConfiguration,
        attempts: Int = 3,
        retryDelayMillis: Long = 250L,
    ): Result {
        val report = StringBuilder()
        var active: Int? = null
        var selected = false
        for (attempt in 1..attempts) {
            val outcome = if (UsbKernelDriver.isAvailable) {
                val detached = UsbKernelDriver.detachAll(connection, device)
                val result = UsbKernelDriver.setConfiguration(connection, configuration.id)
                selected = result == 0
                "detach[$detached] set=${if (selected) "ok" else "errno${-result}"}"
            } else {
                selected = connection.setConfiguration(configuration)
                "native unavailable; android set=$selected"
            }
            active = UsbSysfs.activeConfiguration(device)
            report.append("try$attempt $outcome active=$active; ")
            if (active == configuration.id || (active == null && selected)) break
            if (attempt < attempts) Thread.sleep(retryDelayMillis)
        }
        return Result(active, selected, "config ${configuration.id}: $report${UsbSysfs.describe(device)}")
    }
}
