package com.shilapi.xcertplay.car

import com.shilapi.xcertplay.obd.ElmSimulator
import org.junit.Assert.assertEquals
import org.junit.Test

class ObdAdapterChoiceTest {
    @Test
    fun bluetoothAddressIsTheDefault() {
        assertEquals(ObdAdapterChoice.Bluetooth("00:1D:A5:68:98:8B"), ObdAdapterChoice.parse("00:1D:A5:68:98:8B"))
    }

    @Test
    fun simulatorProfileIsCaseInsensitiveAndFallsBackToTheC3() {
        assertEquals(ObdAdapterChoice.Simulator(ElmSimulator.Profile.GENERIC_CAN), ObdAdapterChoice.parse("sim:generic_can"))
        assertEquals(ObdAdapterChoice.Simulator(ElmSimulator.Profile.C3_KWP), ObdAdapterChoice.parse("sim:unknown"))
    }

    @Test
    fun tcpAdapterKeepsHostAndPort() {
        assertEquals(ObdAdapterChoice.Tcp("192.168.0.10", 35000), ObdAdapterChoice.parse("tcp:192.168.0.10:35000"))
        assertEquals(ObdAdapterChoice.Tcp("10.0.2.2", 35000), ObdAdapterChoice.parse("tcp:10.0.2.2:x"))
    }
}
