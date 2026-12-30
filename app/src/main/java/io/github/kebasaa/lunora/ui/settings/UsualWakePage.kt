package io.github.kebasaa.lunora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.ui.Page
import io.github.kebasaa.lunora.ui.Section
import io.github.kebasaa.lunora.ui.TimeDialog
import io.github.kebasaa.lunora.ui.fmtMinutes
import io.github.kebasaa.lunora.widget.WidgetState
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** Days whose time is being chosen together, and the time to start from. */
private class DayPick(val title: String, val days: List<DayOfWeek>, val start: Int)

/** A wake-up time for each day of the week. The alarm screen suggests it; no alarm is set here. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UsualWakePage(onBack: () -> Unit) = Page("Usual wake-up times", onBack) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    val locale = Locale.getDefault()
    val week = remember { WeekFields.of(locale).firstDayOfWeek.let { first -> (0L..6L).map { first.plus(it) } } }
    val weekend = listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    var usual by remember { mutableStateOf(s.usualWake) }
    /** Times of days that were switched off on this page, in case they are switched on again. */
    var before by remember { mutableStateOf(emptyMap<DayOfWeek, Int>()) }
    var pick by remember { mutableStateOf<DayPick?>(null) }
    fun save(v: Map<DayOfWeek, Int>) { usual = v; s.saveUsualWake(v); WidgetState.refresh(c) }
    fun choose(title: String, days: List<DayOfWeek>) {
        pick = DayPick(title, days, days.firstNotNullOfOrNull { usual[it] ?: before[it] } ?: s.alarmMinutes)
    }

    Text("Lunora suggests these times on the alarm screen. You can still change the time each night, and the alarm is only set when you press Start.",
        Modifier.padding(horizontal = 26.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Section("Set several days") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Monday to Friday" to week - weekend.toSet(), "Weekend" to weekend, "Every day" to week).forEach { (name, days) ->
                AssistChip(onClick = { choose(name, days) }, label = { Text(name) })
            }
        }
    }
    Section {
        week.forEach { d ->
            val name = d.getDisplayName(TextStyle.FULL, locale)
            val time = usual[d]
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Choose the time") { choose(name, listOf(d)) }
                        .heightIn(min = 52.dp).padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(name, fontWeight = FontWeight.Medium)
                    Text(time?.let { fmtMinutes(c, it) } ?: "No usual time",
                        style = if (time != null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                        color = if (time != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(time != null, { on ->
                    if (on) save(usual + (d to (before[d] ?: usual.values.lastOrNull() ?: s.alarmMinutes)))
                    else { before = before + usual.filterKeys { it == d }; save(usual - d) }
                }, Modifier.padding(start = 12.dp).semantics { contentDescription = name })
            }
        }
    }
    Text("On a day without a usual time, the last alarm time stays. A time you choose by hand is kept until it has passed.",
        Modifier.padding(horizontal = 26.dp, vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    pick?.let { p ->
        TimeDialog(p.start, { pick = null }, p.title) { t -> pick = null; save(usual + p.days.associateWith { t }) }
    }
}
