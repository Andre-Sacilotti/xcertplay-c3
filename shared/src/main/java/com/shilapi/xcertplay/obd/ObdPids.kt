package com.shilapi.xcertplay.obd

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * One decoded mode 01 value. [value] is in the PID's unit ([ObdPids.Pid.unit]); [text] is ready
 * for display in pt-BR ("89 °C", "2 150 rpm", "+3,1 %"). [raw] holds the data bytes after the
 * "41 xx" header. [pid] is [ObdPids.BATTERY_VOLTAGE] for the adapter's ATRV reading.
 */
data class ObdReading(
    val pid: Int,
    val value: Double?,
    val text: String,
    val raw: IntArray,
    val elapsedMillis: Long,
) {
    // Arrays compare by identity in generated data-class code; readings compare by content.
    override fun equals(other: Any?): Boolean = other is ObdReading && pid == other.pid &&
        value == other.value && text == other.text && raw.contentEquals(other.raw) &&
        elapsedMillis == other.elapsedMillis

    override fun hashCode(): Int =
        ((pid * 31 + (value?.hashCode() ?: 0)) * 31 + text.hashCode()) * 31 + raw.contentHashCode()
}

/**
 * SAE J1979 mode 01 PIDs this app decodes, with pt-BR and English names. Formulas follow the
 * standard; values outside it (manufacturer PIDs) are not decoded.
 */
object ObdPids {
    /** Pseudo-PID for the adapter's own battery reading (ATRV), so it can travel as a reading. */
    const val BATTERY_VOLTAGE = -1

    class Pid(
        val pid: Int,
        val namePt: String,
        val nameEn: String,
        val unit: String,
        /** Data bytes the formula needs. */
        val bytes: Int,
        val decode: (IntArray) -> Double?,
        val format: (Double) -> String,
    )

    fun get(pid: Int): Pid? = byPid[pid]

    /** Every decodable PID, ascending; [BATTERY_VOLTAGE] is reachable through [get] only. */
    val all: List<Pid>

    /** PIDs set in a 4-byte "supported" bitmap; bit 7 of the first byte is [base] + 1. */
    fun parseSupported(base: Int, bytes: IntArray): Set<Int> {
        val supported = LinkedHashSet<Int>()
        for (bit in 0 until minOf(32, bytes.size * 8)) {
            if (bytes[bit / 8] and (0x80 ushr (bit % 8)) != 0) supported.add(base + 1 + bit)
        }
        return supported
    }

    private val byPid = LinkedHashMap<Int, Pid>()

    init {
        val list = ArrayList<Pid>()
        fun add(pid: Int, pt: String, en: String, unit: String, bytes: Int, decode: (IntArray) -> Double?, format: (Double) -> String) {
            list.add(Pid(pid, pt, en, unit, bytes, decode, format))
        }
        fun percent(pid: Int, pt: String, en: String) = add(pid, pt, en, "%", 1, { it[0] * 100.0 / 255 }, { number(it, 0) + " %" })
        fun trim(pid: Int, pt: String, en: String) = add(pid, pt, en, "%", 1, { it[0] * 100.0 / 128 - 100 }, { signed(it, 1) + " %" })
        fun temperature(pid: Int, pt: String, en: String) = add(pid, pt, en, "°C", 1, { it[0] - 40.0 }, { number(it, 0) + " °C" })
        fun word(data: IntArray) = data[0] * 256 + data[1]

        add(0x01, "Luz de injeção e códigos", "Monitor status since DTCs cleared", "", 4, { (it[0] and 0x7F).toDouble() }, { codes(it.toInt()) })
        add(0x03, "Sistema de combustível", "Fuel system status", "", 2, { it[0].toDouble() }, { fuelSystem(it.toInt()) })
        percent(0x04, "Carga do motor", "Calculated engine load")
        temperature(0x05, "Temperatura do motor", "Engine coolant temperature")
        trim(0x06, "Correção curta da mistura (banco 1)", "Short term fuel trim, bank 1")
        trim(0x07, "Correção longa da mistura (banco 1)", "Long term fuel trim, bank 1")
        trim(0x08, "Correção curta da mistura (banco 2)", "Short term fuel trim, bank 2")
        trim(0x09, "Correção longa da mistura (banco 2)", "Long term fuel trim, bank 2")
        add(0x0A, "Pressão de combustível", "Fuel pressure", "kPa", 1, { it[0] * 3.0 }, { number(it, 0) + " kPa" })
        add(0x0B, "Pressão no coletor (MAP)", "Intake manifold absolute pressure", "kPa", 1, { it[0].toDouble() }, { number(it, 0) + " kPa" })
        add(0x0C, "Rotação do motor", "Engine speed", "rpm", 2, { word(it) / 4.0 }, { number(it, 0) + " rpm" })
        add(0x0D, "Velocidade", "Vehicle speed", "km/h", 1, { it[0].toDouble() }, { number(it, 0) + " km/h" })
        add(0x0E, "Avanço de ignição", "Timing advance", "°", 1, { it[0] / 2.0 - 64 }, { number(it, 1) + "°" })
        temperature(0x0F, "Temperatura do ar admitido", "Intake air temperature")
        add(0x10, "Fluxo de ar (MAF)", "Mass air flow rate", "g/s", 2, { word(it) / 100.0 }, { number(it, 2) + " g/s" })
        percent(0x11, "Posição da borboleta", "Throttle position")
        add(0x13, "Sondas lambda presentes", "Oxygen sensors present", "", 1, { it[0].toDouble() }, { oxygenSensors(it.toInt()) })
        for (index in 0 until 8) {
            val location = "B${index / 4 + 1}S${index % 4 + 1}"
            add(0x14 + index, "Sonda lambda $location", "Oxygen sensor $location voltage", "V", 2, { it[0] / 200.0 }, { number(it, 2) + " V" })
        }
        add(0x1C, "Norma OBD do veículo", "OBD standard", "", 1, { it[0].toDouble() }, { obdStandard(it.toInt()) })
        add(0x1F, "Tempo desde a partida", "Run time since engine start", "s", 2, { word(it).toDouble() }, { duration(it) })
        add(0x21, "Distância com a luz de injeção acesa", "Distance traveled with MIL on", "km", 2, { word(it).toDouble() }, { number(it, 0) + " km" })
        percent(0x2C, "EGR comandada", "Commanded EGR")
        trim(0x2D, "Erro da EGR", "EGR error")
        percent(0x2E, "Purga do cânister comandada", "Commanded evaporative purge")
        percent(0x2F, "Nível de combustível", "Fuel tank level input")
        add(0x30, "Aquecimentos desde que os códigos foram apagados", "Warm-ups since codes cleared", "", 1, { it[0].toDouble() }, { number(it, 0) })
        add(0x31, "Distância desde que os códigos foram apagados", "Distance traveled since codes cleared", "km", 2, { word(it).toDouble() }, { number(it, 0) + " km" })
        add(0x33, "Pressão atmosférica", "Absolute barometric pressure", "kPa", 1, { it[0].toDouble() }, { number(it, 0) + " kPa" })
        for (index in 0 until 4) {
            val location = "B${index % 2 + 1}S${index / 2 + 1}"
            add(0x3C + index, "Temperatura do catalisador $location", "Catalyst temperature $location", "°C", 2, { word(it) / 10.0 - 40 }, { number(it, 0) + " °C" })
        }
        add(0x42, "Tensão da central", "Control module voltage", "V", 2, { word(it) / 1000.0 }, { number(it, 1) + " V" })
        add(0x43, "Carga absoluta", "Absolute load value", "%", 2, { word(it) * 100.0 / 255 }, { number(it, 0) + " %" })
        add(0x44, "Lambda comandado", "Commanded air-fuel equivalence ratio", "λ", 2, { word(it) * 2.0 / 65536 }, { "λ " + number(it, 2) })
        percent(0x45, "Posição relativa da borboleta", "Relative throttle position")
        temperature(0x46, "Temperatura ambiente", "Ambient air temperature")
        percent(0x47, "Posição da borboleta B", "Absolute throttle position B")
        percent(0x48, "Posição da borboleta C", "Absolute throttle position C")
        percent(0x49, "Posição do pedal D", "Accelerator pedal position D")
        percent(0x4A, "Posição do pedal E", "Accelerator pedal position E")
        percent(0x4B, "Posição do pedal F", "Accelerator pedal position F")
        percent(0x4C, "Borboleta comandada", "Commanded throttle actuator")
        add(0x4D, "Tempo com a luz de injeção acesa", "Time run with MIL on", "min", 2, { word(it).toDouble() }, { minutes(it) })
        add(0x4E, "Tempo desde que os códigos foram apagados", "Time since trouble codes cleared", "min", 2, { word(it).toDouble() }, { minutes(it) })
        add(0x51, "Tipo de combustível", "Fuel type", "", 1, { it[0].toDouble() }, { fuelType(it.toInt()) })
        percent(0x52, "Teor de etanol", "Ethanol fuel percentage")
        percent(0x5A, "Posição relativa do pedal", "Relative accelerator pedal position")
        temperature(0x5C, "Temperatura do óleo", "Engine oil temperature")
        add(0x5E, "Consumo de combustível", "Engine fuel rate", "L/h", 2, { word(it) / 20.0 }, { number(it, 1) + " L/h" })
        add(0x61, "Torque pedido pelo motorista", "Driver's demand engine percent torque", "%", 1, { it[0] - 125.0 }, { number(it, 0) + " %" })
        add(0x62, "Torque real do motor", "Actual engine percent torque", "%", 1, { it[0] - 125.0 }, { number(it, 0) + " %" })
        add(0x63, "Torque de referência do motor", "Engine reference torque", "N·m", 2, { word(it).toDouble() }, { number(it, 0) + " N·m" })

        list.sortBy { it.pid }
        all = list.toList()
        add(BATTERY_VOLTAGE, "Bateria", "Battery", "V", 2, { word(it) / 1000.0 }, { number(it, 1) + " V" })
        list.forEach { byPid[it.pid] = it }
    }

    /**
     * Display text for a decoded reading. Mostly [Pid.format]; PID 01 also shows the MIL state,
     * which lives in a bit the numeric value (the code count) cannot carry.
     */
    internal fun text(pid: Pid, data: IntArray, value: Double): String = when (pid.pid) {
        0x01 -> (if (data[0] and 0x80 != 0) "Luz de injeção acesa, " else "Luz de injeção apagada, ") + codes(value.toInt())
        else -> pid.format(value)
    }

    /** Battery millivolts as the two bytes [BATTERY_VOLTAGE] decodes. */
    internal fun voltageBytes(volts: Double): IntArray {
        val millivolts = (volts * 1000).roundToLong().coerceIn(0, 0xFFFF).toInt()
        return intArrayOf(millivolts shr 8, millivolts and 0xFF)
    }

    /**
     * pt-BR number: decimal comma and a space between thousands ("2 150", "14,1"). Rounding goes
     * through Locale.ROOT so the device locale cannot change the separators.
     */
    internal fun number(value: Double, decimals: Int): String {
        val text = String.format(Locale.ROOT, "%.${decimals}f", abs(value))
        val integer = text.substringBefore('.')
        val fraction = text.substringAfter('.', "")
        val grouped = StringBuilder()
        integer.forEachIndexed { index, digit ->
            if (index > 0 && (integer.length - index) % 3 == 0) grouped.append(' ')
            grouped.append(digit)
        }
        val negative = value < 0 && text.any { it in '1'..'9' }
        return (if (negative) "-" else "") + grouped + (if (fraction.isEmpty()) "" else ",$fraction")
    }

    /** Explicit sign for corrections, where the direction is the point: "+3,1", "-0,8", "0,0". */
    internal fun signed(value: Double, decimals: Int): String {
        val text = number(value, decimals)
        return if (value > 0 && text.any { it in '1'..'9' }) "+$text" else text
    }

    private fun codes(count: Int): String = when (count) {
        0 -> "nenhum código"
        1 -> "1 código"
        else -> "$count códigos"
    }

    private fun duration(seconds: Double): String {
        val total = seconds.roundToLong()
        val hours = total / 3600
        val minutes = total % 3600 / 60
        val rest = total % 60
        return when {
            hours > 0 -> String.format(Locale.ROOT, "%d h %02d min", hours, minutes)
            minutes > 0 -> String.format(Locale.ROOT, "%d min %02d s", minutes, rest)
            else -> "$rest s"
        }
    }

    private fun minutes(value: Double): String {
        val total = value.roundToLong()
        return if (total < 60) "$total min" else String.format(Locale.ROOT, "%s h %02d min", number((total / 60).toDouble(), 0), total % 60)
    }

    private fun fuelSystem(status: Int): String = when (status) {
        0 -> "Desligado"
        1 -> "Malha aberta (motor frio)"
        2 -> "Malha fechada (sonda lambda)"
        4 -> "Malha aberta (carga alta ou desaceleração)"
        8 -> "Malha aberta (falha no sistema)"
        16 -> "Malha fechada com falha na sonda"
        else -> "Código $status"
    }

    private fun oxygenSensors(mask: Int): String {
        val present = (0 until 8).filter { mask and (1 shl it) != 0 }.map { "B${it / 4 + 1}S${it % 4 + 1}" }
        return if (present.isEmpty()) "nenhuma" else present.joinToString(", ")
    }

    private fun obdStandard(code: Int): String = when (code) {
        1 -> "OBD-II (CARB)"
        2 -> "OBD (EPA)"
        3 -> "OBD e OBD-II"
        4 -> "OBD-I"
        5 -> "Sem OBD"
        6 -> "EOBD (Europa)"
        7 -> "EOBD e OBD-II"
        8 -> "EOBD e OBD"
        9 -> "EOBD, OBD e OBD-II"
        10 -> "JOBD (Japão)"
        11 -> "JOBD e OBD-II"
        12 -> "JOBD e EOBD"
        13 -> "JOBD, EOBD e OBD-II"
        17 -> "EMD"
        18 -> "EMD+"
        21 -> "WWH-OBD"
        28 -> "OBDBr-1 (Brasil)"
        29 -> "OBDBr-2 (Brasil)"
        30 -> "KOBD (Coreia)"
        31 -> "IOBD I (Índia)"
        32 -> "IOBD II (Índia)"
        else -> "Código $code"
    }

    private fun fuelType(code: Int): String = when (code) {
        0 -> "Não informado"
        1 -> "Gasolina"
        2 -> "Metanol"
        3 -> "Etanol"
        4 -> "Diesel"
        5 -> "GLP"
        6 -> "GNV"
        7 -> "Propano"
        8 -> "Elétrico"
        9 -> "Bicombustível (gasolina)"
        10 -> "Bicombustível (metanol)"
        11 -> "Bicombustível (etanol)"
        12 -> "Bicombustível (GLP)"
        13 -> "Bicombustível (GNV)"
        14 -> "Bicombustível (propano)"
        15 -> "Bicombustível (elétrico)"
        16 -> "Bicombustível (elétrico e combustão)"
        17 -> "Híbrido (gasolina)"
        18 -> "Híbrido (etanol)"
        19 -> "Híbrido (diesel)"
        20 -> "Híbrido (elétrico)"
        21 -> "Híbrido (elétrico e combustão)"
        22 -> "Híbrido (regenerativo)"
        23 -> "Bicombustível (diesel)"
        else -> "Código $code"
    }
}
