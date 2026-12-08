package com.shilapi.xcertplay.ui.car

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.shilapi.xcertplay.ui.components.tabular
import com.shilapi.xcertplay.ui.i18n.tr
import com.shilapi.xcertplay.ui.theme.Radius
import com.shilapi.xcertplay.ui.theme.Space

/** One number the keypad edits. Text stays as typed ("42,5") until the form is saved. */
class KeypadField(
    val key: String,
    val label: String,
    initial: String = "",
    val decimals: Boolean = true,
    val suffix: String? = null,
    val optional: Boolean = false,
    val prefix: String? = null,
    val range: ClosedFloatingPointRange<Double> = 0.0..Double.MAX_VALUE,
) {
    var text by mutableStateOf(initial)
    val value: Double? get() = CarFormat.parse(text)
    val valid: Boolean get() = if (text.isBlank()) optional else value?.let { it in range } == true
}

/**
 * A full-screen form for a few numbers with a big on-screen keypad: the system keyboard covers
 * half of a 600 px screen and is fiddly in a car. [extra] goes above the fields (toggles).
 */
@Composable
fun KeypadForm(
    title: String,
    fields: List<KeypadField>,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    saveLabel: String = tr("common.save"),
    note: String? = null,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    var focused by remember { mutableStateOf(fields.firstOrNull()?.key) }
    val current = fields.firstOrNull { it.key == focused }
    val allValid = fields.all { it.valid }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(Space.s4)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 56.dp)) {
                        Text(tr("common.cancel"), style = MaterialTheme.typography.titleMedium)
                    }
                    Button(onClick = onSave, enabled = allValid, modifier = Modifier.heightIn(min = 56.dp).padding(start = Space.s2)) {
                        Text(saveLabel, style = MaterialTheme.typography.titleMedium)
                    }
                }
                Row(Modifier.fillMaxSize().padding(top = Space.s3), horizontalArrangement = Arrangement.spacedBy(Space.s6)) {
                    Column(
                        Modifier.weight(0.58f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(Space.s3),
                    ) {
                        extra()
                        fields.forEach { field ->
                            FieldBox(field, selected = field.key == focused) { focused = field.key }
                        }
                        if (note != null) {
                            Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Keypad(
                        decimals = current?.decimals ?: true,
                        modifier = Modifier.weight(0.42f).fillMaxHeight(),
                        onKey = { key ->
                            val field = current ?: return@Keypad
                            field.text = when (key) {
                                KEY_BACK -> field.text.dropLast(1)
                                KEY_CLEAR -> ""
                                "," -> if (field.text.contains(',')) field.text else field.text.ifEmpty { "0" } + ","
                                else -> if (field.text.length >= 9) field.text else field.text + key
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FieldBox(field: KeypadField, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val error = field.text.isNotBlank() && !field.valid
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .background(scheme.surfaceContainerHighest, RoundedCornerShape(Radius.md))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = when {
                    error -> scheme.error
                    selected -> scheme.primary
                    else -> scheme.outlineVariant
                },
                shape = RoundedCornerShape(Radius.md),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = Space.s4, vertical = Space.s2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            field.label + if (field.optional) " (${tr("car.optional")})" else "",
            style = MaterialTheme.typography.bodyLarge,
            color = if (selected) scheme.primary else scheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            (field.prefix?.let { "$it " } ?: "") + field.text.ifEmpty { "—" } + (field.suffix?.let { " $it" } ?: ""),
            style = MaterialTheme.typography.headlineSmall.tabular,
            fontWeight = FontWeight.Medium,
            color = if (error) scheme.error else scheme.onSurface,
        )
    }
}

@Composable
private fun Keypad(decimals: Boolean, modifier: Modifier, onKey: (String) -> Unit) {
    val rows = listOf(
        listOf("7", "8", "9"),
        listOf("4", "5", "6"),
        listOf("1", "2", "3"),
        listOf(if (decimals) "," else KEY_CLEAR, "0", KEY_BACK),
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.s2)) {
        rows.forEach { keys ->
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
                keys.forEach { key -> KeypadKey(key, onKey) }
            }
        }
    }
}

@Composable
private fun RowScope.KeypadKey(key: String, onKey: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .background(scheme.secondaryContainer, RoundedCornerShape(Radius.lg))
            .clickable { onKey(key) },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            when (key) {
                KEY_BACK -> "⌫"
                KEY_CLEAR -> "C"
                else -> key
            },
            style = MaterialTheme.typography.headlineMedium,
            color = scheme.onSecondaryContainer,
        )
    }
}

private const val KEY_BACK = "back"
private const val KEY_CLEAR = "clear"
