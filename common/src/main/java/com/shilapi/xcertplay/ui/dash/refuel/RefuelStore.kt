package com.shilapi.xcertplay.ui.dash.refuel

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.obd.insight.Refuel
import org.json.JSONArray
import org.json.JSONObject

internal enum class DraftFuel { ETANOL, GASOLINA, OUTRO }

internal enum class RefuelField { LITERS, TOTAL, PER_LITER }

/** What the refuel form had typed, kept when the car moves (Abastecer 5) and across power cuts. */
internal data class RefuelDraft(
    val fuel: DraftFuel = DraftFuel.ETANOL,
    val liters: String = "",
    val total: String = "",
    val perLiter: String = "",
    /** The fields typed, oldest first, at most two: the third one is calculated. */
    val sources: List<RefuelField> = emptyList(),
    val full: Boolean = true,
    val focus: RefuelField = RefuelField.LITERS,
    val station: String? = null,
    val startedAtMillis: Long = System.currentTimeMillis(),
    /** Engine starts since it was left; at [RefuelStore.MAX_IGNORED_STARTS] it is dropped. */
    val ignoredStarts: Int = 0,
) {
    val empty: Boolean get() = liters.isEmpty() && total.isEmpty() && perLiter.isEmpty()
}

/**
 * "Abasteceu?" (Abastecer 2): an engine stop next to a station, or the fuel level that rose.
 * [station] is null when only the level says so; then [levelBefore] and [levelAfter] are set.
 */
internal data class RefuelQuestion(
    val station: String?,
    val minutes: Int? = null,
    val stoppedAtMillis: Long? = null,
    val levelBefore: Int? = null,
    val levelAfter: Int? = null,
    val atMillis: Long = System.currentTimeMillis(),
    val ignoredStarts: Int = 0,
)

/** Prices typed in the calculator at the pump, for the next form's other-fuel price. */
internal data class PumpPrices(val gasolina: Double?, val etanol: Double?, val atMillis: Long)

/**
 * The refuel flow's memory: the half-typed form, the open question, the pump prices and the
 * last save. Compose state, persisted in preferences once [attach]ed. One per process.
 */
internal object RefuelStore {
    const val MAX_IGNORED_STARTS = 3

    /** Prices typed at the pump count for the form this long. */
    const val PRICES_FRESH_MILLIS = 3 * 3_600_000L

    private const val PREFS = "dash_refuel"
    private const val KEY_DRAFT = "draft"
    private const val KEY_PENDING = "pending"
    private const val KEY_QUESTION = "question"
    private const val KEY_PRICES = "prices"

    private var prefs: SharedPreferences? = null

    var draft by mutableStateOf<RefuelDraft?>(null)
        private set

    /** The form closed itself because the car moved: the strip shows the chip until it reopens. */
    var formWaiting by mutableStateOf(false)
        private set

    var question by mutableStateOf<RefuelQuestion?>(null)
        private set

    var prices by mutableStateOf<PumpPrices?>(null)
        private set

    /** The refuel just saved, until the snapshot has it. */
    var lastSaved by mutableStateOf<Refuel?>(null)
        private set

    /** Bumped by [requestOpen]; the overlay opens the form when parked or shows the toast. */
    var openRequests by mutableIntStateOf(0)
        private set

    /** "Disponível quando o carro parar." shows until this time. */
    var toastUntilMillis by mutableLongStateOf(0L)

    /** Calculator closed at this station (lat,lon key) and when, so it does not reopen at once. */
    var calculatorClosed by mutableStateOf<Pair<String, Long>?>(null)

    /** Something waits for a stop: a form the car interrupted or an unanswered question. */
    fun hasPending(): Boolean = (formWaiting && draft != null) || question != null

    fun attach(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        runCatching {
            draft = p.getString(KEY_DRAFT, null)?.let(::readDraft)
            formWaiting = p.getBoolean(KEY_PENDING, false)
            question = p.getString(KEY_QUESTION, null)?.let(::readQuestion)
            prices = p.getString(KEY_PRICES, null)?.let(::readPrices)
        }
    }

    fun requestOpen() {
        openRequests++
    }

    fun ask(value: RefuelQuestion) {
        question = value
        persist()
    }

    fun answerNo() {
        question = null
        persist()
    }

    /**
     * What the form opens with: the kept draft, or a new one named after the question's station
     * or [stationHere]. No side effects; [begin] commits it.
     */
    fun draftFor(stationHere: String?): RefuelDraft {
        val name = question?.station ?: stationHere
        val current = draft
        return when {
            current == null -> RefuelDraft(station = name)
            current.station == null && name != null -> current.copy(station = name)
            else -> current
        }
    }

    /** The form is open with [value]: the question is answered and the chip goes away. */
    fun begin(value: RefuelDraft) {
        draft = value
        question = null
        formWaiting = false
        persist()
    }

    fun update(value: RefuelDraft) {
        draft = value
        persist()
    }

    /** The car moved with the form open: keep what was typed and wait for the next stop. */
    fun closedByMotion(value: RefuelDraft) {
        draft = value
        formWaiting = true
        persist()
    }

    fun discard() {
        draft = null
        formWaiting = false
        persist()
    }

    fun saved(refuel: Refuel) {
        lastSaved = refuel
        draft = null
        formWaiting = false
        question = null
        persist()
    }

    fun savePrices(gasolina: Double?, etanol: Double?) {
        prices = PumpPrices(gasolina, etanol, System.currentTimeMillis())
        persist()
    }

    /** The other fuel's price typed at the pump a moment ago, for [Refuel.otherFuelPricePerLiter]. */
    fun otherPrice(fuel: FuelType, nowMillis: Long = System.currentTimeMillis()): Double? {
        val p = prices?.takeIf { nowMillis - it.atMillis <= PRICES_FRESH_MILLIS } ?: return null
        return if (fuel == FuelType.ETANOL) p.gasolina else p.etanol
    }

    /** The engine started at [atMillis]: what waited through [MAX_IGNORED_STARTS] starts is dropped ("sem dados"). */
    fun onEngineStart(atMillis: Long) {
        var changed = false
        draft?.let { d ->
            if (formWaiting && d.startedAtMillis < atMillis - 10_000L) {
                val n = d.ignoredStarts + 1
                draft = if (n >= MAX_IGNORED_STARTS) null.also { formWaiting = false } else d.copy(ignoredStarts = n)
                changed = true
            }
        }
        question?.let { q ->
            if (q.atMillis < atMillis - 10_000L) {
                val n = q.ignoredStarts + 1
                question = if (n >= MAX_IGNORED_STARTS) null else q.copy(ignoredStarts = n)
                changed = true
            }
        }
        if (changed) persist()
    }

    private fun persist() {
        val p = prefs ?: return
        p.edit()
            .putString(KEY_DRAFT, draft?.let(::writeDraft))
            .putBoolean(KEY_PENDING, formWaiting)
            .putString(KEY_QUESTION, question?.let(::writeQuestion))
            .putString(KEY_PRICES, prices?.let(::writePrices))
            .apply()
    }

    private fun writeDraft(d: RefuelDraft) = JSONObject()
        .put("fuel", d.fuel.name).put("liters", d.liters).put("total", d.total).put("perLiter", d.perLiter)
        .put("sources", JSONArray(d.sources.map { it.name })).put("full", d.full).put("focus", d.focus.name)
        .put("station", d.station ?: JSONObject.NULL).put("startedAt", d.startedAtMillis).put("ignored", d.ignoredStarts)
        .toString()

    private fun readDraft(text: String): RefuelDraft {
        val o = JSONObject(text)
        val sources = o.optJSONArray("sources")?.let { a -> (0 until a.length()).mapNotNull { i -> enumOrNull<RefuelField>(a.optString(i)) } }.orEmpty()
        return RefuelDraft(
            fuel = enumOrNull<DraftFuel>(o.optString("fuel")) ?: DraftFuel.ETANOL,
            liters = o.optString("liters"),
            total = o.optString("total"),
            perLiter = o.optString("perLiter"),
            sources = sources,
            full = o.optBoolean("full", true),
            focus = enumOrNull<RefuelField>(o.optString("focus")) ?: RefuelField.LITERS,
            station = o.optString("station").takeIf { !o.isNull("station") && it.isNotEmpty() },
            startedAtMillis = o.optLong("startedAt", System.currentTimeMillis()),
            ignoredStarts = o.optInt("ignored", 0),
        )
    }

    private fun writeQuestion(q: RefuelQuestion) = JSONObject()
        .put("station", q.station ?: JSONObject.NULL).put("minutes", q.minutes ?: JSONObject.NULL)
        .put("stoppedAt", q.stoppedAtMillis ?: JSONObject.NULL).put("before", q.levelBefore ?: JSONObject.NULL)
        .put("after", q.levelAfter ?: JSONObject.NULL).put("at", q.atMillis).put("ignored", q.ignoredStarts)
        .toString()

    private fun readQuestion(text: String): RefuelQuestion {
        val o = JSONObject(text)
        fun int(name: String) = if (o.isNull(name) || !o.has(name)) null else o.optInt(name)
        fun long(name: String) = if (o.isNull(name) || !o.has(name)) null else o.optLong(name)
        return RefuelQuestion(
            station = if (o.isNull("station")) null else o.optString("station"),
            minutes = int("minutes"),
            stoppedAtMillis = long("stoppedAt"),
            levelBefore = int("before"),
            levelAfter = int("after"),
            atMillis = o.optLong("at", System.currentTimeMillis()),
            ignoredStarts = o.optInt("ignored", 0),
        )
    }

    private fun writePrices(p: PumpPrices) = JSONObject()
        .put("gasolina", p.gasolina ?: JSONObject.NULL).put("etanol", p.etanol ?: JSONObject.NULL).put("at", p.atMillis)
        .toString()

    private fun readPrices(text: String): PumpPrices {
        val o = JSONObject(text)
        return PumpPrices(
            if (o.isNull("gasolina")) null else o.optDouble("gasolina"),
            if (o.isNull("etanol")) null else o.optDouble("etanol"),
            o.optLong("at"),
        )
    }

    private inline fun <reified T : Enum<T>> enumOrNull(name: String): T? = enumValues<T>().firstOrNull { it.name == name }
}
