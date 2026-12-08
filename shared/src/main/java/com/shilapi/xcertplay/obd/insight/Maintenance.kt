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
    )

    const val SOON_KM = 500.0
    const val SOON_DAYS = 15
    private const val DAY_MILLIS = 86_400_000L
    private const val DAYS_PER_MONTH = 30.44

    fun status(item: MaintenanceItem, odometerKm: Double?, nowMillis: Long): MaintenanceStatus {
        val remainingKm = if (item.intervalKm != null && item.lastDoneKm != null && odometerKm != null) {
            item.lastDoneKm + item.intervalKm - odometerKm
        } else {
            null
        }
        val remainingDays = if (item.intervalMonths != null && item.lastDoneMillis != null) {
            val dueMillis = item.lastDoneMillis + (item.intervalMonths * DAYS_PER_MONTH * DAY_MILLIS).toLong()
            Math.floorDiv(dueMillis - nowMillis, DAY_MILLIS).toInt()
        } else {
            null
        }
        val due = (remainingKm != null && remainingKm <= 0) || (remainingDays != null && remainingDays <= 0)
        val soon = !due && ((remainingKm != null && remainingKm <= SOON_KM) || (remainingDays != null && remainingDays <= SOON_DAYS))
        return MaintenanceStatus(item, remainingKm, remainingDays, due, soon)
    }
}
