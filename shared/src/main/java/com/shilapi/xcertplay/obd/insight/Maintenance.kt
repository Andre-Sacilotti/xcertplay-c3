package com.shilapi.xcertplay.obd.insight

/** Maintenance by distance and time, with defaults for the C3 1.4 flex in Brazilian city traffic. */
internal object Maintenance {
    /**
     * Severe-use intervals (short trips, traffic, etanol), shorter than normal-use ones; the user
     * edits them per item. Ids are stable: saved state and alert keys refer to them.
     */
    val DEFAULTS = listOf(
        MaintenanceItem("oil", "Óleo e filtro de óleo", 5_000.0, 6, null, null),
        MaintenanceItem("air_filter", "Filtro de ar", 10_000.0, 12, null, null),
        MaintenanceItem("fuel_filter", "Filtro de combustível", 10_000.0, 12, null, null),
        MaintenanceItem("spark_plugs", "Velas", 20_000.0, null, null, null),
        MaintenanceItem("timing_belt", "Correia dentada", 50_000.0, 48, null, null),
        MaintenanceItem("brake_fluid", "Fluido de freio", null, 24, null, null),
        MaintenanceItem("coolant", "Aditivo do radiador", 40_000.0, 24, null, null),
        MaintenanceItem("tire_pressure", "Calibragem dos pneus", null, null, null, null, intervalDays = 30),
        // The flex C3 starts on etanol in the cold from a small gasolina reservoir under the bonnet;
        // gasolina goes stale in it, so it is checked or topped up monthly.
        MaintenanceItem("cold_start_tank", "Tanquinho de partida a frio", null, null, null, null, intervalDays = 30),
    )

    const val SOON_KM = 500.0
    const val SOON_DAYS = 15
    private const val DAY_MILLIS = 86_400_000L
    private const val DAYS_PER_MONTH = 30.44

    /** Due by distance or by time, whichever comes first; months and days both count when both are set. */
    fun status(item: MaintenanceItem, odometerKm: Double?, nowMillis: Long): MaintenanceStatus {
        val remainingKm = if (item.intervalKm != null && item.lastDoneKm != null && odometerKm != null) {
            item.lastDoneKm + item.intervalKm - odometerKm
        } else {
            null
        }
        val lastDone = item.lastDoneMillis
        val byMonths = if (item.intervalMonths != null && lastDone != null) {
            daysUntil(lastDone + (item.intervalMonths * DAYS_PER_MONTH * DAY_MILLIS).toLong(), nowMillis)
        } else {
            null
        }
        val byDays = if (item.intervalDays != null && lastDone != null) daysUntil(lastDone + item.intervalDays * DAY_MILLIS, nowMillis) else null
        val remainingDays = listOfNotNull(byMonths, byDays).minOrNull()
        // A 30-day check is not "soon" for half its interval: a quarter of it instead.
        val soonDays = item.intervalDays?.let { minOf(SOON_DAYS, maxOf(1, it / 4)) } ?: SOON_DAYS
        val due = (remainingKm != null && remainingKm <= 0) || (remainingDays != null && remainingDays <= 0)
        val soon = !due && ((remainingKm != null && remainingKm <= SOON_KM) || (remainingDays != null && remainingDays <= soonDays))
        val since = lastDone?.let { Math.floorDiv(nowMillis - it, DAY_MILLIS).toInt() }
        return MaintenanceStatus(item, remainingKm, remainingDays, due, soon, since)
    }

    private fun daysUntil(dueMillis: Long, nowMillis: Long): Int = Math.floorDiv(dueMillis - nowMillis, DAY_MILLIS).toInt()
}
