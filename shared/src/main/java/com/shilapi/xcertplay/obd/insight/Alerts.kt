package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.ObdPids
import kotlin.math.abs

/** True once a condition has held for [holdMillis] without a break; readings are what break it. */
internal class Debounce(private val holdMillis: Long) {
    private var since: Long? = null

    fun held(condition: Boolean, atMillis: Long): Boolean {
        if (!condition) {
            since = null
            return false
        }
        val start = since ?: atMillis.also { since = it }
        return atMillis - start >= holdMillis
    }

    fun reset() {
        since = null
    }
}

/** Active alerts by key and when each was dismissed. */
internal class AlertBook {
    val active = LinkedHashMap<String, CarAlert>()
    val dismissedAt = HashMap<String, Long>()

    fun isActive(key: String): Boolean = key in active

    /**
     * Activates [alert]; true when it became active now. An active alert only gets its text
     * refreshed, unless [renew]: then it counts as raised again (new codes on the same lamp).
     */
    fun raise(alert: CarAlert, renew: Boolean = false): Boolean {
        val existing = active[alert.key]
        if (existing != null && !renew) {
            active[alert.key] = alert.copy(sinceMillis = existing.sinceMillis)
            return false
        }
        active[alert.key] = alert
        dismissedAt.remove(alert.key)
        return true
    }

    fun refresh(alert: CarAlert) {
        val existing = active[alert.key] ?: return
        active[alert.key] = alert.copy(sinceMillis = existing.sinceMillis)
    }

    fun clear(key: String): Boolean {
        dismissedAt.remove(key)
        return active.remove(key) != null
    }

    fun dismiss(key: String, atMillis: Long) {
        if (key in active) dismissedAt[key] = atMillis
    }

    /** Active, not dismissed in the last 30 min, most severe first; a critical coolant alert hides the warning. */
    fun visible(nowMillis: Long): List<CarAlert> {
        val critical = AlertKind.COOLANT_CRITICAL.name in active
        return active.values
            .filter { alert -> dismissedAt[alert.key]?.let { nowMillis - it < DISMISS_MILLIS } != true }
            .filterNot { critical && it.kind == AlertKind.COOLANT_HIGH }
            .sortedWith(compareByDescending<CarAlert> { it.level.ordinal }.thenByDescending { it.sinceMillis })
    }

    companion object {
        const val DISMISS_MILLIS = 30 * 60_000L
    }
}

/** pt-BR alert texts: a short title and one sentence a driver can act on. */
internal object AlertTexts {
    fun coolantHigh(celsius: Double, thresholds: AlertThresholds, atMillis: Long) = CarAlert(
        AlertKind.COOLANT_HIGH, AlertLevel.WARNING, "Motor esquentando",
        "Temperatura em ${degrees(celsius)}. Se passar de ${degrees(thresholds.coolantCriticalC)}, pare e desligue o motor.",
        atMillis,
    )

    fun coolantCritical(celsius: Double, atMillis: Long) = CarAlert(
        AlertKind.COOLANT_CRITICAL, AlertLevel.CRITICAL, "Motor superaquecido",
        "Temperatura em ${degrees(celsius)}. Pare em local seguro e desligue o motor.",
        atMillis,
    )

    fun fanSuspect(celsius: Double, atMillis: Long) = CarAlert(
        AlertKind.FAN_SUSPECT, AlertLevel.WARNING, "Ventoinha do radiador",
        "Motor a ${degrees(celsius)} com o carro parado: a ventoinha do radiador pode não estar ligando.",
        atMillis,
    )

    /** [critical]: low enough with the engine well above idle that the car runs on the battery alone. */
    fun chargingLow(volts: Double, atMillis: Long, critical: Boolean = false) = if (critical) {
        CarAlert(
            AlertKind.CHARGING_LOW, AlertLevel.CRITICAL, "Bateria não está carregando",
            "Bateria em ${volts(volts)} com o motor acelerado: o alternador não está carregando. Desligue o ar e os faróis altos e vá para uma oficina sem desligar o motor.",
            atMillis,
        )
    } else {
        CarAlert(
            AlertKind.CHARGING_LOW, AlertLevel.WARNING, "Bateria não está carregando",
            "Bateria em ${volts(volts)} com o motor ligado: o alternador pode não estar carregando.",
            atMillis,
        )
    }

    fun drivingBreak(atMillis: Long) = CarAlert(
        AlertKind.DRIVING_BREAK, AlertLevel.INFO, "Pausa", "Duas horas dirigindo. Que tal uma pausa?", atMillis,
    )

    fun chargingHigh(volts: Double, atMillis: Long) = CarAlert(
        AlertKind.CHARGING_HIGH, AlertLevel.WARNING, "Tensão alta na bateria",
        "Bateria em ${volts(volts)} com o motor ligado: o regulador do alternador pode estar com defeito.",
        atMillis,
    )

    fun batteryWeak(volts: Double, atMillis: Long) = CarAlert(
        AlertKind.BATTERY_WEAK, AlertLevel.INFO, "Bateria fraca",
        "Bateria em ${volts(volts)} com o motor desligado: ela pode estar descarregada ou no fim da vida útil.",
        atMillis,
    )

    fun crankWeak(minVolts: Double, atMillis: Long) = CarAlert(
        AlertKind.CRANK_WEAK, AlertLevel.WARNING, "Partida fraca",
        "A bateria caiu para ${volts(minVolts)} na partida: ela pode não conseguir dar a próxima partida.",
        atMillis,
    )

    /** [count] is PID 01's code count when it exceeds the codes actually read. */
    fun checkEngine(milOn: Boolean, codes: List<String>, count: Int, atMillis: Long): CarAlert {
        val title = if (milOn) "Luz de injeção acesa" else "Falha registrada no motor"
        val message = when {
            count > codes.size -> {
                val what = if (count == 1) "1 código de falha" else "$count códigos de falha"
                val lamp = if (milOn) "A luz de injeção está acesa e a" else "A"
                "$lamp central do motor registrou $what: leia os códigos para saber o que é."
            }
            codes.isEmpty() -> "A luz de injeção acendeu: leia os códigos de falha ou leve o carro a uma oficina."
            else -> {
                val list = (if (codes.size == 1) "o código " else "os códigos ") + codes.joinToString(", ") { code ->
                    DtcCatalog.title(code)?.let { "$code (${it.replaceFirstChar(Char::lowercaseChar)})" } ?: code
                }
                if (milOn) {
                    "A central do motor acendeu a luz de injeção com $list: leve o carro a uma oficina para diagnóstico."
                } else {
                    "A central do motor registrou $list: vale levar o carro a uma oficina para diagnóstico."
                }
            }
        }
        return CarAlert(AlertKind.CHECK_ENGINE, AlertLevel.WARNING, title, message, atMillis)
    }

    fun lowFuel(liters: Double, rangeKm: Double?, atMillis: Long): CarAlert {
        val range = rangeKm?.let { ", uns ${ObdPids.number(it, 0)} km" } ?: ""
        return CarAlert(
            AlertKind.LOW_FUEL, AlertLevel.WARNING, "Pouco combustível",
            "Restam cerca de ${ObdPids.number(liters, 0)} L no tanque$range: abasteça logo.",
            atMillis,
        )
    }

    fun maintenanceDue(status: MaintenanceStatus, atMillis: Long): CarAlert {
        val item = status.item
        val km = status.remainingKm
        val days = status.remainingDays
        val message = when {
            km != null && km <= 0 && abs(km) >= 1 -> "${item.name}: passou ${ObdPids.number(-km, 0)} km do prazo; agende o serviço."
            km != null && km <= 0 -> "${item.name}: chegou a quilometragem da troca; agende o serviço."
            days != null && days < 0 -> "${item.name}: o prazo venceu há ${if (days == -1) "1 dia" else "${-days} dias"}; agende o serviço."
            else -> "${item.name}: o prazo vence hoje; agende o serviço."
        }
        return CarAlert(AlertKind.MAINTENANCE_DUE, AlertLevel.INFO, "Manutenção vencida", message, atMillis, maintenanceKey(item.id))
    }

    fun maintenanceKey(id: String) = "${AlertKind.MAINTENANCE_DUE.name}:$id"

    private fun degrees(celsius: Double) = ObdPids.number(celsius, 0) + " °C"

    private fun volts(volts: Double) = ObdPids.number(volts, 1) + " V"
}
