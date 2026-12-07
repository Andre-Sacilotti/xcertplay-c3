package com.shilapi.xcertplay.obd

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket

/** Client behaviour on replies the simulator does not produce: odd ECUs and odd clones. */
class ObdClientFakeTest {
    @Test fun supportedWalkUnionsEcusAndStopsWhenARangeFails() {
        FakeElm { command ->
            when (command) {
                // ECM says 01..20 incl. "next range"; a second ECU adds 0x10.
                "0100" -> FakeElm.reply("4100BE1FA813", "410000010000")
                "0120" -> FakeElm.reply("NO DATA")
                "ATDPN" -> FakeElm.reply("A3")
                "ATDP" -> FakeElm.reply("AUTO, ISO 9141-2")
                else -> FakeElm.reply("?")
            }
        }.use { elm ->
            val client = ObdClient(elm.session)
            val supported = client.supportedPids()
            assertTrue(0x20 in supported)
            assertTrue(0x10 in supported)
            assertEquals(listOf("0100", "0120"), elm.requests)
        }
    }

    @Test fun readTakesTheFirstMatchingLineAndRejectsOtherReplies() {
        FakeElm { command ->
            when (command) {
                // A stray line for another PID first, then two ECUs.
                "010D" -> FakeElm.reply("41 0C 1A F8", "41 0D 3C", "41 0D 3D")
                "0105" -> FakeElm.reply("7F 01 12")
                "010C" -> FakeElm.reply("41 0C 1A")
                else -> FakeElm.reply("?")
            }
        }.use { elm ->
            val client = ObdClient(elm.session)
            assertEquals(60.0, client.read(0x0D)!!.value!!, 0.0)
            assertNull(client.read(0x05))
            assertNull(client.lastReply!!.error)
            assertNull(client.read(0x0C)) // one byte short
        }
    }

    @Test fun dtcsUseTheProtocolReportedByTheAdapter() {
        FakeElm { command ->
            when (command) {
                "ATDPN" -> FakeElm.reply("A6")
                "ATDP" -> FakeElm.reply("AUTO, ISO 15765-4 (CAN 11/500)")
                "03" -> FakeElm.reply("43 01 04 80")
                "07" -> FakeElm.reply("NO DATA")
                else -> FakeElm.reply("?")
            }
        }.use { elm ->
            val client = ObdClient(elm.session)
            // Without initialize() the client asks the adapter which protocol is active.
            assertEquals(listOf(Dtc("P0480")), client.readDtcs())
            assertTrue(client.protocol!!.isCan)
            assertNull(client.readDtcs(pending = true))
        }
    }

    @Test fun tcpLinkFailsFastOnAClosedPort() {
        val port = ServerSocket(0).use { it.localPort }
        assertThrows(IOException::class.java) { TcpObdLink("127.0.0.1", port, 1_000).open() }
    }
}
