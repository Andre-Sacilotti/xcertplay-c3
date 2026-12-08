package com.shilapi.xcertplay.car

import android.content.Context
import com.shilapi.xcertplay.obd.Dtc
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.ObdSurveyResult
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A readable report of the last survey, saved as `carro.txt` next to the log. The stick sync
 * copies it, so "what the car reports" can be read on a PC without a photo of the screen.
 * Written in pt-BR because it is read by a person, not parsed.
 */
object CarReport {
    const val NAME = "carro.txt"

    private val locale = Locale("pt", "BR")

    fun file(context: Context): File = File(context.applicationContext.filesDir, NAME)

    fun write(context: Context, result: ObdSurveyResult, snapshot: InsightSnapshot?, atMillis: Long) {
        runCatching { file(context).writeText(build(result, snapshot, atMillis)) }
    }

    fun build(result: ObdSurveyResult, snapshot: InsightSnapshot?, atMillis: Long): String = buildString {
        appendLine("RELATÓRIO DO CARRO")
        appendLine(SimpleDateFormat("dd/MM/yyyy HH:mm", locale).format(Date(atMillis)))
        appendLine()

        appendLine("ADAPTADOR")
        appendLine("Nome: ${result.adapter ?: "desconhecido"}")
        appendLine("Descrição: ${result.adapterDescription ?: "desconhecida"}")
        result.protocol?.let { appendLine("Protocolo: ${it.number} · ${it.description}") }
        result.voltage?.let { appendLine("Bateria: ${number(it, 1)} V") }
        if (!result.ok) appendLine("ATENÇÃO: o levantamento falhou: ${result.error ?: "motivo desconhecido"}")
        appendLine()

        appendLine("CENTRAL DO MOTOR")
        result.monitor?.let { monitor ->
            appendLine("Luz de injeção: ${if (monitor.milOn) "ACESA" else "apagada"}")
            appendLine("Códigos gravados: ${monitor.dtcCount}")
        }
        appendLine("Códigos de falha: ${codes(result.storedDtcs)}")
        appendLine("Códigos pendentes: ${codes(result.pendingDtcs)}")
        result.monitor?.incompleteMonitors?.takeIf { it.isNotEmpty() }
            ?.let { appendLine("Monitores incompletos: ${it.joinToString(", ")}") }
        result.vehicleInfo.forEach { (key, value) -> appendLine("$key: $value") }
        appendLine()

        appendLine("DADOS QUE O CARRO INFORMA (${result.readings.size})")
        if (result.readings.isEmpty()) appendLine("nenhum")
        result.readings.forEach { reading ->
            val name = if (reading.pid < 0) "Bateria" else ObdPids.get(reading.pid)?.namePt ?: "PID %02X".format(reading.pid)
            appendLine("$name: ${reading.text}")
        }
        result.failedPids.takeIf { it.isNotEmpty() }?.let { failed ->
            appendLine()
            appendLine("Sem resposta nesta leitura: ${failed.joinToString(" ") { "%02X".format(it) }}")
        }
        result.readsPerSecond?.let { appendLine("Leituras por segundo: ${number(it, 1)}") }
        appendLine()

        if (snapshot != null) {
            appendLine("ESTIMATIVAS DO APP")
            snapshot.odometerKm?.let { appendLine("Hodômetro: ${number(it, 0)} km") }
            snapshot.tank?.takeIf { it.known }?.let { tank ->
                appendLine("Tanque: ${number(tank.liters, 1)} L (${number(tank.fraction * 100, 0)}%)")
                tank.rangeKm?.let { appendLine("Autonomia: ${number(it, 0)} km") }
            }
            snapshot.currentTrip?.let { trip ->
                appendLine("Viagem atual: ${number(trip.distanceKm, 1)} km, máx ${number(trip.maxSpeedKmh, 0)} km/h")
            }
            snapshot.lastTrip?.let { trip ->
                appendLine("Última viagem: ${number(trip.distanceKm, 1)} km")
            }
            appendLine()
        }
    }

    private fun codes(list: List<Dtc>?): String = when {
        list == null -> "não lidos"
        list.isEmpty() -> "nenhum"
        else -> list.joinToString(", ") { dtc -> dtc.description?.let { "${dtc.code} ($it)" } ?: dtc.code }
    }

    private fun number(value: Double, decimals: Int): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = decimals
            maximumFractionDigits = decimals
        }.format(value)
}
