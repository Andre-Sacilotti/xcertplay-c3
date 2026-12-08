package com.shilapi.xcertplay.ui.obd

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.shilapi.xcertplay.car.CarObdController
import com.shilapi.xcertplay.car.ObdAdapterChoice
import com.shilapi.xcertplay.car.ObdAdapterFinder
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.ObdReading
import com.shilapi.xcertplay.obd.ObdSurveyResult
import com.shilapi.xcertplay.ui.components.Banner
import com.shilapi.xcertplay.ui.components.BannerKind
import com.shilapi.xcertplay.ui.components.KeyValueList
import com.shilapi.xcertplay.ui.components.ListRow
import com.shilapi.xcertplay.ui.components.SectionHeader
import com.shilapi.xcertplay.ui.components.SettingsGroup
import com.shilapi.xcertplay.ui.components.SwitchRow
import com.shilapi.xcertplay.ui.i18n.tr
import com.shilapi.xcertplay.ui.theme.Space
import java.util.Locale

/**
 * Settings page for the car's OBD adapter: find and pair it, run the first-contact test, and
 * watch the live engine data. Actions apply at once; nothing here waits for Save.
 */
@Composable
fun ObdSettings(
    controller: CarObdController,
    finder: ObdAdapterFinder,
    simulatorAvailable: Boolean,
    onRequestPermissions: (List<String>) -> Unit,
    speedToPhone: Boolean,
    onSpeedToPhone: (Boolean) -> Unit,
) {
    val found = remember { mutableStateListOf<ObdAdapterFinder.Candidate>() }
    var scanning by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    DisposableEffect(finder) { onDispose { finder.stopDiscovery() } }

    fun choose(candidate: ObdAdapterFinder.Candidate) {
        val name = candidate.name ?: candidate.address
        if (candidate.bonded) {
            message = null
            controller.select(candidate.address, name)
            return
        }
        message = tr("obd.pairing", "name" to name)
        finder.pair(candidate.address) { ok, error ->
            if (ok) {
                message = null
                controller.select(candidate.address, name)
            } else {
                message = tr("obd.pair_failed", "error" to (error ?: "?"))
            }
        }
    }

    fun scan() {
        val missing = finder.missingPermissions()
        if (missing.isNotEmpty()) {
            message = tr("obd.permission")
            onRequestPermissions(missing)
            return
        }
        found.clear()
        found.addAll(finder.bonded())
        scanned = false
        val started = finder.startDiscovery(
            onFound = { candidate ->
                val index = found.indexOfFirst { it.address == candidate.address }
                if (index >= 0) found[index] = candidate.copy(bonded = found[index].bonded || candidate.bonded) else found.add(candidate)
                val sorted = found.sortedWith(ObdAdapterFinder.CANDIDATE_ORDER)
                found.clear()
                found.addAll(sorted)
            },
            onFinished = { scanning = false; scanned = true },
        )
        scanning = started
        message = if (started) null else tr("obd.bluetooth_off")
    }

    SectionHeader(tr("obd.section.adapter"))
    val adapter = controller.adapter
    if (adapter == null) {
        Banner(BannerKind.INFO, tr("obd.none.title"), body = tr("obd.none.body"), modifier = Modifier.padding(horizontal = Space.s4))
        Spacer(Modifier.height(Space.s3))
    }
    SettingsGroup {
        if (adapter != null) {
            row {
                ListRow(
                    headline = phaseText(controller.phase),
                    support = listOfNotNull(adapter.second, controller.progress ?: controller.detail).joinToString(" · "),
                    leadingIcon = R.drawable.ic_ms_directions_car,
                )
            }
        }
        row {
            ListRow(
                headline = tr("obd.find"),
                // Pairing and search feedback goes right here: a banner below the group is off-screen at 600 px.
                support = when {
                    scanning -> tr("obd.find.scanning")
                    message != null -> message
                    scanned && found.isEmpty() -> tr("obd.find.empty")
                    else -> tr("obd.find.support")
                },
                leadingIcon = R.drawable.ic_ms_bluetooth,
                enabled = !scanning,
                onClick = ::scan,
            )
        }
        found.forEach { candidate ->
            row {
                ListRow(
                    headline = candidate.name ?: tr("obd.find.unnamed"),
                    support = if (candidate.bonded) "${candidate.address} · ${tr("obd.paired")}" else candidate.address,
                    selected = candidate.address == adapter?.first,
                    onClick = { choose(candidate) },
                )
            }
        }
        if (simulatorAvailable) {
            row {
                ListRow(
                    headline = tr("obd.simulator"),
                    support = tr("obd.simulator.support"),
                    leadingIcon = R.drawable.ic_ms_play_circle,
                    selected = adapter?.first?.startsWith(ObdAdapterChoice.SIMULATOR_PREFIX) == true,
                    onClick = { controller.select("${ObdAdapterChoice.SIMULATOR_PREFIX}C3_KWP", tr("obd.simulator")) },
                )
            }
        }
        if (adapter != null) {
            row {
                SwitchRow(
                    title = tr("obd.auto_connect"),
                    support = tr("obd.auto_connect.support"),
                    checked = controller.autoConnect,
                    onCheckedChange = controller::changeAutoConnect,
                )
            }
            row {
                SwitchRow(
                    title = tr("obd.speed_to_phone"),
                    support = tr("obd.speed_to_phone.support"),
                    checked = speedToPhone,
                    onCheckedChange = onSpeedToPhone,
                )
            }
            row {
                ListRow(
                    headline = tr("obd.test"),
                    support = controller.progress ?: tr("obd.test.support"),
                    leadingIcon = R.drawable.ic_ms_speed,
                    enabled = controller.phase != CarObdController.Phase.SURVEYING,
                    onClick = controller::requestSurvey,
                )
            }
            row {
                ListRow(
                    headline = tr("obd.forget"),
                    leadingIcon = R.drawable.ic_ms_close,
                    onClick = { found.clear(); controller.forget() },
                )
            }
        }
    }

    controller.survey?.let { SurveyResult(it) }

    if (controller.phase == CarObdController.Phase.LIVE) {
        SectionHeader(tr("obd.section.live"))
        SettingsGroup {
            row {
                val live = controller.live
                if (live.isEmpty()) {
                    ListRow(headline = tr("obd.live.empty"))
                } else {
                    KeyValueList(live.map { readingName(it) to it.text })
                }
            }
        }
    }
}

@Composable
private fun SurveyResult(result: ObdSurveyResult) {
    SectionHeader(tr("obd.section.result"))
    if (!result.ok) {
        Banner(BannerKind.ERR, tr("obd.result.failed"), body = result.error, modifier = Modifier.padding(horizontal = Space.s4))
        Spacer(Modifier.height(Space.s3))
    }
    val yes = tr("obd.result.yes")
    val no = tr("obd.result.no")
    val entries = buildList {
        result.protocol?.let { add(tr("obd.result.protocol") to it.description) }
        (result.adapterDescription ?: result.adapter)?.let { add(tr("obd.result.adapter") to it) }
        result.voltage?.let { add(tr("obd.result.battery") to String.format(Locale("pt", "BR"), "%.1f V", it)) }
        add(tr("obd.result.supported") to tr("obd.result.supported.value", "count" to result.supported.size))
        result.readsPerSecond?.let {
            add(tr("obd.result.speed") to tr("obd.result.speed.value", "value" to String.format(Locale("pt", "BR"), "%.1f", it)))
        }
        add(tr("obd.result.multi") to if (result.multiPidWorks) yes else no)
        result.monitor?.let { add(tr("obd.result.mil") to if (it.milOn) tr("obd.result.mil.on") else tr("obd.result.mil.off")) }
        add(tr("obd.result.dtcs") to dtcText(result.storedDtcs))
        add(tr("obd.result.pending") to dtcText(result.pendingDtcs))
        result.vehicleInfo["vin"]?.let { add(tr("obd.result.vin") to it) }
    }
    SettingsGroup {
        row { KeyValueList(entries) }
        if (result.supported.isNotEmpty()) {
            row {
                ListRow(
                    headline = tr("obd.result.list"),
                    support = result.supported.sorted().mapNotNull { ObdPids.get(it)?.namePt }.joinToString(", "),
                )
            }
        }
        row {
            Text(
                tr("obd.result.export"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(Space.s4),
            )
        }
    }
}

@Composable
private fun phaseText(phase: CarObdController.Phase): String = when (phase) {
    CarObdController.Phase.OFF -> tr("obd.phase.off")
    CarObdController.Phase.CONNECTING -> tr("obd.phase.connecting")
    CarObdController.Phase.SURVEYING -> tr("obd.phase.surveying")
    CarObdController.Phase.LIVE -> tr("obd.phase.live")
    CarObdController.Phase.RETRYING -> tr("obd.phase.retrying")
}

private fun dtcText(codes: List<com.shilapi.xcertplay.obd.Dtc>?): String = when {
    codes == null -> tr("obd.result.unread")
    codes.isEmpty() -> tr("obd.result.none")
    else -> codes.joinToString("\n") { dtc -> dtc.description?.let { "${dtc.code} · $it" } ?: dtc.code }
}

private fun readingName(reading: ObdReading): String =
    if (reading.pid < 0) tr("obd.result.battery") else ObdPids.get(reading.pid)?.namePt ?: "PID %02X".format(reading.pid)
