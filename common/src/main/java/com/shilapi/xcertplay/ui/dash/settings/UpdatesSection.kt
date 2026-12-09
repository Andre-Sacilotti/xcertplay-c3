package com.shilapi.xcertplay.ui.dash.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.dash.isParked
import com.shilapi.xcertplay.ui.i18n.tr

/** Ajustes 5: the running version and the build waiting on the stick, if any. */
internal data class UpdatesUi(
    val installed: String,
    val offer: OfferUi?,
    val stickAllowed: Boolean,
    val stickPresent: Boolean,
    val busy: Boolean,
    val parked: Boolean,
)

/** A `carplay-NOVO*.apk` that differs from the running build. [notes] are empty until a build ships them. */
internal data class OfferUi(val version: String?, val fileName: String, val sha256: String, val bytes: Long, val notes: List<String> = emptyList())

internal class UpdatesCallbacks(
    val install: () -> Unit = {},
    val later: () -> Unit = {},
    val check: () -> Unit = {},
    val allow: () -> Unit = {},
)

/** "carplay-NOVO-1.4.3.apk" → "1.4.3"; null when the name carries no version. */
internal fun versionInName(name: String): String? = Regex("""(\d+(?:\.\d+)+)""").find(name)?.value

@Composable
internal fun UpdatesSection(env: DashEnv) {
    val context = LocalContext.current
    val installed = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    val stick = env.stick
    val offer = stick?.offer
    val ui = UpdatesUi(
        installed = installed,
        offer = offer?.let { OfferUi(versionInName(it.name), it.name, it.sha256, it.bytes) },
        stickAllowed = stick?.treeUri != null,
        stickPresent = stick?.present == true,
        busy = stick?.busy == true,
        parked = env.isParked(),
    )
    UpdatesContent(
        ui,
        UpdatesCallbacks(
            install = { offer?.let(env.settings::installUpdate) },
            later = env.nav::back,
            check = { stick?.check(force = false) },
            allow = env.settings::requestStickAccess,
        ),
    )
}

@Composable
internal fun UpdatesContent(ui: UpdatesUi, callbacks: UpdatesCallbacks) {
    val m = LocalDashMetrics.current
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.offset(m.d(312), m.d(124)).width(m.d(660))) {
            Caps(tr("dash.settings.updates.kicker"))
            Gap(6)
            val offer = ui.offer
            if (offer == null) {
                Serif(tr("dash.settings.updates.current", "version" to ui.installed), 38f, line = 1.12f)
                Gap(10)
                Body(
                    when {
                        !ui.stickAllowed -> tr("dash.settings.updates.none.no_access")
                        ui.stickPresent -> tr("dash.settings.updates.none.present")
                        else -> tr("dash.settings.updates.none.absent")
                    },
                    size = 17f,
                )
                Gap(24)
                if (ui.stickAllowed) {
                    Pill(
                        if (ui.busy) tr("dash.settings.updates.checking") else tr("dash.settings.updates.check"),
                        callbacks.check, icon = SettingsIcons.refresh, enabled = !ui.busy, padding = 22, fontSize = 19f,
                    )
                } else {
                    Pill(tr("dash.settings.updates.allow"), callbacks.allow, style = PillStyle.PRIMARY, padding = 30, fontSize = 20f)
                }
                return@Column
            }
            Serif(
                offer.version?.let { tr("dash.settings.updates.ready", "version" to it) } ?: tr("dash.settings.updates.ready.unnamed"),
                38f, line = 1.12f, maxLines = 2,
            )
            Gap(10)
            Row(verticalAlignment = Alignment.CenterVertically) {
                DashIcon(SettingsIcons.check, DashColors.Ok, px = 20)
                Spacer(Modifier.width(m.d(10)))
                BasicText(
                    tr("dash.settings.updates.verified", "sha" to offer.sha256.take(12)),
                    style = DashText.body(16f, DashColors.Ink, line = 1.3f),
                    maxLines = 1,
                )
            }
            Gap(18)
            if (offer.notes.isNotEmpty()) {
                Caps(tr("dash.settings.updates.news"), size = 14f)
                Gap(8)
                for (note in offer.notes.take(3)) BulletLine(note)
            } else {
                Caps(tr("dash.settings.updates.on_stick"), size = 14f)
                Gap(8)
                Column(Modifier.width(m.d(480))) {
                    DetailRow(tr("dash.settings.updates.file"), offer.fileName)
                    DetailRow(tr("dash.settings.updates.size"), CarFormat.number(offer.bytes / 1_048_576.0, 1) + " MB")
                    DetailRow(tr("dash.settings.updates.installed"), ui.installed)
                    Rule()
                }
            }
            Gap(14)
            Body(tr("dash.settings.updates.note"), size = 16f, line = 1.4f)
            Gap(18)
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(12))) {
                Pill(
                    tr("dash.settings.updates.install"), callbacks.install, style = PillStyle.PRIMARY, icon = SettingsIcons.downloadBold,
                    enabled = ui.parked, height = 72, fontSize = 22f, padding = 30, width = 240,
                )
                Pill(tr("dash.settings.updates.later"), callbacks.later, height = 72, fontSize = 22f, padding = 30)
            }
        }
    }
}
