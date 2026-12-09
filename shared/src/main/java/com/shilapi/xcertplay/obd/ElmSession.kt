package com.shilapi.xcertplay.obd

import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** What went wrong in one ELM327 exchange; the adapter's own error texts plus [TIMEOUT]. */
enum class ElmError {
    NO_DATA,
    UNKNOWN_COMMAND,
    UNABLE_TO_CONNECT,
    BUS_INIT_ERROR,
    BUS_ERROR,
    CAN_ERROR,
    DATA_ERROR,
    BUFFER_FULL,
    STOPPED,
    TIMEOUT,
    OTHER,
}

/**
 * One reply, cleaned up: [lines] holds only payload lines (no echo, "SEARCHING...", bus-init
 * chatter or error texts); the first error text found is in [error]. [raw] is exactly what the
 * adapter sent before the prompt, for logs.
 */
data class ElmReply(
    val command: String,
    val lines: List<String>,
    val error: ElmError?,
    val elapsedMillis: Long,
    val raw: String,
) {
    val ok: Boolean get() = error == null
}

/**
 * One ELM327 conversation over a byte stream (Bluetooth SPP or TCP). One command at a time;
 * thread-safe.
 *
 * A reader thread owns [input] and buffers everything that arrives. Clone adapters sometimes
 * answer after we gave up on them; without the buffer that late reply would be read as the
 * answer to the next command, shifting every reply by one. So after a timeout the next command
 * first waits briefly for the late prompt, then throws away whatever is buffered before it sends.
 */
class ElmSession(
    private val input: InputStream,
    private val output: OutputStream,
    private val log: (String) -> Unit = {},
) : Closeable {
    private val commandLock = Any()
    private val lock = ReentrantLock()
    private val arrived = lock.newCondition()
    private val buffer = StringBuilder()
    private var linkError: IOException? = null
    private var drainMillis = 0L
    @Volatile private var closed = false
    private val reader = Thread(::readLoop, "elm-reader").apply {
        isDaemon = true
        start()
    }

    /**
     * Sends [text] + "\r", waits for the '>' prompt. Never throws on adapter errors; IOException
     * only when the link breaks (or the session was closed).
     */
    @Throws(IOException::class)
    fun command(text: String, timeoutMillis: Long = 2_000): ElmReply = synchronized(commandLock) {
        if (closed) throw IOException("ELM session closed")
        discardStale()
        val started = System.nanoTime()
        try {
            output.write((text + "\r").toByteArray(Charsets.US_ASCII))
            output.flush()
        } catch (e: IOException) {
            throw if (closed) IOException("ELM session closed", e) else e
        }
        val (raw, timedOut) = awaitPrompt(started + TimeUnit.MILLISECONDS.toNanos(timeoutMillis))
        val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
        val (lines, error) = ElmParser.parse(text, raw)
        if (timedOut) {
            // A late reply is likely; give it half the timeout (at most 1 s) to arrive next time.
            lock.withLock { drainMillis = (timeoutMillis / 2).coerceIn(20, 1_000) }
            log("elm: '$text' timed out after $elapsed ms; partial=\"${ElmParser.printable(raw)}\"")
            return ElmReply(text, lines, ElmError.TIMEOUT, elapsed, raw)
        }
        return ElmReply(text, lines, error, elapsed, raw)
    }

    /**
     * Runs [block] with the adapter to itself: other threads' [command]s wait until it returns.
     * For sequences that change adapter settings (headers) and must not interleave with polling.
     */
    fun <T> exclusive(block: () -> T): T = synchronized(commandLock) { block() }

    /** Closes both streams, which is what unblocks the reader on sockets and SPP. */
    override fun close() {
        if (closed) return
        closed = true
        runCatching { input.close() }
        runCatching { output.close() }
        // Piped streams ignore close() while blocked in read(); an interrupt wakes them.
        reader.interrupt()
        lock.withLock { arrived.signalAll() }
    }

    /** Text before the next '>' and false, or whatever arrived by [deadlineNanos] and true. */
    private fun awaitPrompt(deadlineNanos: Long): Pair<String, Boolean> = lock.withLock {
        while (true) {
            val prompt = buffer.indexOf(">")
            if (prompt >= 0) {
                val reply = buffer.substring(0, prompt)
                buffer.delete(0, prompt + 1)
                return reply to false
            }
            if (closed) throw IOException("ELM session closed")
            linkError?.let { throw IOException("ELM link lost: ${it.message}", it) }
            val remaining = deadlineNanos - System.nanoTime()
            if (remaining <= 0) break
            try {
                arrived.awaitNanos(remaining)
            } catch (_: InterruptedException) {
                // Keep the flag for the caller's own loop; the reply is reported like a timeout.
                Thread.currentThread().interrupt()
                break
            }
        }
        val partial = buffer.toString()
        buffer.setLength(0)
        partial to true
    }

    private fun discardStale() = lock.withLock {
        if (drainMillis > 0) {
            var remaining = TimeUnit.MILLISECONDS.toNanos(drainMillis)
            while (buffer.indexOf(">") < 0 && linkError == null && remaining > 0) {
                try {
                    remaining = arrived.awaitNanos(remaining)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            drainMillis = 0
        }
        if (buffer.isNotEmpty()) {
            log("elm: discarded ${buffer.length} stray bytes: \"${ElmParser.printable(buffer.toString())}\"")
            buffer.setLength(0)
        }
        linkError?.let { throw IOException("ELM link lost: ${it.message}", it) }
    }

    private fun readLoop() {
        val chunk = ByteArray(512)
        try {
            while (!closed) {
                val count = input.read(chunk)
                if (count < 0) throw EOFException("ELM link closed by the other side")
                lock.withLock {
                    for (index in 0 until count) {
                        // Clones pad replies with NUL bytes; they carry nothing.
                        val byte = chunk[index].toInt() and 0xFF
                        if (byte != 0) buffer.append(byte.toChar())
                    }
                    // Unsolicited output with nobody asking must not grow without bound.
                    if (buffer.length > MAX_BUFFER) buffer.delete(0, buffer.length - MAX_BUFFER)
                    arrived.signalAll()
                }
            }
        } catch (e: IOException) {
            if (!closed) log("elm: link lost: ${e.message}")
            lock.withLock {
                linkError = e
                arrived.signalAll()
            }
        }
    }

    private companion object {
        const val MAX_BUFFER = 64 * 1024
    }
}

/** Turns raw ELM327 text into payload lines, errors and bytes. Pure; shared by client and tests. */
internal object ElmParser {
    private val FRAME_LINE = Regex("^([0-9A-Fa-f])\\s*:\\s*(.*)$")
    private val LENGTH_LINE = Regex("^[0-9A-Fa-f]{3}$")

    fun parse(command: String, raw: String): Pair<List<String>, ElmError?> {
        val echo = compact(command)
        val lines = ArrayList<String>()
        var error: ElmError? = null
        var first = true
        for (piece in raw.split('\r', '\n')) {
            var line = piece.replace("\u0000", "").trim()
            if (line.isEmpty()) continue
            if (first) {
                first = false
                if (echo.isNotEmpty() && compact(line) == echo) continue
            }
            if (line.uppercase().startsWith("SEARCHING...")) line = line.substring("SEARCHING...".length).trim()
            if (line.uppercase().startsWith("BUS INIT")) {
                // "BUS INIT: ...OK" may be followed by data on the same line on some clones.
                val rest = line.substringAfter(':', "").trim()
                if (rest.uppercase().contains("ERROR")) {
                    if (error == null) error = ElmError.BUS_INIT_ERROR
                    continue
                }
                line = rest.trimStart('.', ' ')
                if (line.uppercase().startsWith("OK")) line = line.substring(2).trim()
            }
            if (line.isEmpty()) continue
            val lineError = errorOf(line)
            if (lineError != null) {
                if (error == null) error = lineError
                continue
            }
            lines.add(line)
        }
        return lines to error
    }

    /** Maps one adapter text to an error, or null for payload. Spaces are optional (ATS0 clones). */
    fun errorOf(line: String): ElmError? {
        val text = compact(line)
        return when {
            text == "?" -> ElmError.UNKNOWN_COMMAND
            text.contains("NODATA") -> ElmError.NO_DATA
            text.contains("UNABLETOCONNECT") -> ElmError.UNABLE_TO_CONNECT
            text.startsWith("BUSINIT") && text.contains("ERROR") -> ElmError.BUS_INIT_ERROR
            text.contains("BUSERROR") || text.contains("FBERROR") -> ElmError.BUS_ERROR
            text.contains("CANERROR") -> ElmError.CAN_ERROR
            text.contains("DATAERROR") || text.contains("RXERROR") -> ElmError.DATA_ERROR
            text.contains("BUFFERFULL") -> ElmError.BUFFER_FULL
            text.contains("STOPPED") -> ElmError.STOPPED
            text.contains("ERROR") || ERR_CODE.matches(text) -> ElmError.OTHER
            text == "LVRESET" || text == "ACTALERT" || text == "LPALERT" -> ElmError.OTHER
            else -> null
        }
    }

    private val ERR_CODE = Regex("^ERR[0-9]{2}$")

    /** Hex bytes with or without spaces; null when [line] is not entirely hex. */
    fun hexBytes(line: String): IntArray? {
        val digits = line.filterNot { it.isWhitespace() }
        if (digits.isEmpty() || digits.length % 2 != 0) return null
        if (digits.any { Character.digit(it, 16) < 0 }) return null
        return IntArray(digits.length / 2) { index -> digits.substring(index * 2, index * 2 + 2).toInt(16) }
    }

    /**
     * Reply lines as messages. Plain hex lines are one message each (one per ECU, or one per
     * frame on K-line). A CAN ISO-TP reply ("014", "0: 49 02 01 ..", "1: ..") becomes one
     * message, cut to the announced length because the last frame carries padding.
     */
    fun messages(lines: List<String>): List<IntArray> {
        val messages = ArrayList<IntArray>()
        var index = 0
        while (index < lines.size) {
            val line = lines[index].trim()
            if (LENGTH_LINE.matches(line)) {
                val total = line.toInt(16)
                val data = ArrayList<Int>()
                index++
                while (index < lines.size) {
                    val frame = FRAME_LINE.find(lines[index].trim()) ?: break
                    hexBytes(frame.groupValues[2])?.forEach { data.add(it) }
                    index++
                }
                messages.add(data.take(total).toIntArray())
                continue
            }
            // A frame line whose length line got lost still carries usable bytes.
            val frame = FRAME_LINE.find(line)
            val bytes = if (frame != null) hexBytes(frame.groupValues[2]) else hexBytes(line)
            if (bytes != null) messages.add(bytes)
            index++
        }
        return messages
    }

    fun hex(bytes: IntArray): String = bytes.joinToString(" ") { "%02X".format(it) }

    /** Raw adapter text on one log line. */
    fun printable(raw: String): String = raw.replace("\r", "\\r").replace("\n", "\\n")

    private fun compact(text: String): String = text.filterNot { it.isWhitespace() }.uppercase()
}
