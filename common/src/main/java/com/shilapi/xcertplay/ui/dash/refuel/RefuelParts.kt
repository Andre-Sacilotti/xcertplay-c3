package com.shilapi.xcertplay.ui.dash.refuel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.HGap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.alerts.CssText
import com.shilapi.xcertplay.ui.dash.lucide
import com.shilapi.xcertplay.ui.i18n.tr

internal object RefuelIcons {
    val backspace by lazy {
        lucide("""<path d="M21 4H8l-7 8 7 8h13a2 2 0 0 0 2-2V6a2 2 0 0 0-2-2z"/><path d="m18 9-6 6"/><path d="m12 9 6 6"/>""", 1.8f)
    }
    val check by lazy { lucide("""<path d="M20 6 9 17l-5-5"/>""", 2.1f) }
    val checkBold by lazy { lucide("""<path d="M20 6 9 17l-5-5"/>""", 2.4f) }
    val info by lazy { lucide("""<circle cx="12" cy="12" r="9"/><path d="M12 11v5"/><path d="M12 8h.01"/>""") }
}

/**
 * The big keypad (Abastecer 3): 1–9, comma, 0 and backspace in Fraunces 40 px on 16 px
 * rounded keys. [keyWidth] × [keyHeight] px, [gapX] / [gapY] between them. Kit candidate.
 */
@Composable
internal fun BigKeypad(
    onKey: (String) -> Unit,
    modifier: Modifier = Modifier,
    keyWidth: Int = 136,
    keyHeight: Int = 90,
    gapX: Int = 14,
    gapY: Int = 10,
) {
    val m = LocalDashMetrics.current
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(",", "0", KEY_BACK))
    Column(modifier.semantics { contentDescription = tr("dash.refuel.keypad") }, verticalArrangement = Arrangement.spacedBy(m.d(gapY))) {
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(gapX))) {
                for (key in row) {
                    val shape = RoundedCornerShape(m.d(16))
                    Box(
                        Modifier
                            .size(m.d(keyWidth), m.d(keyHeight))
                            .clip(shape)
                            .background(DashColors.Panel, shape)
                            .border(1.dp, DashColors.Rule, shape)
                            .clickable(role = Role.Button) { onKey(key) }
                            .then(if (key == KEY_BACK) Modifier.semantics { contentDescription = tr("dash.refuel.backspace") } else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (key == KEY_BACK) {
                            DashIcon(RefuelIcons.backspace, DashColors.Ink, px = 32)
                        } else {
                            CssText(key, style = DashText.serif(40f, line = 1f))
                        }
                    }
                }
            }
        }
    }
}

/**
 * A 72 px choice pill (fuel, "Completou o tanque?"): raised with a 2 px lavender ring when
 * chosen, a 1.5 px ring otherwise; an optional colour dot before the label.
 */
@Composable
internal fun ChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    widthPx: Int,
    dot: Color? = null,
    modifier: Modifier = Modifier,
) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .size(m.d(widthPx), m.d(72))
            .clip(shape)
            .background(if (selected) DashColors.Raised else Color.Transparent, shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) DashColors.Accent else DashColors.Ring, shape)
            .clickable(role = Role.RadioButton, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Box(Modifier.size(m.d(12)).background(dot, CircleShape))
            HGap(10)
        }
        BasicText(label, style = DashText.body(20f, if (selected) DashColors.Ink else DashColors.Muted, FontWeight.SemiBold, line = 1.2f), maxLines = 1)
    }
}

/**
 * A number field of the form and the calculator: a label above a rounded box with the value in
 * Fraunces; a 2 px lavender ring and a caret when focused; [suffix] ("calc.") after it. The
 * mockups' 1.5 px rings are 1 dp here: Chrome draws a 1.5 px border one device pixel wide at
 * density 1, Compose two.
 */
@Composable
internal fun NumberField(
    label: String,
    value: String,
    focused: Boolean,
    onClick: () -> Unit,
    widthPx: Int,
    heightPx: Int,
    valueSize: Float,
    modifier: Modifier = Modifier,
    prefix: String? = null,
    suffix: String? = null,
    valueColor: Color = DashColors.Ink,
    background: Color = DashColors.Panel,
    paddingPx: Int = 14,
    /** The mockups' input width: the caret and the suffix sit after it, not right after the digits. */
    valueWidthPx: Int? = null,
) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(m.d(14))
    Column(modifier.width(m.d(widthPx))) {
        BasicText(label, style = DashText.body(15f, DashColors.Muted, line = 1.3f), maxLines = 1, modifier = Modifier.height(m.d(20)))
        Row(
            Modifier
                .padding(top = m.d(6))
                .size(m.d(widthPx), m.d(heightPx))
                .clip(shape)
                .background(background, shape)
                .border(if (focused) 2.dp else 1.dp, if (focused) DashColors.Accent else DashColors.Ring, shape)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = label }
                .padding(horizontal = m.d(paddingPx)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (prefix != null) {
                BasicText(prefix, style = DashText.body(18f, DashColors.Muted, line = 1.2f), maxLines = 1)
                HGap(8)
            }
            CssText(
                value,
                style = DashText.serif(valueSize, valueColor, line = 1.1f),
                maxLines = 1,
                modifier = if (valueWidthPx != null) Modifier.width(m.d(valueWidthPx)) else Modifier,
            )
            if (focused) {
                HGap(if (value.isEmpty() || valueWidthPx != null) 0 else 4)
                // The caret: still, since only the live dot may move (plan rule 8).
                Box(Modifier.width(m.d(2)).height(m.d(valueSize.toInt())).background(DashColors.Accent))
            }
            if (suffix != null) {
                HGap(6)
                BasicText(suffix, style = DashText.body(14f, DashColors.Muted, line = 1.2f), maxLines = 1)
            }
        }
    }
}

/**
 * An outlined pill with the mockups' tighter 20 px side padding (the kit's [PillButton] pads 32),
 * for "Calibrei" beside the tyre reminder.
 */
@Composable
internal fun SlimPill(text: String, icon: ImageVector?, onClick: () -> Unit, heightPx: Int = 64, fontSize: Float = 18f) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .height(m.d(heightPx))
            .clip(shape)
            .border(1.dp, DashColors.ButtonRing, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = m.d(20)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            DashIcon(icon, DashColors.Ink, px = 24)
            HGap(12)
        }
        BasicText(text, style = DashText.body(fontSize, DashColors.Ink, FontWeight.SemiBold, line = 1.2f), maxLines = 1)
    }
}
