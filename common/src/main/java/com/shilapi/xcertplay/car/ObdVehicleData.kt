package com.shilapi.xcertplay.car

import android.os.SystemClock
import com.shilapi.xcertplay.transport.VehicleSpeedReading
import com.shilapi.xcertplay.transport.VehicleStatusSnapshot
import com.shilapi.xcertplay.vehicle.VehicleDataFeature
import com.shilapi.xcertplay.vehicle.VehicleGear
import com.shilapi.xcertplay.vehicle.source.VehicleDataEntry
import com.shilapi.xcertplay.vehicle.source.VehicleDataSource
import com.shilapi.xcertplay.vehicle.source.VehicleDataSourceRequest

/**
 * Wheel speed for CarPlay from the OBD adapter, so Maps and Waze keep moving the car through
 * tunnels and garages when the GPS drops (PASCD dead reckoning). The C3 has a manual gearbox and
 * OBD has no gear PID, so the gear is always "drive"; reversing reads as slow forward motion,
 * which the phone tolerates for the few metres involved.
 */
internal class ObdVehicleDataEntry(private val controller: () -> CarObdController?) : VehicleDataEntry {
    override val id = ID
    override val displayName = "OBD-II (ELM327)"

    override fun canProvide(feature: VehicleDataFeature): Boolean =
        !feature.fromVehicle || feature == VehicleDataFeature.WHEEL_SPEED

    override fun create(request: VehicleDataSourceRequest): VehicleDataSource =
        ObdVehicleDataSource(controller, request.diagnostic)

    companion object {
        const val ID = "obd"
    }
}

internal class ObdVehicleDataSource(
    private val controller: () -> CarObdController?,
    private val diagnostic: Boolean,
) : VehicleDataSource {
    override fun start(): Boolean = controller()?.adapter != null

    override fun latestSpeed(): VehicleSpeedReading? {
        if (diagnostic) return null
        val (kmh, atElapsed) = controller()?.latestSpeed ?: return null
        // A reading older than this is a stalled link: better no speed than a frozen one.
        if (SystemClock.elapsedRealtime() - atElapsed > MAX_AGE_MILLIS) return null
        return VehicleSpeedReading(atElapsed, kmh / 3.6, VehicleGear.DRIVE)
    }

    /**
     * Decides at identification whether this session declares wheel speed. The adapter is often
     * still connecting when the iPhone is plugged in, so a chosen adapter counts as a source even
     * before its first reading; [latestSpeed] stays null until there is a real one.
     */
    override fun awaitSpeed(timeoutMillis: Long): VehicleSpeedReading? {
        latestSpeed()?.let { return it }
        if (diagnostic || controller()?.adapter == null) return null
        return VehicleSpeedReading(SystemClock.elapsedRealtime(), 0.0, VehicleGear.DRIVE)
    }

    override fun requestSpeed(enabled: Boolean) = Unit

    override fun snapshot(): VehicleStatusSnapshot? = null

    override fun diagnostics(): String {
        val obd = controller() ?: return "OBD controller not running"
        val speed = obd.latestSpeed
        return buildString {
            append("Adapter: ").append(obd.adapter?.second ?: "none").append('\n')
            append("Link: ").append(obd.phase.name).append('\n')
            append("Speed: ")
            append(speed?.let { (kmh, at) -> "%.0f km/h, %d ms ago".format(kmh, SystemClock.elapsedRealtime() - at) } ?: "none")
        }
    }

    private companion object {
        const val MAX_AGE_MILLIS = 3_000L
    }
}
