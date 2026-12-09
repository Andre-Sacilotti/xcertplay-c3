package com.shilapi.xcertplay.obd.insight

/**
 * [InsightEngine] as text: a header line, then one record per line, `type<TAB>key=value<TAB>…`.
 * Tabs, newlines and backslashes inside values are backslash-escaped; null values are left out.
 * Readers skip unknown types, unknown keys and lines that do not parse, and take defaults for
 * missing keys, so any later version can still read what an earlier one wrote and vice versa.
 */
internal object InsightStore {
    const val HEADER = "CarInsights"
    const val VERSION = 1

    fun save(engine: InsightEngine): String {
        val lines = ArrayList<String>()
        lines.add("$HEADER\t$VERSION")
        val s = engine.settings
        val t = s.thresholds
        lines += Line("settings")
            .put("displacement", s.spec.displacementLiters).put("tank", s.spec.tankLiters)
            .put("ve", s.spec.volumetricEfficiency).put("gasEthanol", s.spec.gasolineEthanolFraction)
            .put("coolantWarn", t.coolantWarnC).put("coolantCritical", t.coolantCriticalC).put("fanSuspect", t.fanSuspectC)
            .put("chargingLow", t.chargingLowVolts).put("chargingHigh", t.chargingHighVolts)
            .put("restingLow", t.restingLowVolts).put("crankLow", t.crankLowVolts).put("lowFuel", t.lowFuelLiters)
            .put("speedCorrection", s.speedCorrection).put("fuelCalibration", s.fuelCalibration)
            .text()
        lines += Line("meter")
            .put("km", engine.integratedKm).put("raw", engine.rawLiters)
            .put("anchor", engine.anchorKm).put("anchorKm", engine.anchorIntegratedKm)
            .put("calibrated", engine.calibratedFromRefuels).put("seen", engine.lastSeenMillis)
            .text()
        for (trip in engine.trips) {
            lines += Line("trip")
                .put("start", trip.startMillis).put("end", trip.endMillis).put("km", trip.distanceKm)
                .put("moving", trip.movingMillis).put("idle", trip.idleMillis).put("maxSpeed", trip.maxSpeedKmh)
                .put("fuelL", trip.fuelLiters).put("maxCoolant", trip.maxCoolantC)
                .put("minV", trip.minVolts).put("maxV", trip.maxVolts).put("fuel", trip.fuel).put("cost", trip.costReais)
                .text()
        }
        engine.trip?.let { trip ->
            lines += Line("current")
                .put("start", trip.startMillis).put("last", trip.lastReadingMillis).put("km", trip.distanceKm)
                .put("moving", trip.movingMillis).put("idle", trip.idleMillis).put("maxSpeed", trip.maxSpeedKmh)
                .put("raw", trip.rawFuelLiters).put("fuelSeen", trip.fuelSeen).put("maxCoolant", trip.maxCoolantC)
                .put("minV", trip.minVolts).put("maxV", trip.maxVolts).put("rpmZero", trip.rpmZeroSinceMillis)
                .put("level", trip.lastFuelLevel).put("speedAt", trip.speedAtMillis).put("speed", trip.speedKmh)
                .put("fuelAt", trip.fuelAtMillis).put("lph", trip.fuelLitersPerHour)
                .text()
        }
        for (point in engine.ledger) {
            lines += Line("ledger").put("at", point.atMillis).put("raw", point.rawLiters).put("km", point.km).text()
        }
        for (record in engine.refuels) {
            val r = record.refuel
            lines += Line("refuel")
                .put("at", r.atMillis).put("odo", r.odometerKm).put("liters", r.liters).put("total", r.totalReais)
                .put("fuel", r.fuel).put("full", r.fullTank).put("other", r.otherFuelPricePerLiter)
                .put("raw", record.rawLitersAt).put("km", record.kmAt)
                .text()
        }
        for (item in engine.maintenance.values) {
            lines += Line("maint")
                .put("id", item.id).put("name", item.name).put("km", item.intervalKm).put("months", item.intervalMonths)
                .put("lastKm", item.lastDoneKm).put("lastAt", item.lastDoneMillis)
                .text()
        }
        engine.battery.lastCrank?.let {
            lines += Line("crank").put("at", it.atMillis).put("resting", it.restingVolts).put("min", it.minVolts).text()
        }
        engine.battery.restingVolts?.let { lines += Line("battery").put("resting", it).text() }
        lines += Line("dtc")
            .put("seen", engine.seenDtcs.joinToString(",")).put("current", engine.currentDtcs.joinToString(","))
            .put("mil", engine.milOn).put("count", engine.dtcCount)
            .text()
        lines += Line("fuellevel")
            .put("latest", engine.fuelLevel).put("tripEnd", engine.levelAtTripEnd).put("awaiting", engine.awaitingLevel)
            .text()
        for (alert in engine.alerts.active.values) {
            lines += Line("alert")
                .put("key", alert.key).put("kind", alert.kind).put("level", alert.level)
                .put("title", alert.title).put("message", alert.message).put("since", alert.sinceMillis)
                .text()
        }
        for ((key, at) in engine.alerts.dismissedAt) lines += Line("dismiss").put("key", key).put("at", at).text()
        return lines.joinToString("\n", postfix = "\n")
    }

    /** A new engine from [text]; [base] supplies settings the text lacks. The caller runs [InsightEngine.afterRestore]. */
    fun restore(text: String, base: InsightSettings, onSkipped: (String) -> Unit = {}): InsightEngine {
        val engine = InsightEngine(base)
        for (line in text.split('\n')) {
            val trimmed = line.trimEnd('\r')
            if (trimmed.isBlank() || trimmed.startsWith(HEADER)) continue
            try {
                val (type, fields) = parse(trimmed) ?: continue
                apply(engine, type, fields)
            } catch (_: RuntimeException) {
                // A garbled line costs only itself; the caller keeps the file when any is skipped.
                onSkipped(trimmed)
            }
        }
        engine.trips.sortByDescending { it.startMillis }
        while (engine.trips.size > 200) engine.trips.removeAt(engine.trips.size - 1)
        engine.ledger.sortBy { it.atMillis }
        engine.refuels.sortBy { it.refuel.atMillis }
        return engine
    }

    private fun apply(engine: InsightEngine, type: String, f: Fields) {
        when (type) {
            "settings" -> {
                val s = engine.settings
                val t = s.thresholds
                engine.settings = InsightSettings(
                    spec = VehicleSpec(
                        displacementLiters = f.double("displacement", s.spec.displacementLiters),
                        tankLiters = f.double("tank", s.spec.tankLiters),
                        volumetricEfficiency = f.double("ve", s.spec.volumetricEfficiency),
                        gasolineEthanolFraction = f.double("gasEthanol", s.spec.gasolineEthanolFraction),
                    ),
                    thresholds = AlertThresholds(
                        coolantWarnC = f.double("coolantWarn", t.coolantWarnC),
                        coolantCriticalC = f.double("coolantCritical", t.coolantCriticalC),
                        fanSuspectC = f.double("fanSuspect", t.fanSuspectC),
                        chargingLowVolts = f.double("chargingLow", t.chargingLowVolts),
                        chargingHighVolts = f.double("chargingHigh", t.chargingHighVolts),
                        restingLowVolts = f.double("restingLow", t.restingLowVolts),
                        crankLowVolts = f.double("crankLow", t.crankLowVolts),
                        lowFuelLiters = f.double("lowFuel", t.lowFuelLiters),
                    ),
                    speedCorrection = f.double("speedCorrection", s.speedCorrection),
                    fuelCalibration = f.double("fuelCalibration", s.fuelCalibration),
                )
            }
            "meter" -> {
                engine.integratedKm = f.double("km", 0.0)
                engine.rawLiters = f.double("raw", 0.0)
                engine.anchorKm = f.doubleOrNull("anchor")
                engine.anchorIntegratedKm = f.double("anchorKm", 0.0)
                engine.calibratedFromRefuels = f.boolean("calibrated")
                engine.lastSeenMillis = f.long("seen", 0)
            }
            "trip" -> engine.trips.add(
                TripSummary(
                    startMillis = f.long("start"), endMillis = f.long("end"), distanceKm = f.double("km"),
                    movingMillis = f.long("moving", 0), idleMillis = f.long("idle", 0), maxSpeedKmh = f.double("maxSpeed", 0.0),
                    fuelLiters = f.doubleOrNull("fuelL"), maxCoolantC = f.doubleOrNull("maxCoolant"),
                    minVolts = f.doubleOrNull("minV"), maxVolts = f.doubleOrNull("maxV"),
                    fuel = f.stringOrNull("fuel")?.let { FuelType.valueOf(it) }, costReais = f.doubleOrNull("cost"),
                ),
            )
            "current" -> engine.trip = TripState(f.long("start")).apply {
                lastReadingMillis = f.long("last", startMillis)
                distanceKm = f.double("km", 0.0)
                movingMillis = f.long("moving", 0)
                idleMillis = f.long("idle", 0)
                maxSpeedKmh = f.double("maxSpeed", 0.0)
                rawFuelLiters = f.double("raw", 0.0)
                fuelSeen = f.boolean("fuelSeen")
                maxCoolantC = f.doubleOrNull("maxCoolant")
                minVolts = f.doubleOrNull("minV")
                maxVolts = f.doubleOrNull("maxV")
                rpmZeroSinceMillis = f.longOrNull("rpmZero")
                lastFuelLevel = f.doubleOrNull("level")
                speedAtMillis = f.longOrNull("speedAt")
                speedKmh = f.double("speed", 0.0)
                fuelAtMillis = f.longOrNull("fuelAt")
                fuelLitersPerHour = f.doubleOrNull("lph")
            }
            "ledger" -> engine.ledger.add(Checkpoint(f.long("at"), f.double("raw"), f.double("km")))
            "refuel" -> engine.refuels.add(
                RefuelRecord(
                    Refuel(
                        atMillis = f.long("at"), odometerKm = f.doubleOrNull("odo"), liters = f.double("liters"),
                        totalReais = f.double("total", 0.0), fuel = FuelType.valueOf(f.string("fuel")),
                        fullTank = f.boolean("full"), otherFuelPricePerLiter = f.doubleOrNull("other"),
                    ),
                    rawLitersAt = f.double("raw", 0.0),
                    kmAt = f.double("km", 0.0),
                ),
            )
            "maint" -> {
                val id = f.string("id")
                engine.maintenance[id] = MaintenanceItem(
                    id = id, name = f.stringOrNull("name") ?: engine.maintenance[id]?.name ?: id,
                    intervalKm = f.doubleOrNull("km"), intervalMonths = f.intOrNull("months"),
                    lastDoneKm = f.doubleOrNull("lastKm"), lastDoneMillis = f.longOrNull("lastAt"),
                )
            }
            "crank" -> engine.battery.lastCrank = CrankEvent(f.long("at"), f.doubleOrNull("resting"), f.double("min"))
            "battery" -> engine.battery.restingVolts = f.double("resting")
            "dtc" -> {
                engine.seenDtcs.addAll(codes(f.stringOrNull("seen")))
                engine.currentDtcs = codes(f.stringOrNull("current"))
                engine.milOn = f.boolean("mil")
                engine.dtcCount = f.intOrNull("count")
            }
            "fuellevel" -> {
                engine.fuelLevel = f.doubleOrNull("latest")
                engine.levelAtTripEnd = f.doubleOrNull("tripEnd")
                engine.awaitingLevel = f.boolean("awaiting")
            }
            "alert" -> {
                val kind = AlertKind.valueOf(f.string("kind"))
                val alert = CarAlert(
                    kind, AlertLevel.valueOf(f.string("level")), f.string("title"), f.string("message"),
                    f.long("since"), f.stringOrNull("key") ?: kind.name,
                )
                engine.alerts.active[alert.key] = alert
            }
            "dismiss" -> engine.alerts.dismissedAt[f.string("key")] = f.long("at")
        }
    }

    private fun codes(text: String?): List<String> = text.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private class Line(type: String) {
        private val text = StringBuilder(type)

        fun put(key: String, value: Any?): Line {
            if (value != null) text.append('\t').append(key).append('=').append(escape(value.toString()))
            return this
        }

        fun text(): String = text.toString()
    }

    private class Fields(private val values: Map<String, String>) {
        fun string(key: String): String = values[key] ?: throw IllegalArgumentException("missing $key")
        fun stringOrNull(key: String): String? = values[key]
        fun double(key: String): Double = finite(string(key).toDouble())
        fun double(key: String, default: Double): Double = values[key]?.let { finite(it.toDouble()) } ?: default
        fun doubleOrNull(key: String): Double? = values[key]?.let { finite(it.toDouble()) }
        fun long(key: String): Long = string(key).toLong()
        fun long(key: String, default: Long): Long = values[key]?.toLong() ?: default
        fun longOrNull(key: String): Long? = values[key]?.toLong()
        fun intOrNull(key: String): Int? = values[key]?.toInt()
        fun boolean(key: String): Boolean = values[key] == "true"

        private fun finite(value: Double): Double = if (value.isFinite()) value else throw IllegalArgumentException("not finite")
    }

    private fun parse(line: String): Pair<String, Fields>? {
        val parts = line.split('\t')
        val type = parts.first().takeIf { it.isNotEmpty() } ?: return null
        val values = HashMap<String, String>()
        for (part in parts.drop(1)) {
            val equals = part.indexOf('=')
            if (equals <= 0) continue
            values[part.substring(0, equals)] = unescape(part.substring(equals + 1))
        }
        return type to Fields(values)
    }

    private fun escape(value: String): String {
        if (value.none { it == '\\' || it == '\t' || it == '\n' || it == '\r' }) return value
        val out = StringBuilder(value.length + 8)
        for (c in value) {
            when (c) {
                '\\' -> out.append("\\\\")
                '\t' -> out.append("\\t")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    private fun unescape(value: String): String {
        if ('\\' !in value) return value
        val out = StringBuilder(value.length)
        var index = 0
        while (index < value.length) {
            val c = value[index]
            if (c == '\\' && index + 1 < value.length) {
                out.append(
                    when (val next = value[index + 1]) {
                        't' -> '\t'
                        'n' -> '\n'
                        'r' -> '\r'
                        else -> next
                    },
                )
                index += 2
            } else {
                out.append(c)
                index++
            }
        }
        return out.toString()
    }
}
