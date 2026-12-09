package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.DtcReport
import com.shilapi.xcertplay.obd.ObdPids
import kotlin.math.max
import kotlin.math.min

/**
 * The state and rules behind [CarInsights]. Not thread-safe: the facade locks around it and hands
 * [events] to its listener outside the lock. Fields without `private` are what [InsightStore]
 * saves; the rest is rebuilt from them or from new readings.
 */
internal class InsightEngine(var settings: InsightSettings) {
    val events = ArrayList<InsightEvent>()

    var trip: TripState? = null

    /** Newest first. */
    val trips = ArrayList<TripSummary>()

    /** Trip starts and ends, oldest first, to place refuels registered after the fact. */
    val ledger = ArrayList<Checkpoint>()
    var integratedKm = 0.0

    /** Lifetime fuel-model litres before calibration; refuels are measured against it. */
    var rawLiters = 0.0
    var anchorKm: Double? = null
    var anchorIntegratedKm = 0.0

    /** Oldest first. */
    val refuels = ArrayList<RefuelRecord>()

    /** [InsightSettings.fuelCalibration] came from refuels (and returns to 1.0 if they are deleted). */
    var calibratedFromRefuels = false
    val maintenance = LinkedHashMap<String, MaintenanceItem>()
    val battery = BatteryWatch()
    val alerts = AlertBook()
    val seenDtcs = LinkedHashSet<String>()
    var currentDtcs: List<String> = emptyList()
    var milOn = false
    var dtcCount: Int? = null
    var fuelLevel: Double? = null
    var levelAtTripEnd: Double? = null
    var awaitingLevel = false

    /** Latest time any call carried, for the calls that carry none. */
    var lastSeenMillis = 0L

    /** Total time with the engine running. */
    var engineRunMillis = 0L
    val coolantHistogram = CoolantHistogram()

    /** The last full code read. */
    var diagnostics: DtcReport? = null

    /** Start of the current stretch of driving for [AlertKind.DRIVING_BREAK]; null after a 15-minute stop. */
    var drivingSinceMillis: Long? = null

    /** The car has stood still (or the trip ended) since then; null while moving. */
    var stoppedSinceMillis: Long? = null

    private var analysis = RefuelAnalysis(emptyList(), emptyMap())
    private var efficiency = FuelEfficiency()
    private var lastRpmMillis: Long? = null
    private var lastRpmRunning = false
    private var lastCoolantMillis: Long? = null
    private var chargingIsCritical = false
    private var tankFill: TankFill? = null
    private var recentKmPerLiter: Double? = null
    private val readings = LatestReadings()
    private var runningSince: Long? = null
    private var linkDownAt: Long? = null
    private val coolantHigh = Debounce(10_000)
    private val coolantCritical = Debounce(5_000)
    private val fanSuspect = Debounce(60_000)
    private val chargingLow = Debounce(30_000)
    private val chargingHigh = Debounce(10_000)
    private val chargingCritical = Debounce(10_000)
    private val liveDebounces = listOf(coolantHigh, coolantCritical, fanSuspect, chargingLow, chargingHigh, chargingCritical)

    init {
        Maintenance.DEFAULTS.forEach { maintenance[it.id] = it }
    }

    // ---- Readings ----

    /** [milOn] is PID 01's lamp bit when the caller has the raw bytes. */
    fun onReading(pid: Int, value: Double, atMillis: Long, milOn: Boolean? = null) {
        if (!value.isFinite()) return
        seen(atMillis)
        endTripIfDue(atMillis)
        readings.put(pid, value, atMillis)
        val fromEcu = pid != ObdPids.BATTERY_VOLTAGE
        if (fromEcu) linkDownAt = null
        if (pid == RPM) onRpm(value, atMillis)
        val current = trip
        var litersPerHour: Double? = null
        if (current != null && fromEcu) {
            current.lastReadingMillis = max(current.lastReadingMillis, atMillis)
            litersPerHour = FuelModel.litersPerHour(FuelModel.inputs(readings, atMillis), settings.spec, tankEthanolFraction(), 1.0)
            rawLiters += current.addFuel(litersPerHour, atMillis)
        }
        when (pid) {
            RPM -> {
                trackEngineStop(value, atMillis)
                current?.addRpm(value)
            }
            SPEED -> onSpeed(value, atMillis, litersPerHour)
            COOLANT -> onCoolant(value, atMillis)
            ObdPids.BATTERY_VOLTAGE -> onVoltage(value, atMillis)
            FUEL_LEVEL -> onFuelLevel(value, atMillis)
            MONITOR_STATUS -> onMonitorStatus(value.toInt(), milOn, atMillis)
        }
        if (current != null && (pid == RPM || pid == LOAD)) {
            current.checkColdRev(readings.fresh(RPM, atMillis), readings.fresh(LOAD, atMillis), readings.recent(COOLANT, atMillis, COOLANT_MAX_AGE_MILLIS), atMillis)
        }
        if (current != null && fromEcu) checkLowFuel(atMillis)
    }

    fun onLinkDown(atMillis: Long) {
        seen(atMillis)
        linkDownAt = atMillis
        // Whatever was building up before the gap says nothing about after it.
        liveDebounces.forEach { it.reset() }
        chargingIsCritical = false
        lastRpmMillis = null
        lastCoolantMillis = null
    }

    fun onTick(atMillis: Long) {
        seen(atMillis)
        endTripIfDue(atMillis)
        expireCrank(atMillis)
        expireDrivingStretch(atMillis)
        refreshMaintenance(atMillis)
    }

    private fun onRpm(rpm: Double, atMillis: Long) {
        val running = rpm > RUNNING_RPM
        val last = lastRpmMillis
        if (last != null && lastRpmRunning && running && atMillis > last) engineRunMillis += min(atMillis - last, Integrator.MAX_GAP_MILLIS)
        if (last == null || atMillis >= last) {
            lastRpmMillis = atMillis
            lastRpmRunning = running
        }
        runningSince = if (rpm > RUNNING_RPM) runningSince ?: atMillis else null
        battery.onRpm(rpm, atMillis)?.let { onCrank(it, atMillis) }
        if (rpm > RUNNING_RPM && trip == null) startTrip(atMillis)
    }

    private fun trackEngineStop(rpm: Double, atMillis: Long) {
        val current = trip ?: return
        if (rpm > 0) {
            current.rpmZeroSinceMillis = null
            return
        }
        val since = current.rpmZeroSinceMillis ?: atMillis.also { current.rpmZeroSinceMillis = it }
        if (atMillis - since >= ENGINE_OFF_END_MILLIS) endTrip(since)
    }

    /** [litersPerHour]: the fuel model right now; about zero with the engine running is the deceleration fuel cut. */
    private fun onSpeed(kmh: Double, atMillis: Long, litersPerHour: Double?) {
        val current = trip
        if (current != null) {
            val running = isRunning(atMillis)
            val cut = running && litersPerHour != null && litersPerHour < FUEL_CUT_LITERS_PER_HOUR
            integratedKm += current.addSpeed(kmh * settings.speedCorrection, atMillis, running, cut)
            trackDrivingStretch(kmh, atMillis)
        }
        checkFan(atMillis)
    }

    // ---- Driving break ----

    /** A stretch of driving goes on through stops shorter than [BREAK_STOP_MILLIS]. */
    private fun trackDrivingStretch(kmh: Double, atMillis: Long) {
        if (kmh <= 0) {
            if (stoppedSinceMillis == null) stoppedSinceMillis = atMillis
            return
        }
        val stopped = stoppedSinceMillis
        if (stopped != null && atMillis - stopped >= BREAK_STOP_MILLIS) drivingSinceMillis = null
        stoppedSinceMillis = null
        val since = drivingSinceMillis ?: atMillis.also { drivingSinceMillis = it }
        if (settings.breakReminder && atMillis - since >= BREAK_AFTER_MILLIS) raise(AlertTexts.drivingBreak(atMillis))
    }

    private fun expireDrivingStretch(nowMillis: Long) {
        val stopped = stoppedSinceMillis ?: return
        if (nowMillis - stopped < BREAK_STOP_MILLIS) return
        drivingSinceMillis = null
        alerts.clear(AlertKind.DRIVING_BREAK.name)
    }

    private fun onCoolant(celsius: Double, atMillis: Long) {
        trip?.addCoolant(celsius)
        val lastCoolant = lastCoolantMillis
        if (lastCoolant != null && atMillis > lastCoolant && isRunning(atMillis)) {
            coolantHistogram.add(celsius, min(atMillis - lastCoolant, CoolantHistogram.MAX_STEP_MILLIS))
        }
        if (lastCoolant == null || atMillis >= lastCoolant) lastCoolantMillis = atMillis
        val t = settings.thresholds
        hysteresis(AlertKind.COOLANT_CRITICAL, coolantCritical, celsius >= t.coolantCriticalC, celsius < t.coolantCriticalC - COOLANT_HYSTERESIS, atMillis) {
            AlertTexts.coolantCritical(celsius, atMillis)
        }
        hysteresis(AlertKind.COOLANT_HIGH, coolantHigh, celsius >= t.coolantWarnC, celsius < t.coolantWarnC - COOLANT_HYSTERESIS, atMillis) {
            AlertTexts.coolantHigh(celsius, t, atMillis)
        }
        checkFan(atMillis)
    }

    /** Hot while stopped with the engine running: in traffic only the fan cools the radiator. */
    private fun checkFan(atMillis: Long) {
        val coolant = readings.recent(COOLANT, atMillis, COOLANT_MAX_AGE_MILLIS) ?: return
        val speed = readings.fresh(SPEED, atMillis)
        val threshold = settings.thresholds.fanSuspectC
        val stoppedHot = isRunning(atMillis) && speed != null && speed < FAN_MAX_SPEED_KMH && coolant >= threshold
        hysteresis(AlertKind.FAN_SUSPECT, fanSuspect, stoppedHot, coolant < threshold - FAN_HYSTERESIS, atMillis) {
            AlertTexts.fanSuspect(coolant, atMillis)
        }
    }

    private fun onVoltage(volts: Double, atMillis: Long) {
        val running = isRunning(atMillis)
        val resting = battery.restingVolts
        battery.onVoltage(volts, atMillis, running)?.let { onCrank(it, atMillis) }
        if (battery.restingVolts != resting) checkResting(atMillis)
        if (running) trip?.addVolts(volts)
        val t = settings.thresholds
        // Right after a start the alternator ramps up and the battery recovers the start charge.
        val settled = running && runningSince?.let { atMillis - it >= CHARGING_SETTLE_MILLIS } == true
        // Critical: well below the warning with the engine well above idle, where the alternator
        // should charge best; it stays critical until the voltage recovers past the hysteresis.
        val rpm = readings.fresh(RPM, atMillis)
        val criticalNow = settled && volts < t.chargingCriticalVolts && rpm != null && rpm > CHARGING_CRITICAL_RPM
        if (chargingCritical.held(criticalNow, atMillis)) {
            chargingIsCritical = true
        } else if (!running || volts >= t.chargingCriticalVolts + VOLTS_HYSTERESIS) {
            chargingIsCritical = false
        }
        val key = AlertKind.CHARGING_LOW.name
        val levelBefore = alerts.active[key]?.level
        if (chargingIsCritical && levelBefore == null) raise(AlertTexts.chargingLow(volts, atMillis, critical = true))
        hysteresis(AlertKind.CHARGING_LOW, chargingLow, settled && volts < t.chargingLowVolts, running && volts >= t.chargingLowVolts + VOLTS_HYSTERESIS, atMillis) {
            AlertTexts.chargingLow(volts, atMillis, chargingIsCritical)
        }
        // A warning turning critical is news: raised again, for the sound, even if it was dismissed.
        val after = alerts.active[key]
        if (levelBefore == AlertLevel.WARNING && after?.level == AlertLevel.CRITICAL) raise(after, renew = true)
        hysteresis(AlertKind.CHARGING_HIGH, chargingHigh, running && volts > t.chargingHighVolts, volts <= t.chargingHighVolts - VOLTS_HYSTERESIS, atMillis) {
            AlertTexts.chargingHigh(volts, atMillis)
        }
    }

    private fun onCrank(crank: CrankEvent, atMillis: Long) {
        if (crank.minVolts < settings.thresholds.crankLowVolts) {
            raise(AlertTexts.crankWeak(crank.minVolts, crank.atMillis), renew = true)
        } else {
            alerts.clear(AlertKind.CRANK_WEAK.name)
        }
        checkResting(atMillis)
    }

    private fun checkResting(atMillis: Long) {
        val volts = battery.restingVolts ?: return
        val low = settings.thresholds.restingLowVolts
        when {
            volts < low -> raise(AlertTexts.batteryWeak(volts, atMillis))
            volts >= low + RESTING_HYSTERESIS -> alerts.clear(AlertKind.BATTERY_WEAK.name)
            else -> alerts.refresh(AlertTexts.batteryWeak(volts, atMillis))
        }
    }

    private fun expireCrank(nowMillis: Long) {
        val alert = alerts.active[AlertKind.CRANK_WEAK.name] ?: return
        if (nowMillis - alert.sinceMillis >= CRANK_ALERT_MILLIS) alerts.clear(alert.key)
    }

    private fun onFuelLevel(percent: Double, atMillis: Long) {
        fuelLevel = percent
        val current = trip ?: return
        current.lastFuelLevel = percent
        if (!awaitingLevel) return
        awaitingLevel = false
        val before = levelAtTripEnd ?: return
        if (percent - before >= REFUEL_RISE_PERCENT) events.add(InsightEvent.RefuelSuspected(atMillis, before, percent))
    }

    // ---- Check engine ----

    fun onDtcs(codes: List<String>, lamp: Boolean, atMillis: Long) {
        seen(atMillis)
        val clean = codes.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        val fresh = clean.any { it !in seenDtcs }
        seenDtcs.addAll(clean)
        while (seenDtcs.size > MAX_SEEN_DTCS) seenDtcs.remove(seenDtcs.first())
        currentDtcs = clean
        dtcCount = clean.size
        val turnedOn = lamp && !milOn
        milOn = lamp
        when {
            clean.isEmpty() && !lamp -> alerts.clear(AlertKind.CHECK_ENGINE.name)
            fresh || turnedOn -> raise(checkEngineAlert(atMillis), renew = true)
            lamp -> raise(checkEngineAlert(atMillis))
            else -> alerts.refresh(checkEngineAlert(atMillis))
        }
    }

    /** PID 01: [count] stored codes and, when known, the lamp bit. */
    private fun onMonitorStatus(count: Int, lamp: Boolean?, atMillis: Long) {
        val known = dtcCount ?: currentDtcs.size
        dtcCount = count
        if (count == 0) currentDtcs = emptyList()
        val turnedOn = lamp == true && !milOn
        if (lamp != null) milOn = lamp
        when {
            count > known || turnedOn -> raise(checkEngineAlert(atMillis), renew = true)
            count == 0 && !milOn -> alerts.clear(AlertKind.CHECK_ENGINE.name)
            else -> alerts.refresh(checkEngineAlert(atMillis))
        }
    }

    /** A full read: kept as is, and its confirmed codes and lamp go through [onDtcs]. */
    fun onDiagnostics(report: DtcReport) {
        diagnostics = report
        onDtcs(report.confirmedCodes, report.milOn, report.readAtMillis)
    }

    private fun checkEngineAlert(atMillis: Long) =
        AlertTexts.checkEngine(milOn, currentDtcs, max(dtcCount ?: 0, currentDtcs.size), atMillis)

    // ---- Trips ----

    private fun startTrip(atMillis: Long) {
        trip = TripState(atMillis)
        addCheckpoint(atMillis)
    }

    private fun endTripIfDue(nowMillis: Long) {
        val current = trip ?: return
        val linkDown = linkDownAt
        val engineOffSince = current.rpmZeroSinceMillis
        when {
            nowMillis - current.lastReadingMillis >= SILENT_END_MILLIS -> endTrip(current.lastReadingMillis)
            linkDown != null && nowMillis - linkDown >= SILENT_END_MILLIS -> endTrip(current.lastReadingMillis)
            engineOffSince != null && nowMillis - engineOffSince >= ENGINE_OFF_END_MILLIS -> endTrip(engineOffSince)
        }
    }

    private fun endTrip(endMillis: Long) {
        val ended = trip ?: return
        trip = null
        val end = max(endMillis, ended.startMillis)
        addCheckpoint(end)
        val fill = tankFill
        val summary = ended.summary(end, settings.fuelCalibration, fill?.fuel, fill?.pricePerLiter)
        if (summary.distanceKm >= MIN_TRIP_KM || summary.durationMillis >= MIN_TRIP_MILLIS) {
            trips.add(0, summary)
            while (trips.size > MAX_TRIPS) trips.removeAt(trips.size - 1)
            recentKmPerLiter = recentKmPerLiter()
            events.add(InsightEvent.TripEnded(summary))
        }
        ended.lastFuelLevel?.let {
            levelAtTripEnd = it
            awaitingLevel = true
        }
        runningSince = null
        chargingIsCritical = false
        if (stoppedSinceMillis == null) stoppedSinceMillis = end
        // Engine alerts describe the drive; the next one raises them again if still true.
        liveDebounces.forEach { it.reset() }
        LIVE_ALERTS.forEach { alerts.clear(it.name) }
        refreshMaintenance(end)
    }

    private fun addCheckpoint(atMillis: Long) {
        var index = ledger.size
        while (index > 0 && ledger[index - 1].atMillis > atMillis) index--
        ledger.add(index, Checkpoint(atMillis, rawLiters, integratedKm))
        while (ledger.size > MAX_CHECKPOINTS) ledger.removeAt(0)
    }

    /** Lifetime raw litres and integrated km at [atMillis], interpolated within a trip. */
    private fun meterAt(atMillis: Long): Pair<Double, Double> {
        val now = rawLiters to integratedKm
        val last = ledger.lastOrNull() ?: return now
        if (atMillis >= last.atMillis) {
            val current = trip ?: return now
            return interpolate(last, Checkpoint(current.lastReadingMillis, rawLiters, integratedKm), atMillis)
        }
        val index = ledger.indexOfLast { it.atMillis <= atMillis }
        if (index < 0) return ledger.first().let { it.rawLiters to it.km }
        return interpolate(ledger[index], ledger[index + 1], atMillis)
    }

    private fun interpolate(a: Checkpoint, b: Checkpoint, atMillis: Long): Pair<Double, Double> {
        if (atMillis >= b.atMillis) return b.rawLiters to b.km
        if (atMillis <= a.atMillis) return a.rawLiters to a.km
        val share = (atMillis - a.atMillis).toDouble() / (b.atMillis - a.atMillis)
        return (a.rawLiters + (b.rawLiters - a.rawLiters) * share) to (a.km + (b.km - a.km) * share)
    }

    /** Distance over fuel of the newest trips that had fuel data, once they cover 30 km. */
    private fun recentKmPerLiter(): Double? {
        var km = 0.0
        var liters = 0.0
        for (trip in trips) {
            val fuel = trip.fuelLiters?.takeIf { it > 0 } ?: continue
            km += trip.distanceKm
            liters += fuel
            if (km >= RANGE_MIN_KM) return km / liters
        }
        return null
    }

    // ---- Odometer, refuels, tank ----

    fun odometerKm(): Double? = anchorKm?.let { it + integratedKm - anchorIntegratedKm }

    /**
     * Anchors the odometer. After 50 km or more since the previous anchor the two distances are
     * compared: within 7 % the app saw the whole way and the difference is the OBD speed's error,
     * so the speed correction absorbs it; beyond that the car went somewhere without the app.
     */
    fun setOdometer(km: Double, atMillis: Long) {
        seen(atMillis)
        val anchor = anchorKm
        val driven = integratedKm - anchorIntegratedKm
        if (anchor != null && driven >= ODOMETER_MIN_KM) {
            val ratio = (km - anchor) / driven
            if (ratio in ODOMETER_RATIO) settings = settings.copy(speedCorrection = settings.speedCorrection * ratio)
        }
        anchorKm = km
        anchorIntegratedKm = integratedKm
        refreshMaintenance(atMillis)
    }

    fun addRefuel(refuel: Refuel) {
        seen(refuel.atMillis)
        val (raw, km) = meterAt(refuel.atMillis)
        val odometer = refuel.odometerKm ?: anchorKm?.let { it + km - anchorIntegratedKm }
        refuels.removeAll { it.refuel.atMillis == refuel.atMillis }
        refuels.add(RefuelRecord(refuel.copy(odometerKm = odometer), raw, km))
        refuelsChanged()
    }

    fun deleteRefuel(atMillis: Long) {
        if (refuels.removeAll { it.refuel.atMillis == atMillis }) refuelsChanged()
    }

    private fun refuelsChanged() {
        refuels.sortBy { it.refuel.atMillis }
        while (refuels.size > MAX_REFUELS) refuels.removeAt(0)
        val ratios = FuelBook.analyse(refuels).ratios
        if (ratios.isNotEmpty()) {
            settings = settings.copy(fuelCalibration = FuelBook.calibration(ratios))
            calibratedFromRefuels = true
        } else if (calibratedFromRefuels) {
            settings = settings.copy(fuelCalibration = 1.0)
            calibratedFromRefuels = false
        }
        recompute()
        checkLowFuel(lastSeenMillis)
    }

    /** Rebuilds what follows from the saved state; after a restore or a settings change. */
    fun recompute() {
        // The calibration the app had before refuels refined it, for the tanks' own estimates.
        analysis = FuelBook.analyse(refuels, if (calibratedFromRefuels) 1.0 else settings.fuelCalibration)
        efficiency = History.efficiency(
            analysis.tanks,
            FuelBook.newestPrice(refuels, FuelType.GASOLINA),
            FuelBook.newestPrice(refuels, FuelType.ETANOL),
        )
        tankFill = FuelBook.fill(refuels, settings.spec, settings.fuelCalibration)
        recentKmPerLiter = recentKmPerLiter()
    }

    fun updateSettings(newSettings: InsightSettings) {
        settings = newSettings
        if (!newSettings.breakReminder) alerts.clear(AlertKind.DRIVING_BREAK.name)
        recompute()
        checkLowFuel(lastSeenMillis)
        checkResting(lastSeenMillis)
    }

    private fun tankEthanolFraction(): Double = tankFill?.ethanolFraction ?: settings.spec.gasolineEthanolFraction

    /** Null before the first full tank; not [TankEstimate.known] once the estimate ran well below empty (a refuel went unregistered). */
    fun tank(): TankEstimate? {
        val fill = tankFill ?: return null
        val afterRefuel = fill.liters ?: return null
        val capacity = settings.spec.tankLiters
        val level = afterRefuel - (rawLiters - fill.rawLitersAt) * settings.fuelCalibration
        val liters = level.coerceIn(0.0, capacity)
        val known = level > -EMPTY_TOLERANCE_LITERS
        val kmPerLiter = recentKmPerLiter ?: analysis.kmPerLiter[fill.fuel]
            ?: if (fill.fuel == FuelType.ETANOL) FuelBook.DEFAULT_ETANOL_KM_PER_LITER else FuelBook.DEFAULT_GASOLINA_KM_PER_LITER
        return TankEstimate(liters, if (capacity > 0) liters / capacity else 0.0, fill.ethanolFraction, if (known) liters * kmPerLiter else null, known)
    }

    private fun checkLowFuel(atMillis: Long) {
        val tank = tank()
        val low = settings.thresholds.lowFuelLiters
        when {
            tank != null && tank.known && tank.liters < low -> raise(AlertTexts.lowFuel(tank.liters, tank.rangeKm, atMillis))
            tank == null || !tank.known || tank.liters >= low + LOW_FUEL_HYSTERESIS -> alerts.clear(AlertKind.LOW_FUEL.name)
            else -> alerts.refresh(AlertTexts.lowFuel(tank.liters, tank.rangeKm, atMillis))
        }
    }

    // ---- Maintenance ----

    fun markMaintenanceDone(id: String, atKm: Double?, atMillis: Long) {
        seen(atMillis)
        val item = maintenance[id] ?: return
        maintenance[id] = item.copy(lastDoneKm = atKm ?: odometerKm(), lastDoneMillis = atMillis)
        refreshMaintenance(atMillis)
    }

    fun updateMaintenanceItem(item: MaintenanceItem) {
        maintenance[item.id] = item
        refreshMaintenance(lastSeenMillis)
    }

    fun refreshMaintenance(nowMillis: Long) {
        val odometer = odometerKm()
        val due = HashSet<String>()
        for (item in maintenance.values) {
            val status = Maintenance.status(item, odometer, nowMillis)
            if (!status.due) continue
            val alert = AlertTexts.maintenanceDue(status, nowMillis)
            due.add(alert.key)
            raise(alert)
        }
        alerts.active.keys.filter { it.startsWith(MAINTENANCE_PREFIX) && it !in due }.forEach { alerts.clear(it) }
    }

    // ---- Alerts ----

    fun dismiss(key: String, atMillis: Long) {
        seen(atMillis)
        // Codes the driver has seen with the lamp off are acknowledged, not snoozed: an old stored
        // code would otherwise come back every 30 minutes forever.
        if (key == AlertKind.CHECK_ENGINE.name && !milOn) alerts.clear(key) else alerts.dismiss(key, atMillis)
    }

    private fun raise(alert: CarAlert, renew: Boolean = false) {
        if (!alerts.raise(alert, renew)) return
        // Under an active critical alert the warning is hidden: the driver already has the worse news.
        if (alert.kind == AlertKind.COOLANT_HIGH && alerts.isActive(AlertKind.COOLANT_CRITICAL.name)) return
        events.add(InsightEvent.AlertRaised(alert))
    }

    /** Raises once [on] has held long enough, clears at [off], and in between keeps the text current. */
    private inline fun hysteresis(kind: AlertKind, debounce: Debounce, on: Boolean, off: Boolean, atMillis: Long, alert: () -> CarAlert) {
        when {
            debounce.held(on, atMillis) -> raise(alert())
            off -> alerts.clear(kind.name)
            alerts.isActive(kind.name) -> alerts.refresh(alert())
        }
    }

    private fun isRunning(atMillis: Long): Boolean = readings.fresh(RPM, atMillis)?.let { it > RUNNING_RPM } == true

    private fun seen(atMillis: Long) {
        lastSeenMillis = max(lastSeenMillis, atMillis)
    }

    // ---- Restore and snapshot ----

    /** After [InsightStore] filled the fields: closes a trip the app died in and re-checks time-based alerts. */
    fun afterRestore(nowMillis: Long) {
        recompute()
        seen(nowMillis)
        endTripIfDue(nowMillis)
        expireCrank(nowMillis)
        expireDrivingStretch(nowMillis)
        refreshMaintenance(nowMillis)
        checkLowFuel(nowMillis)
        checkResting(nowMillis)
    }

    fun snapshot(nowMillis: Long): InsightSnapshot {
        val fill = tankFill
        val calibration = settings.fuelCalibration
        val current = trip?.let { it.summary(it.lastReadingMillis, calibration, fill?.fuel, fill?.pricePerLiter) }
        val litersPerHour = FuelModel.litersPerHour(FuelModel.inputs(readings, nowMillis), settings.spec, tankEthanolFraction(), calibration)
        val speed = readings.fresh(SPEED, nowMillis)?.times(settings.speedCorrection)
        val kmPerLiter = if (speed != null && litersPerHour != null && speed > ECONOMY_MIN_SPEED_KMH && litersPerHour > ECONOMY_MIN_LITERS_PER_HOUR) {
            speed / litersPerHour
        } else {
            null
        }
        val odometer = odometerKm()
        val allTrips = if (current != null) listOf(current) + trips else trips
        val crankExpired = alerts.active[AlertKind.CRANK_WEAK.name]?.let { nowMillis - it.sinceMillis >= CRANK_ALERT_MILLIS } == true
        return InsightSnapshot(
            odometerKm = odometer,
            currentTrip = current,
            lastTrip = trips.firstOrNull(),
            trips = trips.toList(),
            economy = LiveEconomy(litersPerHour, kmPerLiter, speed),
            tank = tank(),
            refuels = refuels.map { it.refuel }.reversed(),
            fuel = FuelBook.comparison(refuels, analysis.kmPerLiter),
            fuelCalibration = calibration,
            calibrationSamples = analysis.ratios.size,
            speedCorrection = settings.speedCorrection,
            maintenance = maintenance.values.map { Maintenance.status(it, odometer, nowMillis) },
            alerts = alerts.visible(nowMillis).filterNot { crankExpired && it.kind == AlertKind.CRANK_WEAK },
            lastCrank = battery.lastCrank,
            restingVolts = battery.restingVolts,
            fuelLevelPercent = fuelLevel,
            tanks = analysis.tanks.asReversed().toList(),
            efficiency = efficiency,
            week = History.weekTotals(allTrips, nowMillis),
            spending = History.monthlySpend(refuels.map { it.refuel }, allTrips, nowMillis),
            engineHours = engineRunMillis / 3_600_000.0,
            coolantLearned = coolantHistogram.learned(),
            diagnostics = diagnostics,
            drivingSinceMillis = drivingSinceMillis,
        )
    }

    private companion object {
        const val MONITOR_STATUS = 0x01
        const val LOAD = 0x04
        const val COOLANT = 0x05
        const val RPM = 0x0C
        const val SPEED = 0x0D
        const val FUEL_LEVEL = 0x2F

        const val RUNNING_RPM = BatteryWatch.RUNNING_RPM
        const val ENGINE_OFF_END_MILLIS = 60_000L
        const val SILENT_END_MILLIS = 3 * 60_000L
        const val MIN_TRIP_KM = 0.1
        const val MIN_TRIP_MILLIS = 3 * 60_000L
        const val MAX_TRIPS = 200
        const val MAX_REFUELS = 500
        const val MAX_CHECKPOINTS = 1_000
        const val MAX_SEEN_DTCS = 200
        const val RANGE_MIN_KM = 30.0

        const val ODOMETER_MIN_KM = 50.0
        val ODOMETER_RATIO = 0.93..1.07

        const val COOLANT_HYSTERESIS = 3.0
        const val FAN_HYSTERESIS = 4.0
        const val FAN_MAX_SPEED_KMH = 5.0

        /** Coolant is a medium-tier PID, read every few seconds on K-line. */
        const val COOLANT_MAX_AGE_MILLIS = 30_000L
        const val CHARGING_SETTLE_MILLIS = 60_000L
        const val VOLTS_HYSTERESIS = 0.3
        const val RESTING_HYSTERESIS = 0.1
        const val CRANK_ALERT_MILLIS = 12 * 3_600_000L
        const val LOW_FUEL_HYSTERESIS = 2.0
        const val EMPTY_TOLERANCE_LITERS = 3.0
        const val REFUEL_RISE_PERCENT = 8.0
        const val ECONOMY_MIN_SPEED_KMH = 5.0
        const val ECONOMY_MIN_LITERS_PER_HOUR = 0.05

        /** Below this the model says the injectors are cut (it returns exactly 0 for a detected cut). */
        const val FUEL_CUT_LITERS_PER_HOUR = 0.05
        const val CHARGING_CRITICAL_RPM = 1_200.0
        const val BREAK_AFTER_MILLIS = 2 * 3_600_000L
        const val BREAK_STOP_MILLIS = 15 * 60_000L

        val LIVE_ALERTS = listOf(AlertKind.COOLANT_HIGH, AlertKind.COOLANT_CRITICAL, AlertKind.FAN_SUSPECT, AlertKind.CHARGING_LOW, AlertKind.CHARGING_HIGH)
        val MAINTENANCE_PREFIX = AlertKind.MAINTENANCE_DUE.name + ":"
    }
}
