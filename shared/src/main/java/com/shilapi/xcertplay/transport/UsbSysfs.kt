package com.shilapi.xcertplay.transport

import android.hardware.usb.UsbDevice
import java.io.File

/**
 * The kernel's view of a USB device from sysfs, which apps can read. Android's USB host API reports
 * only true/false for setConfiguration and claimInterface, so this is how a failure is explained:
 * the active configuration, and which driver (kernel, `usbfs` for a userspace claim, or none) holds
 * each interface.
 */
object UsbSysfs {
    private val root = File("/sys/bus/usb/devices")

    /** The sysfs directory of the device at [deviceName] (`/dev/bus/usb/BBB/DDD`), or null. */
    fun directory(deviceName: String): File? {
        val parts = deviceName.trim('/').split('/')
        val bus = parts.getOrNull(parts.size - 2)?.toIntOrNull() ?: return null
        val number = parts.lastOrNull()?.toIntOrNull() ?: return null
        return root.listFiles()?.firstOrNull { dir ->
            ':' !in dir.name &&
                read(dir, "busnum")?.toIntOrNull() == bus &&
                read(dir, "devnum")?.toIntOrNull() == number
        }
    }

    /** The active configuration value of [device], or null when sysfs cannot tell. */
    fun activeConfiguration(device: UsbDevice): Int? =
        directory(device.deviceName)?.let { read(it, "bConfigurationValue")?.toIntOrNull() }

    /** One line with the active configuration and each interface's class and bound driver. */
    fun describe(device: UsbDevice): String = try {
        val dir = directory(device.deviceName)
        if (dir == null) {
            "sysfs: ${device.deviceName} not found"
        } else {
            val interfaces = root.listFiles()
                ?.filter { it.name.startsWith(dir.name + ":") }
                ?.sortedBy { it.name }
                .orEmpty()
                .joinToString(" ") { intf ->
                    val link = File(intf, "driver")
                    val driver = if (link.exists()) link.canonicalFile.name else "-"
                    "if${read(intf, "bInterfaceNumber")}" +
                        "(alt${read(intf, "bAlternateSetting")} " +
                        "cls=${read(intf, "bInterfaceClass")}/${read(intf, "bInterfaceSubClass")}/" +
                        "${read(intf, "bInterfaceProtocol")} drv=$driver)"
                }
            "sysfs ${dir.name} config=${read(dir, "bConfigurationValue")}/" +
                "${read(dir, "bNumConfigurations")} $interfaces"
        }
    } catch (error: Exception) {
        "sysfs unavailable: ${error.message ?: error.javaClass.simpleName}"
    }

    private fun read(dir: File, name: String): String? =
        runCatching { File(dir, name).readText().trim() }.getOrNull()
}
