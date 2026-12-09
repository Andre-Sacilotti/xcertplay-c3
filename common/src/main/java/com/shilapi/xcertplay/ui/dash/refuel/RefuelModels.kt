package com.shilapi.xcertplay.ui.dash.refuel

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.shilapi.xcertplay.obd.insight.FuelEfficiency
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import com.shilapi.xcertplay.obd.insight.MaintenanceStatus
import com.shilapi.xcertplay.obd.insight.Refuel
import com.shilapi.xcertplay.obd.insight.TankInterval
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.i18n.tr
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val KEY_BACK = "back"

private val ptBR = Locale.forLanguageTag("pt-BR")

internal fun fuelWord(fuel: FuelType): String = tr(if (fuel == FuelType.ETANOL) "dash.refuel.fuel.etanol" else "dash.refuel.fuel.gasolina")

/** "40,6", "40,62": one decimal unless the second one matters. */
internal fun liters(value: Double): String {
    val two = CarFormat.number(value, 2)
    return if (two.endsWith("0")) CarFormat.number(value, 1) else two
}

/** What the keypad does to a number being typed: digits, one comma, backspace, at most [decimals] after the comma. */
internal fun typeKey(text: String, key: String, decimals: Int, maxDigits: Int = 6): String = when (key) {
    KEY_BACK -> text.dropLast(1)
    "," -> when {
        decimals == 0 || text.contains(',') -> text
        else -> text.ifEmpty { "0" } + ","
    }
    else -> {
        val comma = text.indexOf(',')
        when {
            comma >= 0 && text.length - comma - 1 >= decimals -> text
            comma < 0 && text.length >= maxDigits -> text
            text == "0" -> key
            else -> text + key
        }
    }
}

/**
 * Abastecer 3's three numbers: any two of litres, total and price per litre give the third
 * ("calc."). The two typed last are the sources; typing a third makes the oldest one calculated.
 */
@Stable
internal class RefuelFormState(initial: RefuelDraft) {
    var fuel by mutableStateOf(initial.fuel)
    var full by mutableStateOf(initial.full)
    var focus by mutableStateOf(initial.focus)
    var sources by mutableStateOf(initial.sources)
        private set
    val station: String? = initial.station
    private val startedAt = initial.startedAtMillis
    private val ignored = initial.ignoredStarts
    private val texts = mutableStateMapOf(
        RefuelField.LITERS to initial.liters,
        RefuelField.TOTAL to initial.total,
        RefuelField.PER_LITER to initial.perLiter,
    )

    fun text(field: RefuelField): String = texts[field].orEmpty()

    private fun typed(field: RefuelField): Double? = CarFormat.parse(text(field))?.takeIf { it > 0 }

    /** The field worked out from the other two, once two are typed. */
    val computed: RefuelField?
        get() {
            val typedSources = sources.filter { typed(it) != null }
            if (typedSources.size < 2) return null
            return RefuelField.entries.first { it !in typedSources }
        }

    fun value(field: RefuelField): Double? {
        if (field != computed) return typed(field)
        val l = typed(RefuelField.LITERS)
        val t = typed(RefuelField.TOTAL)
        val p = typed(RefuelField.PER_LITER)
        return when (field) {
            RefuelField.LITERS -> if (t != null && p != null) t / p else null
            RefuelField.TOTAL -> if (l != null && p != null) l * p else null
            RefuelField.PER_LITER -> if (t != null && l != null) t / l else null
        }
    }

    fun display(field: RefuelField): String =
        if (field == computed) value(field)?.let { CarFormat.number(it, 2) }.orEmpty() else text(field)

    val litersValue: Double? get() = value(RefuelField.LITERS)
    val totalValue: Double? get() = value(RefuelField.TOTAL)

    /** Plausible pump numbers: 1–80 L, R$ 1–2 000 and R$ 1–20 per litre. */
    val canSave: Boolean
        get() {
            val l = litersValue ?: return false
            val t = totalValue ?: return false
            val p = value(RefuelField.PER_LITER) ?: return false
            return l in 1.0..80.0 && t in 1.0..2_000.0 && p in 1.0..20.0
        }

    fun press(key: String) {
        val field = focus
        val start = if (field == computed) "" else text(field)
        val next = typeKey(start, key, decimals = if (field == RefuelField.TOTAL) 2 else 3, maxDigits = if (field == RefuelField.TOTAL) 5 else 3)
        texts[field] = next
        if (next.isEmpty()) {
            sources = sources - field
            return
        }
        val order = (sources - field) + field
        if (order.size > 2) {
            texts[order.first()] = ""
            sources = order.drop(1)
        } else {
            sources = order
        }
    }

    fun toDraft(): RefuelDraft = RefuelDraft(
        fuel = fuel,
        liters = text(RefuelField.LITERS),
        total = text(RefuelField.TOTAL),
        perLiter = text(RefuelField.PER_LITER),
        sources = sources,
        full = full,
        focus = focus,
        station = station,
        startedAtMillis = startedAt,
        ignoredStarts = ignored,
    )

    /** "Outro…" is a premium or additive gasolina for the fuel model: the car is flex, nothing else goes in. */
    val fuelType: FuelType get() = if (fuel == DraftFuel.ETANOL) FuelType.ETANOL else FuelType.GASOLINA

    fun toRefuel(snapshot: InsightSnapshot?, nowMillis: Long = System.currentTimeMillis()): Refuel? {
        if (!canSave) return null
        val type = fuelType
        return Refuel(
            atMillis = nowMillis,
            odometerKm = snapshot?.odometerKm,
            liters = litersValue ?: return null,
            totalReais = totalValue ?: return null,
            fuel = type,
            fullTank = full,
            otherFuelPricePerLiter = RefuelStore.otherPrice(type, nowMillis),
            station = station?.takeIf { it.isNotBlank() },
        )
    }
}

internal enum class PriceField { GASOLINA, ETANOL }

/** Abastecer 1: the two pump prices, prefilled with the last ones known. */
@Stable
internal class CalculatorState(gasolina: Double?, etanol: Double?) {
    private val texts = mutableStateMapOf(
        PriceField.GASOLINA to (gasolina?.let { CarFormat.edit(it, 2) } ?: ""),
        PriceField.ETANOL to (etanol?.let { CarFormat.edit(it, 2) } ?: ""),
    )
    var focus by mutableStateOf<PriceField?>(null)
        private set
    /** The next key replaces the prefilled price instead of appending to it. */
    private var fresh = true

    fun text(field: PriceField): String = texts[field].orEmpty()

    fun price(field: PriceField): Double? = CarFormat.parse(text(field))?.takeIf { it in 0.5..20.0 }

    fun focus(field: PriceField?) {
        focus = field
        fresh = true
    }

    fun press(key: String) {
        val field = focus ?: return
        val start = if (fresh && key != KEY_BACK) "" else text(field)
        fresh = false
        texts[field] = typeKey(start, key, decimals = 3, maxDigits = 2)
    }
}

/** The calculator's sentences for [state] and what the car measured. */
internal data class CalculatorView(
    val breakEven: String?,
    val ratioLine: String,
    /** "Etanol: R$ 49,90 por 100 km · gasolina: R$ 52,90", cheaper first; null without both prices. */
    val result: String?,
)

internal fun calculatorView(state: CalculatorState, efficiency: FuelEfficiency): CalculatorView {
    val gas = state.price(PriceField.GASOLINA)
    val eta = state.price(PriceField.ETANOL)
    val ratioLine = if (efficiency.ratioMeasured) {
        tr(
            "dash.refuel.calc.ratio_measured",
            "percent" to (efficiency.ratio * 100).roundToInt(),
            "tanks" to (efficiency.etanolTanks + efficiency.gasolinaTanks),
        )
    } else {
        tr("dash.refuel.calc.ratio_default")
    }
    val result = if (gas != null && eta != null) {
        val e = efficiency.costPer100Km(FuelType.ETANOL, eta)
        val g = efficiency.costPer100Km(FuelType.GASOLINA, gas)
        val tilde = if (efficiency.etanolKmPerLiter != null && efficiency.gasolinaKmPerLiter != null) "" else "~"
        val etanolPart = tilde + CarFormat.money(e)
        val gasolinaPart = tilde + CarFormat.money(g)
        if (e <= g) {
            tr("dash.refuel.calc.result_etanol", "etanol" to etanolPart, "gasolina" to gasolinaPart)
        } else {
            tr("dash.refuel.calc.result_gasolina", "etanol" to etanolPart, "gasolina" to gasolinaPart)
        }
    } else {
        null
    }
    return CalculatorView(gas?.let { CarFormat.money(efficiency.breakEvenFor(it)) }, ratioLine, result)
}

/** "Aproveita e calibra os pneus: faz 34 dias." when the 30-day tyre check is due or close. */
internal fun tyreReminder(maintenance: List<MaintenanceStatus>?): String? {
    val tyres = maintenance?.firstOrNull { it.item.id == TIRE_PRESSURE } ?: return null
    if (!tyres.due && !tyres.soon && tyres.item.lastDoneMillis != null) return null
    val days = tyres.daysSinceDone
    return if (days != null) tr("dash.refuel.calc.tyres_days", "days" to days) else tr("dash.refuel.calc.tyres")
}

internal const val TIRE_PRESSURE = "tire_pressure"

/** Abastecer 4's left card. */
internal sealed interface TankCardModel {
    data class Measured(val kicker: String, val kmPerLiter: String, val line: String, val note: String?) : TankCardModel
    data class Message(val kicker: String, val title: String, val body: String) : TankCardModel
}

/** Abastecer 4's right card. */
internal sealed interface VerdictModel {
    data class Verdict(
        val title: String,
        val body: String,
        val etanolCost: Double,
        val gasolinaCost: Double,
        val estimated: Boolean,
    ) : VerdictModel

    data class Message(val title: String, val body: String) : VerdictModel
}

internal data class SavedModel(
    val kicker: String,
    val headline: String,
    val tank: TankCardModel,
    val verdict: VerdictModel,
    val tip: String?,
)

/** Abastecer 4 for [refuel], with what [snapshot] measured; graceful on the first refuel ever. */
internal fun savedModel(refuel: Refuel, snapshot: InsightSnapshot?): SavedModel = savedModel(
    refuel,
    interval = snapshot?.tanks?.firstOrNull { it.endMillis == refuel.atMillis },
    earlier = snapshot?.refuels.orEmpty().filter { it.atMillis < refuel.atMillis }.maxByOrNull { it.atMillis },
    efficiency = snapshot?.efficiency ?: FuelEfficiency(),
)

/** [interval] is the full-to-full tank [refuel] closed; [earlier] the refuel before it. */
internal fun savedModel(refuel: Refuel, interval: TankInterval?, earlier: Refuel?, efficiency: FuelEfficiency): SavedModel {
    val fuel = refuel.fuel
    val kicker = tr(
        "dash.refuel.saved.kicker",
        "fuel" to fuelWord(fuel).lowercase(ptBR),
        "kind" to tr(if (refuel.fullTank) "dash.refuel.saved.full" else "dash.refuel.saved.partial"),
    )
    val headline = tr("dash.refuel.saved.headline", "liters" to liters(refuel.liters), "total" to CarFormat.money(refuel.totalReais))
    val tank: TankCardModel = when {
        !refuel.fullTank -> TankCardModel.Message(
            tr("dash.refuel.saved.partial_kicker"),
            tr("dash.refuel.saved.partial_title"),
            tr("dash.refuel.saved.partial_body"),
        )
        interval?.kmPerLiter != null -> {
            val error = interval.estimateError
            val estimate = interval.estimatedKmPerLiter?.takeIf { error != null }?.let {
                tr("dash.refuel.saved.estimate", "value" to CarFormat.number(it, 1), "percent" to (abs(error!!) * 100).roundToInt())
            }
            val notCounted = when {
                interval.counted -> null
                interval.distanceKm < 100 -> tr("dash.refuel.saved.short")
                else -> tr("dash.refuel.saved.mixed")
            }
            TankCardModel.Measured(
                tr("dash.refuel.saved.previous", "fuel" to fuelWord(interval.fuel)),
                CarFormat.number(interval.kmPerLiter ?: 0.0, 1),
                tr("dash.refuel.saved.measured", "km" to CarFormat.number(interval.distanceKm, 0), "liters" to liters(interval.liters)),
                listOfNotNull(estimate, notCounted).joinToString(" ").ifEmpty { null },
            )
        }
        else -> TankCardModel.Message(
            tr("dash.refuel.saved.first_kicker"),
            tr("dash.refuel.saved.first_title"),
            tr("dash.refuel.saved.first_body"),
        )
    }
    val other = refuel.otherFuelPricePerLiter ?: when (fuel) {
        FuelType.ETANOL -> efficiency.gasolinaPricePerLiter
        FuelType.GASOLINA -> efficiency.etanolPricePerLiter
    }
    val paid = refuel.pricePerLiter
    val gas = if (fuel == FuelType.GASOLINA) paid else other
    val eta = if (fuel == FuelType.ETANOL) paid else other
    val verdict: VerdictModel = if (gas == null || eta == null || gas <= 0 || eta <= 0) {
        val otherFuel = if (fuel == FuelType.ETANOL) FuelType.GASOLINA else FuelType.ETANOL
        VerdictModel.Message(
            tr(if (otherFuel == FuelType.ETANOL) "dash.refuel.saved.no_price_etanol" else "dash.refuel.saved.no_price_gasolina"),
            tr("dash.refuel.saved.no_price_body"),
        )
    } else {
        val limit = efficiency.breakEvenFor(gas)
        val etanolWins = eta <= limit
        val title = tr(
            when {
                fuel == FuelType.ETANOL && etanolWins -> "dash.refuel.saved.etanol_paid"
                fuel == FuelType.ETANOL -> "dash.refuel.saved.gasolina_would"
                etanolWins -> "dash.refuel.saved.etanol_would"
                else -> "dash.refuel.saved.gasolina_paid"
            },
        )
        val source = tr(if (efficiency.ratioMeasured) "dash.refuel.saved.source_measured" else "dash.refuel.saved.source_rule")
        val body = tr(
            if (fuel == FuelType.ETANOL) "dash.refuel.saved.body_etanol" else "dash.refuel.saved.body_gasolina",
            "price" to CarFormat.money(eta),
            "side" to tr(if (etanolWins) "dash.refuel.saved.below" else "dash.refuel.saved.above"),
            "limit" to CarFormat.money(limit),
            "source" to source,
        )
        VerdictModel.Verdict(
            title, body,
            efficiency.costPer100Km(FuelType.ETANOL, eta),
            efficiency.costPer100Km(FuelType.GASOLINA, gas),
            estimated = efficiency.etanolKmPerLiter == null || efficiency.gasolinaKmPerLiter == null,
        )
    }
    // A flex engine relearns the mixture after a change of fuel: say so only then.
    val before = interval?.fuel ?: earlier?.fuel
    val tip = if (before != null && before != fuel) {
        tr(if (fuel == FuelType.ETANOL) "dash.refuel.saved.tip_etanol" else "dash.refuel.saved.tip_gasolina")
    } else {
        null
    }
    return SavedModel(kicker, headline, tank, verdict, tip)
}
