package io.github.kebasaa.lunora.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.R
import io.github.kebasaa.lunora.alarm.AlarmScheduler
import io.github.kebasaa.lunora.data.MovementSourceSetting
import java.time.DayOfWeek

/** Lunora's own onboarding (08 §9). Every step except the movement source can be skipped. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    var step by remember { mutableIntStateOf(0) }
    var source by remember { mutableStateOf(s.movementSource) }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { step++ }
    var bed by remember { mutableIntStateOf(22 * 60) }
    var wake by remember { mutableIntStateOf(6 * 60) }
    val days = remember { mutableStateOf(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)) }

    fun next() { step++ }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Spacer(Modifier.height(24.dp))
            when (step) {
                0 -> {
                    Image(painterResource(R.mipmap.ic_launcher_legacy), null, Modifier.size(96.dp))
                    Text("Welcome to Lunora", style = MaterialTheme.typography.headlineMedium)
                    Text("Lunora listens to your night, wakes you at a light moment close to your alarm, and keeps short clips of snoring or sleep talking.")
                    Text("Everything stays on this phone. There are no accounts, no ads and no tracking.")
                    Button(onClick = ::next, Modifier.fillMaxWidth()) { Text("Let's set it up") }
                }
                1 -> {
                    Text("How should Lunora notice movement?", style = MaterialTheme.typography.headlineSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(source == MovementSourceSetting.MICROPHONE, { source = MovementSourceSetting.MICROPHONE }, label = { Text("Microphone (recommended)") })
                        FilterChip(source == MovementSourceSetting.ACCELEROMETER, { source = MovementSourceSetting.ACCELEROMETER }, label = { Text("Motion sensor") })
                    }
                    Text(if (source == MovementSourceSetting.MICROPHONE)
                        "Put the phone face up next to your bed. Lunora hears you turn over, and can also detect snoring and talking."
                    else "Put the phone face down on the mattress near your pillow. Sound features are off in this mode.")
                    Button(onClick = { s.movementSource = source; next() }, Modifier.fillMaxWidth()) { Text("Continue") }
                }
                2 -> {
                    if (source != MovementSourceSetting.MICROPHONE) { step++; return@Column }
                    Text("Microphone", style = MaterialTheme.typography.headlineSmall)
                    Text("Sound is analysed on the phone as it happens. Only short clips you can review are saved, never the whole night.")
                    Button(onClick = { s.micAsked = true; perm.launch(Manifest.permission.RECORD_AUDIO) }, Modifier.fillMaxWidth()) { Text("Allow microphone") }
                    TextButton(onClick = ::next) { Text("Skip") }
                }
                3 -> {
                    if (Build.VERSION.SDK_INT < 33) { step++; return@Column }
                    Text("Notifications", style = MaterialTheme.typography.headlineSmall)
                    Text("Used for the alarm, bedtime reminders and your weekly report.")
                    Button(onClick = { perm.launch(Manifest.permission.POST_NOTIFICATIONS) }, Modifier.fillMaxWidth()) { Text("Allow notifications") }
                    TextButton(onClick = ::next) { Text("Skip") }
                }
                4 -> {
                    if (AlarmScheduler.canScheduleExact(c)) { step++; return@Column }
                    Text("Alarms", style = MaterialTheme.typography.headlineSmall)
                    Text("To ring at the right moment, Lunora needs the \"Alarms & reminders\" permission.")
                    Button(onClick = {
                        if (Build.VERSION.SDK_INT >= 31) c.startActivity(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${c.packageName}")))
                        next()
                    }, Modifier.fillMaxWidth()) { Text("Open settings") }
                    TextButton(onClick = ::next) { Text("Skip") }
                }
                5 -> {
                    Text("Battery", style = MaterialTheme.typography.headlineSmall)
                    Text("Some phones stop apps at night to save power. Letting Lunora run unrestricted keeps tracking and the alarm reliable.")
                    Button(onClick = {
                        c.startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}")))
                        next()
                    }, Modifier.fillMaxWidth()) { Text("Allow") }
                    TextButton(onClick = ::next) { Text("Skip") }
                }
                6 -> {
                    Text("Your sleep goal", style = MaterialTheme.typography.headlineSmall)
                    GoalEditor(bed, wake, days.value, { bed = it }, { wake = it }, { days.value = it })
                    Button(onClick = {
                        s.goals = io.github.kebasaa.lunora.data.Settings.defaultGoals().map {
                            it.copy(enabled = it.wakeDay in days.value, bedtimeMinutes = bed, wakeMinutes = wake, windowSeconds = 1800)
                        }
                        s.alarmMinutes = wake
                        AlarmScheduler.scheduleReminder(c, s)
                        LunoraApp.instance.repo.scheduleWeeklyReport()
                        onDone()
                    }, Modifier.fillMaxWidth()) { Text("Done") }
                    TextButton(onClick = onDone) { Text("Skip") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GoalEditor(bed: Int, wake: Int, days: Set<DayOfWeek>, onBed: (Int) -> Unit, onWake: (Int) -> Unit, onDays: (Set<DayOfWeek>) -> Unit) {
    val c = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Bedtime", Modifier.weight(1f))
        TextButton(onClick = { onBed((bed - 15 + 1440) % 1440) }) { Text("−") }
        Text(fmtMinutes(c, bed))
        TextButton(onClick = { onBed((bed + 15) % 1440) }) { Text("+") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Wake up", Modifier.weight(1f))
        TextButton(onClick = { onWake((wake - 15 + 1440) % 1440) }) { Text("−") }
        Text(fmtMinutes(c, wake))
        TextButton(onClick = { onWake((wake + 15) % 1440) }) { Text("+") }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DayOfWeek.entries.forEach { d ->
            FilterChip(d in days, { onDays(if (d in days) days - d else days + d) },
                label = { Text(d.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())) })
        }
    }
    Text("Days are the mornings you wake up.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
