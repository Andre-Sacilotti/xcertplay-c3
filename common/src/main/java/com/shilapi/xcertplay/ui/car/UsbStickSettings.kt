package com.shilapi.xcertplay.ui.car

import androidx.compose.runtime.Composable
import com.shilapi.xcertplay.car.UsbStickSync
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.ui.components.ListRow
import com.shilapi.xcertplay.ui.components.SectionHeader
import com.shilapi.xcertplay.ui.components.SettingsGroup
import com.shilapi.xcertplay.ui.i18n.tr

/** Diagnostics rows for the USB stick: allow access once, then copies happen on their own. */
@Composable
fun UsbStickSettings(stick: UsbStickSync, onAllow: () -> Unit) {
    SectionHeader(tr("stick.section"))
    SettingsGroup {
        if (stick.treeUri == null) {
            row {
                ListRow(
                    headline = tr("stick.allow"),
                    support = tr("stick.allow.support"),
                    leadingIcon = R.drawable.ic_ms_usb,
                    onClick = onAllow,
                )
            }
        } else {
            row {
                ListRow(
                    headline = if (stick.busy) tr("stick.copying") else tr("stick.copy_now"),
                    support = listOfNotNull(
                        if (stick.present) tr("stick.present") else tr("stick.absent"),
                        stick.status,
                    ).joinToString("\n"),
                    leadingIcon = R.drawable.ic_ms_usb,
                    enabled = !stick.busy,
                    onClick = { stick.check(force = true) },
                )
            }
            row {
                ListRow(
                    headline = tr("stick.change"),
                    support = tr("stick.change.support"),
                    leadingIcon = R.drawable.ic_ms_refresh,
                    onClick = onAllow,
                )
            }
        }
    }
}
