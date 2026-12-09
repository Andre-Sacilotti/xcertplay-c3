package com.shilapi.xcertplay.ui.dash.settings

import com.shilapi.xcertplay.AppTimeZone
import com.shilapi.xcertplay.obd.insight.LearnedRange
import com.shilapi.xcertplay.obd.insight.MaintenanceItem
import com.shilapi.xcertplay.obd.insight.MaintenanceStatus
import com.shilapi.xcertplay.ui.i18n.tr
import java.util.Calendar

/** Sample data of the Ajustes previews, close to the mockups. Getters, so the strings follow the language. */
internal object SettingsSamples {
    const val TALKING_PROGRESS = "4/10 Descobrindo quais dados o carro informa…"

    val choose: AdapterUi.Choose
        get() = AdapterUi.Choose(
            rows = listOf(
                CandidateRow("00:1D:A5:68:98:8B", "OBDII", tr("dash.settings.adapter.row.likely"), tr("dash.settings.adapter.signal.strong")),
                CandidateRow("8C:DE:52:11:20:3F", "V-LINK", tr("dash.settings.adapter.row.other_adapter"), tr("dash.settings.adapter.signal.weak")),
            ),
            selected = "00:1D:A5:68:98:8B",
            scanning = false,
            message = null,
        )

    val connected: AdapterUi.Details
        get() = AdapterUi.Details(
            status = LinkStatus.CONNECTED,
            subline = tr("dash.settings.adapter.auto"),
            rows = listOf(
                tr("dash.settings.adapter.row.adapter") to "OBDII · ELM327 v1.5",
                tr("dash.settings.adapter.row.protocol") to prettyProtocol("ISO 14230-4 (KWP FAST)", "5"),
                tr("dash.settings.adapter.row.reads") to tr("dash.settings.adapter.reads.value", "value" to "6,2"),
                tr("dash.settings.adapter.row.voltage") to "14,1 V",
            ),
            reported = ReportedData(
                count = 21,
                yes = listOf("coolant", "rpm", "speed", "load", "map", "intake", "trims", "lambda", "advance").map { tr("dash.settings.adapter.data.$it") },
                no = listOf("tank", "ethanol", "ambient").map { tr("dash.settings.adapter.data.$it") },
                note = tr("dash.settings.adapter.note.tank") + " " + tr("dash.settings.adapter.note.blocks"),
            ),
        )

    val gpsNoFix = GpsUi(
        state = GpsState.RUNNING,
        satellites = listOf(SatelliteBar("G12", 14f, false), SatelliteBar("G25", 11f, false), SatelliteBar("R70", 9f, false)),
        fixAgeMillis = 4 * 60_000L,
        accuracyMeters = null,
        runningMillis = 40_000L,
        recording = false,
        recordedLines = 0,
    )

    val gpsOk = GpsUi(
        state = GpsState.RUNNING,
        satellites = listOf(
            SatelliteBar("G12", 41f, true), SatelliteBar("G25", 38f, true), SatelliteBar("G5", 36f, true), SatelliteBar("R70", 33f, true),
            SatelliteBar("G29", 31f, true), SatelliteBar("R71", 27f, false), SatelliteBar("E11", 24f, false), SatelliteBar("G2", 18f, false),
            SatelliteBar("S48", 12f, false),
        ),
        fixAgeMillis = 1_000L,
        accuracyMeters = 5f,
        runningMillis = 90_000L,
        recording = true,
        recordedLines = 412,
    )

    val limits = AlertLimits(coolantWarnC = 107, coolantCriticalC = 112, chargingWarnDeciVolts = 130, chargingCriticalDeciVolts = 123, breakReminder = true)

    val learned = LearnedRange(hours = 21.0, lowC = 86.0, highC = 99.0)

    private const val DAY = 86_400_000L

    val car: CarUi
        get() {
            val now = System.currentTimeMillis()
            fun status(id: String, name: String, km: Double?, days: Int?, due: Boolean = false, soon: Boolean = false, done: Boolean = true, interval: Double? = 10_000.0) =
                MaintenanceStatus(
                    MaintenanceItem(id, name, interval, 12, if (done) 80_000.0 else null, if (done) now - 90 * DAY else null),
                    km, days, due, soon, if (done) 90 else null,
                )
            val rows = listOf(
                status("oil", "Óleo e filtro de óleo", 688.0, 92, soon = false),
                status("tire_pressure", "Calibragem dos pneus", null, -3, due = true, interval = null),
                status("cold_start_tank", "Tanquinho de partida a frio", null, 12, soon = true, interval = null),
                status("air_filter", "Filtro de ar", 5_688.0, 275),
                status("spark_plugs", "Velas", 15_688.0, null),
                status("timing_belt", "Correia dentada", null, null, done = false, interval = 50_000.0),
            ).map { maintenanceRow(it, justDone = false) }
            return CarUi(
                odometerKm = 84_312.0,
                correctionPercent = 1.2,
                tankLiters = 47.0,
                gasolineEthanolPercent = 30,
                displacementLiters = 1.36,
                maintenance = rows,
            )
        }

    val updateOffer = UpdatesUi(
        installed = "1.4.2",
        offer = OfferUi("1.4.3", "carplay-NOVO-1.4.3.apk", "3f9a0c2b7d41e85a19c0b6f2e4d3a1987c6b5a4f3e2d1c0b9a8f7e6d5c4b3a29", 24_380_000L),
        stickAllowed = true,
        stickPresent = true,
        busy = false,
        parked = true,
    )

    val updateNone = updateOffer.copy(offer = null)

    val data: DataUi
        get() {
            val today = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 21)
                set(Calendar.MINUTE, 40)
            }.timeInMillis
            return DataUi(
                stickAllowed = true,
                stickPresent = true,
                busy = false,
                lastCopy = LastCopy(ok = true, atMillis = today, reason = null),
                backupDays = 14,
                lastBackupMillis = today - 10 * 60_000L,
                zoneMode = AppTimeZone.MODE_AUTO,
                appZone = "UTC-3",
                systemZone = "UTC+8",
            )
        }
}
