package com.shilapi.xcertplay.obd

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A simulated ELM327 + ECU, for tests and for running the app without a car.
 *
 * The adapter side mimics a v1.5 clone closely enough for a real client: echo on after ATZ,
 * ATE/ATL/ATS/ATH respected, "SEARCHING..." on the first request after ATSP0, "STOPPED" when the
 * client talks over a reply, '>' prompts. The ECU side is a small engine model driven by [clock]:
 * ignition on (battery 12.4 V), the starter pulls the battery to ~10.2 V for the last second
 * before the engine starts at [ENGINE_START_SECONDS], then it warms from 25 °C to ~90 °C and
 * loops idle / accelerate / cruise / brake. [delayScale] multiplies every simulated delay
 * (search, ATZ, per-request latency) so tests can run the same dialogue in a fraction of the time.
 */
class ElmSimulator(
    private val profile: Profile = Profile.C3_KWP,
    private val clock: () -> Long = System::currentTimeMillis,
    private val delayScale: Double = 1.0,
) {
    enum class Profile {
        /**
         * Citroën C3 1.4 flex 2009, Bosch ME7: KWP2000 fast init, ~120 ms per request, P0480 stored
         * (lamp off) with its freeze frame, nothing pending.
         */
        C3_KWP,

        /** A CAN 11/500 car with an ECM and a TCM, multi-PID requests, VIN over ISO-TP, two DTCs (lamp on). */
        GENERIC_CAN,

        /** The C3 with the key out: the adapter answers, the ECU never does. */
        IGNITION_OFF,

        /**
         * The C3 with a radiator fan that never switches on, in heavier traffic: each loop starts
         * with a 2-minute stop, and once warm the coolant climbs towards ~112 °C whenever the car
         * idles, cooling back down when it moves.
         */
        C3_FAN_FAIL,

        /** An adapter that swallows everything, to exercise timeouts. */
        SILENT,
    }

    private class Car(
        val protocol: String,
        val description: String,
        val ecm: Set<Int>,
        val tcm: Set<Int>,
        val mode09: Boolean,
        val multiPid: Boolean,
        val requestMillis: Long,
        val stored: List<Int>,
        val milOnWithCodes: Boolean,
        /** Mode 02 frame 0 for the first stored code: rpm, km/h, coolant °C, load %. */
        val freezeFrame: DoubleArray,
        val ignitionOn: Boolean,
        val adapterDescription: String,
        val obdStandard: Int,
    )

    private val car = when (profile) {
        Profile.GENERIC_CAN -> Car(
            "6", "ISO 15765-4 (CAN 11/500)", pids(CAN_PIDS), setOf(0x0D), mode09 = true, multiPid = true,
            requestMillis = 40, stored = listOf(0x0171, 0x0420), milOnWithCodes = true,
            freezeFrame = doubleArrayOf(2_300.0, 64.0, 91.0, 72.0), ignitionOn = true,
            adapterDescription = "?", obdStandard = 29,
        )
        else -> Car(
            "5", "ISO 14230-4 (KWP FAST)", pids(C3_PIDS), emptySet(), mode09 = false, multiPid = false,
            requestMillis = 120, stored = listOf(0x0480), milOnWithCodes = false,
            // Stored idling hot in traffic, when the fan should have switched on.
            freezeFrame = doubleArrayOf(860.0, 0.0, 104.0, 22.0), ignitionOn = profile != Profile.IGNITION_OFF,
            adapterDescription = "OBDII to RS232 Interpreter", obdStandard = 6,
        )
    }

    private val startMillis = clock()
    private val fanFails = profile == Profile.C3_FAN_FAIL

    // Adapter settings, reset by ATZ / ATD; the protocol choice survives a reset like on a real chip.
    private var echo = true
    private var linefeeds = false
    private var spaces = true
    private var headers = false
    /** ATSH: the K-line header requests go out with; the target byte decides who answers. */
    private var header = FUNCTIONAL_HEADER
    private var protocol = "0"
    private var connected = false
    private var lastCommand = ""

    // ECU memory: Mode 04 clears the codes, the freeze frame, the lamp distance and readiness together.
    private var stored = car.stored
    private var pending = emptyList<Int>()
    private var frozen: DoubleArray? = car.freezeFrame.takeIf { car.stored.isNotEmpty() }
    private var clearedAtMillis: Long? = null

    /** Serves one client: reads commands from [input], writes replies to [output] until EOF or close. Blocking. */
    @Synchronized
    fun serve(input: InputStream, output: OutputStream) {
        try {
            if (profile == Profile.SILENT) {
                val sink = ByteArray(256)
                while (input.read(sink) >= 0) Unit
                return
            }
            val line = StringBuilder()
            while (true) {
                val byte = input.read()
                if (byte < 0) return
                when (byte) {
                    '\r'.code -> {
                        respond(line.toString(), input, output)
                        line.setLength(0)
                    }
                    '\n'.code, 0 -> Unit
                    else -> if (line.length < MAX_LINE) line.append(byte.toChar())
                }
            }
        } catch (_: IOException) {
            // The client went away; nothing to tell anyone.
        }
    }

    private fun respond(typed: String, input: InputStream, output: OutputStream) {
        val eol = if (linefeeds) "\r\n" else "\r"
        if (echo) write(output, typed + eol)
        val command = typed.filterNot { it.isWhitespace() }.uppercase().ifEmpty { lastCommand }
        val lines = when {
            command.isEmpty() -> emptyList()
            command.startsWith("AT") -> at(command.substring(2))
            else -> obd(command, input, output)
        }
        if (command.isNotEmpty()) lastCommand = command
        // ELM327 ends every reply with an empty line before the prompt.
        val reply = StringBuilder()
        lines.forEach { reply.append(it).append(if (linefeeds) "\r\n" else "\r") }
        reply.append(if (linefeeds) "\r\n" else "\r").append('>')
        write(output, reply.toString())
    }

    private fun at(command: String): List<String> {
        val ok = listOf("OK")
        return when {
            command == "Z" -> {
                sleep(ATZ_MILLIS)
                resetSettings()
                listOf("", BANNER)
            }
            command == "WS" -> {
                resetSettings()
                listOf("", BANNER)
            }
            command == "D" -> {
                resetSettings()
                ok
            }
            command == "I" -> listOf(BANNER)
            command == "@1" -> listOf(car.adapterDescription)
            command == "E0" || command == "E1" -> ok.also { echo = command == "E1" }
            command == "L0" || command == "L1" -> ok.also { linefeeds = command == "L1" }
            command == "S0" || command == "S1" -> ok.also { spaces = command == "S1" }
            command == "H0" || command == "H1" -> ok.also { headers = command == "H1" }
            command.startsWith("SH") -> {
                val bytes = ElmParser.hexBytes(command.substring(2))
                if (bytes == null || bytes.size !in 2..4) listOf("?") else ok.also { header = bytes }
            }
            command == "AT0" || command == "AT1" || command == "AT2" -> ok
            command.startsWith("SP") || command.startsWith("TP") -> {
                val value = command.substring(2).removePrefix("A")
                if (value.length != 1 || (value != "0" && value !in ObdProtocol.NAMES)) {
                    listOf("?")
                } else {
                    // "SPA5" means "try 5, then search": for this simulator, automatic.
                    protocol = if (command.substring(2).startsWith("A")) "0" else value
                    connected = false
                    ok
                }
            }
            command == "DP" -> listOf(
                when {
                    protocol != "0" -> ObdProtocol.NAMES.getValue(protocol)
                    connected -> "AUTO, ${car.description}"
                    else -> "AUTO"
                },
            )
            command == "DPN" -> listOf(if (protocol != "0") protocol else "A" + (if (connected) car.protocol else "0"))
            command == "RV" -> listOf(String.format(Locale.ROOT, "%.1fV", engine().battery))
            command == "PC" -> ok.also { connected = false }
            OK_PREFIXES.any { command.startsWith(it) } -> ok
            else -> listOf("?")
        }
    }

    private fun obd(command: String, input: InputStream, output: OutputStream): List<String> {
        val request = ElmParser.hexBytes(command) ?: return listOf("?")
        if (!connected) {
            if (protocol == "0") {
                write(output, "SEARCHING..." + if (linefeeds) "\r\n" else "\r")
                if (!pause(SEARCH_MILLIS, input)) return listOf("STOPPED")
                if (!car.ignitionOn) return listOf("UNABLE TO CONNECT")
            } else {
                val canRequested = ObdProtocol(protocol, "").isCan
                val canCar = car.protocol == "6"
                // An ME7 answers both KWP inits: fast (5) and 5-baud (4).
                val matches = protocol == car.protocol || (car.protocol == "5" && protocol == "4")
                when {
                    matches && car.ignitionOn -> Unit
                    canRequested -> return listOf(if (canCar) "NO DATA" else "CAN ERROR")
                    protocol == "1" || protocol == "2" -> return listOf("NO DATA")
                    else -> {
                        if (!pause(BUS_INIT_MILLIS, input)) return listOf("STOPPED")
                        return listOf("BUS INIT: ...ERROR")
                    }
                }
                if (!pause(BUS_INIT_MILLIS, input)) return listOf("STOPPED")
            }
            connected = true
            if (protocol != "0" && !ObdProtocol(protocol, "").isCan) {
                return listOf("BUS INIT: ...OK") + exchange(request, input)
            }
        }
        return exchange(request, input)
    }

    private fun exchange(request: IntArray, input: InputStream): List<String> {
        if (!pause(car.requestMillis, input)) return listOf("STOPPED")
        val replies = ecuReplies(request)
        if (replies.isEmpty()) return listOf("NO DATA")
        return replies.flatMap { (ecu, payload) -> frame(ecu, payload) }
    }

    /** What each ECU answers to [request]: (ECU index, payload starting with the response SID). */
    private fun ecuReplies(request: IntArray): List<Pair<Int, IntArray>> {
        val ecm = ecmReply(request)
        val tcm = tcmReply(request)
        return listOfNotNull(ecm?.let { 0 to it }, tcm?.let { 1 to it })
    }

    private fun ecmReply(request: IntArray): IntArray? {
        val can = car.protocol == "6"
        return when (request[0]) {
            0x01 -> {
                if (request.size == 1) return null
                if (request.size == 2) return pidData(request[1], car.ecm)?.let { intArrayOf(0x41, request[1]) + it }
                if (!car.multiPid || request.size > 7) return null
                val payload = ArrayList<Int>().apply { add(0x41) }
                for (pid in request.drop(1)) {
                    val data = pidData(pid, car.ecm) ?: continue
                    payload.add(pid)
                    data.forEach { payload.add(it) }
                }
                if (payload.size == 1) null else payload.toIntArray()
            }
            0x02 -> freezeFrameReply(request)
            0x03 -> dtcReply(0x43, stored, can)
            0x07 -> dtcReply(0x47, pending, can)
            0x04 -> {
                stored = emptyList()
                pending = emptyList()
                frozen = null
                clearedAtMillis = clock()
                intArrayOf(0x44)
            }
            0x09 -> if (car.mode09 && request.size == 2) vehicleInfo(request[1]) else null
            0x1A, 0x21 -> if (can || request.size != 2) null else identification(request[0], request[1])
            else -> null
        }
    }

    /**
     * KWP2000 identification of the C3's engine computer (synthetic numbers): only when addressed
     * physically (ATSH 81 11 F1); the OBD functional address gets "service not supported".
     */
    private fun identification(service: Int, option: Int): IntArray {
        if (header.size < 2 || header[1] != KWP_ECU_ADDRESS) return intArrayOf(0x7F, service, 0x11)
        val text: String = when (service to option) {
            0x1A to 0x80 -> "SIM0261S00000\u0001\u0002SIM1037000000"
            0x1A to 0x91 -> "SIMHW00000"
            0x1A to 0x94 -> "SIMSW00000"
            0x21 to 0x80 -> "96SIM00000\u0000\u0001SIMSUPPLIER"
            else -> return intArrayOf(0x7F, service, 0x12)
        }
        return intArrayOf(service + 0x40, option) + text.map { it.code }.toIntArray()
    }

    private fun tcmReply(request: IntArray): IntArray? {
        if (car.tcm.isEmpty()) return null
        return when (request[0]) {
            0x01 -> if (request.size == 2) pidData(request[1], car.tcm)?.let { intArrayOf(0x41, request[1]) + it } else null
            0x03 -> intArrayOf(0x43, 0x00)
            0x07 -> intArrayOf(0x47, 0x00)
            0x04 -> intArrayOf(0x44)
            0x02 -> if (request.size >= 2 && request[1] == 0x02) intArrayOf(0x42, 0x02, 0x00, 0x00, 0x00) else null
            else -> null
        }
    }

    /**
     * Mode 02, frame 0 only: PID 00 the frozen PIDs, PID 02 the code behind the frame (0000 when
     * none is stored), then the frozen values. The reply echoes the frame number.
     */
    private fun freezeFrameReply(request: IntArray): IntArray? {
        if (request.size < 2) return null
        val pid = request[1]
        val frame = if (request.size >= 3) request[2] else 0
        if (frame != 0) return null
        val values = frozen
        val data = when (pid) {
            0x00 -> {
                val bitmap = IntArray(4)
                val frozenPids = if (values == null) listOf(0x02) else listOf(0x02, 0x04, 0x05, 0x0C, 0x0D)
                for (frozenPid in frozenPids) bitmap[(frozenPid - 1) / 8] = bitmap[(frozenPid - 1) / 8] or (0x80 ushr ((frozenPid - 1) % 8))
                bitmap
            }
            0x02 -> stored.firstOrNull()?.takeIf { values != null }?.let { intArrayOf(it shr 8, it and 0xFF) } ?: intArrayOf(0, 0)
            0x0C -> values?.let { word(it[0] * 4) }
            0x0D -> values?.let { byte(it[1]) }
            0x05 -> values?.let { byte(it[2] + 40) }
            0x04 -> values?.let { byte(it[3] * 255 / 100) }
            else -> null
        } ?: return null
        return intArrayOf(0x42, pid, frame) + data
    }

    /** CAN: count byte, then codes. K-line: three codes per message, zero-padded, no count. */
    private fun dtcReply(service: Int, codes: List<Int>, can: Boolean): IntArray {
        val bytes = codes.flatMap { listOf(it shr 8, it and 0xFF) }
        if (can) return (listOf(service, codes.size) + bytes).toIntArray()
        val messages = bytes.chunked(6).ifEmpty { listOf(emptyList()) }
            .map { (listOf(service) + it + List(6 - it.size) { 0 }).toIntArray() }
        // Several K-line messages are separate replies; flatten them back into one for framing.
        return messages.reduce { all, next -> all + next }
    }

    private fun vehicleInfo(pid: Int): IntArray? {
        fun item(text: String, length: Int): IntArray =
            IntArray(length) { index -> if (index < text.length) text[index].code else 0 }
        return when (pid) {
            0x00 -> intArrayOf(0x49, 0x00, 0x50, 0x40, 0x00, 0x00)
            0x02 -> intArrayOf(0x49, 0x02, 0x01) + item(VIN, 17)
            0x04 -> intArrayOf(0x49, 0x04, 0x01) + item(CALIBRATION_ID, 16)
            0x0A -> intArrayOf(0x49, 0x0A, 0x01) + item(ECU_NAME, 20)
            else -> null
        }
    }

    /** Lines for one ECU reply in the current header/spacing settings. */
    private fun frame(ecu: Int, payload: IntArray): List<String> {
        if (car.protocol != "6") {
            // K-line: DTC replies may hold several 7-byte messages; each is its own line.
            val messages = if (payload[0] == 0x43 || payload[0] == 0x47) payload.toList().chunked(7).map { it.toIntArray() } else listOf(payload)
            return messages.map { message ->
                if (!headers) {
                    hex(message)
                } else {
                    val framed = intArrayOf(0x80 or message.size, 0xF1, KWP_ECU_ADDRESS) + message
                    hex(framed + intArrayOf(framed.sum() and 0xFF))
                }
            }
        }
        val id = "%03X".format(CAN_ECU_ID + ecu)
        val separator = if (spaces) " " else ""
        if (payload.size <= 7) {
            return listOf(if (headers) id + separator + hex(intArrayOf(payload.size) + payload) else hex(payload))
        }
        // ISO-TP: 6 bytes in the first frame, 7 in each following one, last frame padded.
        val chunks = listOf(payload.take(6)) + payload.drop(6).chunked(7)
        val lines = ArrayList<String>()
        if (!headers) lines.add("%03X".format(payload.size))
        chunks.forEachIndexed { index, chunk ->
            val data = if (index == 0) chunk else chunk + List(7 - chunk.size) { CAN_PADDING }
            if (headers) {
                val pci = if (index == 0) intArrayOf(0x10 or (payload.size shr 8), payload.size and 0xFF) else intArrayOf(0x20 or (index and 0xF))
                lines.add(id + separator + hex(pci + data.toIntArray()))
            } else {
                lines.add("%X:".format(index and 0xF) + separator + hex(data.toIntArray()))
            }
        }
        return lines
    }

    private fun hex(bytes: IntArray): String =
        if (spaces) bytes.joinToString("") { "%02X ".format(it) } else bytes.joinToString("") { "%02X".format(it) }

    /** Data bytes for a mode 01 [pid] if this ECU supports it. */
    private fun pidData(pid: Int, supported: Set<Int>): IntArray? {
        if (pid % 0x20 == 0) {
            if (pid != 0 && pid !in supported) return null
            val bitmap = IntArray(4)
            for (bit in 0 until 32) if (pid + 1 + bit in supported) bitmap[bit / 8] = bitmap[bit / 8] or (0x80 ushr (bit % 8))
            return bitmap
        }
        if (pid !in supported) return null
        val engine = engine()
        val codes = stored.size
        val mil = car.milOnWithCodes && codes > 0
        val sinceClear = clearedAtMillis?.let { (clock() - it) / 60_000 }
        return when (pid) {
            0x01 -> {
                val monitors = if (car.protocol == "6") 0xE5 else 0x65
                // A clear resets readiness: every monitor reruns its test, about ten minutes of driving here.
                val relearning = clearedAtMillis?.let { clock() - it < READINESS_RELEARN_MILLIS } == true
                val incomplete = if (relearning) monitors else if (engine.coolant < 60) 0x25 else 0x05
                intArrayOf((if (mil) 0x80 else 0) or codes, 0x07, monitors, incomplete)
            }
            0x03 -> intArrayOf(engine.fuelSystem, 0)
            0x04 -> byte(engine.load * 255 / 100)
            0x05 -> byte(engine.coolant + 40)
            0x06 -> byte((engine.shortTrim + 100) * 128 / 100)
            0x07 -> byte((engine.longTrim + 100) * 128 / 100)
            0x0B -> byte(engine.map)
            0x0C -> word(engine.rpm * 4)
            0x0D -> byte(engine.speed)
            0x0E -> byte((engine.advance + 64) * 2)
            0x0F -> byte(engine.intake + 40)
            0x10 -> word(engine.airFlow * 100)
            0x11 -> byte(engine.throttle * 255 / 100)
            0x13 -> intArrayOf(0x03)
            0x14 -> byte(engine.frontO2 * 200) + byte((engine.shortTrim + 100) * 128 / 100)
            0x15 -> byte(engine.rearO2 * 200) + intArrayOf(0xFF)
            0x1C -> intArrayOf(car.obdStandard)
            0x1F -> word(engine.runSeconds)
            0x21 -> word(if (mil) 42.0 else 0.0)
            0x2E -> byte(if (engine.running) 12 * 2.55 else 0.0)
            0x2F -> byte(62 * 2.55)
            0x30 -> byte(if (sinceClear != null) 0.0 else 12.0)
            0x31 -> word(if (sinceClear != null) 0.0 else 1_534.0)
            0x33 -> byte(BAROMETRIC_KPA)
            0x3C -> word((engine.catalyst + 40) * 10)
            0x41 -> intArrayOf(0x00, 0x07, 0xE5, 0x04)
            0x42 -> word(engine.battery * 1000)
            0x43 -> word(engine.load * 0.9 * 255 / 100)
            0x44 -> word(engine.lambda * 32_768)
            0x45 -> byte((engine.throttle - CLOSED_THROTTLE) * 255 / 100)
            0x46 -> byte(24.0 + 40)
            0x47 -> byte((engine.throttle + 1.5) * 255 / 100)
            0x49 -> byte(engine.pedal * 255 / 100)
            0x4A -> byte(engine.pedal / 2 * 255 / 100)
            0x4C -> byte((engine.throttle - 12).coerceAtLeast(0.0) * 255 / 100)
            0x4D -> word(if (mil) 37.0 else 0.0)
            0x4E -> word(sinceClear?.toDouble() ?: 1_260.0)
            0x51 -> intArrayOf(0x01)
            0x52 -> byte(27 * 2.55)
            0x5C -> byte(engine.coolant - 4 + 40)
            0x5E -> word(engine.fuelRate * 20)
            0x61 -> byte(engine.torque + 125)
            0x62 -> byte(engine.torque * 0.95 + 125)
            0x63 -> word(240.0)
            else -> null
        }
    }

    private class Engine(
        val running: Boolean,
        val rpm: Double,
        val speed: Double,
        val coolant: Double,
        val intake: Double,
        val load: Double,
        val throttle: Double,
        val pedal: Double,
        val map: Double,
        val advance: Double,
        val shortTrim: Double,
        val longTrim: Double,
        val fuelSystem: Int,
        val frontO2: Double,
        val rearO2: Double,
        val lambda: Double,
        val airFlow: Double,
        val fuelRate: Double,
        val torque: Double,
        val catalyst: Double,
        val runSeconds: Double,
        val battery: Double,
    )

    /**
     * The engine at the current [clock] time. Deterministic in time, so a test with a fixed clock
     * sees fixed values; the small sines stand in for sensor noise.
     */
    private fun engine(): Engine {
        val t = (clock() - startMillis) / 1000.0
        val runTime = t - ENGINE_START_SECONDS
        if (!car.ignitionOn || runTime < 0) {
            return Engine(
                running = false, rpm = 0.0, speed = 0.0, coolant = 25.0, intake = 25.0, load = 0.0,
                throttle = CLOSED_THROTTLE, pedal = 15.7, map = BAROMETRIC_KPA, advance = 0.0, shortTrim = 0.0,
                longTrim = 3.1, fuelSystem = 0, frontO2 = 0.1, rearO2 = 0.1, lambda = 1.0, airFlow = 0.0,
                fuelRate = 0.0, torque = 0.0, catalyst = 25.0, runSeconds = 0.0,
                battery = when {
                    !car.ignitionOn -> 12.2
                    runTime >= -CRANK_SECONDS -> CRANK_VOLTS
                    else -> 12.4
                },
            )
        }
        val warmth = 1 - exp(-runTime / WARM_UP_SECONDS)
        var coolant = 25 + 65 * warmth
        if (coolant > 85) coolant += 1.5 * sin(runTime / 45)
        val cold = coolant < 40
        // Idle for the first 20 s of running, then a 90 s loop around the block (after a long stop
        // in traffic when the fan fails, so it shows).
        val stop = if (fanFails) TRAFFIC_STOP_SECONDS else 0.0
        val phase = if (runTime < 20) 0.0 else (runTime - 20) % (90 + stop)
        val lap = phase - stop
        val (mode, speed) = when {
            lap < 15 -> Phase.IDLE to 0.0
            lap < 30 -> Phase.ACCELERATE to (lap - 15) / 15 * 60
            lap < 60 -> Phase.CRUISE to 60 + 3 * sin(lap)
            lap < 72 -> Phase.BRAKE to 60 * (72 - lap) / 12
            else -> Phase.IDLE to 0.0
        }
        if (fanFails) coolant = fanFailCoolant(coolant, if (runTime < 20) runTime else lap, stop)
        val idle = 850 + 350 * ((60 - coolant) / 35).coerceIn(0.0, 1.0) + 15 * sin(t * 3)
        val ratio = when {
            speed < 15 -> 110.0
            speed < 30 -> 68.0
            speed < 45 -> 47.0
            speed < 65 -> 37.0
            else -> 30.0
        }
        val rpm = if (speed < 5) idle else maxOf(idle, speed * ratio)
        val load = when (mode) {
            Phase.IDLE -> 21 + 2 * sin(t)
            Phase.ACCELERATE -> 68.0
            Phase.CRUISE -> 34 + 3 * sin(t / 2)
            Phase.BRAKE -> 9.0
        }
        val throttle = when (mode) {
            Phase.IDLE, Phase.BRAKE -> CLOSED_THROTTLE
            Phase.ACCELERATE -> 42.0
            Phase.CRUISE -> 22 + sin(t / 2)
        }
        val pedal = when (mode) {
            Phase.IDLE, Phase.BRAKE -> 15.7
            Phase.ACCELERATE -> 45.0
            Phase.CRUISE -> 25.0
        }
        val map = when (mode) {
            Phase.IDLE -> 34.0
            Phase.ACCELERATE -> 82.0
            Phase.CRUISE -> 52.0
            Phase.BRAKE -> 24.0
        }
        val fuelSystem = when {
            cold -> 1
            mode == Phase.BRAKE -> 4
            else -> 2
        }
        val closedLoop = fuelSystem == 2
        val frontO2 = when {
            closedLoop -> 0.45 + 0.38 * sin(t * 2 * PI * 1.1)
            mode == Phase.BRAKE -> 0.06
            else -> 0.78
        }
        val lambda = when {
            cold -> 0.92
            mode == Phase.ACCELERATE -> 0.96
            else -> 1.0
        }
        // 1.4 litre four-stroke: air mass from rpm and manifold pressure, ~85 % volumetric efficiency.
        val airFlow = rpm / 120 * 1.36 * (map / 101.3) * 1.18 * 0.85
        val fuelRate = if (mode == Phase.BRAKE) 0.0 else airFlow / (14.7 * lambda) * 3600 / 740
        val torque = when (mode) {
            Phase.IDLE -> 10.0
            Phase.ACCELERATE -> 70.0
            Phase.CRUISE -> 30.0
            Phase.BRAKE -> 0.0
        }
        return Engine(
            running = true, rpm = rpm, speed = speed, coolant = coolant,
            intake = 27 + 6 * warmth - speed / 25, load = load, throttle = throttle, pedal = pedal, map = map,
            advance = when (mode) {
                Phase.IDLE -> 9.0
                Phase.ACCELERATE -> 17.0
                Phase.CRUISE -> 31.0
                Phase.BRAKE -> 22.0
            },
            shortTrim = if (closedLoop) 4 * sin(t * 1.7) else 0.0, longTrim = 3.1, fuelSystem = fuelSystem,
            frontO2 = frontO2, rearO2 = if (cold) 0.3 else 0.66 + 0.02 * sin(t), lambda = lambda,
            airFlow = airFlow, fuelRate = fuelRate, torque = torque,
            catalyst = 300 + 4 * (coolant - 25) + 2 * load, runSeconds = runTime, battery = 14.1 + 0.05 * sin(t / 3),
        )
    }

    private enum class Phase { IDLE, ACCELERATE, CRUISE, BRAKE }

    /**
     * Coolant without a radiator fan, from the thermostat-regulated [coolant] and the position
     * [lap] in the loop (negative during the traffic stop). Stopped, only the fan moves air
     * through the radiator, so the coolant climbs towards [FAN_FAIL_PEAK_C]; moving, the air
     * stream cools it back. Closed form, so the engine stays a pure function of time.
     */
    private fun fanFailCoolant(coolant: Double, lap: Double, stop: Double): Double {
        // Fades in during the warm-up: a cold engine has heat to spare.
        val warm = ((coolant - 75) / 10).coerceIn(0.0, 1.0)
        // The stop runs from lap 72 of one loop to lap 15 of the next.
        val stopLength = 18 + stop + 15
        val heat = warm * (FAN_FAIL_PEAK_C - coolant)
        return when {
            lap >= 72 -> coolant + heat * (1 - exp(-(lap - 72) / HEAT_SECONDS))
            lap < 15 -> coolant + heat * (1 - exp(-(lap + stop + 18) / HEAT_SECONDS))
            else -> coolant + heat * (1 - exp(-stopLength / HEAT_SECONDS)) * exp(-(lap - 15) / COOL_SECONDS)
        }
    }

    private fun resetSettings() {
        echo = true
        linefeeds = false
        spaces = true
        headers = false
        header = FUNCTIONAL_HEADER
        connected = false
    }

    private fun write(output: OutputStream, text: String) {
        output.write(text.toByteArray(Charsets.US_ASCII))
        output.flush()
    }

    /** Sleeps a simulated [millis], i.e. scaled by [delayScale]. */
    private fun sleep(millis: Long) = sleepReal((millis * delayScale).toLong())

    private fun sleepReal(millis: Long) {
        try {
            Thread.sleep(millis)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("simulator interrupted")
        }
    }

    /** Waits a simulated [millis]; false when the client sent something meanwhile, like a real ELM327. */
    private fun pause(millis: Long, input: InputStream): Boolean {
        val deadline = System.nanoTime() + (millis * delayScale * 1_000_000).toLong()
        while (true) {
            if (input.available() > 0) return false
            val left = (deadline - System.nanoTime()) / 1_000_000
            if (left <= 0) return true
            sleepReal(minOf(left, 5L))
        }
    }

    private companion object {
        const val BANNER = "ELM327 v1.5"
        const val MAX_LINE = 256
        const val ATZ_MILLIS = 500L
        const val SEARCH_MILLIS = 2_000L
        const val BUS_INIT_MILLIS = 300L
        const val ENGINE_START_SECONDS = 3.0

        /** The starter turns for the last second before the engine runs, pulling the battery down. */
        const val CRANK_SECONDS = 1.0
        const val CRANK_VOLTS = 10.2
        const val TRAFFIC_STOP_SECONDS = 120.0
        const val READINESS_RELEARN_MILLIS = 10 * 60_000L
        const val FAN_FAIL_PEAK_C = 113.0
        const val HEAT_SECONDS = 50.0
        const val COOL_SECONDS = 25.0
        const val WARM_UP_SECONDS = 180.0
        const val CLOSED_THROTTLE = 14.5
        const val BAROMETRIC_KPA = 93.0
        const val KWP_ECU_ADDRESS = 0x11
        val FUNCTIONAL_HEADER = intArrayOf(0xC1, 0x33, 0xF1)
        const val CAN_ECU_ID = 0x7E8
        const val CAN_PADDING = 0xAA
        const val VIN = "TESTVEH0123456789"
        const val CALIBRATION_ID = "SIMCAL-CAN-00001"
        const val ECU_NAME = "ECM\u0000-EngineControl"

        /** Bosch ME7 on the C3: speed-density (MAP, no MAF), no fuel level, no ethanol PID, no mode 09. */
        const val C3_PIDS = "01 03 04 05 06 07 0B 0C 0D 0E 0F 11 13 14 15 1C 1F 20 21 30 31 33 40 43 44 45 47 49 4A 4C"
        const val CAN_PIDS = "01 03 04 05 06 07 0B 0C 0D 0E 0F 10 11 13 15 1C 1F 20 21 2E 2F 30 31 33 3C 40 41 42 " +
            "43 44 45 46 47 49 4A 4C 4D 4E 51 52 5C 5E 60 61 62 63"

        val OK_PREFIXES = listOf(
            "ST", "SH", "CAF", "CFC", "CEA", "CRA", "CM", "CF", "FC", "M0", "M1", "KW", "SW", "WM", "IIA",
            "IB", "AR", "AL", "NL", "R0", "R1", "V0", "V1", "D0", "D1", "BI", "MT", "SR", "TA",
        )

        fun pids(list: String): Set<Int> = list.split(' ').map { it.toInt(16) }.toSet()

        fun byte(value: Double): IntArray = intArrayOf(value.roundToInt().coerceIn(0, 0xFF))

        fun word(value: Double): IntArray {
            val word = value.roundToInt().coerceIn(0, 0xFFFF)
            return intArrayOf(word shr 8, word and 0xFF)
        }
    }
}

/** Loopback TCP server around [ElmSimulator]; one client at a time. port 0 = ephemeral. */
class ElmSimulatorServer(
    profile: ElmSimulator.Profile = ElmSimulator.Profile.C3_KWP,
    port: Int = 35000,
    /** Scales the simulator's delays; see [ElmSimulator]. */
    delayScale: Double = 1.0,
) : Closeable {
    // One simulator for the server's lifetime, so the engine keeps running across reconnects.
    private val simulator = ElmSimulator(profile, delayScale = delayScale)
    private val requestedPort = port
    @Volatile private var server: ServerSocket? = null
    @Volatile private var client: Socket? = null
    private var thread: Thread? = null

    /** The bound port once started (useful with port 0), the requested one before. */
    val port: Int get() = server?.localPort ?: requestedPort

    @Throws(IOException::class)
    @Synchronized
    fun start(): ElmSimulatorServer {
        if (server != null) return this
        val socket = ServerSocket()
        socket.reuseAddress = true
        // Explicitly IPv4: Android's InetAddress.getLoopbackAddress() is ::1, while clients
        // (and Wi-Fi adapters' conventions) use 127.0.0.1.
        socket.bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), requestedPort), 1)
        server = socket
        thread = Thread({ acceptLoop(socket) }, "elm-simulator").apply {
            isDaemon = true
            start()
        }
        return this
    }

    override fun close() {
        val (socket, worker) = synchronized(this) {
            val current = server to thread
            server = null
            thread = null
            current
        }
        runCatching { socket?.close() }
        runCatching { client?.close() }
        try {
            worker?.join(2_000)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val connection = try {
                socket.accept()
            } catch (_: IOException) {
                return
            }
            client = connection
            try {
                connection.tcpNoDelay = true
                simulator.serve(connection.getInputStream(), connection.getOutputStream())
            } catch (_: IOException) {
                // A client that vanished mid-reply; wait for the next one.
            } finally {
                runCatching { connection.close() }
                client = null
            }
        }
    }
}
