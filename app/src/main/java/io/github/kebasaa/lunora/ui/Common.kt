package io.github.kebasaa.lunora.ui

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import io.github.kebasaa.lunora.LunoraApp
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun use24h(c: Context): Boolean = when (LunoraApp.instance.settings.timeFormat) {
    "24" -> true
    "12" -> false
    else -> DateFormat.is24HourFormat(c)
}

fun fmtClock(c: Context, t: LocalTime): String =
    t.format(DateTimeFormatter.ofPattern(if (use24h(c)) "HH:mm" else "h:mm a"))

fun fmtClock(c: Context, ms: Long, zone: String = ZoneId.systemDefault().id): String =
    fmtClock(c, Instant.ofEpochMilli(ms).atZone(ZoneId.of(zone)).toLocalTime())

fun fmtMinutes(c: Context, minutesOfDay: Int) = fmtClock(c, LocalTime.of((minutesOfDay / 60) % 24, minutesOfDay % 60))

fun fmtDuration(seconds: Int?): String {
    if (seconds == null) return "–"
    val m = seconds / 60
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

fun pct(x: Float?) = x?.let { "${Math.round(it * 100)} %" } ?: "–"
fun pct(x: Double?) = x?.let { "${Math.round(it * 100)} %" } ?: "–"

/** Runs [block] on each [event] of the activity while this composable is shown. */
@Composable
fun OnLifecycle(event: Lifecycle.Event, block: () -> Unit) {
    val owner = LocalContext.current as? LifecycleOwner ?: return
    val current by rememberUpdatedState(block)
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == event) current() }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
}

@Composable
fun Section(title: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(20.dp),
        // Lets a little of the sky through.
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f), contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            title?.let { Text(it, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold) }
            content()
        }
    }
}

@Composable
fun KeyValue(k: String, v: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(v, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Display names for built-in note keys (07 §2.5); custom notes use their own name. */
val NOTE_NAMES = mapOf(
    "caffeine" to "Coffee late", "tea" to "Tea", "lateMeal" to "Late meal", "stress" to "Stressful day", "exercise" to "Exercise",
    "alcohol" to "Alcohol", "bath" to "Warm bath", "headache" to "Headache", "goodDay" to "Good day", "nap" to "Napped",
    "period" to "Period", "sick" to "Feeling ill", "sleepMedication" to "Sleep medication", "timeOutdoors" to "Time outdoors",
    "tired" to "Very tired", "screenLate" to "Screens in bed", "travel" to "Travelling",
)

fun noteName(name: String, key: String?) = key?.let { NOTE_NAMES[it] } ?: name

val CLASS_NAMES = mapOf(
    "SNORING" to "Snoring", "TALKING" to "Talking", "SLEEP_TALKING" to "Sleep talking", "COUGHING" to "Coughing",
    "BABY" to "Baby", "ELECTRIC" to "Electrical hum", "MOVEMENT" to "Movement", "BREATHING" to "Breathing", "OTHER" to "Other",
    "SNEEZING" to "Sneezing", "MUSIC" to "Music", "ANIMALS" to "Animals", "TRAFFIC" to "Traffic", "WATER_WIND" to "Water / wind",
    "DIGESTIVE" to "Digestive",
)
