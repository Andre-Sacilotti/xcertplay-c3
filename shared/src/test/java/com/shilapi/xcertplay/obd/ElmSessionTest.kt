package com.shilapi.xcertplay.obd

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ElmSessionTest {
    @Test fun lateReplyAfterTimeoutIsDiscardedBeforeTheNextCommand() {
        FakeElm { command ->
            when (command) {
                "SLOW" -> {
                    Thread.sleep(250)
                    FakeElm.reply("LATE")
                }
                "010D" -> FakeElm.reply("41 0D 3C")
                else -> FakeElm.reply("?")
            }
        }.use { elm ->
            val slow = elm.session.command("SLOW", 80)
            assertEquals(ElmError.TIMEOUT, slow.error)
            assertFalse(slow.ok)
            Thread.sleep(400)
            val next = elm.session.command("010D")
            assertNull(next.error)
            assertEquals(listOf("41 0D 3C"), next.lines)
        }
    }

    @Test fun repliesCarryRawTextAndElapsedTime() {
        FakeElm { FakeElm.reply("SEARCHING...", "41 00 BE 3E B8 11") }.use { elm ->
            val reply = elm.session.command("0100")
            assertTrue(reply.ok)
            assertEquals("0100", reply.command)
            assertEquals(listOf("41 00 BE 3E B8 11"), reply.lines)
            assertEquals("SEARCHING...\r41 00 BE 3E B8 11\r\r", reply.raw)
            assertTrue(reply.elapsedMillis >= 0)
        }
    }

    @Test fun silentAdapterTimesOutWithoutHanging() {
        FakeElm { null }.use { elm ->
            val started = System.nanoTime()
            val reply = elm.session.command("ATZ", 150)
            val second = elm.session.command("ATZ", 150)
            val elapsed = (System.nanoTime() - started) / 1_000_000
            assertEquals(ElmError.TIMEOUT, reply.error)
            assertEquals(ElmError.TIMEOUT, second.error)
            assertTrue("took $elapsed ms", elapsed in 280..1_500)
        }
    }

    @Test fun brokenLinkThrowsIOException() {
        FakeElm { FakeElm.reply("OK") }.use { elm ->
            assertTrue(elm.session.command("ATE0").ok)
            elm.disconnect()
            assertThrows(IOException::class.java) {
                // The reader may need a moment to notice the end of the stream.
                repeat(20) { elm.session.command("ATE0", 100) }
            }
        }
    }

    @Test fun closeWakesAWaitingCommand() {
        FakeElm { null }.use { elm ->
            val closer = Thread {
                Thread.sleep(100)
                elm.session.close()
            }
            closer.start()
            val started = System.nanoTime()
            assertThrows(IOException::class.java) { elm.session.command("0100", 5_000) }
            assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
            closer.join()
            assertThrows(IOException::class.java) { elm.session.command("0100") }
        }
    }
}
