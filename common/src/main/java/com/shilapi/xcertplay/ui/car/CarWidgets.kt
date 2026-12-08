package com.shilapi.xcertplay.ui.car

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.obd.insight.CarAlert
import com.shilapi.xcertplay.ui.components.LvIcon
import com.shilapi.xcertplay.ui.components.tabular
import com.shilapi.xcertplay.ui.i18n.tr
import com.shilapi.xcertplay.ui.theme.Lavender
import com.shilapi.xcertplay.ui.theme.Radius
import com.shilapi.xcertplay.ui.theme.Space

/** Two to four big, mutually exclusive choices (fuel, full tank) sized for a finger in a car. */
@Composable
fun <T> ChoiceChips(options: List<Pair<T, String>>, selected: T, onSelected: (T) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .background(if (on) scheme.primary else Color.Transparent, RoundedCornerShape(Radius.lg))
                    .border(1.dp, if (on) scheme.primary else scheme.outline, RoundedCornerShape(Radius.lg))
                    .clickable { onSelected(value) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = MaterialTheme.typography.titleMedium, color = if (on) scheme.onPrimary else scheme.onSurface)
            }
        }
    }
}

/** One big number with its label: engine temperature, battery, consumption, tank. */
@Composable
fun RowScope.Tile(
    @DrawableRes icon: Int,
    label: String,
    value: String,
    detail: String? = null,
    level: AlertLevel? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val ext = Lavender.extended
    val (container, content) = when (level) {
        AlertLevel.CRITICAL -> scheme.errorContainer to scheme.onErrorContainer
        AlertLevel.WARNING -> ext.warningContainer to ext.onWarningContainer
        else -> scheme.surfaceContainer to scheme.onSurface
    }
    Column(
        Modifier
            .weight(1f)
            .background(container, RoundedCornerShape(Radius.lg))
            .padding(Space.s4),
        verticalArrangement = Arrangement.spacedBy(Space.s1),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
            LvIcon(icon, tint = content.copy(alpha = 0.8f), size = 20.dp)
            Text(label, style = MaterialTheme.typography.labelLarge, color = content.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(value, style = MaterialTheme.typography.headlineMedium.tabular, color = content, maxLines = 1)
        if (detail != null) {
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = content.copy(alpha = 0.8f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** An alert as a card: colour, icon and text all carry the severity, never colour alone. */
@Composable
fun AlertCard(alert: CarAlert, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val ext = Lavender.extended
    val (container, content, icon) = when (alert.level) {
        AlertLevel.CRITICAL -> Triple(scheme.errorContainer, scheme.onErrorContainer, R.drawable.ic_ms_error_fill)
        AlertLevel.WARNING -> Triple(ext.warningContainer, ext.onWarningContainer, R.drawable.ic_ms_warning_fill)
        AlertLevel.INFO -> Triple(scheme.secondaryContainer, scheme.onSecondaryContainer, R.drawable.ic_ms_info_fill)
    }
    Row(
        modifier
            .background(container, RoundedCornerShape(Radius.lg))
            .padding(start = Space.s4, top = Space.s3, bottom = Space.s3, end = Space.s2),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        LvIcon(icon, tint = content, size = 32.dp)
        Column(Modifier.weight(1f)) {
            Text(alert.title, style = MaterialTheme.typography.titleLarge, color = content)
            Text(alert.message, style = MaterialTheme.typography.bodyLarge, color = content)
        }
        TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 56.dp)) {
            Text(tr("car.alert.ok"), style = MaterialTheme.typography.titleMedium, color = content)
        }
    }
}
