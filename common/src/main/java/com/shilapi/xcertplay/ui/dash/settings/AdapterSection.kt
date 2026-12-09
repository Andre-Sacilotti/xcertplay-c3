package com.shilapi.xcertplay.ui.dash.settings

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shilapi.xcertplay.car.CarObdController
import com.shilapi.xcertplay.car.ObdAdapterChoice
import com.shilapi.xcertplay.car.ObdAdapterFinder
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.ObdReading
import com.shilapi.xcertplay.obd.ObdSurveyResult
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LiveDot
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.i18n.tr

/** What the Adaptador OBD section shows: the three pairing steps, a failure, or the adapter's details. */
internal sealed interface AdapterUi {
    /** Passo 1 de 3: plug it in, the LED lights. */
    data class Plug(val simulator: Boolean) : AdapterUi

    /** Passo 2 de 3: the Bluetooth list, the likely ELM327 first. */
    data class Choose(
        val rows: List<CandidateRow>,
        val selected: String?,
        val scanning: Boolean,
        val message: String?,
        val messageIsError: Boolean = false,
        val busy: Boolean = false,
        val simulator: Boolean = false,
    ) : AdapterUi

    /** Passo 3 de 3: "Conversando com o carro…", with the survey step. */
    data class Talking(val progress: String?) : AdapterUi

    /** The link does not come up: one sentence, Tentar de novo and Exportar log. */
    data class Failed(val sentence: String) : AdapterUi

    /** Ajustes 2: status, the adapter rows and what the car reports. */
    data class Details(
        val status: LinkStatus,
        val subline: String,
        val rows: List<Pair<String, String>>,
        val reported: ReportedData?,
    ) : AdapterUi
}

internal data class CandidateRow(val address: String, val name: String, val detail: String, val signal: String?)

internal enum class LinkStatus { CONNECTED, CONNECTING, OFF }

/** "O que o seu carro informa": [count] data, the checks, the crosses ("não responde") and the note. */
internal data class ReportedData(val count: Int, val yes: List<String>, val no: List<String>, val note: String)

internal class AdapterCallbacks(
    val search: () -> Unit = {},
    val select: (String) -> Unit = {},
    val connect: () -> Unit = {},
    val reconnect: () -> Unit = {},
    val forget: () -> Unit = {},
    val exportLog: () -> Unit = {},
    val chooseOther: () -> Unit = {},
    val simulator: () -> Unit = {},
)

/** The adapter list and pairing progress of this visit to the screen. */
private class PairingState {
    val found = mutableStateListOf<ObdAdapterFinder.Candidate>()
    val rssi = mutableStateMapOf<String, Int>()
    var listing by mutableStateOf(false)
    var scanning by mutableStateOf(false)
    var scanned by mutableStateOf(false)
    var selected by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var messageIsError by mutableStateOf(false)
    var pairing by mutableStateOf(false)

    fun reset() {
        found.clear()
        listing = false
        scanning = false
        scanned = false
        selected = null
        message = null
        pairing = false
    }
}

/**
 * Ajustes 1–2 with the real adapter: the same finder and controller calls as the old
 * ObdSettings (bonded list, ~12 s discovery, pairing with PIN 1234 then 0000, select, forget),
 * shown as the three steps of the plan and then the adapter's details.
 */
@Composable
internal fun AdapterSection(env: DashEnv) {
    val context = LocalContext.current
    val obd = env.obd
    val simulator = remember { context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 }
    val hostFinder = remember { env.settings.adapterFinder() }
    val finder = remember { hostFinder ?: ObdAdapterFinder(context, env.settings::log) }
    val state = remember { PairingState() }
    var justSelected by remember { mutableStateOf(false) }
    DisposableEffect(finder) { onDispose { finder.stopDiscovery() } }
    BluetoothSignalWatch(context) { address, rssi -> state.rssi[address] = rssi }

    if (obd == null) {
        AdapterContent(AdapterUi.Plug(simulator = false), AdapterCallbacks())
        return
    }
    LaunchedEffect(obd.phase) { if (obd.phase == CarObdController.Phase.LIVE) justSelected = false }

    fun scan() {
        state.listing = true
        val missing = finder.missingPermissions()
        if (missing.isNotEmpty()) {
            state.message = tr("dash.settings.adapter.permission")
            state.messageIsError = false
            env.settings.requestPermissions(missing)
            return
        }
        state.found.clear()
        state.found.addAll(finder.bonded())
        state.scanned = false
        val started = finder.startDiscovery(
            onFound = { candidate ->
                val index = state.found.indexOfFirst { it.address == candidate.address }
                if (index >= 0) state.found[index] = candidate.copy(bonded = state.found[index].bonded || candidate.bonded) else state.found.add(candidate)
                val sorted = state.found.sortedWith(ObdAdapterFinder.CANDIDATE_ORDER)
                state.found.clear()
                state.found.addAll(sorted)
            },
            onFinished = { state.scanning = false; state.scanned = true },
        )
        state.scanning = started
        state.message = if (started) null else tr("dash.settings.adapter.bluetooth_off")
        state.messageIsError = !started
    }

    fun connect() {
        val address = state.selected ?: state.found.firstOrNull { it.likelyObd }?.address ?: return
        val candidate = state.found.firstOrNull { it.address == address } ?: return
        val name = candidate.name ?: candidate.address
        if (candidate.bonded) {
            justSelected = true
            obd.select(candidate.address, name)
            state.reset()
            return
        }
        state.pairing = true
        state.message = tr("dash.settings.adapter.pairing", "name" to name)
        state.messageIsError = false
        finder.pair(candidate.address) { ok, error ->
            state.pairing = false
            if (ok) {
                justSelected = true
                obd.select(candidate.address, name)
                state.reset()
            } else {
                state.message = tr("dash.settings.adapter.pair_failed", "error" to (error ?: "?"))
                state.messageIsError = true
            }
        }
    }

    val callbacks = AdapterCallbacks(
        search = ::scan,
        select = { state.selected = it },
        connect = ::connect,
        reconnect = {
            justSelected = false
            obd.disconnect()
            obd.connect()
        },
        forget = {
            obd.forget()
            state.reset()
        },
        exportLog = env.settings::exportLog,
        chooseOther = {
            obd.forget()
            state.reset()
            scan()
        },
        simulator = {
            justSelected = true
            obd.select("${ObdAdapterChoice.SIMULATOR_PREFIX}C3_KWP", tr("dash.settings.adapter.simulator"))
            state.reset()
        },
    )

    val adapter = obd.adapter
    val ui = when {
        adapter == null && !state.listing -> AdapterUi.Plug(simulator)
        adapter == null -> chooseUi(state, simulator)
        obd.phase == CarObdController.Phase.SURVEYING -> AdapterUi.Talking(obd.progress)
        obd.phase == CarObdController.Phase.CONNECTING && justSelected -> AdapterUi.Talking(null)
        obd.phase == CarObdController.Phase.RETRYING -> AdapterUi.Failed(failureSentence(obd.detail))
        else -> detailsUi(obd, adapter)
    }
    AdapterContent(ui, callbacks)
}

private fun chooseUi(state: PairingState, simulator: Boolean): AdapterUi.Choose {
    val likely = state.found.firstOrNull { it.likelyObd }?.address
    val rows = state.found.map { candidate ->
        val detail = when {
            candidate.address == likely && candidate.bonded -> tr("dash.settings.adapter.row.likely_paired")
            candidate.address == likely -> tr("dash.settings.adapter.row.likely")
            candidate.likelyObd -> tr("dash.settings.adapter.row.other_adapter")
            candidate.bonded -> tr("dash.settings.adapter.row.paired_other")
            else -> tr("dash.settings.adapter.row.other_device")
        }
        val rssi = state.rssi[candidate.address]
        val signal = when {
            rssi != null && rssi >= STRONG_RSSI -> tr("dash.settings.adapter.signal.strong")
            rssi != null -> tr("dash.settings.adapter.signal.weak")
            candidate.bonded -> tr("dash.settings.adapter.signal.paired")
            else -> null
        }
        CandidateRow(candidate.address, candidate.name ?: tr("dash.settings.adapter.unnamed"), detail, signal)
    }
    val message = state.message ?: when {
        state.scanning -> tr("dash.settings.adapter.scanning")
        state.scanned && rows.isEmpty() -> tr("dash.settings.adapter.empty")
        else -> null
    }
    return AdapterUi.Choose(
        rows = rows,
        selected = state.selected ?: likely,
        scanning = state.scanning,
        message = message,
        messageIsError = state.messageIsError,
        busy = state.pairing,
        simulator = simulator,
    )
}

private fun detailsUi(obd: CarObdController, adapter: Pair<String, String>): AdapterUi.Details {
    val survey = obd.survey
    val live = obd.live
    val status = when (obd.phase) {
        CarObdController.Phase.LIVE -> LinkStatus.CONNECTED
        CarObdController.Phase.CONNECTING, CarObdController.Phase.SURVEYING -> LinkStatus.CONNECTING
        else -> LinkStatus.OFF
    }
    val rows = buildList {
        add(tr("dash.settings.adapter.row.adapter") to listOfNotNull(adapter.second, survey?.adapter?.trim()?.takeIf { it.isNotEmpty() && it != adapter.second }).joinToString(" · "))
        val protocol = survey?.protocol?.let { prettyProtocol(it.description, it.number) }
            ?: obd.detail?.takeIf { status == LinkStatus.CONNECTED }?.let { prettyProtocol(it, null) }
        protocol?.let { add(tr("dash.settings.adapter.row.protocol") to it) }
        readRate(live, survey)?.let { (rate, estimated) ->
            add(tr("dash.settings.adapter.row.reads") to tr("dash.settings.adapter.reads.value", "value" to ((if (estimated) "~" else "") + CarFormat.number(rate, 1))))
        }
        val volts = live.firstOrNull { it.pid == ObdPids.BATTERY_VOLTAGE }?.value ?: survey?.voltage
        volts?.let { add(tr("dash.settings.adapter.row.voltage") to CarFormat.number(it, 1) + " V") }
    }
    return AdapterUi.Details(
        status = status,
        subline = if (obd.autoConnect) tr("dash.settings.adapter.auto") else tr("dash.settings.adapter.manual"),
        rows = rows,
        reported = reportedData(survey, live),
    )
}

/**
 * Reads per second: the survey's measurement when it ran this session, otherwise estimated
 * from the round trip of the latest ECU readings (the adapter answers ATRV itself, so the
 * battery is left out). The second value is true for the estimate, which then carries "~".
 */
internal fun readRate(live: List<ObdReading>, survey: ObdSurveyResult?): Pair<Double, Boolean>? {
    survey?.readsPerSecond?.takeIf { it > 0 }?.let { return it to false }
    val trips = live.filter { it.pid >= 0 && it.elapsedMillis > 0 }.map { it.elapsedMillis }
    if (trips.size < 3) return null
    return 1000.0 / trips.average() to true
}

/** "ISO 14230-4 (KWP FAST)" → "ISO 14230-4 · K-line", as in the mockup. */
internal fun prettyProtocol(description: String, number: String?): String {
    val base = description.substringBefore(" (").trim().ifEmpty { description }
    val n = number?.uppercase()
    val bus = when {
        n in setOf("1", "2") -> "J1850"
        n in setOf("3", "4", "5") -> "K-line"
        n != null && n in setOf("6", "7", "8", "9", "A", "B", "C") -> "CAN"
        description.contains("CAN", ignoreCase = true) -> "CAN"
        description.contains("14230") || description.contains("9141") -> "K-line"
        description.contains("J1850") -> null
        else -> null
    }
    return if (bus == null || base.contains(bus)) base else "$base · $bus"
}

/** The plain-words groups of "O que o seu carro informa", by the PIDs behind each. */
private val REPORTED = listOf(
    "dash.settings.adapter.data.coolant" to setOf(0x05),
    "dash.settings.adapter.data.rpm" to setOf(0x0C),
    "dash.settings.adapter.data.speed" to setOf(0x0D),
    "dash.settings.adapter.data.load" to setOf(0x04),
    "dash.settings.adapter.data.map" to setOf(0x0B),
    "dash.settings.adapter.data.intake" to setOf(0x0F),
    "dash.settings.adapter.data.trims" to setOf(0x06, 0x07),
    "dash.settings.adapter.data.lambda" to (0x14..0x1B).toSet(),
    "dash.settings.adapter.data.advance" to setOf(0x0E),
)

/** Data the app would use but the C3 may not have: listed under "Não responde" when missing. */
private val WISHED = listOf(
    "dash.settings.adapter.data.tank" to setOf(0x2F),
    "dash.settings.adapter.data.ethanol" to setOf(0x52),
    "dash.settings.adapter.data.ambient" to setOf(0x46),
)

/** PIDs the live polling never asks, so they can only be known from a survey. */
private val SURVEY_ONLY = (0x14..0x1B).toSet() + 0x52

private fun reportedData(survey: ObdSurveyResult?, live: List<ObdReading>): ReportedData? {
    val fromSurvey = survey?.takeIf { it.supported.isNotEmpty() }
    val supported: Set<Int> = fromSurvey?.supported ?: live.map { it.pid }.filter { it >= 0 }.toSet()
    if (supported.isEmpty()) return null
    val known = { pids: Set<Int> -> fromSurvey != null || pids.none { it in SURVEY_ONLY } }
    val yes = REPORTED.filter { (_, pids) -> pids.any { it in supported } }.map { tr(it.first) }
    // Without a survey only what the car answered is certain; nothing is listed as missing.
    val no = if (fromSurvey == null) emptyList() else
        (REPORTED + WISHED).filter { (_, pids) -> known(pids) && pids.none { it in supported } }.map { tr(it.first) }
    val count = if (fromSurvey != null) supported.count { it % 0x20 != 0 && ObdPids.get(it) != null } else supported.size
    val note = buildString {
        if (0x2F !in supported && fromSurvey != null) append(tr("dash.settings.adapter.note.tank")).append(' ')
        append(tr("dash.settings.adapter.note.blocks"))
    }
    return ReportedData(count, yes, no, note)
}

/** One sentence for a connection that does not come up, from the controller's English reason. */
private fun failureSentence(detail: String?): String {
    val reason = detail.orEmpty()
    return when {
        reason.contains("Bluetooth is off", ignoreCase = true) -> tr("dash.settings.adapter.failed.bluetooth")
        reason.contains("no Bluetooth", ignoreCase = true) -> tr("dash.settings.adapter.failed.bluetooth")
        reason.contains("engine computer", ignoreCase = true) || reason.contains("survey", ignoreCase = true) ||
            reason.contains("did not answer", ignoreCase = true) || reason.contains("NO DATA", ignoreCase = true) ->
            tr("dash.settings.adapter.failed.ecu")
        else -> tr("dash.settings.adapter.failed.adapter")
    }
}

/** Keeps the RSSI of the discovery results, which the finder does not pass on. */
@Composable
private fun BluetoothSignalWatch(context: Context, onSignal: (String, Int) -> Unit) {
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val device: BluetoothDevice = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                } ?: return
                val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                if (rssi != Short.MIN_VALUE) onSignal(device.address, rssi.toInt())
            }
        }
        val app = context.applicationContext
        val filter = IntentFilter(BluetoothDevice.ACTION_FOUND)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            app.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { app.unregisterReceiver(receiver) } }
    }
}

private const val STRONG_RSSI = -75

// ---------------------------------------------------------------------------------------------
// Drawing
// ---------------------------------------------------------------------------------------------

@Composable
internal fun AdapterContent(ui: AdapterUi, callbacks: AdapterCallbacks) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        when (ui) {
            is AdapterUi.Plug -> Column(Modifier.offset(m.d(312), m.d(124)).width(m.d(640))) {
                StepHeading(1, tr("dash.settings.adapter.plug.title"), tr("dash.settings.adapter.plug.body"))
                Gap(24)
                Row(horizontalArrangement = Arrangement.spacedBy(m.d(12))) {
                    Pill(tr("dash.settings.adapter.search"), callbacks.search, style = PillStyle.PRIMARY, fontSize = 20f, padding = 30)
                    if (ui.simulator) Pill(tr("dash.settings.adapter.simulator"), callbacks.simulator, style = PillStyle.GHOST, padding = 14)
                }
            }
            is AdapterUi.Choose -> ChooseStep(ui, callbacks)
            is AdapterUi.Talking -> Column(Modifier.offset(m.d(312), m.d(124)).width(m.d(640))) {
                StepHeading(3, tr("dash.settings.adapter.talking.title"), tr("dash.settings.adapter.talking.body"))
                Gap(22)
                LiveLine(ui.progress ?: tr("dash.settings.adapter.talking.connecting"), size = 17f)
                Gap(24)
                Pill(tr("dash.settings.adapter.choose_other"), callbacks.chooseOther, style = PillStyle.GHOST, padding = 14)
            }
            is AdapterUi.Failed -> Column(Modifier.offset(m.d(312), m.d(124)).width(m.d(640))) {
                Caps(tr("dash.settings.adapter.kicker"))
                Gap(6)
                Serif(tr("dash.settings.adapter.failed.title"), 36f, line = 1.1f)
                Gap(10)
                Body(ui.sentence, size = 17f, color = DashColors.Ink)
                Gap(20)
                Row(horizontalArrangement = Arrangement.spacedBy(m.d(10))) {
                    Pill(tr("dash.settings.adapter.retry"), callbacks.reconnect, style = PillStyle.PRIMARY, fontSize = 20f, padding = 30)
                    Pill(tr("dash.settings.adapter.export_log"), callbacks.exportLog, style = PillStyle.GHOST, padding = 14)
                    Pill(tr("dash.settings.adapter.forget"), callbacks.forget, style = PillStyle.GHOST, padding = 14)
                }
                Gap(18)
                Body(tr("dash.settings.adapter.failed.tip"), size = 15f, line = 1.4f)
            }
            is AdapterUi.Details -> DetailsView(ui, callbacks)
        }
    }
}

@Composable
private fun StepHeading(step: Int, title: String, body: String) {
    Caps(tr("dash.settings.adapter.step", "step" to step), color = DashColors.Accent)
    Gap(6)
    Serif(title, 36f, line = 1.1f)
    Gap(10)
    Body(body, size = 17f)
}

@Composable
private fun ChooseStep(ui: AdapterUi.Choose, callbacks: AdapterCallbacks) {
    val m = LocalDashMetrics.current
    Column(Modifier.offset(m.d(312), m.d(124)).width(m.d(640))) {
        StepHeading(2, tr("dash.settings.adapter.choose.title"), tr("dash.settings.adapter.choose.body"))
        Gap(18)
        if (ui.rows.isNotEmpty()) {
            // Three rows show at once (8 px apart); more scroll, so the buttons stay on screen.
            Column(
                Modifier.heightIn(max = m.d(3 * 64 + 2 * 8 + 4)).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(m.d(8)),
            ) {
                for (row in ui.rows) CandidateItem(row, selected = row.address == ui.selected) { callbacks.select(row.address) }
            }
        }
        ui.message?.let {
            Gap(12)
            if (ui.scanning && !ui.messageIsError) LiveLine(it, color = DashColors.Muted, size = 15f)
            else Body(it, size = 15f, color = if (ui.messageIsError) DashColors.Warn else DashColors.Muted, maxLines = 2)
        }
        Gap(20)
        Row(horizontalArrangement = Arrangement.spacedBy(m.d(12))) {
            Pill(
                tr("dash.settings.adapter.connect"), callbacks.connect, style = PillStyle.PRIMARY,
                enabled = ui.selected != null && !ui.busy, fontSize = 20f, padding = 30, width = 200,
            )
            Pill(
                if (ui.scanning) tr("dash.settings.adapter.searching") else tr("dash.settings.adapter.search_again"),
                callbacks.search, icon = SettingsIcons.refresh, enabled = !ui.scanning && !ui.busy, fontSize = 19f, padding = 22,
            )
            if (ui.simulator) Pill(tr("dash.settings.adapter.simulator_short"), callbacks.simulator, style = PillStyle.GHOST, padding = 14)
        }
    }
}

@Composable
private fun CandidateItem(row: CandidateRow, selected: Boolean, onClick: () -> Unit) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(m.d(14))
    Row(
        Modifier
            .fillMaxWidth()
            .height(m.d(64))
            .clip(shape)
            .background(if (selected) DashColors.Raised else Color.Transparent, shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) DashColors.Accent else DashColors.Rule, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = m.d(18)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DashIcon(SettingsIcons.bluetooth, if (selected) DashColors.Accent else DashColors.Muted, px = 22)
        Spacer(Modifier.width(m.d(16)))
        Column(Modifier.weight(1f)) {
            BasicText(row.name, style = DashText.body(19f, DashColors.Ink, FontWeight.SemiBold, line = 1.15f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicText(row.detail, style = DashText.body(15f, DashColors.Muted, line = 1.2f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        row.signal?.let {
            Spacer(Modifier.width(m.d(16)))
            BasicText(it, style = DashText.body(15f, DashColors.Muted, line = 1.2f), maxLines = 1)
        }
    }
}

@Composable
private fun DetailsView(ui: AdapterUi.Details, callbacks: AdapterCallbacks) {
    val m = LocalDashMetrics.current
    Column(Modifier.offset(m.d(312), m.d(124)).width(m.d(340))) {
        Caps(tr("dash.settings.adapter.kicker"))
        Gap(6)
        Row(verticalAlignment = Alignment.CenterVertically) {
            when (ui.status) {
                LinkStatus.CONNECTED -> Box(Modifier.size(m.d(12)).background(DashColors.Ok, CircleShape))
                LinkStatus.CONNECTING -> LiveDot(DashColors.Accent, px = 12)
                LinkStatus.OFF -> Box(Modifier.size(m.d(12)).background(DashColors.Muted, CircleShape))
            }
            Spacer(Modifier.width(m.d(12)))
            Serif(
                when (ui.status) {
                    LinkStatus.CONNECTED -> tr("dash.settings.adapter.connected")
                    LinkStatus.CONNECTING -> tr("dash.settings.adapter.connecting")
                    LinkStatus.OFF -> tr("dash.settings.adapter.disconnected")
                },
                34f,
                maxLines = 1,
            )
        }
        Gap(2)
        Body(ui.subline, size = 15f, line = 1.3f)
        Gap(12)
        for ((label, value) in ui.rows) DetailRow(label, value)
        Gap(16)
        Row(horizontalArrangement = Arrangement.spacedBy(m.d(10))) {
            if (ui.status == LinkStatus.OFF) {
                Pill(tr("dash.settings.adapter.connect"), callbacks.reconnect, style = PillStyle.PRIMARY, padding = 24)
            } else {
                Pill(tr("dash.settings.adapter.reconnect"), callbacks.reconnect, icon = SettingsIcons.refresh, padding = 18)
            }
            Pill(tr("dash.settings.adapter.forget"), callbacks.forget, style = PillStyle.GHOST, padding = 14)
        }
    }
    Column(Modifier.offset(m.d(676), m.d(124)).width(m.d(300))) {
        Caps(tr("dash.settings.adapter.reports"), size = 14f)
        Gap(6)
        val reported = ui.reported
        if (reported == null) {
            Body(tr("dash.settings.adapter.reports.unknown"), size = 15f, line = 1.4f)
            return@Column
        }
        Serif(tr("dash.settings.adapter.reports.count", "count" to reported.count), 34f, maxLines = 1)
        Gap(12)
        TwoColumns(reported.yes, ok = true)
        if (reported.no.isNotEmpty()) {
            Gap(16)
            Caps(tr("dash.settings.adapter.reports.no"), size = 14f, tracking = 0.12f)
            Gap(8)
            TwoColumns(reported.no, ok = false)
        }
        Gap(14)
        Body(reported.note, size = 15f, line = 1.4f)
    }
}

/** The 2-column check grid of "O que o seu carro informa" (gap 6 × 10). */
@Composable
private fun TwoColumns(items: List<String>, ok: Boolean) {
    val m = LocalDashMetrics.current
    Column(verticalArrangement = Arrangement.spacedBy(m.d(6))) {
        for (pair in items.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(10))) {
                for (item in pair) {
                    Row(Modifier.width(m.d(145)), verticalAlignment = Alignment.CenterVertically) {
                        DashIcon(if (ok) SettingsIcons.check else SettingsIcons.cross, if (ok) DashColors.Ok else DashColors.Muted, px = 14)
                        Spacer(Modifier.width(m.d(6)))
                        BasicText(
                            item,
                            style = DashText.body(15f, if (ok) DashColors.Ink else DashColors.Muted, line = 1.3f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
