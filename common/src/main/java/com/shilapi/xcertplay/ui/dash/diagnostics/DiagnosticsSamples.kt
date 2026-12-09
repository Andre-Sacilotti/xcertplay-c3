package com.shilapi.xcertplay.ui.dash.diagnostics

import com.shilapi.xcertplay.car.CarInsightsHost
import com.shilapi.xcertplay.obd.DtcEntry
import com.shilapi.xcertplay.obd.DtcReport
import com.shilapi.xcertplay.obd.FreezeFrame
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.Readiness
import com.shilapi.xcertplay.obd.ReadinessMonitor
import com.shilapi.xcertplay.obd.insight.AlertThresholds
import com.shilapi.xcertplay.ui.i18n.tr

/** Sample data of the Diagnóstico previews, as in the mockups (P0302 confirmed, P0171 pending). */
internal object DiagnosticsSamples {
    private fun monitors(missing: Set<String>) = listOf("misfire", "fuel_system", "components", "catalyst", "evap", "o2_sensor")
        .map { ReadinessMonitor(it, Readiness.name(it), it !in missing) }

    private val report: DtcReport
        get() = DtcReport(
            codes = listOf(DtcEntry("P0302", confirmed = true, pending = true), DtcEntry("P0171", confirmed = false, pending = true)),
            milOn = true,
            dtcCount = 1,
            distanceWithMilKm = 38.0,
            monitors = monitors(setOf("catalyst")),
            freezeFrame = FreezeFrame("P0302", rpm = 2_300.0, speedKmh = 64.0, coolantC = 91.0, loadPercent = 72.0),
            readAtMillis = System.currentTimeMillis() - 2 * 60_000L,
        )

    val codes: CodesUi get() = codesUi(report, null, false).copy(canRead = true)

    val empty: CodesUi
        get() = codesUi(
            report.copy(codes = emptyList(), milOn = false, dtcCount = 0, distanceWithMilKm = 0.0, monitors = monitors(emptySet()), freezeFrame = null),
            null, false,
        ).copy(canRead = true)

    val unread: CodesUi get() = codesUi(null, null, false).copy(canRead = true)

    val live: LiveUi
        get() = LiveUi(
            live = true,
            cells = liveCells(
                mapOf(
                    0x05 to 90.0, 0x0C to 820.0, ObdPids.BATTERY_VOLTAGE to 14.1, 0x04 to 18.0, 0x0D to 0.0, 0x0B to 33.0,
                    0x0F to 41.0, 0x06 to 2.0, 0x07 to -1.0, 0x0E to 12.0, 0x11 to 3.0,
                ),
                null,
                AlertThresholds(),
            ),
            rate = 6.2,
            rateEstimated = false,
            history = history(SAMPLE_NOW),
            nowMillis = SAMPLE_NOW,
        )

    private val SAMPLE_NOW = System.currentTimeMillis()

    /**
     * 20 minutes of a drive from a cold start, one sample a second, ending at [now]: the engine
     * warms up, then the fan holds it at 92–98 °C; stops at idle every 4 minutes, and a 40 s gap
     * where the adapter dropped.
     */
    fun history(now: Long): List<CarInsightsHost.MetricSample> = (0 until 1_200).mapNotNull { i ->
        if (i in 600 until 640) return@mapNotNull null
        val t = i.toDouble()
        val drive = if (i % 240 < 30) 0.0 else kotlin.math.abs(kotlin.math.sin(t / 37.0))
        val warm = 55.0 + 41.0 * (1 - kotlin.math.exp(-t / 260.0))
        val coolant = if (warm < 92.0) warm else 92.0 + 6.0 * ((t % 180.0) / 180.0)
        val values = mapOf(
            0x05 to coolant,
            0x0C to 820.0 + 1_900.0 * drive,
            ObdPids.BATTERY_VOLTAGE to 14.1 + 0.08 * kotlin.math.sin(t / 50.0),
            0x04 to 18.0 + 45.0 * drive,
            0x0B to 30.0 + 52.0 * drive,
            0x0F to 33.0 + 8.0 * (1 - kotlin.math.exp(-t / 400.0)),
            0x06 to 3.0 * kotlin.math.sin(t / 7.0),
            0x07 to -2.0 + 0.4 * kotlin.math.sin(t / 200.0),
            0x0E to 9.0 + 22.0 * drive,
            0x11 to 3.0 + 32.0 * drive,
        ).mapValues { it.value.toFloat() }
        CarInsightsHost.MetricSample(now - (1_199 - i) * 1_000L, values)
    }

    /** The saved report as [EcuIdentity.report] writes it, parsed like after a restart. */
    private val ecuReport = """
        Identificação da central do motor
        app=1.4.2 lido=2026-12-09 21:40:12
        protocolo=ISO 14230-4 (KWP FAST) endereço=10
        resultado=3 respostas
        funcional 1A 80: "9663518680 · 0261S04123" | bruto="5A 80 …"
        funcional 21 80: 7F 21 11 (serviço não suportado) | bruto="7F 21 11"
        física 10 1A 80: "9663518680 · 0261S04123" | bruto="5A 80 …"
        física 10 1A 87: "1037358406" | bruto="5A 87 …"
        física 10 1A 91: "SW 4.12 · HW 0261" | bruto="5A 91 …"
        física 10 1A 92: NO DATA | bruto="NO DATA"
    """.trimIndent()

    val ecu: EcuUi get() = parseEcuReport(ecuReport)!!.copy(canRead = true)

    val ecuSilent: EcuUi
        get() = EcuUi(read = true, readAtMillis = System.currentTimeMillis() - 3 * 60_000L, lines = emptyList(), note = null, canRead = true, reading = false)

    val ecuUnread = EcuUi(read = false, readAtMillis = null, lines = emptyList(), note = null, canRead = false, reading = false)

    val liveOff = LiveUi(live = false, cells = emptyList(), rate = null, rateEstimated = false)

    val clearReady: ClearUi
        get() = ClearUi(
            count = 2,
            monitorsReady = 5,
            monitorsTotal = 6,
            parked = ClearCheck(tr("dash.diagnostics.clear.check.parked"), true, null),
            engineOff = ClearCheck(tr("dash.diagnostics.clear.check.engine"), true, null),
            report = ClearCheck(tr("dash.diagnostics.clear.check.report"), true, null),
            busy = false,
            error = null,
        )

    val clearBlocked: ClearUi
        get() = clearReady.copy(
            engineOff = ClearCheck(tr("dash.diagnostics.clear.check.engine"), false, tr("dash.diagnostics.clear.hint.engine")),
            report = ClearCheck(tr("dash.diagnostics.clear.check.report"), false, null),
        )
}
