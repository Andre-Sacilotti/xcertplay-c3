package com.shilapi.xcertplay.obd

import java.io.IOException

/** One identification request and what the engine computer answered. */
data class EcuIdAnswer(
    /** The request as sent, e.g. "1A 80". */
    val request: String,
    /** "funcional" (OBD address 33) or the physical address, e.g. "física 10". */
    val addressing: String,
    /** Data bytes after the positive response's service and identifier; null when refused or silent. */
    val data: IntArray?,
    /** Why there is no data: "NO DATA", "7F 1A 11 (serviço não suportado)"… */
    val refusal: String?,
    val raw: String,
) {
    /** The readable text runs in [data] ("9663518680 · 0261S04123"), or the hex when it has none. */
    val text: String? get() = data?.let { EcuIdentification.readable(it) }

    override fun equals(other: Any?) = other is EcuIdAnswer && request == other.request && addressing == other.addressing &&
        (data?.contentEquals(other.data ?: IntArray(0)) ?: (other.data == null)) && refusal == other.refusal && raw == other.raw

    override fun hashCode() = 31 * request.hashCode() + addressing.hashCode()
}

/** The engine computer's identification: who made it and its part and software numbers. */
data class EcuIdentity(
    val readAtMillis: Long,
    val protocol: String?,
    /** Source address of the engine computer's OBD replies (K-line), e.g. 0x10; null when unknown. */
    val address: Int?,
    val answers: List<EcuIdAnswer>,
    /** Set when the read stopped early (link lost, CAN car); the answers so far are kept. */
    val note: String? = null,
) {
    val positive: List<EcuIdAnswer> get() = answers.filter { it.data != null }

    /** Plain text for the stick and the log: one line per request. */
    fun report(appVersion: String): String = buildString {
        appendLine("Identificação da central do motor")
        appendLine("app=$appVersion lido=${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(readAtMillis))}")
        appendLine("protocolo=${protocol ?: "?"} endereço=${address?.let { "%02X".format(it) } ?: "?"}")
        note?.let { appendLine("obs=$it") }
        appendLine(if (positive.isEmpty()) "resultado=nenhuma resposta de identificação" else "resultado=${positive.size} respostas")
        for (answer in answers) {
            val result = answer.text?.let { "\"$it\"" } ?: answer.refusal ?: "?"
            appendLine("${answer.addressing} ${answer.request}: $result | bruto=\"${answer.raw}\"")
        }
    }
}

/**
 * Reads who made the engine computer and its part/software numbers, so the right actuator
 * commands for it can be looked up. Read-only by construction: every request goes through
 * [ObdClient.readOnly], which accepts only KWP2000 services 1A (readECUIdentification) and
 * 21 (readDataByLocalIdentifier), OBD modes 01/09 and framing settings. No diagnostic session,
 * security access, routine or actuator command is ever sent.
 *
 * K-line only (the C3 answers ISO 14230-4 KWP): first with the OBD functional address the link
 * was opened with, then addressed to the engine computer itself (its address read from an OBD
 * reply with headers on). The adapter is held for the whole read and its settings restored at
 * the end; [restoreFailed] tells the caller to reopen the link if that did not work.
 */
object EcuIdentification {
    /** KWP2000 1A options: the whole table, then the usual part, supplier and software numbers. */
    private val PHYSICAL_REQUESTS = listOf(
        "1A80", "1A87", "1A88", "1A8A", "1A8C", "1A90", "1A91", "1A92", "1A94", "1A95", "1A97", "1A9B",
        // PSA tools read the identification zone 80 (and FE) with readDataByLocalIdentifier.
        "2180", "21FE",
    )
    private val FUNCTIONAL_REQUESTS = listOf("1A80", "2180")
    private const val FUNCTIONAL_HEADER = "C133F1"
    private const val DEFAULT_ECU_ADDRESS = 0x10
    private const val TIMEOUT_MILLIS = 3_000L

    class Result(val identity: EcuIdentity, val restoreFailed: Boolean)

    @Throws(IOException::class)
    fun read(client: ObdClient, atMillis: Long): Result {
        val protocol = client.protocol
        if (protocol?.isCan == true) {
            return Result(EcuIdentity(atMillis, protocol.description, null, emptyList(), "CAN: identificação KWP não se aplica"), false)
        }
        return client.exclusive {
            val answers = ArrayList<EcuIdAnswer>()
            var address: Int? = null
            var restoreFailed = false
            try {
                address = discoverAddress(client)
                // Replies longer than 7 bytes need "allow long" on an ELM327.
                client.readOnly("ATAL", 1_000)
                for (request in FUNCTIONAL_REQUESTS) answers += ask(client, request, "funcional")
                val target = address ?: DEFAULT_ECU_ADDRESS
                val header = client.readOnly("ATSH81%02XF1".format(target), 1_000)
                if (header.ok) {
                    for (request in PHYSICAL_REQUESTS) answers += ask(client, request, "física %02X".format(target))
                } else {
                    client.log("obd: ecu id: ATSH refused: \"${ElmParser.printable(header.raw)}\"")
                }
            } finally {
                restoreFailed = !restore(client)
            }
            val identity = EcuIdentity(atMillis, protocol?.description, address, answers)
            client.log(
                "obd: ecu id: address=${address?.let { "%02X".format(it) } ?: "?"} positive=${identity.positive.size}/${answers.size} " +
                    answers.joinToString(" ") { "${it.addressing.substringBefore(' ')}:${it.request}=${it.text?.let { t -> "\"$t\"" } ?: it.refusal}" },
            )
            Result(identity, restoreFailed)
        }
    }

    /** Headers on, 0100, the source byte of the reply ("83 F1 10 41 00 …" → 10), headers off again. */
    private fun discoverAddress(client: ObdClient): Int? {
        if (!client.readOnly("ATH1", 1_000).ok) return null
        val reply = client.readOnly("0100", TIMEOUT_MILLIS)
        client.readOnly("ATH0", 1_000)
        val message = ElmParser.messages(reply.lines).firstOrNull { it.size >= 5 && it[1] == 0xF1 && it[3] == 0x41 }
        if (message == null) client.log("obd: ecu id: no address in \"${ElmParser.printable(reply.raw)}\"")
        return message?.get(2)
    }

    private fun ask(client: ObdClient, request: String, addressing: String): EcuIdAnswer {
        val reply = client.readOnly(request, TIMEOUT_MILLIS)
        val service = request.substring(0, 2).toInt(16)
        val option = request.substring(2, 4).toInt(16)
        val spaced = "%02X %02X".format(service, option)
        val raw = ElmParser.printable(reply.raw)
        val messages = ElmParser.messages(reply.lines)
        val positive = messages.firstOrNull { it.size >= 2 && it[0] == service + 0x40 && it[1] == option }
        if (positive != null) return EcuIdAnswer(spaced, addressing, positive.copyOfRange(2, positive.size), null, raw)
        val negative = messages.firstOrNull { it.size >= 3 && it[0] == 0x7F && it[1] == service }
        val refusal = when {
            negative != null -> "7F %02X %02X (%s)".format(service, negative[2], NEGATIVE[negative[2]] ?: "recusado")
            reply.error != null -> reply.error.name.replace('_', ' ')
            else -> "resposta inesperada"
        }
        return EcuIdAnswer(spaced, addressing, null, refusal, raw)
    }

    /** Back to what [ObdClient.initialize] set: OBD functional header, no headers, normal length; then checks 0100. */
    private fun restore(client: ObdClient): Boolean = try {
        val steps = listOf("ATH0", "ATNL", "ATSH$FUNCTIONAL_HEADER").map { client.readOnly(it, 1_000).ok }
        val check = client.readOnly("0100", TIMEOUT_MILLIS)
        val ok = steps.all { it } && ElmParser.messages(check.lines).any { it.size >= 2 && it[0] == 0x41 && it[1] == 0x00 }
        if (!ok) client.log("obd: ecu id: restoring the adapter failed (${steps}) \"${ElmParser.printable(check.raw)}\"")
        ok
    } catch (e: IOException) {
        client.log("obd: ecu id: link lost while restoring: ${e.message}")
        false
    }

    /** Printable ASCII runs of 3+ characters joined by " · "; the hex when there are none. */
    fun readable(data: IntArray): String {
        val runs = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            val text = current.toString().trim()
            if (text.length >= 3) runs += text
            current.clear()
        }
        for (byte in data) {
            if (byte in 0x20..0x7E) current.append(byte.toChar()) else flush()
        }
        flush()
        return if (runs.isNotEmpty()) runs.joinToString(" · ") else ElmParser.hex(data)
    }

    private val NEGATIVE = mapOf(
        0x10 to "recusa geral",
        0x11 to "serviço não suportado",
        0x12 to "opção não suportada",
        0x21 to "ocupado",
        0x22 to "condições não corretas",
        0x31 to "fora do intervalo",
        0x33 to "acesso negado",
        0x78 to "resposta pendente",
        0x80 to "não suportado nesta sessão",
    )
}
