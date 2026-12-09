package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.insight.Feed.Companion.COOLANT
import com.shilapi.xcertplay.obd.insight.Feed.Companion.DAY
import com.shilapi.xcertplay.obd.insight.Feed.Companion.HOUR
import com.shilapi.xcertplay.obd.insight.Feed.Companion.MINUTE
import com.shilapi.xcertplay.obd.insight.Feed.Companion.RPM
import org.junit.Assert.*
import org.junit.Test

/** The driving-break reminder, the critical charging level, engine hours, the learned coolant range and day intervals. */
class BreakAndBatteryTest {
    private val battery = -1

    @Test fun breakReminderIsOffByDefault() {
        val feed = Feed()
        feed.drive(3 * 3_600, kmh = 60.0, stepMillis = 10_000)
        assertTrue(feed.alerts().none { it.kind == AlertKind.DRIVING_BREAK })
    }

    @Test fun breakReminderAfterTwoHoursWithoutALongStop() {
        val feed = Feed(CarInsights(InsightSettings(breakReminder = true)))
        val start = feed.now
        feed.drive(3_600, kmh = 60.0, stepMillis = 10_000)
        // Ten minutes parked with the engine off end the trip, but are no real pause: the
        // stretch, short stops included, reaches two hours at 7 200 s.
        feed.park(600)
        feed.drive(2_990, kmh = 60.0, stepMillis = 10_000)
        assertFalse("DRIVING_BREAK" in feed.alertKeys())
        assertEquals(start, feed.snapshot().drivingSinceMillis)
        feed.drive(60, kmh = 60.0, stepMillis = 10_000)
        val alert = feed.alerts().single { it.kind == AlertKind.DRIVING_BREAK }
        assertEquals(AlertLevel.INFO, alert.level)
        assertEquals("Pausa", alert.title)
        assertEquals("Duas horas dirigindo. Que tal uma pausa?", alert.message)
        assertEquals(1, feed.raised().count { it.kind == AlertKind.DRIVING_BREAK })
        // Driving on keeps it, without raising it again.
        feed.drive(600, kmh = 60.0, stepMillis = 10_000)
        assertEquals(1, feed.raised().count { it.kind == AlertKind.DRIVING_BREAK })
        // A 15-minute stop is a pause: the reminder goes and the count starts over.
        feed.park(61)
        feed.advance(15 * MINUTE)
        feed.insights.onTick(feed.now)
        assertFalse("DRIVING_BREAK" in feed.alertKeys())
        assertNull(feed.snapshot().drivingSinceMillis)
        val again = feed.now
        feed.drive(60, kmh = 60.0, stepMillis = 10_000)
        assertEquals(again, feed.snapshot().drivingSinceMillis)
        assertFalse("DRIVING_BREAK" in feed.alertKeys())
    }

    @Test fun aLongStopWithTheEngineRunningAlsoCounts() {
        val feed = Feed()
        feed.drive(7_000, kmh = 60.0, stepMillis = 10_000)
        feed.drive(16 * 60, kmh = 0.0, rpm = 850.0, stepMillis = 10_000)
        feed.drive(600, kmh = 60.0, stepMillis = 10_000)
        assertFalse("DRIVING_BREAK" in feed.alertKeys())
    }

    @Test fun breakReminderCanBeTurnedOff() {
        val feed = Feed(CarInsights(InsightSettings(breakReminder = false)))
        feed.drive(7_300, kmh = 60.0, stepMillis = 10_000)
        assertFalse("DRIVING_BREAK" in feed.alertKeys())
        feed.insights.updateSettings(feed.insights.settings.copy(breakReminder = true))
        feed.drive(10, kmh = 60.0, stepMillis = 10_000)
        assertTrue("DRIVING_BREAK" in feed.alertKeys())
        feed.insights.updateSettings(feed.insights.settings.copy(breakReminder = false))
        assertFalse("DRIVING_BREAK" in feed.alertKeys())
    }

    @Test fun chargingBecomesCriticalWellAboveIdle() {
        val feed = Feed()
        // Settled for a minute, then 12.5 V: the existing warning after 30 s.
        feed.drive(60, kmh = 40.0, extra = mapOf(battery to 13.9))
        feed.drive(31, kmh = 40.0, extra = mapOf(battery to 12.5))
        val warning = feed.alerts().single()
        assertEquals(AlertKind.CHARGING_LOW, warning.kind)
        assertEquals(AlertLevel.WARNING, warning.level)
        feed.insights.dismiss(warning.key, feed.now)
        assertEquals(emptyList<String>(), feed.alertKeys())
        // Under 12.3 V at 2000 rpm for 10 s: critical, raised again although it was dismissed.
        feed.drive(9, kmh = 40.0, extra = mapOf(battery to 12.1))
        assertEquals(emptyList<String>(), feed.alertKeys())
        feed.drive(2, kmh = 40.0, extra = mapOf(battery to 12.1))
        val critical = feed.alerts().single()
        assertEquals(AlertLevel.CRITICAL, critical.level)
        assertEquals(warning.sinceMillis, critical.sinceMillis)
        assertTrue(critical.message, critical.message.startsWith("Bateria em 12,1 V com o motor acelerado"))
        assertEquals(listOf(AlertLevel.WARNING, AlertLevel.CRITICAL), feed.raised().map { it.level })
        // At idle the same voltage keeps it critical until it recovers past 12.6 V.
        feed.drive(5, kmh = 0.0, rpm = 850.0, extra = mapOf(battery to 12.4))
        assertEquals(AlertLevel.CRITICAL, feed.alerts().single().level)
        feed.drive(2, kmh = 0.0, rpm = 850.0, extra = mapOf(battery to 12.7))
        assertEquals(AlertLevel.WARNING, feed.alerts().single().level)
        feed.volts(13.2)
        assertEquals(emptyList<String>(), feed.alertKeys())
        assertEquals(2, feed.raised().size)
    }

    @Test fun lowVoltageAtIdleIsOnlyAWarning() {
        val feed = Feed()
        feed.drive(60, kmh = 0.0, rpm = 850.0, extra = mapOf(battery to 13.6))
        feed.drive(40, kmh = 0.0, rpm = 850.0, extra = mapOf(battery to 12.0))
        assertEquals(AlertLevel.WARNING, feed.alerts().single().level)
    }

    @Test fun criticalComesStraightAfterTenSecondsWhenTheVoltageCollapses() {
        val feed = Feed()
        feed.drive(60, kmh = 40.0, extra = mapOf(battery to 13.9))
        feed.drive(11, kmh = 40.0, extra = mapOf(battery to 11.9))
        assertEquals(listOf(AlertLevel.CRITICAL), feed.raised().map { it.level })
        // The 30 s warning that follows changes nothing.
        feed.drive(30, kmh = 40.0, extra = mapOf(battery to 11.9))
        assertEquals(1, feed.raised().size)
        assertEquals(AlertLevel.CRITICAL, feed.alerts().single().level)
    }

    @Test fun engineHoursAndTheLearnedCoolantRange() {
        val feed = Feed()
        // Cold minutes are not part of the warm range.
        feed.drive(600, kmh = 30.0, stepMillis = 5_000, extra = mapOf(COOLANT to 60.0))
        assertNull(feed.snapshot().coolantLearned)
        // 110 minutes warm, evenly from 86 to 96 °C: not 2 hours yet.
        repeat(110) { minute -> feed.drive(60, kmh = 50.0, stepMillis = 5_000, extra = mapOf(COOLANT to 86.0 + minute % 11)) }
        assertNull(feed.snapshot().coolantLearned)
        repeat(20) { minute -> feed.drive(60, kmh = 50.0, stepMillis = 5_000, extra = mapOf(COOLANT to 86.0 + minute % 11)) }
        val learned = feed.snapshot().coolantLearned!!
        assertEquals(130 / 60.0, learned.hours, 0.01)
        assertEquals(86.0, learned.lowC, 0.0)
        assertEquals(96.0, learned.highC, 0.0)
        assertEquals(140 / 60.0, feed.snapshot().engineHours, 0.01)
        // Engine off and parked: no hours.
        feed.park(600)
        assertEquals(140 / 60.0, feed.snapshot().engineHours, 0.01)
        // A hot spell moves the top of the range only when it is more than a few percent of the time.
        feed.drive(60, kmh = 0.0, rpm = 850.0, stepMillis = 5_000, extra = mapOf(COOLANT to 108.0))
        assertEquals(96.0, feed.snapshot().coolantLearned!!.highC, 0.0)
        // Both survive a restart.
        val copy = CarInsights().apply { restore(feed.insights.save(), feed.now) }
        assertEquals(feed.snapshot().coolantLearned, copy.snapshot(feed.now).coolantLearned)
        assertEquals(feed.snapshot().engineHours, copy.snapshot(feed.now).engineHours, 0.0)
    }

    @Test fun engineHoursIgnoreGapsInTheLink() {
        val feed = Feed()
        feed.read(RPM, 900.0)
        feed.advance(1_000)
        feed.read(RPM, 900.0)
        // An hour without readings counts 5 s at most.
        feed.advance(HOUR)
        feed.read(RPM, 900.0)
        assertEquals(6_000 / 3_600_000.0, feed.snapshot().engineHours, 1e-9)
        feed.insights.onLinkDown(feed.now)
        feed.advance(2_000)
        feed.read(RPM, 900.0)
        assertEquals(6_000 / 3_600_000.0, feed.snapshot().engineHours, 1e-9)
    }

    @Test fun dayIntervalsAndDaysSinceDone() {
        val feed = Feed()
        feed.insights.markMaintenanceDone("tire_pressure", null, feed.now - 20 * DAY)
        var tires = feed.snapshot().maintenance.single { it.item.id == "tire_pressure" }
        assertEquals(10, tires.remainingDays)
        assertEquals(20, tires.daysSinceDone)
        assertFalse(tires.soon)
        feed.advance(4 * DAY)
        tires = feed.snapshot().maintenance.single { it.item.id == "tire_pressure" }
        // A quarter of 30 days: soon from 7 days left.
        assertEquals(6, tires.remainingDays)
        assertTrue(tires.soon)
        feed.advance(7 * DAY)
        feed.insights.onTick(feed.now)
        assertEquals("Calibragem dos pneus: o prazo venceu há 1 dia; agende o serviço.", feed.alerts().single().message)
        // Months and days together: the sooner wins.
        val both = MaintenanceItem("x", "X", null, 6, null, feed.now, intervalDays = 10)
        assertEquals(10, Maintenance.status(both, null, feed.now).remainingDays)
        assertNull(Maintenance.status(both.copy(lastDoneMillis = null), null, feed.now).daysSinceDone)
    }
}
