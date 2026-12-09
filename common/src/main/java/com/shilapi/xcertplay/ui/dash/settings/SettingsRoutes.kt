package com.shilapi.xcertplay.ui.dash.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.shilapi.xcertplay.car.ObdAdapterFinder
import com.shilapi.xcertplay.car.UsbStickSync
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashHeader
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup
import com.shilapi.xcertplay.ui.dash.DashRoute
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.SettingsSection
import com.shilapi.xcertplay.ui.dash.VerticalRule
import com.shilapi.xcertplay.ui.dash.isParked
import com.shilapi.xcertplay.ui.i18n.tr

/** Host callbacks the Ajustes screens need; add members with default bodies. */
interface SettingsActions {
    /** The app's original settings (CarPlay connection, display, audio…), kept as one entry of Ajustes. */
    fun openLegacySettings() {}

    /**
     * Asks Android for runtime permissions: Bluetooth scan/connect (or fine location before
     * Android 12) to find the adapter, fine location for the GPS test. The screens re-check on
     * their own, so the host only has to launch the request.
     */
    fun requestPermissions(permissions: List<String>) {}

    /** One line in the session log (pairing, GPS test, NMEA recording), like the host's appendLog. */
    fun log(line: String) {}

    /**
     * The host's adapter finder, so pairing started here is the same one the old settings use
     * and outlives this screen. Null makes the screen build its own.
     */
    fun adapterFinder(): ObdAdapterFinder? = null

    /** "Exportar log": the system picker that saves the session log (the host's launchLogExport). */
    fun exportLog() {}

    /** Asks for access to the USB stick (the host's requestStickAccess). */
    fun requestStickAccess() {}

    /**
     * "Instalar agora" on Ajustes 5: the screen promises "Antes de instalar, o app faz backup no
     * pendrive", so copy to the stick first (a forced [UsbStickSync.check]), then open the system
     * installer for [offer] (the host's installFromStick).
     */
    fun installUpdate(offer: UsbStickSync.ApkOffer) {}
}

/** Ajustes 1–5 and the rest of its menu. Owned by the settings/diagnostics group. */
object SettingsRoutes {
    @Composable
    fun Settings(env: DashEnv, section: SettingsSection) {
        SettingsScaffold(
            section = section,
            parked = env.isParked(),
            onBack = env.nav::back,
            onSection = { env.nav.replace(DashRoute.Settings(it)) },
            onLegacy = env.settings::openLegacySettings,
        ) {
            when (section) {
                SettingsSection.ADAPTER -> AdapterSection(env)
                SettingsSection.GPS -> GpsSection(env)
                SettingsSection.ALERTS -> AlertsSection(env)
                SettingsSection.CAR -> CarSection(env)
                SettingsSection.UPDATES -> UpdatesSection(env)
                SettingsSection.DATA -> DataSection(env)
            }
        }
    }
}

/** The menu of Ajustes, in the mockups' order, plus the way back to the original settings. */
private enum class MenuEntry(val section: SettingsSection?, val key: String) {
    ADAPTER(SettingsSection.ADAPTER, "dash.settings.menu.adapter"),
    GPS(SettingsSection.GPS, "dash.settings.menu.gps"),
    ALERTS(SettingsSection.ALERTS, "dash.settings.menu.alerts"),
    CAR(SettingsSection.CAR, "dash.settings.menu.car"),
    UPDATES(SettingsSection.UPDATES, "dash.settings.menu.updates"),
    DATA(SettingsSection.DATA, "dash.settings.menu.data"),
    LEGACY(null, "dash.settings.menu.legacy");

    val icon: ImageVector
        get() = when (this) {
            ADAPTER -> SettingsIcons.bluetooth
            GPS -> SettingsIcons.gps
            ALERTS -> SettingsIcons.alerts
            CAR -> SettingsIcons.car
            UPDATES -> SettingsIcons.download
            DATA -> SettingsIcons.stick
            LEGACY -> SettingsIcons.system
        }
}

/**
 * The frame every Ajustes section shares: the header ("CONFIGURAÇÕES / Ajustes", state badge,
 * clock), the menu on the left and its rule at x 280. [content] fills the whole screen and is
 * drawn last, so a section places its columns at x 312 / y 124 and can cover everything with a
 * keypad.
 */
@Composable
internal fun SettingsScaffold(
    section: SettingsSection,
    parked: Boolean,
    onBack: () -> Unit,
    onSection: (SettingsSection) -> Unit,
    onLegacy: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        DashHeader(
            kicker = tr("dash.settings.kicker"),
            title = tr("dash.settings.title"),
            onBack = onBack,
            backDescription = tr("dash.settings.back"),
            badge = if (parked) tr("dash.settings.parked") else tr("dash.settings.moving"),
            badgeDot = if (parked) DashColors.Ok else DashColors.Warn,
        )
        Column(Modifier.offset(m.d(24), m.d(120)).width(m.d(240)), verticalArrangement = Arrangement.spacedBy(m.d(4))) {
            for (entry in MenuEntry.entries) {
                MenuItem(entry, selected = entry.section == section) {
                    if (entry.section == null) onLegacy() else if (entry.section != section) onSection(entry.section)
                }
            }
        }
        VerticalRule(Modifier.offset(m.d(280), m.d(120)).height(m.d(440)))
        content()
    }
}

@Composable
private fun MenuItem(entry: MenuEntry, selected: Boolean, onClick: () -> Unit) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(m.d(14))
    Box(
        Modifier
            .width(m.d(240))
            .height(m.d(64))
            .clip(shape)
            .background(if (selected) DashColors.Raised else androidx.compose.ui.graphics.Color.Transparent, shape)
            .clickable(role = Role.Tab, onClick = onClick),
    ) {
        if (selected) Box(Modifier.width(m.d(4)).fillMaxHeight().background(DashColors.Accent))
        Row(
            Modifier.fillMaxSize().padding(start = m.d(if (selected) 22 else 18), end = m.d(12)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DashIcon(entry.icon, if (selected) DashColors.Ink else DashColors.Muted, px = 22)
            Spacer(Modifier.width(m.d(14)))
            BasicText(
                tr(entry.key),
                style = DashText.body(18f, if (selected) DashColors.Ink else DashColors.Muted, if (selected) FontWeight.SemiBold else FontWeight.Normal, line = 1.2f),
                maxLines = 1,
            )
        }
    }
}

/** Every Ajustes screen and state with sample data, as `--es dash_preview <name>`. */
object SettingsPreviews : DashPreviewGroup {
    override val names: List<String> = listOf(
        "settings.pair.plug", "settings.pair", "settings.pair.talking", "settings.pair.failed", "settings.adapter",
        "settings.gps", "settings.gps.ok", "settings.alerts", "settings.car", "settings.car.odometer",
        "settings.updates", "settings.updates.none", "settings.data",
    )

    @Composable
    override fun Content(name: String, env: DashEnv) {
        val section = when {
            name.startsWith("settings.pair") || name == "settings.adapter" -> SettingsSection.ADAPTER
            name.startsWith("settings.gps") -> SettingsSection.GPS
            name == "settings.alerts" -> SettingsSection.ALERTS
            name.startsWith("settings.car") -> SettingsSection.CAR
            name.startsWith("settings.updates") -> SettingsSection.UPDATES
            else -> SettingsSection.DATA
        }
        SettingsScaffold(section, parked = true, onBack = {}, onSection = {}, onLegacy = {}) {
            when (name) {
                "settings.pair.plug" -> AdapterContent(AdapterUi.Plug(simulator = false), AdapterCallbacks())
                "settings.pair" -> AdapterContent(SettingsSamples.choose, AdapterCallbacks())
                "settings.pair.talking" -> AdapterContent(AdapterUi.Talking(SettingsSamples.TALKING_PROGRESS), AdapterCallbacks())
                "settings.pair.failed" -> AdapterContent(AdapterUi.Failed(tr("dash.settings.adapter.failed.ecu")), AdapterCallbacks())
                "settings.adapter" -> AdapterContent(SettingsSamples.connected, AdapterCallbacks())
                "settings.gps" -> GpsContent(SettingsSamples.gpsNoFix, GpsCallbacks())
                "settings.gps.ok" -> GpsContent(SettingsSamples.gpsOk, GpsCallbacks())
                "settings.alerts" -> AlertsContent(SettingsSamples.limits, SettingsSamples.learned, onChange = {})
                "settings.car" -> CarContent(SettingsSamples.car, CarCallbacks())
                "settings.car.odometer" -> {
                    CarContent(SettingsSamples.car, CarCallbacks())
                    OdometerSheet(SettingsSamples.car.odometerKm, onCancel = {}, onSave = {})
                }
                "settings.updates" -> UpdatesContent(SettingsSamples.updateOffer, UpdatesCallbacks())
                "settings.updates.none" -> UpdatesContent(SettingsSamples.updateNone, UpdatesCallbacks())
                else -> DataContent(SettingsSamples.data, DataCallbacks())
            }
        }
    }
}
