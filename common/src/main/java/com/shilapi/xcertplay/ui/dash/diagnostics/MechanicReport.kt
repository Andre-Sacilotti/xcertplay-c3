package com.shilapi.xcertplay.ui.dash.diagnostics

import com.shilapi.xcertplay.obd.DtcReport
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.ObdReading
import com.shilapi.xcertplay.obd.insight.DtcCatalog
import com.shilapi.xcertplay.ui.dash.DashEnv
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Para o mecânico": the codes with their meanings and likely causes, the lamp, the self-tests,
 * the freeze frame and the engine now, as plain pt-BR text a mechanic can read on paper or a PC.
 * Always pt-BR, like `carro.txt`: it is for the workshop, not the screen language.
 */
internal object MechanicReport {
    private val locale = Locale("pt", "BR")

    fun build(env: DashEnv, atMillis: Long): String {
        val obd = env.obd
        return build(
            report = env.insights?.snapshot?.diagnostics,
            odometerKm = env.insights?.snapshot?.odometerKm,
            adapter = obd?.adapter?.second,
            protocol = obd?.detail.takeIf { obd?.phase == com.shilapi.xcertplay.car.CarObdController.Phase.LIVE },
            live = obd?.live.orEmpty(),
            ecu = ecuUi(obd, parked = false),
            atMillis = atMillis,
        )
    }

    fun build(report: DtcReport?, odometerKm: Double?, adapter: String?, protocol: String?, live: List<ObdReading>, ecu: EcuUi?, atMillis: Long): String = buildString {
        val stamp = SimpleDateFormat("dd/MM/yyyy HH:mm", locale)
        appendLine("CITROËN C3 1.4 FLEX · RELATÓRIO PARA O MECÂNICO")
        appendLine("Gerado em ${stamp.format(Date(atMillis))}")
        odometerKm?.let { appendLine("Hodômetro: ~${number(it, 0)} km (estimado pelo app)") }
        adapter?.let { appendLine("Adaptador: $it" + (protocol?.let { p -> " · $p" } ?: "")) }
        appendLine()
        if (ecu != null && ecu.read) {
            appendLine("CENTRAL DO MOTOR (identificação)")
            if (ecu.lines.isEmpty()) appendLine("A central não respondeu à identificação.")
            for (line in ecu.lines) appendLine("  ${line.addressing} ${line.request}: ${line.text}")
            appendLine()
        }
        if (report == null) {
            appendLine("Os códigos ainda não foram lidos.")
            return@buildString
        }
        appendLine("Leitura da central em ${stamp.format(Date(report.readAtMillis))}")
        appendLine("Luz de injeção: ${if (report.milOn) "ACESA" else "apagada"}")
        report.distanceWithMilKm?.takeIf { it > 0 }?.let { appendLine("Rodado com a luz acesa: ${number(it, 0)} km") }
        appendLine()
        appendLine("CÓDIGOS (${report.codes.size})")
        if (report.codes.isEmpty()) appendLine("Nenhum código gravado ou pendente.")
        for (entry in report.codes) {
            val info = DtcCatalog.describe(entry.code)
            val state = when {
                entry.confirmed && entry.pending -> "confirmado e pendente"
                entry.confirmed -> "confirmado"
                else -> "pendente"
            }
            appendLine("${entry.code} · $state · ${info.title}")
            if (info.causes.isNotEmpty()) appendLine("  Causas prováveis no C3 1.4 (não é diagnóstico): ${info.causes.joinToString("; ")}")
            appendLine("  ${info.advice}")
        }
        report.freezeFrame?.let { frame ->
            appendLine()
            appendLine("O MOMENTO DO DEFEITO (${frame.code})")
            val parts = listOfNotNull(
                frame.rpm?.let { "${number(it, 0)} rpm" },
                frame.speedKmh?.let { "${number(it, 0)} km/h" },
                frame.coolantC?.let { "motor a ${number(it, 0)} °C" },
                frame.loadPercent?.let { "carga ${number(it, 0)}%" },
            )
            appendLine(if (parts.isEmpty()) "A central não guardou dados." else parts.joinToString(" · "))
        }
        if (report.monitors.isNotEmpty()) {
            appendLine()
            appendLine("AUTOTESTES DA ECU: ${report.monitorsComplete} de ${report.monitors.size} prontos")
            for (monitor in report.monitors) appendLine("  ${monitor.name}: ${if (monitor.complete) "pronto" else "falta"}")
        }
        val values = live.filter { it.value != null }
        if (values.isNotEmpty()) {
            appendLine()
            appendLine("MOTOR AGORA")
            for (reading in values) {
                val name = if (reading.pid == ObdPids.BATTERY_VOLTAGE) "Bateria" else ObdPids.get(reading.pid)?.namePt ?: "PID %02X".format(reading.pid)
                appendLine("  $name: ${reading.text}")
            }
        }
    }

    private fun number(value: Double, decimals: Int): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = decimals
            maximumFractionDigits = decimals
        }.format(value)
}
