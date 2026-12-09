package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.ObdReading
import com.shilapi.xcertplay.obd.insight.Feed.Companion.COOLANT
import com.shilapi.xcertplay.obd.insight.Feed.Companion.HOUR
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MINUTE
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MONITOR_STATUS
import com.shilapi.xcertplay.obd.insight.Feed.Companion.RPM
import org.junit.Assert.*
import org.junit.Test

class AlertsTest {
    private val battery = ObdPids.BATTERY_VOLTAGE

    /**
     * The coolant tests pin the thresholds they were written against, so they test the alert
     * logic and not the defaults (which follow the measured fan: 108/112/106).
     */
    private fun feedWithPinnedCoolant() = Feed(
        CarInsights(
            InsightSettings(
                thresholds = AlertThresholds(coolantWarnC = 105.0, coolantCriticalC = 110.0, fanSuspectC = 103.0),
            ),
        ),
    )

    @Test fun coolantWarningNeedsTenSecondsAndClearsThreeDegreesLower() {
        val feed = feedWithPinnedCoolant()
        feed.drive(5, kmh = 40.0, extra = mapOf(COOLANT to 105.0))
        feed.read(COOLANT, 104.9) // breaks the run
        feed.drive(10, kmh = 40.0, extra = mapOf(COOLANT to 106.0))
        assertEquals(emptyList<String>(), feed.alertKeys())
        feed.read(COOLANT, 107.0)
        val alert = feed.raised().single()
        assertEquals(CarAlert(AlertKind.COOLANT_HIGH, AlertLevel.WARNING, "Motor esquentando",
            "Temperatura em 107 °C. Se passar de 110 °C, pare e desligue o motor.", feed.now), alert)
        assertEquals(listOf(alert), feed.alerts())
        // Within the hysteresis the alert stays, with the temperature kept current.
        feed.read(COOLANT, 102.4)
        assertEquals("Temperatura em 102 °C. Se passar de 110 °C, pare e desligue o motor.", feed.alerts().single().message)
        assertEquals(alert.sinceMillis, feed.alerts().single().sinceMillis)
        feed.read(COOLANT, 101.9)
        assertEquals(emptyList<String>(), feed.alertKeys())
        assertEquals(1, feed.raised().size)
    }

    @Test fun criticalHidesTheWarningAndClearsBelowCriticalMinusThree() {
        val feed = feedWithPinnedCoolant()
        feed.drive(12, kmh = 0.0, rpm = 850.0, extra = mapOf(COOLANT to 111.0))
        // Both are active; only the critical one was announced and is shown.
        val critical = feed.raised().single()
        assertEquals(AlertKind.COOLANT_CRITICAL, critical.kind)
        assertEquals(AlertLevel.CRITICAL, critical.level)
        assertEquals("Motor superaquecido", critical.title)
        assertEquals("Temperatura em 111 °C. Pare em local seguro e desligue o motor.", critical.message)
        assertEquals(listOf("COOLANT_CRITICAL"), feed.alertKeys())
        feed.read(COOLANT, 107.5)
        assertEquals(listOf("COOLANT_CRITICAL"), feed.alertKeys())
        feed.read(COOLANT, 106.0)
        assertEquals(listOf("COOLANT_HIGH"), feed.alertKeys())
        assertEquals(1, feed.raised().size)
    }

    @Test fun fanSuspectNeedsAMinuteStoppedAndHot() {
        val feed = feedWithPinnedCoolant()
        feed.drive(50, kmh = 0.0, rpm = 850.0, extra = mapOf(COOLANT to 104.0))
        // Moving off resets it: the air stream cools the radiator.
        feed.drive(5, kmh = 20.0, extra = mapOf(COOLANT to 104.0))
        feed.drive(60, kmh = 0.0, rpm = 850.0, extra = mapOf(COOLANT to 104.0))
        assertEquals(emptyList<String>(), feed.alertKeys())
        feed.drive(1, kmh = 0.0, rpm = 850.0, extra = mapOf(COOLANT to 104.0))
        val alert = feed.raised().single()
        assertEquals(AlertKind.FAN_SUSPECT, alert.kind)
        assertEquals(AlertLevel.WARNING, alert.level)
        assertEquals("Motor a 104 °C com o carro parado: a ventoinha do radiador pode não estar ligando.", alert.message)
        // Driving away does not clear it; only cooling 4 °C below the threshold does.
        feed.drive(30, kmh = 40.0, extra = mapOf(COOLANT to 99.5))
        assertEquals(listOf("FAN_SUSPECT"), feed.alertKeys())
        feed.drive(1, kmh = 40.0, extra = mapOf(COOLANT to 98.9))
        assertEquals(emptyList<String>(), feed.alertKeys())
    }

    @Test fun fanSuspectNeedsTheEngineRunning() {
        val feed = feedWithPinnedCoolant()
        // Ignition on, engine off after a hot drive: the coolant reads high, the fan may be running on.
        repeat(90) {
            feed.read(RPM, 0.0)
            feed.read(Feed.SPEED, 0.0)
            feed.read(COOLANT, 106.0)
            feed.advance(1_000)
        }
        assertEquals(listOf("COOLANT_HIGH"), feed.alertKeys())
    }

    @Test fun chargingLowWaitsForTheEngineToSettle() {
        val feed = Feed()
        feed.drive(60, kmh = 30.0, extra = mapOf(battery to 12.5))
        feed.drive(29, kmh = 30.0, extra = mapOf(battery to 12.5))
        assertEquals(emptyList<String>(), feed.alertKeys())
        feed.drive(2, kmh = 30.0, extra = mapOf(battery to 12.5))
        val alert = feed.raised().single()
        assertEquals(AlertKind.CHARGING_LOW, alert.kind)
        assertEquals("Bateria não está carregando", alert.title)
        assertEquals("Bateria em 12,5 V com o motor ligado: o alternador pode não estar carregando.", alert.message)
        feed.volts(13.0)
        assertEquals(listOf("CHARGING_LOW"), feed.alertKeys())
        feed.volts(13.2)
        assertEquals(emptyList<String>(), feed.alertKeys())
    }

    @Test fun chargingHighAfterTenSeconds() {
        val feed = Feed()
        feed.drive(10, kmh = 30.0, extra = mapOf(battery to 15.3))
        assertEquals(emptyList<String>(), feed.alertKeys())
        feed.drive(1, kmh = 30.0, extra = mapOf(battery to 15.3))
        val alert = feed.raised().single()
        assertEquals(AlertKind.CHARGING_HIGH, alert.kind)
        assertEquals("Bateria em 15,3 V com o motor ligado: o regulador do alternador pode estar com defeito.", alert.message)
        feed.volts(14.8)
        assertEquals(listOf("CHARGING_HIGH"), feed.alertKeys())
        feed.volts(14.6)
        assertEquals(emptyList<String>(), feed.alertKeys())
    }

    @Test fun liveAlertsEndWithTheTrip() {
        val feed = feedWithPinnedCoolant()
        feed.drive(12, kmh = 0.0, rpm = 850.0, extra = mapOf(COOLANT to 108.0))
        assertEquals(listOf("COOLANT_HIGH"), feed.alertKeys())
        feed.park(61)
        assertEquals(emptyList<String>(), feed.alertKeys())
    }

    @Test fun batteryWeakFromTheRestingVoltage() {
        val feed = Feed()
        repeat(12) {
            feed.read(RPM, 0.0)
            feed.volts(12.0)
            feed.advance(1_000)
        }
        assertEquals(12.0, feed.snapshot().restingVolts!!, 0.0)
        val alert = feed.raised().single()
        assertEquals(AlertKind.BATTERY_WEAK, alert.kind)
        assertEquals(AlertLevel.INFO, alert.level)
        assertEquals("Bateria em 12,0 V com o motor desligado: ela pode estar descarregada ou no fim da vida útil.", alert.message)
        repeat(40) {
            feed.read(RPM, 0.0)
            feed.volts(12.6)
            feed.advance(1_000)
        }
        assertEquals(12.6, feed.snapshot().restingVolts!!, 0.0)
        assertEquals(emptyList<String>(), feed.alertKeys())
    }

    /** Ignition on with the engine off, sampled every 100 ms like ObdMonitor does, for [seconds]. */
    private fun Feed.rest(volts: Double, seconds: Double) {
        read(RPM, 0.0)
        repeat((seconds * 10).toInt()) {
            volts(volts)
            advance(100)
        }
    }

    /** The starter: [dip] volts for a second, then the engine runs. */
    private fun Feed.crank(vararg dip: Double): Long {
        val at = now
        dip.forEach {
            volts(it)
            advance(1_000L / dip.size)
        }
        read(RPM, 950.0)
        return at
    }

    @Test fun crankIsTheDipBeforeTheEngineRuns() {
        val feed = Feed()
        feed.rest(12.5, 5.0)
        val at = feed.crank(10.1, 9.9, 10.3)
        assertEquals(CrankEvent(at, 12.5, 9.9), feed.snapshot().lastCrank)
        assertEquals(12.5, feed.snapshot().restingVolts!!, 0.0)
        assertEquals(emptyList<String>(), feed.alertKeys())
        assertNotNull(feed.snapshot().currentTrip)
    }

    @Test fun crankEndsOnTheAlternatorVoltageAndWithoutARestingLevel() {
        val feed = Feed()
        // The app connected mid-start: no resting history, so below 11 V is the dip.
        feed.volts(10.6)
        feed.advance(200)
        feed.volts(10.4)
        feed.advance(600)
        feed.volts(13.9)
        assertEquals(CrankEvent(Feed.T0, null, 10.4), feed.snapshot().lastCrank)
        assertNull(feed.snapshot().restingVolts)
    }

    @Test fun dipWithoutAStartIsNoCrank() {
        val feed = Feed()
        feed.rest(12.5, 5.0)
        feed.volts(11.5) // a heavy load switched on
        feed.rest(12.4, 10.0)
        feed.read(RPM, 900.0)
        assertNull(feed.snapshot().lastCrank)
        // A small sag is not even considered.
        feed.park(61)
        feed.rest(12.5, 5.0)
        feed.crank(12.0, 12.0)
        assertNull(feed.snapshot().lastCrank)
    }

    @Test fun weakCrankWarnsForTwelveHoursOrUntilAGoodStart() {
        val feed = Feed()
        feed.rest(12.3, 3.0)
        val at = feed.crank(9.4, 9.2)
        val alert = feed.raised().single()
        assertEquals(CarAlert(AlertKind.CRANK_WEAK, AlertLevel.WARNING, "Partida fraca",
            "A bateria caiu para 9,2 V na partida: ela pode não conseguir dar a próxima partida.", at), alert)
        feed.advance(11 * HOUR)
        feed.insights.onTick(feed.now)
        assertEquals(listOf("CRANK_WEAK"), feed.alertKeys())
        feed.advance(HOUR)
        assertEquals(emptyList<String>(), feed.alertKeys())
        feed.insights.onTick(feed.now)
        assertEquals(emptyList<String>(), feed.alertKeys())

        feed.rest(12.3, 3.0)
        feed.crank(9.3)
        assertEquals(listOf("CRANK_WEAK"), feed.alertKeys())
        assertEquals(2, feed.raised().size)
        feed.park(61)
        feed.rest(12.4, 3.0)
        feed.crank(10.4)
        assertEquals(emptyList<String>(), feed.alertKeys())
    }

    @Test fun checkEngineOnNewCodesOrTheLamp() {
        val feed = Feed()
        feed.insights.onDtcs(listOf("P0480"), milOn = false, feed.now)
        val first = feed.raised().single()
        assertEquals(AlertKind.CHECK_ENGINE, first.kind)
        assertEquals(AlertLevel.WARNING, first.level)
        assertEquals("Falha registrada no motor", first.title)
        assertEquals("A central do motor registrou o código P0480 (comando da 1ª velocidade da ventoinha do radiador): vale levar o carro a uma oficina para diagnóstico.", first.message)
        feed.insights.onDtcs(listOf("P0480"), milOn = false, feed.now)
        assertEquals(1, feed.raised().size)
        // With the lamp off a dismissal acknowledges the codes: an old stored code does not come back.
        feed.insights.dismiss("CHECK_ENGINE", feed.now)
        feed.insights.onDtcs(listOf("P0480"), milOn = false, feed.now)
        feed.advance(HOUR)
        assertEquals(emptyList<String>(), feed.alertKeys())
        // A new code raises it again, listing all of them.
        feed.insights.onDtcs(listOf("P0480", " p0171"), milOn = false, feed.now)
        assertEquals("A central do motor registrou os códigos P0480 (comando da 1ª velocidade da ventoinha do radiador), P0171 (mistura pobre): vale levar o carro a uma oficina para diagnóstico.", feed.alerts().single().message)
        assertEquals(2, feed.raised().size)
        feed.insights.onDtcs(emptyList(), milOn = false, feed.now)
        assertEquals(emptyList<String>(), feed.alertKeys())
        // The lamp raises it even for a code seen before.
        feed.insights.onDtcs(listOf("P0480"), milOn = true, feed.now)
        val lamp = feed.alerts().single()
        assertEquals("Luz de injeção acesa", lamp.title)
        assertEquals("A central do motor acendeu a luz de injeção com o código P0480 (comando da 1ª velocidade da ventoinha do radiador): leve o carro a uma oficina para diagnóstico.", lamp.message)
        // Dismissed with the lamp on: back after 30 minutes.
        feed.insights.dismiss("CHECK_ENGINE", feed.now)
        feed.advance(29 * MINUTE)
        assertEquals(emptyList<String>(), feed.alertKeys())
        feed.advance(MINUTE)
        assertEquals(listOf("CHECK_ENGINE"), feed.alertKeys())
        assertEquals(3, feed.raised().size)
    }

    @Test fun checkEngineFromPid01() {
        val feed = Feed()
        feed.read(MONITOR_STATUS, 0.0)
        assertEquals(emptyList<String>(), feed.alertKeys())
        // The decoded value is the stored-code count.
        feed.read(MONITOR_STATUS, 1.0)
        assertEquals("A central do motor registrou 1 código de falha: leia os códigos para saber o que é.", feed.alerts().single().message)
        feed.read(MONITOR_STATUS, 1.0)
        assertEquals(1, feed.raised().size)
        // The lamp bit only travels in the raw bytes.
        feed.insights.onReading(ObdReading(0x01, 1.0, "", intArrayOf(0x81, 0x07, 0x65, 0x05), 0), feed.now)
        assertEquals(2, feed.raised().size)
        val lamp = feed.alerts().single()
        assertEquals("Luz de injeção acesa", lamp.title)
        assertEquals("A luz de injeção está acesa e a central do motor registrou 1 código de falha: leia os códigos para saber o que é.", lamp.message)
        feed.insights.onReading(ObdReading(0x01, 0.0, "", intArrayOf(0x00, 0x07, 0x65, 0x05), 0), feed.now)
        assertEquals(emptyList<String>(), feed.alertKeys())
        // Codes the survey already read do not count as new.
        feed.insights.onDtcs(listOf("P0480"), milOn = false, feed.now)
        feed.insights.dismiss("CHECK_ENGINE", feed.now)
        feed.read(MONITOR_STATUS, 1.0)
        assertEquals(emptyList<String>(), feed.alertKeys())
    }

    @Test fun dismissHidesForThirtyMinutesOrUntilRaisedAgain() {
        val feed = feedWithPinnedCoolant()
        feed.drive(11, kmh = 40.0, extra = mapOf(COOLANT to 106.0))
        feed.insights.dismiss("COOLANT_HIGH", feed.now)
        assertEquals(emptyList<String>(), feed.alertKeys())
        feed.drive(29 * 60, kmh = 40.0, extra = mapOf(COOLANT to 106.0))
        assertEquals(emptyList<String>(), feed.alertKeys())
        feed.drive(60, kmh = 40.0, extra = mapOf(COOLANT to 106.0))
        assertEquals(listOf("COOLANT_HIGH"), feed.alertKeys())
        assertEquals(1, feed.raised().size)
        // Dismissed, cleared, raised again: shown at once and announced.
        feed.insights.dismiss("COOLANT_HIGH", feed.now)
        feed.drive(1, kmh = 40.0, extra = mapOf(COOLANT to 95.0))
        feed.drive(11, kmh = 40.0, extra = mapOf(COOLANT to 106.0))
        assertEquals(listOf("COOLANT_HIGH"), feed.alertKeys())
        assertEquals(2, feed.raised().size)
        // Dismissing something that is not active does nothing.
        feed.insights.dismiss("FAN_SUSPECT", feed.now)
        assertEquals(listOf("COOLANT_HIGH"), feed.alertKeys())
    }

    @Test fun alertsSortMostSevereFirst() {
        val feed = feedWithPinnedCoolant()
        feed.insights.setOdometer(20_000.0, feed.now)
        feed.insights.markMaintenanceDone("oil", 14_000.0, feed.now)
        feed.insights.onDtcs(listOf("P0420"), milOn = false, feed.now)
        feed.drive(6, kmh = 0.0, rpm = 850.0, extra = mapOf(COOLANT to 112.0))
        assertEquals(listOf("COOLANT_CRITICAL", "CHECK_ENGINE", "MAINTENANCE_DUE:oil"), feed.alertKeys())
        assertEquals(listOf(AlertLevel.CRITICAL, AlertLevel.WARNING, AlertLevel.INFO), feed.alerts().map { it.level })
    }
}
