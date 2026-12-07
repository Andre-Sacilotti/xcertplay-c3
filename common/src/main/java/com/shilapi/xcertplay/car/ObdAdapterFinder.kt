package com.shilapi.xcertplay.car

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Finds and pairs ELM327 Bluetooth adapters from inside the app.
 *
 * Head units often replace Android's Bluetooth settings with a vendor phone app that only pairs
 * phones, so the app discovers and bonds the adapter itself. ELM327 clones use PIN 1234 or 0000;
 * 1234 is tried first and 0000 on a failed bond. When Android doesn't let the app answer the PIN
 * request, the system dialog asks the driver instead.
 */
@SuppressLint("MissingPermission")
class ObdAdapterFinder(context: Context, private val log: (String) -> Unit) {
    data class Candidate(val address: String, val name: String?, val bonded: Boolean) {
        /** Whether the name looks like an OBD adapter; those are listed first. */
        val likelyObd: Boolean get() = name != null && OBD_NAME.containsMatchIn(name)
    }

    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var discoveryReceiver: BroadcastReceiver? = null
    private var bondReceiver: BroadcastReceiver? = null

    val adapter: BluetoothAdapter? =
        appContext.getSystemService(BluetoothManager::class.java)?.adapter

    /** Runtime permissions Bluetooth needs on this Android version and that are still missing. */
    fun missingPermissions(): List<String> {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            // Discovery reports nothing without location on Android 6-11.
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return needed.filter { appContext.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    fun bonded(): List<Candidate> = runCatching {
        adapter?.bondedDevices.orEmpty().map { Candidate(it.address, it.name, bonded = true) }
    }.getOrDefault(emptyList()).sortedWith(CANDIDATE_ORDER)

    /** Starts a ~12 s discovery. Returns false when Bluetooth is off or missing. Main thread callbacks. */
    fun startDiscovery(onFound: (Candidate) -> Unit, onFinished: () -> Unit): Boolean {
        val bluetooth = adapter ?: return false
        if (!bluetooth.isEnabled) return false
        stopDiscovery()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    BluetoothDevice.ACTION_FOUND, BluetoothDevice.ACTION_NAME_CHANGED -> {
                        val device = intent.deviceExtra() ?: return
                        onFound(Candidate(device.address, device.name, device.bondState == BluetoothDevice.BOND_BONDED))
                    }
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                        stopDiscovery()
                        onFinished()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        registerReceiver(receiver, filter)
        discoveryReceiver = receiver
        val started = runCatching { bluetooth.startDiscovery() }.getOrDefault(false)
        log("obd: bluetooth discovery started=$started")
        if (!started) {
            stopDiscovery()
            return false
        }
        return true
    }

    fun stopDiscovery() {
        discoveryReceiver?.let { receiver ->
            runCatching { appContext.unregisterReceiver(receiver) }
            discoveryReceiver = null
            runCatching { adapter?.cancelDiscovery() }
        }
    }

    /** Bonds [address], answering the PIN request when Android allows it. [onResult] runs on the main thread. */
    fun pair(address: String, onResult: (Boolean, String?) -> Unit) {
        val bluetooth = adapter ?: return onResult(false, "Bluetooth indisponível")
        stopDiscovery()
        val device = runCatching { bluetooth.getRemoteDevice(address) }.getOrNull()
            ?: return onResult(false, "endereço inválido")
        if (device.bondState == BluetoothDevice.BOND_BONDED) return onResult(true, null)
        val pins = ArrayDeque(PINS)
        var pin = pins.removeFirst()
        unregisterBond()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val target = intent.deviceExtra() ?: return
                if (target.address != address) return
                when (intent.action) {
                    BluetoothDevice.ACTION_PAIRING_REQUEST -> {
                        val answered = runCatching { target.setPin(pin.toByteArray()) }.getOrDefault(false)
                        log("obd: pairing request for $address, PIN $pin answered=$answered")
                        // With the PIN set, skip the system dialog; otherwise the driver types it.
                        if (answered && isOrderedBroadcast) abortBroadcast()
                    }
                    BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                        val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                        val previous = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)
                        log("obd: bond state $address $previous -> $state")
                        if (state == BluetoothDevice.BOND_BONDED) {
                            unregisterBond()
                            onResult(true, null)
                        } else if (state == BluetoothDevice.BOND_NONE && previous == BluetoothDevice.BOND_BONDING) {
                            if (pins.isEmpty()) {
                                unregisterBond()
                                onResult(false, "pareamento recusado")
                            } else {
                                pin = pins.removeFirst()
                                // The adapter needs a moment before it accepts another bond attempt.
                                handler.postDelayed({ runCatching { target.createBond() } }, RETRY_DELAY_MILLIS)
                            }
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_PAIRING_REQUEST)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            priority = IntentFilter.SYSTEM_HIGH_PRIORITY - 1
        }
        registerReceiver(receiver, filter)
        bondReceiver = receiver
        val started = runCatching { device.createBond() }.getOrDefault(false)
        log("obd: bonding $address started=$started")
        if (!started) {
            unregisterBond()
            onResult(false, "não foi possível iniciar o pareamento")
        }
    }

    fun close() {
        stopDiscovery()
        unregisterBond()
        handler.removeCallbacksAndMessages(null)
    }

    private fun unregisterBond() {
        bondReceiver?.let { runCatching { appContext.unregisterReceiver(it) } }
        bondReceiver = null
    }

    private fun registerReceiver(receiver: BroadcastReceiver, filter: IntentFilter) {
        // System Bluetooth broadcasts come from outside the app, so the receiver must be exported.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            appContext.registerReceiver(receiver, filter)
        }
    }

    private fun Intent.deviceExtra(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    companion object {
        private val OBD_NAME = Regex("obd|elm|v-?link|vgate|konnwei|icar|scan|chx|vlinker", RegexOption.IGNORE_CASE)
        private val PINS = listOf("1234", "0000")
        private const val RETRY_DELAY_MILLIS = 1_500L

        val CANDIDATE_ORDER: Comparator<Candidate> =
            compareByDescending<Candidate> { it.likelyObd }.thenBy { it.name == null }.thenBy { it.name ?: it.address }
    }
}
