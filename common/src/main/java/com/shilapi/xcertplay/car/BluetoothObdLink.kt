package com.shilapi.xcertplay.car

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import com.shilapi.xcertplay.obd.ElmSession
import java.io.Closeable
import java.io.IOException
import java.util.UUID

/**
 * Opens the Serial Port Profile channel of a paired ELM327 Bluetooth adapter.
 *
 * Cheap ELM327 clones differ in what their SDP record advertises: some only accept the secure
 * SPP socket, some only the insecure one, and some advertise nothing usable, so the RFCOMM
 * channel 1 they always listen on is tried last. Each attempt blocks for up to ~12 s, so call
 * [open] off the main thread.
 */
class BluetoothObdLink(
    private val adapter: BluetoothAdapter,
    private val address: String,
    private val log: (String) -> Unit,
) : Closeable {
    @Volatile
    private var socket: BluetoothSocket? = null

    @SuppressLint("MissingPermission")
    fun open(): ElmSession {
        val device = adapter.getRemoteDevice(address)
        // An ongoing discovery slows an RFCOMM connect down to the point of timing out.
        runCatching { adapter.cancelDiscovery() }
        val attempts = listOf<Pair<String, () -> BluetoothSocket>>(
            "secure SPP" to { device.createRfcommSocketToServiceRecord(SPP_UUID) },
            "insecure SPP" to { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) },
            "RFCOMM channel 1" to {
                device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                    .invoke(device, 1) as BluetoothSocket
            },
        )
        var lastError: Exception? = null
        for ((name, create) in attempts) {
            val candidate = try {
                create()
            } catch (error: Exception) {
                lastError = error
                continue
            }
            try {
                candidate.connect()
                socket = candidate
                log("obd: bluetooth connected to $address via $name")
                return ElmSession(candidate.inputStream, candidate.outputStream, log)
            } catch (error: IOException) {
                lastError = error
                log("obd: bluetooth $name to $address failed: ${error.message}")
                runCatching { candidate.close() }
            }
        }
        throw IOException("could not open the adapter's serial channel: ${lastError?.message}", lastError)
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
    }

    private companion object {
        /** The Serial Port Profile service class every ELM327 Bluetooth adapter exposes. */
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
