package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.insight.Feed.Companion.DAY
import com.shilapi.xcertplay.obd.insight.Feed.Companion.T0
import org.junit.Assert.*
import org.junit.Test

class MaintenanceTest {
    private val oil = MaintenanceItem("oil", "Óleo e filtro de óleo", 5_000.0, 6, 10_000.0, T0)

    @Test fun defaultsForTheC3() {
        val statuses = Feed().snapshot().maintenance
        assertEquals(
            listOf("oil", "air_filter", "fuel_filter", "spark_plugs", "timing_belt", "brake_fluid", "coolant", "tire_pressure", "cold_start_tank"),
            statuses.map { it.item.id },
        )
        assertEquals(listOf(5_000.0, 10_000.0, 10_000.0, 20_000.0, 50_000.0, null, 40_000.0, null, null), statuses.map { it.item.intervalKm })
        assertEquals(listOf(6, 12, 12, null, 48, 24, 24, null, null), statuses.map { it.item.intervalMonths })
        assertEquals(listOf(null, null, null, null, null, null, null, 30, 30), statuses.map { it.item.intervalDays })
        assertEquals("Calibragem dos pneus", statuses[7].item.name)
        assertEquals("Tanquinho de partida a frio", statuses[8].item.name)
        assertEquals("Correia dentada", statuses[4].item.name)
        // Never done: nothing to count from.
        assertTrue(statuses.all { it.remainingKm == null && it.remainingDays == null && !it.due && !it.soon })
    }

    @Test fun statusByDistance() {
        val far = Maintenance.status(oil, 14_400.0, T0 + 30 * DAY)
        assertEquals(600.0, far.remainingKm!!, 0.0)
        assertEquals(152, far.remainingDays) // 6 × 30.44 = 182.64 days after T0
        assertFalse(far.due)
        assertFalse(far.soon)
        assertTrue(Maintenance.status(oil, 14_600.0, T0).soon)
        val due = Maintenance.status(oil, 15_000.0, T0)
        assertEquals(0.0, due.remainingKm!!, 0.0)
        assertTrue(due.due)
        assertFalse(due.soon)
        assertEquals(-250.0, Maintenance.status(oil, 15_250.0, T0).remainingKm!!, 0.0)
        assertNull(Maintenance.status(oil, null, T0).remainingKm)
    }

    @Test fun statusByTime() {
        val soon = Maintenance.status(oil, 10_000.0, T0 + 175 * DAY)
        assertEquals(7, soon.remainingDays)
        assertTrue(soon.soon)
        val due = Maintenance.status(oil, 10_000.0, T0 + 183 * DAY)
        assertEquals(-1, due.remainingDays)
        assertTrue(due.due)
        val brakeFluid = MaintenanceItem("brake_fluid", "Fluido de freio", null, 24, null, T0)
        val status = Maintenance.status(brakeFluid, 50_000.0, T0 + 700 * DAY)
        assertNull(status.remainingKm)
        assertEquals(30, status.remainingDays) // 24 × 30.44 = 730.56 days
        assertFalse(status.soon)
    }

    @Test fun markDoneUsesTheOdometerAndDueItemsRaiseAlerts() {
        val feed = Feed()
        feed.insights.markMaintenanceDone("spark_plugs", null, feed.now)
        assertEquals(MaintenanceItem("spark_plugs", "Velas", 20_000.0, null, null, feed.now), feed.snapshot().maintenance[3].item)
        feed.insights.setOdometer(30_000.0, feed.now)
        feed.insights.markMaintenanceDone("oil", null, feed.now)
        val oilStatus = feed.snapshot().maintenance.first()
        assertEquals(30_000.0, oilStatus.item.lastDoneKm!!, 0.0)
        assertEquals(5_000.0, oilStatus.remainingKm!!, 0.0)
        assertEquals(emptyList<InsightEvent>(), feed.events)

        // Typed in from the service booklet: 6 000 km ago, so 1 000 km overdue.
        feed.insights.updateMaintenanceItem(oilStatus.item.copy(lastDoneKm = 24_000.0))
        val alert = feed.raised().single()
        assertEquals(CarAlert(AlertKind.MAINTENANCE_DUE, AlertLevel.INFO, "Manutenção vencida",
            "Óleo e filtro de óleo: passou 1 000 km do prazo; agende o serviço.", feed.now, "MAINTENANCE_DUE:oil"), alert)
        feed.insights.markMaintenanceDone("oil", 30_000.0, feed.now)
        assertEquals(emptyList<String>(), feed.alertKeys())

        // Due by time, found by the periodic tick.
        feed.insights.markMaintenanceDone("brake_fluid", null, feed.now - 700 * DAY)
        assertEquals(emptyList<String>(), feed.alertKeys())
        feed.advance(31 * DAY)
        feed.insights.onTick(feed.now)
        assertEquals("Fluido de freio: o prazo venceu há 1 dia; agende o serviço.", feed.alerts().single().message)

        // A new item goes at the end; an unknown id is ignored.
        feed.insights.updateMaintenanceItem(MaintenanceItem("tires", "Pneus", 40_000.0, null, 30_000.0, null))
        assertEquals("tires", feed.snapshot().maintenance.last().item.id)
        feed.insights.markMaintenanceDone("nope", 1.0, feed.now)
        assertEquals(10, feed.snapshot().maintenance.size)
    }
}
