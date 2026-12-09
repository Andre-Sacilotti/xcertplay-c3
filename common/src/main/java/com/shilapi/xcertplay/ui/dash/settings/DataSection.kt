package com.shilapi.xcertplay.ui.dash.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.shilapi.xcertplay.AppTimeZone
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.dash.TabPills
import com.shilapi.xcertplay.ui.i18n.tr
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/** Dados e backup: the stick, the daily copies of the car data and the app's time zone. */
internal data class DataUi(
    val stickAllowed: Boolean,
    val stickPresent: Boolean,
    val busy: Boolean,
    /** The last copy to the stick: whether it worked, when, and why not. */
    val lastCopy: LastCopy?,
    val backupDays: Int,
    val lastBackupMillis: Long?,
    /** [AppTimeZone.MODE_AUTO], [AppTimeZone.MODE_SYSTEM] or a zone id. */
    val zoneMode: String,
    val appZone: String,
    val systemZone: String,
)

internal data class LastCopy(val ok: Boolean, val atMillis: Long?, val reason: String?)

internal class DataCallbacks(
    val save: () -> Unit = {},
    val exportLog: () -> Unit = {},
    val allow: () -> Unit = {},
    val zone: (String) -> Unit = {},
)

/** Reads UsbStickSync's status line: "ok 20261209-214700: …" or "falhou 20261209-214700: reason". */
internal fun parseCopyStatus(status: String?): LastCopy? {
    val text = status?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val ok = text.startsWith("ok ")
    val stamp = text.substringAfter(' ').substringBefore(':').trim()
    val at = runCatching { SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(stamp)?.time }.getOrNull()
    val reason = text.substringAfter(": ", "").takeIf { !ok && it.isNotBlank() }
    return LastCopy(ok, at, reason)
}

/** "UTC-3" for [zone] now. */
internal fun offsetLabel(zone: TimeZone): String {
    val minutes = zone.getOffset(System.currentTimeMillis()) / 60_000
    val sign = if (minutes < 0) "-" else "+"
    val h = abs(minutes) / 60
    val m = abs(minutes) % 60
    return if (m == 0) "UTC$sign$h" else "UTC$sign$h:%02d".format(m)
}

/** "hoje às 21:47", "ontem às 07:10", "em 02/12 às 18:30". */
internal fun whenText(millis: Long): String {
    val time = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(millis))
    val day = Calendar.getInstance().apply { timeInMillis = millis }
    val today = Calendar.getInstance()
    fun same(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    return when {
        same(day, today) -> tr("dash.settings.when.today", "time" to time)
        same(day, yesterday) -> tr("dash.settings.when.yesterday", "time" to time)
        else -> tr("dash.settings.when.date", "date" to SimpleDateFormat("dd/MM", Locale.ROOT).format(Date(millis)), "time" to time)
    }
}

@Composable
internal fun DataSection(env: DashEnv) {
    val context = LocalContext.current
    val stick = env.stick
    val backups = remember { env.insights?.backups().orEmpty() }
    // AppTimeZone is not Compose state: bump this after changing it.
    var zoneVersion by remember { mutableIntStateOf(0) }
    val mode = remember(zoneVersion) { AppTimeZone.mode(context) }
    val ui = DataUi(
        stickAllowed = stick?.treeUri != null,
        stickPresent = stick?.present == true,
        busy = stick?.busy == true,
        lastCopy = parseCopyStatus(stick?.status),
        backupDays = backups.size,
        lastBackupMillis = backups.firstOrNull()?.lastModified(),
        zoneMode = mode,
        appZone = remember(zoneVersion) { offsetLabel(TimeZone.getDefault()) },
        systemZone = remember(zoneVersion) { offsetLabel(AppTimeZone.systemZone) },
    )
    DataContent(
        ui,
        DataCallbacks(
            save = { stick?.check(force = true) },
            exportLog = env.settings::exportLog,
            allow = env.settings::requestStickAccess,
            zone = { next ->
                AppTimeZone.setMode(context, next)
                env.settings.log("time zone: mode $next, app ${offsetLabel(TimeZone.getDefault())}")
                zoneVersion++
            },
        ),
    )
}

@Composable
internal fun DataContent(ui: DataUi, callbacks: DataCallbacks) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.offset(m.d(312), m.d(124)).width(m.d(640))) {
            Caps(tr("dash.settings.data.stick"))
            Gap(6)
            Serif(
                when {
                    !ui.stickAllowed -> tr("dash.settings.data.stick.no_access")
                    ui.stickPresent -> tr("dash.settings.data.stick.present")
                    else -> tr("dash.settings.data.stick.absent")
                },
                32f,
            )
            Gap(8)
            if (!ui.stickAllowed) {
                Body(tr("dash.settings.data.stick.allow_body"), size = 17f)
            } else {
                val copy = ui.lastCopy
                Body(
                    when {
                        copy == null -> tr("dash.settings.data.copy.never")
                        copy.ok -> tr("dash.settings.data.copy.ok", "when" to (copy.atMillis?.let(::whenText) ?: "?"))
                        else -> tr("dash.settings.data.copy.failed", "when" to (copy.atMillis?.let(::whenText) ?: "?"), "reason" to (copy.reason ?: "?"))
                    },
                    size = 17f,
                    color = if (copy?.ok == false) DashColors.Warn else DashColors.Ink,
                    maxLines = 2,
                )
                Gap(4)
                Body(tr("dash.settings.data.copy.contents"), size = 15f, line = 1.4f)
            }
            Gap(16)
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(12))) {
                if (!ui.stickAllowed) {
                    Pill(tr("dash.settings.data.allow"), callbacks.allow, style = PillStyle.PRIMARY, padding = 26, fontSize = 19f)
                    Pill(tr("dash.settings.data.export_log"), callbacks.exportLog, style = PillStyle.GHOST, padding = 14)
                } else {
                    Pill(
                        if (ui.busy) tr("dash.settings.data.saving") else tr("dash.settings.data.save"),
                        callbacks.save, style = PillStyle.PRIMARY, enabled = ui.stickPresent && !ui.busy, padding = 24, fontSize = 19f,
                    )
                    Pill(tr("dash.settings.data.export_log"), callbacks.exportLog, padding = 20)
                    Pill(tr("dash.settings.data.change"), callbacks.allow, style = PillStyle.GHOST, padding = 12)
                }
            }
            Gap(22)
            Rule()
            Gap(16)
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(40))) {
                Column(Modifier.width(m.d(290))) {
                    Caps(tr("dash.settings.data.backups"), size = 14f)
                    Gap(6)
                    Serif(
                        if (ui.backupDays == 1) tr("dash.settings.data.backups.one") else tr("dash.settings.data.backups.count", "count" to ui.backupDays),
                        30f, maxLines = 1,
                    )
                    Gap(4)
                    Body(
                        (ui.lastBackupMillis?.let { tr("dash.settings.data.backups.last", "when" to whenText(it)) + " " } ?: "") +
                            tr("dash.settings.data.backups.note"),
                        size = 15f, line = 1.4f,
                    )
                }
                Column(Modifier.width(m.d(310))) {
                    Caps(tr("dash.settings.data.zone"), size = 14f)
                    Gap(6)
                    Body(
                        when (ui.zoneMode) {
                            AppTimeZone.MODE_AUTO -> tr("dash.settings.data.zone.auto_now", "zone" to ui.appZone)
                            AppTimeZone.MODE_SYSTEM -> tr("dash.settings.data.zone.system_now", "zone" to ui.appZone)
                            else -> tr("dash.settings.data.zone.fixed_now", "zone" to ui.appZone)
                        },
                        size = 17f, color = DashColors.Ink, maxLines = 1,
                    )
                    if (ui.zoneMode == AppTimeZone.MODE_AUTO && ui.appZone != ui.systemZone) {
                        Body(tr("dash.settings.data.zone.differs", "system" to ui.systemZone), size = 15f, line = 1.3f, maxLines = 1)
                    }
                    Gap(12)
                    TabPills(
                        listOf(AppTimeZone.MODE_AUTO to tr("dash.settings.data.zone.auto"), AppTimeZone.MODE_SYSTEM to tr("dash.settings.data.zone.system")),
                        ui.zoneMode,
                        callbacks.zone,
                    )
                }
            }
        }
    }
}
