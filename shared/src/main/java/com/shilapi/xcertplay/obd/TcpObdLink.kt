package com.shilapi.xcertplay.obd

import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Opens a TCP connection to a Wi-Fi ELM327 or the simulator. Blocking network I/O: call [open]
 * off the main thread. [close] ends the session and the socket.
 */
class TcpObdLink(
    private val host: String,
    private val port: Int,
    private val connectTimeoutMillis: Int = 5_000,
    /** Passed to the [ElmSession] for link-level events. */
    private val log: (String) -> Unit = {},
) : Closeable {
    @Volatile private var socket: Socket? = null
    @Volatile private var session: ElmSession? = null

    @Throws(IOException::class)
    fun open(): ElmSession {
        close()
        val connection = Socket()
        try {
            connection.connect(InetSocketAddress(host, port), connectTimeoutMillis)
            // Commands are a few bytes each; Nagle would hold every one of them back.
            connection.tcpNoDelay = true
        } catch (e: IOException) {
            runCatching { connection.close() }
            throw e
        }
        socket = connection
        log("obd: tcp: connected to $host:$port")
        return ElmSession(connection.getInputStream(), connection.getOutputStream(), log).also { session = it }
    }

    override fun close() {
        session?.close()
        session = null
        runCatching { socket?.close() }
        socket = null
    }
}
