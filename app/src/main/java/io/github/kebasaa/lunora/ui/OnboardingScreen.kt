package io.github.kebasaa.lunora.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.alarm.AlarmScheduler
import io.github.kebasaa.lunora.tracking.NightMode
import io.github.kebasaa.lunora.ui.theme.SkyBackground

private enum class Step { WELCOME, MICROPHONE, NOTIFICATIONS, ALARMS, BATTERY }

/** First start: only the permissions that are still missing. Every one can be skipped. */
@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    var step by remember { mutableStateOf(Step.WELCOME) }

    fun needed(p: Step) = when (p) {
        Step.WELCOME -> true
        Step.MICROPHONE -> NightMode.needsMic(c, s)
        Step.NOTIFICATIONS -> Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        Step.ALARMS -> !AlarmScheduler.canScheduleExact(c)
        // Only a tracked night has to run in the background.
        Step.BATTERY -> NightMode.canTrack(c, s) && !c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
    }
    fun next() {
        val following = Step.entries.drop(step.ordinal + 1).firstOrNull { needed(it) }
        if (following == null) onDone() else step = following
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { next() }
    val app = Uri.parse("package:${c.packageName}")
    BackHandler(enabled = step != Step.WELCOME) { step = Step.WELCOME }

    SkyBackground {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        ) {
            when (step) {
                Step.WELCOME -> StepText("Welcome to Lunora",
                    "An alarm that can follow your night and wake you when you sleep lightly.",
                    "Everything stays on this phone. No account, no ads, nothing to buy.")
                Step.MICROPHONE -> StepText("Follow your sleep",
                    "With the microphone, Lunora hears you turn over, snore or talk. That is how it knows when you sleep lightly.",
                    "Sound is analysed on the phone. Only short clips are kept, never the whole night. Without the microphone, Lunora is a normal alarm.")
                Step.NOTIFICATIONS -> StepText("Notifications", "Used for the alarm, bedtime reminders and your weekly report.")
                Step.ALARMS -> StepText("Ring on time", "Android needs your permission before Lunora can ring at an exact time.")
                Step.BATTERY -> StepText("Keep tracking overnight",
                    "Some phones stop apps at night to save power, even while they track your sleep. Android will ask whether Lunora may run in the background, so that this doesn't happen.",
                    "Lunora only tracks during a night you start, and stops when it ends. It doesn't keep running during the day.")
            }
            MainButton(when (step) {
                Step.WELCOME -> "Continue"
                Step.ALARMS -> "Open settings"
                else -> "Allow"
            }) {
                when (step) {
                    Step.WELCOME -> next()
                    Step.MICROPHONE -> { s.micAsked = true; permission.launch(Manifest.permission.RECORD_AUDIO) }
                    Step.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    Step.ALARMS -> {
                        if (Build.VERSION.SDK_INT >= 31) c.startActivity(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app))
                        next()
                    }
                    Step.BATTERY -> { c.startActivity(Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app)); next() }
                }
            }
            if (step != Step.WELCOME) TextButton(onClick = { if (step == Step.MICROPHONE) s.micAsked = true; next() }) { Text("Not now") }
        }
    }
}

@Composable
private fun StepText(title: String, vararg lines: String) {
    Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    lines.forEach { Text(it, textAlign = TextAlign.Center) }
}
