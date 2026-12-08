package com.shilapi.xcertplay.obd

import java.io.IOException
import java.util.Locale

/** What [ObdSurvey] found. [ok] is false when the car could not be reached or the link broke. */
data class ObdSurveyResult(
    val ok: Boolean,
    val error: String?,
    val adapter: String?,
    val adapterDescription: String?,
    val protocol: ObdProtocol?,
    val voltage: Double?,
    val supported: Set<Int>,
    val readings: List<ObdReading>,
    val failedPids: List<Int>,
    val storedDtcs: List<Dtc>?,
    val pendingDtcs: List<Dtc>?,
    val monitor: MonitorStatus?,
    val vehicleInfo: Map<String, String>,
    val readsPerSecond: Double?,
    val multiPidWorks: Boolean,
)

/**
 * First-contact survey, run once when the adapter is new; answers "what does this car support".
 *
 * Progress goes to [progress] in pt-BR for the screen; the full English report goes to [log],
 * one line per fact, prefixed "obd: survey: ", with the raw replies of whatever failed so a
 * remote reader can tell an unsupported PID from a flaky adapter. Read-only: codes are never
 * cleared here.
 */
class ObdSurvey(
    private val client: ObdClient,
    private val log: (String) -> Unit,
    private val progress: (String) -> Unit = {},
) {
    fun run(throughputSeconds: Int = 10): ObdSurveyResult {
        val state = State()
        try {
            survey(state, throughputSeconds)
        } catch (e: IOException) {
            state.error = "A conexão com o adaptador caiu durante o levantamento (${e.message})."
            report("link lost: ${e.message}")
        }
        val result = ObdSurveyResult(
            ok = state.reachedCar && state.error == null,
            error = state.error,
            adapter = state.adapter,
            adapterDescription = state.adapterDescription,
            protocol = state.protocol,
            voltage = state.voltage,
            supported = state.supported,
            readings = state.readings,
            failedPids = state.failedPids,
            storedDtcs = state.storedDtcs,
            pendingDtcs = state.pendingDtcs,
            monitor = state.monitor,
            vehicleInfo = state.vehicleInfo,
            readsPerSecond = state.readsPerSecond,
            multiPidWorks = state.multiPidWorks,
        )
        report("result ok=${result.ok}${result.error?.let { " error=\"$it\"" } ?: ""}")
        progress(if (result.ok) "Levantamento concluído." else "Levantamento interrompido: ${result.error}")
        return result
    }

    private class State {
        var reachedCar = false
        var error: String? = null
        var adapter: String? = null
        var adapterDescription: String? = null
        var protocol: ObdProtocol? = null
        var voltage: Double? = null
        var supported: Set<Int> = emptySet()
        val readings = ArrayList<ObdReading>()
        val failedPids = ArrayList<Int>()
        var storedDtcs: List<Dtc>? = null
        var pendingDtcs: List<Dtc>? = null
        var monitor: MonitorStatus? = null
        var vehicleInfo: Map<String, String> = emptyMap()
        var readsPerSecond: Double? = null
        var multiPidWorks = false
    }

    private fun survey(state: State, throughputSeconds: Int) {
        val linked = client.protocol
        progress(
            if (linked != null) "1/10 Usando a conexão já aberta…"
            else "1/10 Conectando ao adaptador e procurando o protocolo do carro (pode levar uns 10 s)…",
        )
        // An ATZ on a live link makes K-line clones forget the protocol, and the fresh search
        // then fails with "SEARCHING... UNABLE TO CONNECT" even with the engine running.
        val init = if (linked != null) {
            report("init: reusing the open link, protocol ${linked.number} ${linked.description}; adapter not reset")
            ObdClient.InitResult(true, client.adapterName, linked, null)
        } else {
            client.initialize()
        }
        state.adapter = init.adapter
        state.protocol = init.protocol
        report("adapter=\"${init.adapter ?: "none"}\" init ok=${init.ok}")
        if (!init.ok) {
            state.error = init.error
            report("init failed: ${init.error}; last reply ${raw(client.lastReply)}")
            // The adapter itself may still answer; its voltage tells "ignition off" from "dead link".
            if (init.adapter != null) {
                state.adapterDescription = client.adapterDescription()
                state.voltage = client.voltage()
                report("adapter description=\"${state.adapterDescription ?: "none"}\" battery=${volts(state.voltage)}")
            }
            return
        }
        state.reachedCar = true
        report("protocol=${init.protocol?.number} \"${init.protocol?.description}\" can=${init.protocol?.isCan}")

        progress("2/10 Lendo a identificação do adaptador…")
        state.adapterDescription = client.adapterDescription()
        report("adapter description=\"${state.adapterDescription ?: "none"}\" (AT@1 ${raw(client.lastReply)})")

        progress("3/10 Medindo a tensão da bateria…")
        state.voltage = client.voltage()
        report("battery=${volts(state.voltage)}${if (state.voltage == null) " ATRV ${raw(client.lastReply)}" else ""}")

        progress("4/10 Descobrindo quais dados o carro informa…")
        state.supported = client.supportedPids()
        report("supported (${state.supported.size}): ${state.supported.joinToString(" ") { "%02X".format(it) }}")
        if (state.supported.isEmpty()) report("supported PIDs unreadable: last reply ${raw(client.lastReply)}")

        val decodable = state.supported.filter { ObdPids.get(it) != null }
        val skipped = state.supported.filter { ObdPids.get(it) == null && it % 0x20 != 0 }
        if (skipped.isNotEmpty()) report("supported but not decoded here: ${skipped.joinToString(" ") { "%02X".format(it) }}")
        decodable.forEachIndexed { index, pid ->
            progress("5/10 Lendo cada dado (${index + 1} de ${decodable.size})…")
            val reading = client.read(pid)
            val name = ObdPids.get(pid)?.nameEn
            if (reading != null) {
                state.readings.add(reading)
                report(
                    "pid %02X %s = %s \"%s\" raw=%s in %d ms".format(
                        pid, name, reading.value?.let { String.format(Locale.ROOT, "%.3f", it) }, reading.text,
                        ElmParser.hex(reading.raw), reading.elapsedMillis,
                    ),
                )
            } else {
                state.failedPids.add(pid)
                report("pid %02X %s FAILED %s".format(pid, name, raw(client.lastReply)))
            }
        }

        progress("6/10 Verificando a prontidão dos monitores…")
        state.monitor = if (0x01 in state.supported || state.supported.isEmpty()) client.monitorStatus() else null
        val monitor = state.monitor
        if (monitor != null) {
            report("monitor MIL=${if (monitor.milOn) "on" else "off"} dtcCount=${monitor.dtcCount}")
            report("monitor incomplete: ${monitor.incompleteMonitors.joinToString(", ").ifEmpty { "none" }}")
            report("monitor complete: ${monitor.completeMonitors.joinToString(", ").ifEmpty { "none" }}")
        } else {
            report("monitor status unavailable: ${raw(client.lastReply)}")
        }

        progress("7/10 Lendo códigos de falha…")
        state.storedDtcs = client.readDtcs(pending = false)
        report("stored DTCs: ${dtcs(state.storedDtcs)}")
        state.pendingDtcs = client.readDtcs(pending = true)
        report("pending DTCs: ${dtcs(state.pendingDtcs)}")

        progress("8/10 Lendo a identificação do veículo (VIN)…")
        state.vehicleInfo = client.vehicleInfo()
        if (state.vehicleInfo.isEmpty()) report("vehicle info: none (mode 09 0900 ${raw(client.lastReply)})")
        state.vehicleInfo.forEach { (key, value) -> report("vehicle info $key=\"$value\"") }

        val loop = listOf(0x0C, 0x0D, 0x05).filter { it in state.supported }
        if (throughputSeconds > 0 && loop.isNotEmpty()) {
            progress("9/10 Medindo quantas leituras por segundo o carro aguenta ($throughputSeconds s)…")
            measureThroughput(state, loop, throughputSeconds)
        } else {
            report("throughput: skipped (pids=${loop.size}, seconds=$throughputSeconds)")
        }

        progress("10/10 Testando várias leituras num pedido só…")
        if (0x0C in state.supported && 0x0D in state.supported) {
            val readings = client.readMany(listOf(0x0C, 0x0D))
            state.multiPidWorks = 0x0C in readings && 0x0D in readings
            report("multi-PID 010C0D works=${state.multiPidWorks} ${raw(client.lastReply)}")
        } else {
            report("multi-PID: skipped, 0C or 0D unsupported")
        }
    }

    private fun measureThroughput(state: State, pids: List<Int>, seconds: Int) {
        val started = System.nanoTime()
        val budget = seconds * 1_000_000_000L
        var good = 0
        var failed = 0
        var slowest = 0L
        while (System.nanoTime() - started < budget) {
            for (pid in pids) {
                val reading = client.read(pid)
                if (reading != null) {
                    good++
                    slowest = maxOf(slowest, reading.elapsedMillis)
                } else {
                    failed++
                    if (failed <= 3) report("throughput: pid %02X failed %s".format(pid, raw(client.lastReply)))
                }
            }
        }
        val elapsed = (System.nanoTime() - started) / 1e9
        val rate = good / elapsed
        state.readsPerSecond = rate
        report(
            String.format(
                Locale.ROOT, "throughput: %d good, %d failed in %.1f s = %.2f reads/s (pids %s), slowest %d ms",
                good, failed, elapsed, rate, pids.joinToString(",") { "%02X".format(it) }, slowest,
            ),
        )
    }

    private fun report(line: String) = log("obd: survey: $line")

    private fun raw(reply: ElmReply?): String =
        if (reply == null) "(none)" else "'${reply.command}' -> ${reply.error ?: "OK"} \"${ElmParser.printable(reply.raw)}\" ${reply.elapsedMillis} ms"

    private fun volts(value: Double?): String = value?.let { String.format(Locale.ROOT, "%.2f V", it) } ?: "unknown"

    private fun dtcs(list: List<Dtc>?): String = when {
        list == null -> "request failed ${raw(client.lastReply)}"
        list.isEmpty() -> "none"
        else -> list.joinToString("; ") { "${it.code} (${it.description ?: "no generic description"})" }
    }
}
