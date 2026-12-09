package com.shilapi.xcertplay.ui.dash.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shilapi.xcertplay.ui.car.CarFormat
import com.shilapi.xcertplay.ui.dash.DashColors
import com.shilapi.xcertplay.ui.dash.DashFonts
import com.shilapi.xcertplay.ui.dash.DashIcon
import com.shilapi.xcertplay.ui.dash.DashText
import com.shilapi.xcertplay.ui.dash.Gap
import com.shilapi.xcertplay.ui.dash.LocalDashMetrics
import com.shilapi.xcertplay.ui.dash.PillStyle
import com.shilapi.xcertplay.ui.dash.Rule
import com.shilapi.xcertplay.ui.dash.lucide
import com.shilapi.xcertplay.ui.i18n.tr
import java.util.Locale

/*
 * Pieces the Ajustes and Diagnóstico screens share that the kit does not have (yet): a pill with
 * the mockups' own padding and size, the ± stepper, the switch, the label-value row of the
 * adapter details, and the big keypad sheet. Internal to the module, so Diagnóstico uses them too.
 */

/** Lucide icons of the Ajustes and Diagnóstico mockups. */
internal object SettingsIcons {
    val bluetooth by lazy { lucide("""<path d="m7 7 10 10-5 5V2l5 5L7 17"/>""") }
    val gps by lazy {
        lucide("""<path d="M13 7 9 3 5 7l4 4"/><path d="m17 11 4 4-4 4-4-4"/><path d="m8 12 4 4 6-6-4-4z"/><path d="M16 8l3-3"/><path d="M9 21a6 6 0 0 0-6-6"/>""")
    }
    val alerts by lazy {
        lucide("""<path d="M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"/><path d="M12 9v4"/><path d="M12 17h.01"/>""")
    }
    val alertsBold by lazy {
        lucide("""<path d="M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"/><path d="M12 9v4"/><path d="M12 17h.01"/>""", 2.2f)
    }
    val car by lazy {
        lucide("""<path d="M5 17h14v-5l-2-5H7l-2 5z"/><path d="M3 12h18"/><circle cx="7.5" cy="17.5" r="1.5"/><circle cx="16.5" cy="17.5" r="1.5"/>""")
    }
    val download by lazy { lucide("""<path d="M12 3v12"/><path d="m7 10 5 5 5-5"/><path d="M5 21h14"/>""") }
    val downloadBold by lazy { lucide("""<path d="M12 3v12"/><path d="m7 10 5 5 5-5"/><path d="M5 21h14"/>""", 2.1f) }
    val stick by lazy {
        lucide("""<rect x="7" y="2.5" width="10" height="8" rx="1.5"/><path d="M10.5 5.5h.01M13.5 5.5h.01"/><path d="M12 10.5v5a4 4 0 0 1-4 4H5"/>""")
    }
    val system by lazy { lucide("""<rect width="14" height="20" x="5" y="2" rx="2" ry="2"/><path d="M12 18h.01"/>""") }
    val refresh by lazy {
        lucide("""<path d="M3 12a9 9 0 0 1 15.5-6.2L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-15.5 6.2L3 16"/><path d="M3 21v-5h5"/>""", 2.1f)
    }
    val minus by lazy { lucide("""<path d="M5 12h14"/>""") }
    val plus by lazy { lucide("""<path d="M12 5v14"/><path d="M5 12h14"/>""") }
    val check by lazy { lucide("""<path d="M20 6 9 17l-5-5"/>""", 2.4f) }
    val checkButton by lazy { lucide("""<path d="M20 6 9 17l-5-5"/>""", 2.1f) }
    val cross by lazy { lucide("""<path d="M18 6 6 18"/><path d="m6 6 12 12"/>""", 2.4f) }
    val circle by lazy { lucide("""<circle cx="12" cy="12" r="9"/>""", 2f) }
    /** Lucide "cpu": the engine computer. */
    val chip by lazy {
        lucide(
            """<rect width="16" height="16" x="4" y="4" rx="2"/><rect width="6" height="6" x="9" y="9" rx="1"/>""" +
                """<path d="M15 2v2"/><path d="M15 20v2"/><path d="M2 15h2"/><path d="M2 9h2"/><path d="M20 15h2"/><path d="M20 9h2"/><path d="M9 2v2"/><path d="M9 20v2"/>""",
        )
    }
    val fileText by lazy {
        lucide("""<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><path d="M14 2v6h6"/><path d="M8 13h8"/><path d="M8 17h6"/>""", 2.1f)
    }
    val trash by lazy { lucide("""<path d="M3 6h18"/><path d="M8 6V4h8v2"/><path d="M19 6l-1 14H6L5 6"/>""") }
    val trashBold by lazy { lucide("""<path d="M3 6h18"/><path d="M8 6V4h8v2"/><path d="M19 6l-1 14H6L5 6"/>""", 2.1f) }
    val backspace by lazy {
        lucide("""<path d="M21 4H8l-7 8 7 8h13a2 2 0 0 0 2-2V6a2 2 0 0 0-2-2z"/><path d="m18 9-6 6"/><path d="m12 9 6 6"/>""", 1.8f)
    }
    val gauge by lazy { lucide("""<path d="m12 14 4-4"/><path d="M3.34 19a10 10 0 1 1 17.32 0"/>""", 2.1f) }
}

/**
 * The mockups' pill with their own measures: [height] 64 or 72, [padding] 14–30 px, [fontSize]
 * 18–22 px. The kit's PillButton fixes the padding at 32 px, which makes "Reconectar" and the
 * GPS buttons wider than drawn. [color] overrides the text colour of a GHOST pill ("Apagar códigos…").
 */
@Composable
internal fun Pill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: PillStyle = PillStyle.OUTLINE,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Int = 64,
    fontSize: Float = 18f,
    padding: Int = 18,
    width: Int? = null,
    color: Color? = null,
) {
    val m = LocalDashMetrics.current
    val (bg, fg0, ring) = when (style) {
        PillStyle.PRIMARY -> Triple(DashColors.Ink, DashColors.Ground, Color.Transparent)
        PillStyle.OUTLINE -> Triple(Color.Transparent, DashColors.Ink, DashColors.ButtonRing)
        PillStyle.GHOST -> Triple(Color.Transparent, DashColors.Muted, Color.Transparent)
        PillStyle.DANGER -> Triple(Color.Transparent, DashColors.Critical, DashColors.Critical)
    }
    val fg = color ?: fg0
    val shape = RoundedCornerShape(50)
    Row(
        modifier
            .height(maxOf(m.d(height), 64.dp))
            .then(if (width != null) Modifier.width(m.d(width)) else Modifier)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(shape)
            .background(bg, shape)
            .then(if (ring != Color.Transparent) Modifier.border(1.5.dp, ring, shape) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = m.d(padding)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            DashIcon(icon, fg, px = 24)
            Spacer(Modifier.width(m.d(12)))
        }
        BasicText(text, style = DashText.body(fontSize, fg, FontWeight.SemiBold, line = 1.2f), maxLines = 1, softWrap = false)
    }
}

/** A caps label with its own tracking (the kit's Kicker is fixed at 0.14em and 15 px). */
@Composable
internal fun Caps(text: String, modifier: Modifier = Modifier, color: Color = DashColors.Muted, size: Float = 15f, tracking: Float = 0.14f) {
    val m = LocalDashMetrics.current
    BasicText(
        text.uppercase(Locale.forLanguageTag("pt-BR")),
        style = DashText.style(size, DashFonts.Inter, color, FontWeight.SemiBold, 1.2f, tracking = tracking, m = m),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Visible,
        modifier = modifier,
    )
}

/** Inter text at [size] px. */
@Composable
internal fun Body(
    text: String,
    modifier: Modifier = Modifier,
    size: Float = 17f,
    color: Color = DashColors.Muted,
    weight: FontWeight = FontWeight.Normal,
    line: Float = 1.35f,
    maxLines: Int = Int.MAX_VALUE,
) {
    BasicText(text, style = DashText.body(size, color, weight, line), modifier = modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** A Fraunces title or number. */
@Composable
internal fun Serif(text: String, size: Float, modifier: Modifier = Modifier, color: Color = DashColors.Ink, line: Float = 1.15f, maxLines: Int = Int.MAX_VALUE) {
    BasicText(text, style = DashText.serif(size, color, line), modifier = modifier, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** The adapter details row: a 1 px rule, the label at 16 px and the value in Fraunces 18 px (40 px a row). */
@Composable
internal fun DetailRow(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = DashColors.Ink) {
    val m = LocalDashMetrics.current
    Column(modifier.fillMaxWidth()) {
        Rule()
        Row(Modifier.fillMaxWidth().padding(vertical = m.d(8)), verticalAlignment = Alignment.CenterVertically) {
            BasicText(label, style = DashText.body(16f, DashColors.Muted, line = 1.3f), maxLines = 1, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(m.d(12)))
            BasicText(value, style = DashText.serif(18f, valueColor, line = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A row of the "what works" lists: a check (or cross) and a sentence. */
@Composable
internal fun CheckLine(
    text: String,
    modifier: Modifier = Modifier,
    ok: Boolean = true,
    size: Float = 16f,
    iconPx: Int = 18,
    gap: Int = 10,
    color: Color = if (ok) DashColors.Ink else DashColors.Muted,
    iconTop: Int = 2,
) {
    val m = LocalDashMetrics.current
    Row(modifier, verticalAlignment = Alignment.Top) {
        DashIcon(
            if (ok) SettingsIcons.check else SettingsIcons.cross,
            if (ok) DashColors.Ok else DashColors.Muted,
            px = iconPx,
            modifier = Modifier.padding(top = m.d(iconTop)),
        )
        Spacer(Modifier.width(m.d(gap)))
        BasicText(text, style = DashText.body(size, color, line = 1.35f))
    }
}

/** A dot of [color] and a sentence: the bullets of Novidades. */
@Composable
internal fun BulletLine(text: String, modifier: Modifier = Modifier, size: Float = 18f) {
    val m = LocalDashMetrics.current
    Row(modifier.height(m.d(30)), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(m.d(6)).background(DashColors.Accent, CircleShape))
        Spacer(Modifier.width(m.d(12)))
        BasicText(text, style = DashText.body(size, DashColors.Ink, line = 1.3f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The 56 px ringed ± button of the thresholds; its touch area is 64 px, as the plan asks. */
@Composable
internal fun StepButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val m = LocalDashMetrics.current
    Box(Modifier.size(m.d(56)), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(m.d(56))
                .alpha(if (enabled) 1f else 0.35f)
                .border(1.5.dp, DashColors.Ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) { DashIcon(icon, DashColors.Ink, px = 22) }
        // A 64 px hit area centred on the 56 px circle, spilling 4 px over the gaps around it.
        Box(
            Modifier
                .requiredSize(m.d(64))
                .clip(CircleShape)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
        )
    }
}

/** The 96 × 56 switch of Ajustes 4. */
@Composable
internal fun DashSwitch(checked: Boolean, description: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val m = LocalDashMetrics.current
    val shape = RoundedCornerShape(50)
    Box(
        Modifier
            .size(m.d(96), m.d(56))
            .alpha(if (enabled) 1f else 0.5f)
            .clip(shape)
            .background(if (checked) DashColors.Raised else Color.Transparent, shape)
            .border(1.5.dp, if (checked) DashColors.Accent else DashColors.Ring, shape)
            .clickable(enabled = enabled, role = Role.Switch) { onChange(!checked) }
            .semantics { contentDescription = description },
    ) {
        Box(
            Modifier
                .offset(m.d(if (checked) 47 else 7), m.d(7))
                .size(m.d(40))
                .background(if (checked) DashColors.Accent else DashColors.ButtonRing, CircleShape),
        )
    }
}

/** A thin dashed horizontal line, for chart references. */
@Composable
internal fun DashedLine(modifier: Modifier, color: Color = DashColors.Rule) {
    val m = LocalDashMetrics.current
    Canvas(modifier) {
        drawLine(
            color,
            androidx.compose.ui.geometry.Offset(0f, size.height / 2),
            androidx.compose.ui.geometry.Offset(size.width, size.height / 2),
            strokeWidth = 1.dp.toPx(),
            pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3f * m.k * density, 4f * m.k * density)),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// The big keypad (Abastecer 3's language), for the odometer and the maintenance items
// ---------------------------------------------------------------------------------------------

/** One number the keypad edits; the text stays as typed ("84312") until saved. */
internal class KeypadEntry(
    val key: String,
    val label: String,
    initial: String = "",
    val decimals: Boolean = false,
    val suffix: String? = null,
    val optional: Boolean = false,
    val range: ClosedFloatingPointRange<Double> = 0.0..Double.MAX_VALUE,
) {
    var text by mutableStateOf(initial)
    val value: Double? get() = CarFormat.parse(text)
    val valid: Boolean get() = if (text.isBlank()) optional else value?.let { it in range } == true
}

/**
 * A full-screen form with the 3 × 4 keypad of Abastecer 3 on the right: the fields on the left,
 * "Cancelar" at the bottom left and the light "Salvar" at the bottom right. Swallows every touch
 * so nothing under it reacts.
 */
@Composable
internal fun KeypadSheet(
    kicker: String,
    title: String,
    fields: List<KeypadEntry>,
    note: String?,
    saveLabel: String,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    val m = LocalDashMetrics.current
    var focused by remember { mutableStateOf(fields.firstOrNull()?.key) }
    val current = fields.firstOrNull { it.key == focused }
    Box(
        Modifier
            .fillMaxSize()
            .background(DashColors.Ground)
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Column(Modifier.offset(m.d(40), m.d(28)).width(m.d(480))) {
            Caps(kicker)
            Gap(6)
            Serif(title, 34f, maxLines = 2)
            Gap(22)
            fields.forEach { field ->
                KeypadFieldBox(field, selected = field.key == focused) { focused = field.key }
                Gap(14)
            }
            if (note != null) Body(note, size = 16f, line = 1.4f)
        }
        Pill(
            tr("dash.settings.keypad.cancel"), onCancel, Modifier.offset(m.d(40), m.d(440)),
            style = PillStyle.GHOST, fontSize = 20f, padding = 20,
        )
        Keypad(decimals = current?.decimals == true, modifier = Modifier.offset(m.d(548), m.d(28))) { key ->
            val field = current ?: return@Keypad
            field.text = when (key) {
                KEY_BACK -> field.text.dropLast(1)
                "," -> if (field.text.contains(',')) field.text else field.text.ifEmpty { "0" } + ","
                else -> if (field.text.length >= 9) field.text else field.text + key
            }
        }
        Pill(
            saveLabel, onSave, Modifier.offset(m.d(684), m.d(440)),
            style = PillStyle.PRIMARY, icon = SettingsIcons.checkButton, enabled = fields.all { it.valid },
            height = 72, fontSize = 22f, padding = 30, width = 300,
        )
    }
}

@Composable
private fun KeypadFieldBox(field: KeypadEntry, selected: Boolean, onClick: () -> Unit) {
    val m = LocalDashMetrics.current
    val error = field.text.isNotBlank() && !field.valid
    val shape = RoundedCornerShape(m.d(14))
    Column {
        Body(field.label + if (field.optional) " " + tr("dash.settings.keypad.optional") else "", size = 15f, line = 1.3f)
        Gap(6)
        Row(
            Modifier
                .width(m.d(300))
                .height(m.d(72))
                .clip(shape)
                .background(DashColors.Panel, shape)
                .border(if (selected) 2.dp else 1.5.dp, if (error) DashColors.Critical else if (selected) DashColors.Accent else DashColors.Ring, shape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = m.d(14)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                field.text.ifEmpty { if (selected) "" else "—" },
                style = DashText.serif(30f, if (error) DashColors.Critical else DashColors.Ink, line = 1.1f),
                maxLines = 1,
            )
            if (selected) Box(Modifier.padding(start = m.d(4)).width(2.dp).height(m.d(30)).background(DashColors.Accent))
            Spacer(Modifier.weight(1f))
            field.suffix?.let { BasicText(it, style = DashText.body(17f, DashColors.Muted, line = 1.2f)) }
        }
    }
}

private const val KEY_BACK = "back"

@Composable
private fun Keypad(decimals: Boolean, modifier: Modifier, onKey: (String) -> Unit) {
    val m = LocalDashMetrics.current
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(",", "0", KEY_BACK))
    Column(modifier, verticalArrangement = Arrangement.spacedBy(m.d(10))) {
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(m.d(14))) {
                for (key in row) {
                    val shape = RoundedCornerShape(m.d(16))
                    val visible = key != "," || decimals
                    Box(
                        Modifier
                            .size(m.d(136), m.d(90))
                            .alpha(if (visible) 1f else 0f)
                            .clip(shape)
                            .background(DashColors.Panel, shape)
                            .border(1.dp, DashColors.Rule, shape)
                            .clickable(enabled = visible, role = Role.Button) { onKey(key) }
                            .then(if (key == KEY_BACK) Modifier.semantics { contentDescription = tr("dash.settings.keypad.erase") } else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (key == KEY_BACK) DashIcon(SettingsIcons.backspace, DashColors.Ink, px = 32)
                        else BasicText(key, style = DashText.serif(40f, line = 1f))
                    }
                }
            }
        }
    }
}

/** A light status line under a block: a live dot and a sentence. */
@Composable
internal fun LiveLine(text: String, modifier: Modifier = Modifier, color: Color = DashColors.Ink, dot: Color = DashColors.Accent, size: Float = 16f) {
    val m = LocalDashMetrics.current
    Row(modifier.heightIn(min = m.d(24)), verticalAlignment = Alignment.CenterVertically) {
        com.shilapi.xcertplay.ui.dash.LiveDot(dot, px = 9)
        Spacer(Modifier.width(m.d(12)))
        BasicText(text, style = DashText.body(size, color, line = 1.3f))
    }
}
