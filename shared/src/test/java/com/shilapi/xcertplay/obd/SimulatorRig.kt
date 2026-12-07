package com.shilapi.xcertplay.obd

import java.io.Closeable
import java.util.Collections

/** A simulator on an ephemeral loopback port with a connected client; delays run at [scale]. */
internal class SimulatorRig(profile: ElmSimulator.Profile, scale: Double = 0.02) : Closeable {
    val logs: MutableList<String> = Collections.synchronizedList(ArrayList())
    val server = ElmSimulatorServer(profile, port = 0, delayScale = scale).start()
    val link = TcpObdLink("127.0.0.1", server.port, log = { logs.add(it) })
    val session = link.open()
    val client = ObdClient(session) { logs.add(it) }

    override fun close() {
        link.close()
        server.close()
    }

    companion object {
        fun pids(list: String): Set<Int> = list.split(' ').map { it.toInt(16) }.toSet()

        val C3_PIDS = pids("01 03 04 05 06 07 0B 0C 0D 0E 0F 11 13 14 15 1C 1F 20 21 30 31 33 40 43 44 45 47 49 4A 4C")
        val CAN_PIDS = pids(
            "01 03 04 05 06 07 0B 0C 0D 0E 0F 10 11 13 15 1C 1F 20 21 2E 2F 30 31 33 3C 40 41 42 " +
                "43 44 45 46 47 49 4A 4C 4D 4E 51 52 5C 5E 60 61 62 63",
        )
    }
}
