package com.shilapi.xcertplay.transport

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection

/**
 * usbfs operations that Android's USB host API lacks, done with ioctls on the connection's file
 * descriptor (see usb_kernel_driver_jni.c).
 *
 * Android 8.1 head units can bind an iPhone's default configuration to kernel drivers (USB audio and
 * HID for iPod playback). The kernel then refuses SETCONFIGURATION, and Android's
 * claimInterface/releaseInterface pair cannot help: releaseInterface reconnects the kernel driver.
 */
object UsbKernelDriver {
    /** errno values the ioctls report, negated. */
    const val ENODATA = 61
    const val ENOSYS = 38

    private val nativeAvailable: Boolean by lazy {
        runCatching { System.loadLibrary("xcertplay_i2c") }.isSuccess
    }

    /** Whether the native ioctls can be used; when false, callers fall back to Android's API. */
    val isAvailable: Boolean get() = nativeAvailable

    /** Detaches the driver bound to [interfaceNumber]. Returns 0, -ENODATA (nothing bound) or -errno. */
    fun detach(connection: UsbDeviceConnection, interfaceNumber: Int): Int =
        detach(connection.fileDescriptor, interfaceNumber)

    /** Selects configuration [value] directly. Returns 0 or -errno (-EBUSY while an interface is bound). */
    fun setConfiguration(connection: UsbDeviceConnection, value: Int): Int =
        setConfiguration(connection.fileDescriptor, value)

    /** [detach] on a raw usbfs descriptor. */
    fun detach(fd: Int, interfaceNumber: Int): Int =
        if (!nativeAvailable) -ENOSYS else UsbKernelDriverNative.detach(fd, interfaceNumber)

    /** [setConfiguration] on a raw usbfs descriptor. */
    fun setConfiguration(fd: Int, value: Int): Int =
        if (!nativeAvailable) -ENOSYS else UsbKernelDriverNative.setConfiguration(fd, value)

    /**
     * Detaches every driver from every interface number [device] declares in any configuration;
     * numbers absent from the active configuration just fail. Returns a short report for the log,
     * listing only interfaces whose driver was actually detached or whose detach failed unusually.
     */
    fun detachAll(connection: UsbDeviceConnection, device: UsbDevice): String {
        val numbers = sortedSetOf<Int>()
        for (index in 0 until device.configurationCount) {
            val configuration = device.getConfiguration(index)
            for (interfaceIndex in 0 until configuration.interfaceCount) {
                numbers.add(configuration.getInterface(interfaceIndex).id)
            }
        }
        return numbers.mapNotNull { number ->
            when (val result = detach(connection, number)) {
                0 -> "if$number=detached"
                -ENODATA, -EINVAL -> null
                else -> "if$number=errno${-result}"
            }
        }.joinToString(" ").ifEmpty { "none bound" }
    }

    private const val EINVAL = 22
}

private object UsbKernelDriverNative {
    external fun detach(fd: Int, interfaceNumber: Int): Int
    external fun setConfiguration(fd: Int, value: Int): Int
}
