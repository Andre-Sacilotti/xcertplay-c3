package com.shilapi.xcertplay.obd

import java.io.IOException

/**
 * The protocol the adapter settled on. [number] is ATDPN without the "A" (auto) prefix, e.g. "5"
 * for ISO 14230-4 KWP fast init or "6" for CAN 11-bit 500 kbit/s.
 */
data class ObdProtocol(val number: String, val description: String) {
    /** Protocols 6 to C are CAN; replies then carry DTC counts and ISO-TP multi-frame layout. */
    val isCan: Boolean get() = number.uppercase() in CAN_NUMBERS

    internal companion object {
        private val CAN_NUMBERS = setOf("6", "7", "8", "9", "A", "B", "C")

        /** ELM327 protocol names, for adapters whose ATDP answer is unusable. */
        val NAMES = mapOf(
            "1" to "SAE J1850 PWM",
            "2" to "SAE J1850 VPW",
            "3" to "ISO 9141-2",
            "4" to "ISO 14230-4 (KWP 5BAUD)",
            "5" to "ISO 14230-4 (KWP FAST)",
            "6" to "ISO 15765-4 (CAN 11/500)",
            "7" to "ISO 15765-4 (CAN 29/500)",
            "8" to "ISO 15765-4 (CAN 11/250)",
            "9" to "ISO 15765-4 (CAN 29/250)",
            "A" to "SAE J1939 (CAN 29/250)",
            "B" to "USER1 CAN",
            "C" to "USER2 CAN",
        )
    }
}

/**
 * Readiness from PID 01 (0101). Monitor names are pt-BR for display. Continuous monitors
 * (misfire, fuel system, components) are included when the ECU reports them.
 */
data class MonitorStatus(
    val milOn: Boolean,
    val dtcCount: Int,
    val incompleteMonitors: List<String>,
    val completeMonitors: List<String>,
) {
    internal companion object {
        private val CONTINUOUS = listOf("Falhas de combustão", "Sistema de combustível", "Componentes")
        private val SPARK = listOf(
            "Catalisador", "Catalisador aquecido", "Sistema de vapores (cânister)", "Ar secundário",
            "Gás do ar-condicionado", "Sonda lambda", "Aquecimento da sonda lambda", "EGR",
        )
        private val COMPRESSION = listOf(
            "Catalisador NMHC", "NOx/SCR", null, "Pressão do turbo",
            null, "Sensor de gases de escape", "Filtro de partículas", "EGR/VVT",
        )

        /** Decodes the four data bytes of a 41 01 reply. */
        fun decode(data: IntArray): MonitorStatus? {
            if (data.size < 4) return null
            val incomplete = ArrayList<String>()
            val complete = ArrayList<String>()
            for (bit in 0 until 3) {
                if (data[1] and (1 shl bit) == 0) continue
                (if (data[1] and (0x10 shl bit) != 0) incomplete else complete).add(CONTINUOUS[bit])
            }
            val names = if (data[1] and 0x08 != 0) COMPRESSION else SPARK
            for (bit in 0 until 8) {
                val name = names[bit] ?: continue
                if (data[2] and (1 shl bit) == 0) continue
                (if (data[3] and (1 shl bit) != 0) incomplete else complete).add(name)
            }
            return MonitorStatus(data[0] and 0x80 != 0, data[0] and 0x7F, incomplete, complete)
        }
    }
}

/**
 * Generic OBD-II over an ELM327: modes 01, 02 (freeze frame), 03, 04, 07 and 09, plus ATRV.
 *
 * Every method except [initialize] throws IOException when the link breaks; adapter and ECU
 * errors come back as null or empty results instead. Calls from several threads are safe: the
 * [ElmSession] runs one command at a time, so they simply queue behind each other.
 */
class ObdClient(private val session: ElmSession, internal val log: (String) -> Unit = {}) {
    data class InitResult(val ok: Boolean, val adapter: String?, val protocol: ObdProtocol?, val error: String?)

    /** Set by [initialize]; read lazily from the adapter when someone needs it before that. */
    @Volatile var protocol: ObdProtocol? = null

    /** The adapter's ATZ banner ("ELM327 v1.5"), remembered for the survey when it reuses a link. */
    @Volatile var adapterName: String? = null
        private set

    /** Scales every timeout; tests against a sped-up simulator shrink it. */
    internal var timeoutScale = 1.0

    private val lastReplies = ThreadLocal<ElmReply?>()

    /** The last reply this thread received, for reports and NO DATA bookkeeping. */
    internal val lastReply: ElmReply? get() = lastReplies.get()

    /**
     * ATZ, ATE0, ATL0, ATS0, ATH0, ATAT1, the protocol, 0100 (the search can take ~10 s), then
     * ATDP/ATDPN.
     *
     * [preferredProtocol] is the number this car answered on last time (see [protocol]). K-line
     * clones often fail their own search right after ATZ — the reply is "SEARCHING... UNABLE TO
     * CONNECT" 5 s later, even with the engine running — while a locked protocol answers in about
     * a second, so it is tried first, with the auto search as fallback for another car.
     */
    fun initialize(preferredProtocol: String? = null): InitResult {
        protocol = null
        return try {
            var reset = command("ATZ", 3_000)
            // The first ATZ after connecting can be swallowed by a clone that was mid-command.
            if (reset.error == ElmError.TIMEOUT || reset.lines.isEmpty()) reset = command("ATZ", 3_000)
            if (reset.error == ElmError.TIMEOUT) {
                log("obd: init: no reply to ATZ: \"${ElmParser.printable(reset.raw)}\"")
                return InitResult(false, null, null, "O adaptador OBD não respondeu. Confira se ele está encaixado na tomada OBD e pareado.")
            }
            val adapter = reset.lines.lastOrNull { it.contains("ELM", ignoreCase = true) } ?: reset.lines.lastOrNull()
            adapterName = adapter
            log("obd: init: adapter \"${adapter ?: "?"}\"")
            for (setup in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1")) {
                val reply = command(setup, 1_000)
                // Some clones reject ATAT1; the rest still works, so only note it.
                if (!reply.ok) log("obd: init: $setup -> ${reply.error} \"${ElmParser.printable(reply.raw)}\"")
            }
            val search = searchCar(preferredProtocol)
            if (!isSupportedAnswer(search)) {
                return InitResult(false, adapter, null, searchError(search.error))
            }
            val found = readProtocol()
            protocol = found
            log("obd: init: connected in ${search.elapsedMillis} ms, protocol ${found?.number} ${found?.description}")
            InitResult(true, adapter, found, null)
        } catch (e: IOException) {
            log("obd: init: link lost: ${e.message}")
            InitResult(false, null, null, "A conexão com o adaptador caiu (${e.message}).")
        }
    }

    /**
     * 0100 with the locked protocol first, then a plain auto search, up to [SEARCH_ATTEMPTS]
     * times. Retrying without another ATZ is what usually gets a flaky clone through.
     */
    private fun searchCar(preferredProtocol: String?): ElmReply {
        val locked = preferredProtocol?.trim()?.uppercase()?.takeIf { it.matches(LOCKABLE_PROTOCOL) }
        var last: ElmReply? = null
        for (attempt in 1..SEARCH_ATTEMPTS) {
            val setup = if (attempt == 1 && locked != null) "ATSP$locked" else "ATSP0"
            command(setup, 1_000)
            val reply = command("0100", 20_000)
            if (isSupportedAnswer(reply)) {
                if (attempt > 1) log("obd: init: 0100 answered on attempt $attempt with $setup")
                return reply
            }
            log("obd: init: 0100 attempt $attempt/$SEARCH_ATTEMPTS ($setup) failed after ${reply.elapsedMillis} ms: ${reply.error} \"${ElmParser.printable(reply.raw)}\"")
            last = reply
            // Trying again straight away tends to fail the same way; a short pause helps.
            if (attempt < SEARCH_ATTEMPTS) Thread.sleep(SEARCH_PAUSE_MILLIS)
        }
        return last!!
    }

    private fun isSupportedAnswer(reply: ElmReply): Boolean =
        ElmParser.messages(reply.lines).any { it.size >= 2 && it[0] == 0x41 && it[1] == 0x00 }

    /** AT@1 (many clones answer "?"; returns null then). */
    @Throws(IOException::class)
    fun adapterDescription(): String? {
        val reply = command("AT@1", 1_000)
        return if (reply.ok && reply.lines.isNotEmpty()) reply.lines.joinToString(" ") else null
    }

    /** ATRV, e.g. "12.4V" -> 12.4. */
    @Throws(IOException::class)
    fun voltage(): Double? {
        val reply = command("ATRV", 1_000)
        if (!reply.ok) return null
        val match = VOLTS.find(reply.lines.joinToString(" ")) ?: return null
        return match.groupValues[1].replace(',', '.').toDoubleOrNull()
    }

    /** Walks 0100, 0120, 0140, ... while the "next range" bit is set. Empty when 0100 fails. */
    @Throws(IOException::class)
    fun supportedPids(): Set<Int> {
        val supported = sortedSetOf<Int>()
        var base = 0x00
        while (base <= 0xE0) {
            val reply = command("01%02X".format(base))
            // Several ECUs may answer; what any of them supports is reachable.
            val bitmaps = ElmParser.messages(reply.lines).filter { it.size >= 6 && it[0] == 0x41 && it[1] == base }
            if (bitmaps.isEmpty()) break
            bitmaps.forEach { supported.addAll(ObdPids.parseSupported(base, it.copyOfRange(2, 6))) }
            if (base + 0x20 !in supported) break
            base += 0x20
        }
        return supported
    }

    /** Mode 01; null on NO DATA / error / undecodable. */
    @Throws(IOException::class)
    fun read(pid: Int): ObdReading? {
        val reply = command("01%02X".format(pid))
        // A partial reply after a timeout may belong to anything; never decode it.
        if (reply.error == ElmError.TIMEOUT) return null
        val message = ElmParser.messages(reply.lines).firstOrNull { it.size >= 2 && it[0] == 0x41 && it[1] == pid } ?: return null
        return decode(pid, message.copyOfRange(2, message.size), reply.elapsedMillis)
    }

    /**
     * Several mode 01 PIDs in one request ("010C0D"). CAN ECUs answer all in one message; most
     * K-line ECUs answer NO DATA. Returns whatever decoded.
     */
    @Throws(IOException::class)
    internal fun readMany(pids: List<Int>): Map<Int, ObdReading> {
        val reply = command("01" + pids.joinToString("") { "%02X".format(it) })
        val readings = LinkedHashMap<Int, ObdReading>()
        if (reply.error == ElmError.TIMEOUT) return readings
        for (message in ElmParser.messages(reply.lines)) {
            if (message.isEmpty() || message[0] != 0x41) continue
            var index = 1
            while (index < message.size) {
                val pid = message[index]
                val size = ObdPids.get(pid)?.bytes ?: break
                if (pid !in pids || index + 1 + size > message.size) break
                decode(pid, message.copyOfRange(index + 1, index + 1 + size), reply.elapsedMillis)?.let { readings.putIfAbsent(pid, it) }
                index += 1 + size
            }
        }
        return readings
    }

    /** Mode 03 (or 07 for pending codes); null when the request failed. */
    @Throws(IOException::class)
    fun readDtcs(pending: Boolean = false): List<Dtc>? {
        val mode = if (pending) 7 else 3
        val reply = command("%02X".format(mode))
        val service = 0x40 + mode
        if (reply.error == ElmError.TIMEOUT) return null
        if (ElmParser.messages(reply.lines).none { it.isNotEmpty() && it[0] == service }) return null
        return ObdDtcs.parse(reply.lines, isCan(), mode)
    }

    /** Mode 04: clears stored codes and turns the MIL off. Also resets readiness monitors. */
    @Throws(IOException::class)
    fun clearDtcs(): Boolean {
        val reply = command("04", 5_000)
        val cleared = ElmParser.messages(reply.lines).any { it.isNotEmpty() && it[0] == 0x44 }
        log("obd: clear DTCs: ${if (cleared) "ok" else "failed ${reply.error} \"${ElmParser.printable(reply.raw)}\""}")
        return cleared
    }

    /** 0101 decoded. */
    @Throws(IOException::class)
    fun monitorStatus(): MonitorStatus? {
        val reply = command("0101")
        if (reply.error == ElmError.TIMEOUT) return null
        val message = ElmParser.messages(reply.lines).firstOrNull { it.size >= 6 && it[0] == 0x41 && it[1] == 0x01 } ?: return null
        return MonitorStatus.decode(message.copyOfRange(2, 6))
    }

    /**
     * Mode 02 frame 0: PID 02 names the code that stored it, then rpm, speed, coolant and load
     * where the ECU keeps them. Null when there is no freeze frame (PID 02 reads 0000) or the
     * ECU does not answer Mode 02.
     */
    @Throws(IOException::class)
    fun freezeFrame(): FreezeFrame? {
        val codeData = freezeFrameData(0x02, 2) ?: return null
        if (codeData[0] == 0 && codeData[1] == 0) return null
        val code = ObdDtcs.code(codeData[0], codeData[1])
        // The ECU's own list of what it froze; without it every value is simply asked for.
        val supported = freezeFrameData(0x00, 4)?.let { ObdPids.parseSupported(0x00, it) }
        fun value(pid: Int): Double? {
            if (supported != null && pid !in supported) return null
            val definition = ObdPids.get(pid) ?: return null
            val data = freezeFrameData(pid, definition.bytes) ?: return null
            return definition.decode(data)?.takeIf { it.isFinite() }
        }
        return FreezeFrame(code, value(0x0C), value(0x0D), value(0x05), value(0x04)).also {
            log("obd: freeze frame $code rpm=${it.rpm} speed=${it.speedKmh} coolant=${it.coolantC} load=${it.loadPercent}")
        }
    }

    /** "02 pid 00": the [bytes] data bytes of frame 0, with or without the frame number echoed. */
    private fun freezeFrameData(pid: Int, bytes: Int): IntArray? {
        val reply = command("02%02X00".format(pid))
        if (reply.error == ElmError.TIMEOUT) return null
        val message = ElmParser.messages(reply.lines).firstOrNull { it.size >= 2 + bytes && it[0] == 0x42 && it[1] == pid } ?: return null
        val offset = if (message.size >= 3 + bytes) 3 else 2
        return message.copyOfRange(offset, offset + bytes)
    }

    /** Mode 09 when supported: "vin", "calibration_id", "ecu_name"; empty if unsupported. */
    @Throws(IOException::class)
    fun vehicleInfo(): Map<String, String> {
        val bitmap = command("0900")
        val message = ElmParser.messages(bitmap.lines).firstOrNull { it.size >= 6 && it[0] == 0x49 && it[1] == 0x00 }
            ?: return emptyMap()
        // Some K-line ECUs put a message count before the bitmap; the bitmap is always last.
        val supported = ObdPids.parseSupported(0x00, message.copyOfRange(message.size - 4, message.size))
        val info = LinkedHashMap<String, String>()
        for ((pid, key) in listOf(0x02 to "vin", 0x04 to "calibration_id", 0x0A to "ecu_name")) {
            if (pid !in supported) continue
            val reply = command("09%02X".format(pid), 3_000)
            val itemLength = when (pid) {
                0x02 -> 17
                0x04 -> 16
                else -> 20
            }
            val text = VehicleInfoParser.parse(ElmParser.messages(reply.lines), pid, isCan(), itemLength)
            if (text != null) info[key] = text else log("obd: mode 09 PID %02X unreadable: \"%s\"".format(pid, ElmParser.printable(reply.raw)))
        }
        return info
    }

    private fun decode(pid: Int, data: IntArray, elapsedMillis: Long): ObdReading? {
        val definition = ObdPids.get(pid) ?: return null
        if (data.size < definition.bytes) return null
        val bytes = data.copyOf(definition.bytes)
        val value = definition.decode(bytes) ?: return null
        if (value.isNaN()) return null
        return ObdReading(pid, value, ObdPids.text(definition, bytes, value), bytes, elapsedMillis)
    }

    private fun isCan(): Boolean = (protocol ?: readProtocol().also { protocol = it })?.isCan == true

    private fun readProtocol(): ObdProtocol? {
        val numberReply = command("ATDPN", 1_000)
        val describeReply = command("ATDP", 1_000)
        // "A5" means auto-detected 5; a lone "A" is protocol A (J1939).
        val number = numberReply.lines.firstOrNull()?.trim()?.uppercase()
            ?.let { if (it.length == 2 && it.startsWith("A")) it.substring(1) else it }
            ?.takeIf { numberReply.ok && it.length == 1 }
            ?: return null
        val description = describeReply.lines.firstOrNull()?.takeIf { describeReply.ok }
            ?.removePrefix("AUTO, ")?.removePrefix("AUTO,")?.trim()
            ?: ObdProtocol.NAMES[number] ?: "?"
        return ObdProtocol(number, description)
    }

    /** Runs [block] with the adapter to itself (see [ElmSession.exclusive]). */
    internal fun <T> exclusive(block: () -> T): T = session.exclusive(block)

    /**
     * A raw request for [EcuIdentification], refused unless it is a read: OBD modes 01 and 09,
     * KWP2000 readECUIdentification (1A) and readDataByLocalIdentifier (21), and the adapter
     * settings that only change framing (headers shown, header, long messages).
     */
    @Throws(IOException::class)
    internal fun readOnly(text: String, timeoutMillis: Long = 2_000): ElmReply {
        val compact = text.filterNot { it.isWhitespace() }.uppercase()
        require(READ_ONLY.matches(compact)) { "not a read-only request: $text" }
        return command(compact, timeoutMillis)
    }

    private fun command(text: String, timeoutMillis: Long = 2_000): ElmReply =
        session.command(text, (timeoutMillis * timeoutScale).toLong().coerceAtLeast(1)).also { lastReplies.set(it) }

    private fun searchError(error: ElmError?): String = when (error) {
        ElmError.UNABLE_TO_CONNECT, ElmError.BUS_INIT_ERROR ->
            "O adaptador respondeu, mas a central do motor não (${error.name}). Confira a ignição e tente de novo."
        ElmError.NO_DATA ->
            "A central do motor não respondeu (NO_DATA). Confira a ignição e tente de novo."
        ElmError.TIMEOUT ->
            "O adaptador não terminou a busca do protocolo a tempo (TIMEOUT). Tente de novo com a ignição ligada."
        ElmError.CAN_ERROR, ElmError.BUS_ERROR ->
            "Erro no barramento do carro (${error.name}). Confira se o adaptador está bem encaixado."
        null -> "A central do motor deu uma resposta inesperada."
        else -> "O adaptador não conseguiu falar com o carro (${error.name})."
    }

    private companion object {
        const val SEARCH_ATTEMPTS = 3
        const val SEARCH_PAUSE_MILLIS = 400L
        val LOCKABLE_PROTOCOL = Regex("[1-9A-C]")
        val READ_ONLY = Regex("(01|09)[0-9A-F]{2}|(1A|21)[0-9A-F]{2}|ATH[01]|ATAL|ATNL|ATSH[0-9A-F]{6}")
        val VOLTS = Regex("([0-9]+(?:[.,][0-9]+)?)\\s*V?", RegexOption.IGNORE_CASE)
    }
}

/** Mode 09 text items (VIN, calibration IDs, ECU name) from either reply layout. */
internal object VehicleInfoParser {
    /**
     * CAN: one message "49 pid count data..." (often assembled from ISO-TP frames). K-line and
     * J1850: several "49 pid seq d1 d2 d3 d4" messages, ordered by seq, with NUL padding in front
     * of the VIN. [itemLength] splits several calibration IDs apart.
     */
    fun parse(messages: List<IntArray>, pid: Int, isCan: Boolean, itemLength: Int): String? {
        val relevant = messages.filter { it.size >= 3 && it[0] == 0x49 && it[1] == pid }
        if (relevant.isEmpty()) return null
        val canLayout = isCan || (relevant.size == 1 && relevant[0].size > 7)
        var data = if (canLayout) {
            relevant.first().drop(3)
        } else {
            relevant.sortedBy { it[2] }.distinctBy { it[2] }.flatMap { it.drop(3) }
        }
        // The VIN is a single item, padded in front to fill whole K-line messages.
        if (pid == 0x02) data = data.dropWhile { it == 0 }
        val items = data.chunked(itemLength).map { chunk ->
            chunk.filter { it in 0x20..0x7E }.joinToString("") { it.toChar().toString() }.trim()
        }.filter { it.isNotEmpty() }
        return items.joinToString(", ").ifEmpty { null }
    }
}
