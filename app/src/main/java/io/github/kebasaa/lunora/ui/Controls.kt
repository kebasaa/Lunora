package io.github.kebasaa.lunora.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.kebasaa.lunora.ui.theme.StageRem

/** A switch that shows exactly [value]; it stays off when turning it on fails, e.g. after a refused permission. */
@Composable
fun Toggle(title: String, value: Boolean, sub: String? = null, icon: ImageVector? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(value, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        icon?.let { IconTile(it, StageRem) }
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = if (icon != null) FontWeight.Medium else null)
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(value, null)
    }
}

/** A switch that keeps its own state, for settings that can always be changed. */
@Composable
fun SwitchRow(title: String, value: Boolean, sub: String? = null, onChange: (Boolean) -> Unit) {
    var v by remember(value) { mutableStateOf(value) }
    Toggle(title, v, sub) { v = it; onChange(it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choice(title: String, options: List<Pair<T, String>>, value: T, onChange: (T) -> Unit) {
    var v by remember(value) { mutableStateOf(value) }
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(title)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (k, l) -> FilterChip(v == k, { v = k; onChange(k) }, label = { Text(l) }) }
        }
    }
}

@Composable
fun MessageDialog(text: String?, onDismiss: () -> Unit) {
    if (text != null) AlertDialog(onDismissRequest = onDismiss, text = { Text(text) }, confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } })
}

/** Asks before [action] runs. */
class Confirm(val text: String, val action: () -> Unit)

@Composable
fun ConfirmDialog(confirm: Confirm?, onDismiss: () -> Unit) {
    if (confirm != null) AlertDialog(
        onDismissRequest = onDismiss, text = { Text(confirm.text) },
        confirmButton = { TextButton(onClick = { onDismiss(); confirm.action() }) { Text("Continue") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
