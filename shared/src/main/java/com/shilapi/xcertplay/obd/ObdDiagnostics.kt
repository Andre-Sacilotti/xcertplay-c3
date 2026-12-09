package com.shilapi.xcertplay.obd

import java.io.IOException

/** One trouble code and where it was found: Mode 03 ([confirmed]) and/or Mode 07 ([pending]). */
data class DtcEntry(val code: String, val confirmed: Boolean, val pending: Boolean)

/**
 * One OBD readiness monitor (an ECU self-test) the engine computer supports, from PID 01.
 * [complete] is false until the test ran since the codes were last cleared. [id] is stable
 * ("catalyst", "o2_sensor", …); [name] is pt-BR for display.
 */
data class ReadinessMonitor(val id: String, val name: String, val complete: Boolean)

/**
 * Mode 02 frame 0: the engine at the moment [code] was stored. Values are null when the ECU
 * does not keep that PID in its freeze frame. [speedKmh] is the ECU's, uncorrected.
 */
data class FreezeFrame(
    val code: String,
    val rpm: Double?,
    val speedKmh: Double?,
    val coolantC: Double?,
    val loadPercent: Double?,
)

/**
 * Everything the Diagnóstico screen shows: the codes (Mode 03 and 07), the check-engine lamp,
 * readiness and the freeze frame, read together at [readAtMillis].
 */
data class DtcReport(
    /** Confirmed codes first, in the order the ECU listed them. */
    val codes: List<DtcEntry>,
    val milOn: Boolean,
    /** PID 01's confirmed-code count; null when PID 01 could not be read. */
    val dtcCount: Int?,
    /** PID 21; null when unsupported or unreadable. */
    val distanceWithMilKm: Double?,
    /** Supported monitors only; empty when PID 01 could not be read. */
    val monitors: List<ReadinessMonitor>,
    val freezeFrame: FreezeFrame?,
    val readAtMillis: Long,
) {
    val confirmedCodes: List<String> get() = codes.filter { it.confirmed }.map { it.code }
    val pendingCodes: List<String> get() = codes.filter { it.pending }.map { it.code }
    val monitorsComplete: Int get() = monitors.count { it.complete }
    val incompleteMonitors: List<ReadinessMonitor> get() = monitors.filterNot { it.complete }
}

/** PID 01 readiness bytes as [ReadinessMonitor]s with stable ids and pt-BR names. */
object Readiness {
    private val CONTINUOUS = listOf("misfire", "fuel_system", "components")
    private val SPARK = listOf("catalyst", "heated_catalyst", "evap", "secondary_air", "ac_refrigerant", "o2_sensor", "o2_heater", "egr")
    private val COMPRESSION = listOf("nmhc_catalyst", "nox_scr", null, "boost_pressure", null, "exhaust_sensor", "particulate_filter", "egr_vvt")

    private val NAMES = mapOf(
        "misfire" to "Falha de ignição",
        "fuel_system" to "Sistema de combustível",
        "components" to "Componentes",
        "catalyst" to "Catalisador",
        "heated_catalyst" to "Catalisador aquecido",
        "evap" to "EVAP",
        "secondary_air" to "Ar secundário",
        "ac_refrigerant" to "Gás do ar-condicionado",
        "o2_sensor" to "Sonda lambda",
        "o2_heater" to "Aquecimento da sonda",
        "egr" to "EGR",
        "nmhc_catalyst" to "Catalisador NMHC",
        "nox_scr" to "NOx/SCR",
        "boost_pressure" to "Pressão do turbo",
        "exhaust_sensor" to "Sensor de gases de escape",
        "particulate_filter" to "Filtro de partículas",
        "egr_vvt" to "EGR/VVT",
    )

    /** pt-BR name for a monitor [id]; the id itself when unknown. */
    fun name(id: String): String = NAMES[id] ?: id

    /**
     * The four data bytes of a 41 01 reply (A: lamp and count, B: continuous monitors and the
     * engine type, C: supported, D: incomplete). Continuous monitors come first.
     */
    fun decode(data: IntArray): List<ReadinessMonitor> {
        if (data.size < 4) return emptyList()
        val monitors = ArrayList<ReadinessMonitor>()
        for (bit in 0 until 3) {
            if (data[1] and (1 shl bit) == 0) continue
            monitors.add(monitor(CONTINUOUS[bit], data[1] and (0x10 shl bit) == 0))
        }
        val ids = if (data[1] and 0x08 != 0) COMPRESSION else SPARK
        for (bit in 0 until 8) {
            val id = ids[bit] ?: continue
            if (data[2] and (1 shl bit) == 0) continue
            monitors.add(monitor(id, data[3] and (1 shl bit) == 0))
        }
        return monitors
    }

    private fun monitor(id: String, complete: Boolean) = ReadinessMonitor(id, name(id), complete)
}

/** Reads a [DtcReport]: Mode 03, Mode 07, PID 01, PID 21 and the Mode 02 freeze frame. */
object ObdDiagnostics {
    /**
     * About ten requests, two seconds on K-line; safe alongside a running [ObdMonitor]. Null
     * when Mode 03 itself failed (nothing trustworthy to show); a failed Mode 07, PID 01 or
     * freeze frame only leaves that part empty. [supported] is the mode 01 set (empty: unknown,
     * try everything).
     */
    @Throws(IOException::class)
    fun read(client: ObdClient, supported: Set<Int>, atMillis: Long): DtcReport? {
        val confirmed = client.readDtcs(pending = false) ?: return null
        val pending = client.readDtcs(pending = true).orEmpty()
        val status = if (supported.isEmpty() || 0x01 in supported) client.read(0x01) else null
        val raw = status?.raw?.takeIf { it.size >= 4 }
        val distance = if (supported.isEmpty() || 0x21 in supported) client.read(0x21)?.value else null
        val freeze = client.freezeFrame()
        val codes = LinkedHashMap<String, DtcEntry>()
        confirmed.forEach { codes[it.code] = DtcEntry(it.code, confirmed = true, pending = false) }
        pending.forEach { dtc ->
            codes[dtc.code] = codes[dtc.code]?.copy(pending = true) ?: DtcEntry(dtc.code, confirmed = false, pending = true)
        }
        return DtcReport(
            codes = codes.values.toList(),
            milOn = raw?.let { it[0] and 0x80 != 0 } ?: false,
            dtcCount = raw?.let { it[0] and 0x7F },
            distanceWithMilKm = distance,
            monitors = raw?.let(Readiness::decode).orEmpty(),
            freezeFrame = freeze,
            readAtMillis = atMillis,
        )
    }
}
