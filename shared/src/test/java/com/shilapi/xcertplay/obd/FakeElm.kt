package com.shilapi.xcertplay.obd

import java.io.Closeable
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A scripted adapter over pipes: [handler] gets each command line and returns the exact bytes to
 * send back (or null for silence). For edge cases the simulator does not produce on purpose.
 */
internal class FakeElm(private val handler: (String) -> String?) : Closeable {
    private val clientOut = PipedOutputStream()
    private val adapterIn = PipedInputStream(clientOut, 4096)
    private val adapterOut = PipedOutputStream()
    private val clientIn = PipedInputStream(adapterOut, 4096)
    val requests = CopyOnWriteArrayList<String>()
    private val thread = Thread(::serve, "fake-elm").apply {
        isDaemon = true
        start()
    }
    val session = ElmSession(clientIn, clientOut)

    /** Simulates the adapter dropping off: the client's reader sees end of stream. */
    fun disconnect() {
        runCatching { adapterOut.close() }
    }

    override fun close() {
        session.close()
        disconnect()
        thread.interrupt()
    }

    private fun serve() {
        try {
            val line = StringBuilder()
            while (true) {
                val byte = adapterIn.read()
                if (byte < 0) return
                if (byte != '\r'.code) {
                    line.append(byte.toChar())
                    continue
                }
                val command = line.toString()
                line.setLength(0)
                requests.add(command)
                val reply = handler(command) ?: continue
                adapterOut.write(reply.toByteArray(Charsets.US_ASCII))
                adapterOut.flush()
            }
        } catch (_: IOException) {
        } catch (_: InterruptedException) {
        }
    }

    companion object {
        /** ELM327 framing: each line ends in CR, then an empty line and the prompt. */
        fun reply(vararg lines: String): String = lines.joinToString("") { "$it\r" } + "\r>"
    }
}
