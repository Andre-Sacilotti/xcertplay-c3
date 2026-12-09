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

    @Test fun initRetriesTheSearchInsteadOfGivingUpAfterTheClonesFirstFailure() {
        // Exactly the car log: the first 0100 after ATZ answers SEARCHING... UNABLE TO CONNECT.
        var searches = 0
        FakeElm { command ->
            when (command) {
                "ATZ" -> FakeElm.reply("ELM327 v1.5")
                "0100" -> if (++searches == 1) {
                    FakeElm.reply("SEARCHING...", "UNABLE TO CONNECT")
                } else {
                    FakeElm.reply("41 00 BE 3F A8 13")
                }
                "ATDPN" -> FakeElm.reply("A5")
                "ATDP" -> FakeElm.reply("AUTO, ISO 14230-4 (KWP FAST)")
                else -> FakeElm.reply("OK")
            }
        }.use { elm ->
            val client = ObdClient(elm.session)
            val init = client.initialize()
            assertTrue(init.error, init.ok)
            assertEquals("5", init.protocol!!.number)
            assertEquals(2, elm.requests.count { it == "0100" })
            // The retry must not reset the adapter again, or the car is never reached.
            assertEquals(1, elm.requests.count { it == "ATZ" })
        }
    }

    @Test fun initLocksLastProtocolFirstAndFallsBackToAutoForAnotherCar() {
        var searches = 0
        FakeElm { command ->
            when (command) {
                "ATZ" -> FakeElm.reply("ELM327 v1.5")
                "0100" -> if (++searches == 1) {
                    FakeElm.reply("SEARCHING...", "UNABLE TO CONNECT")
                } else {
                    FakeElm.reply("41 00 BE 3F A8 13")
                }
                "ATDPN" -> FakeElm.reply("A5")
                "ATDP" -> FakeElm.reply("AUTO, ISO 14230-4 (KWP FAST)")
                else -> FakeElm.reply("OK")
            }
        }.use { elm ->
            val client = ObdClient(elm.session)
            val init = client.initialize("5")
            assertTrue(init.error, init.ok)
            // Locked protocol first (no 5 s SEARCHING), auto only as the fallback.
            assertEquals(listOf("ATSP5", "ATSP0"), elm.requests.filter { it.startsWith("ATSP") })
            assertEquals("5", init.protocol!!.number)
        }
    }

    @Test fun surveyReusesAnOpenLinkWithoutResettingTheAdapter() {
        FakeElm { command ->
            when (command) {
                "ATZ" -> FakeElm.reply("ELM327 v1.5")
                "0100" -> FakeElm.reply("41 00 BE 3F A8 13")
                "ATDPN" -> FakeElm.reply("A5")
                "ATDP" -> FakeElm.reply("AUTO, ISO 14230-4 (KWP FAST)")
                "ATRV" -> FakeElm.reply("13.9V")
                else -> FakeElm.reply("?")
            }
        }.use { elm ->
            val client = ObdClient(elm.session)
            assertTrue(client.initialize().ok)
            val resets = elm.requests.count { it == "ATZ" }
            ObdSurvey(client, {}).run(throughputSeconds = 1)
            assertEquals(resets, elm.requests.count { it == "ATZ" })
            assertEquals("5", client.protocol!!.number)
        }
    }
}
