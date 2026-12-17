package io.github.kebasaa.lunora.ui

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.alarm.AlarmRingActivity
import io.github.kebasaa.lunora.sleepaid.SleepAid
import io.github.kebasaa.lunora.tracking.TrackingService
import io.github.kebasaa.lunora.tracking.TrackingState
import io.github.kebasaa.lunora.ui.theme.Night
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NightScreen(live: TrackingState.Live, onSleepAid: () -> Unit) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var touched by remember { mutableStateOf(System.currentTimeMillis()) }
    var tip by remember { mutableStateOf(false) }
    var battery by remember { mutableStateOf(s.lowBatteryWarning && batteryLow(c)) }
    var change by remember { mutableStateOf(false) }
    var hold by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { delay(3_000); tip = s.placementTips; delay(6_000); tip = false }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    LaunchedEffect(live.ringing, live.snoozed) {
        if (live.ringing || live.snoozed) c.startActivity(android.content.Intent(c, AlarmRingActivity::class.java))
    }
    DisposableEffect(Unit) {
        val a = c as? Activity
        a?.setShowWhenLocked(true)
        a?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { a?.setShowWhenLocked(false); a?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    val dim = now - touched > 180_000
    val alpha by animateFloatAsState(if (dim) 0.08f else 1f, label = "dim")

    Box(
        Modifier.fillMaxSize().background(Night).pointerInput(Unit) { detectTapGestures { touched = System.currentTimeMillis() } },
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.alpha(alpha).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(fmtClock(c, now), fontSize = 72.sp, color = Color(0xFFC9D3E6))
            val a = live.alarm
            Text(
                when {
                    a == null -> "No alarm tonight"
                    a.plan.hasWindow -> "Waking you between ${fmtClock(c, a.windowStart)} and ${fmtClock(c, a.deadline)}"
                    else -> "Alarm at ${fmtClock(c, a.setTime)}"
                },
                color = Color(0xFFC9D3E6), textAlign = TextAlign.Center,
            )
            TextButton(onClick = { touched = System.currentTimeMillis(); change = true }) { Text(if (a == null) "Add an alarm" else "Change alarm") }
            if (live.source != "accelerometer") {
                Text(if (live.micOk) "Listening · ${live.levelDb.toInt()} dB" else "The microphone is silent", color = Color(0xFF8C97AD))
                LinearProgressIndicator({ (live.levelDb / 70f).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(0.6f))
            } else Text("Tracking motion", color = Color(0xFF8C97AD))
            TextButton(onClick = onSleepAid) { Text(if (SleepAid.playing) "Sleep sound playing" else "Sleep sounds") }
            if (tip) Text(
                if (live.source == "accelerometer") "Keep the phone face down on the mattress." else "Leave the phone face up near the bed, and keep Lunora open.",
                color = Color(0xFF8C97AD), textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator({ hold }, Modifier.size(120.dp))
                Box(
                    Modifier.size(104.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                        .pointerInput(Unit) {
                            detectTapGestures(onPress = {
                                touched = System.currentTimeMillis()
                                val start = System.currentTimeMillis()
                                var done = false
                                val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launchHold(start) { p ->
                                    hold = p
                                    if (p >= 1f && !done) { done = true; TrackingService.send(c, TrackingService.ACTION_STOP, fromUi = true) }
                                }
                                tryAwaitRelease()
                                job.cancel(); hold = 0f
                            })
                        }.clickable { },
                    contentAlignment = Alignment.Center,
                ) { Text("Hold to\nend night", textAlign = TextAlign.Center) }
            }
        }
    }

    if (battery) AlertDialog(
        onDismissRequest = { battery = false },
        title = { Text("Battery is low") },
        text = { Text("Plug the phone in so Lunora can last the night and the alarm can ring.") },
        confirmButton = { TextButton(onClick = { battery = false }) { Text("OK") } },
    )
    if (change) {
        val st = rememberTimePickerState(s.alarmMinutes / 60, s.alarmMinutes % 60, use24h(c))
        AlertDialog(
            onDismissRequest = { change = false },
            confirmButton = { TextButton(onClick = {
                s.alarmMinutes = st.hour * 60 + st.minute
                TrackingService.reschedule(c, nextAlarmMs(s.alarmMinutes)); change = false
            }) { Text("Set") } },
            dismissButton = { TextButton(onClick = { change = false }) { Text("Cancel") } },
            text = { TimePicker(st) },
        )
    }
}

private fun kotlinx.coroutines.CoroutineScope.launchHold(start: Long, onProgress: (Float) -> Unit) = launch {
    while (true) {
        val p = ((System.currentTimeMillis() - start) / 1500f).coerceAtMost(1f)
        onProgress(p)
        if (p >= 1f) break
        delay(16)
    }
}
