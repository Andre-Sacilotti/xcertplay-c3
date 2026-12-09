package com.shilapi.xcertplay.ui.dash.diagnostics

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
        )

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
