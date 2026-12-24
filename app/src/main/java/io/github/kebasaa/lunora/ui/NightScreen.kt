package io.github.kebasaa.lunora.ui

import android.app.Activity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.alarm.AlarmRingActivity
import io.github.kebasaa.lunora.sleepaid.SleepAid
import io.github.kebasaa.lunora.tracking.Power
import io.github.kebasaa.lunora.tracking.TrackingService
import io.github.kebasaa.lunora.tracking.TrackingState
import io.github.kebasaa.lunora.ui.theme.Dawn
import io.github.kebasaa.lunora.ui.theme.DeepNight
import io.github.kebasaa.lunora.ui.theme.Moon
import io.github.kebasaa.lunora.ui.theme.StageRem
import kotlinx.coroutines.delay

@Composable
fun NightScreen(live: TrackingState.Live, onSleepAid: () -> Unit) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var touched by remember { mutableStateOf(System.currentTimeMillis()) }
    var tip by remember { mutableStateOf(false) }
    var battery by remember { mutableStateOf(s.lowBatteryWarning && batteryLow(c)) }
    var change by remember { mutableStateOf(false) }
    var ending by remember { mutableStateOf(false) }
    LaunchedEffect(ending) { if (ending) { delay(20_000); ending = false } }
    LaunchedEffect(Unit) { delay(3_000); tip = s.placementTips; delay(6_000); tip = false }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
    LaunchedEffect(live.ringing, live.snoozed) {
        if (live.ringing || live.snoozed) c.startActivity(android.content.Intent(c, AlarmRingActivity::class.java))
    }
    // The screen may turn off: the service keeps recording. Turned on again, it shows the night without unlocking.
    DisposableEffect(Unit) {
        val a = c as? Activity
        a?.setShowWhenLocked(true)
        onDispose { a?.setShowWhenLocked(false) }
    }
    val sound by SleepAid.now.collectAsState()
    var power by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            val level = Power.level(c)?.let { " · $it %" } ?: ""
            power = (if (Power.plugged(c)) "Plugged in" else "Not plugged in") + level
            delay(10_000)
        }
    }
    val dim = now - touched > 180_000
    val alpha by animateFloatAsState(if (dim) 0.08f else 1f, label = "dim")

    Box(
        Modifier.fillMaxSize().background(DeepNight).pointerInput(Unit) { detectTapGestures { touched = System.currentTimeMillis() } },
        contentAlignment = Alignment.Center,
    ) {
        val soft = Color(0xFF8C97AD)
        Column(
            Modifier.fillMaxSize().alpha(alpha).systemBarsPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            BigClock(fmtClock(c, now), Moon)
            val a = live.alarm
            Text(
                when {
                    a == null -> "No alarm tonight"
                    a.plan.hasWindow -> "Waking you between ${fmtClock(c, a.windowStart)} and ${fmtClock(c, a.deadline)}"
                    else -> "Alarm at ${fmtClock(c, a.setTime)}"
                },
                color = Moon, textAlign = TextAlign.Center,
            )
            TextButton(onClick = { touched = System.currentTimeMillis(); change = true }) { Text(if (a == null) "Add an alarm" else "Change alarm") }
            Spacer(Modifier.weight(0.7f))
            if (live.source != "accelerometer") SoundMeter(live.micOk) else Text("Tracking motion", color = soft)
            Text(
                when {
                    !tip -> "You can turn the screen off"
                    live.source == "accelerometer" -> "Keep the phone face down on the mattress"
                    else -> "Leave the phone face up on your side of the bed"
                },
                Modifier.padding(top = 6.dp), color = soft, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.weight(0.7f))
            TextButton(onClick = onSleepAid) { Text(if (sound != null) "Sleep sound playing" else "Sleep sounds") }
            Text(power, color = soft)
            Spacer(Modifier.weight(0.5f))
            if (ending) Text("Ending the night…", Modifier.padding(vertical = 36.dp), color = Moon)
            else SwipeUp("Swipe up to end the night", "Let go to end the night", color = Moon, onStart = { touched = System.currentTimeMillis() }) {
                ending = true
                TrackingService.send(c, TrackingService.ACTION_STOP, fromUi = true)
            }
            if (!s.keepShortSessions && now - live.startMs < 15 * 60_000)
                Text("Nights under 15 minutes aren't saved", Modifier.padding(bottom = 8.dp), color = soft, style = MaterialTheme.typography.bodySmall)
        }
    }

    // 02 §3.3 low battery: dialog → after 60 s still unplugged, a full-screen nag with a short sound until power is connected.
    var acknowledged by remember { mutableStateOf(0L) }
    var nag by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context, i: android.content.Intent) {
                when (i.action) {
                    android.content.Intent.ACTION_POWER_CONNECTED -> { battery = false; nag = false; acknowledged = 0L }
                    else -> if (s.lowBatteryWarning && batteryLow(c)) battery = true
                }
            }
        }
        val f = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_BATTERY_LOW); addAction(android.content.Intent.ACTION_POWER_DISCONNECTED)
            addAction(android.content.Intent.ACTION_POWER_CONNECTED)
        }
        androidx.core.content.ContextCompat.registerReceiver(c, r, f, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { c.unregisterReceiver(r) } }
    }
    LaunchedEffect(acknowledged) {
        if (acknowledged == 0L) return@LaunchedEffect
        delay(60_000)
        if (batteryLow(c)) nag = true
    }
    LaunchedEffect(nag) {
        if (!nag) return@LaunchedEffect
        val tone = runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, 80) }.getOrNull()
        try {
            while (nag && batteryLow(c)) { tone?.startTone(android.media.ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600); delay(5_000) }
            nag = false
        } finally { tone?.release() }
    }
    if (battery) AlertDialog(
        onDismissRequest = { battery = false; acknowledged = System.currentTimeMillis() },
        title = { Text("Battery is low") },
        text = { Text("Plug the phone in so Lunora can last the night and the alarm can ring.") },
        confirmButton = { TextButton(onClick = { battery = false; acknowledged = System.currentTimeMillis() }) { Text("OK") } },
    )
    if (nag) androidx.compose.ui.window.Dialog(
        onDismissRequest = {},
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF7A1F1F)), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Plug in the charger", style = MaterialTheme.typography.headlineMedium, color = androidx.compose.ui.graphics.Color.White)
                Text("The battery may not last until the alarm.", color = androidx.compose.ui.graphics.Color.White)
                TextButton(onClick = { nag = false }) { Text("Continue without charging", color = androidx.compose.ui.graphics.Color.White) }
            }
        }
    }
    if (change) TimeDialog(s.alarmMinutes, { change = false }) {
        change = false
        s.alarmMinutes = it
        TrackingService.reschedule(c, nextAlarmMs(it))
    }
}

/** What the microphone hears: a bar for each moment of the last 5 s, newest on the right. */
@Composable
private fun SoundMeter(micOk: Boolean) {
    val flow = LunoraApp.instance.tracking.sound
    var trail by remember { mutableStateOf(FloatArray(0)) }
    val owner = LocalContext.current as? LifecycleOwner
    // Only while visible: with the screen off, nothing is drawn all night.
    LaunchedEffect(owner) { owner?.lifecycle?.repeatOnLifecycle(Lifecycle.State.STARTED) { flow.collect { trail = it } } }
    val latest = trail.takeLast(10).maxOrNull()
    Canvas(Modifier.fillMaxWidth().height(96.dp)) {
        val slots = TrackingState.SOUND_TRAIL
        val step = size.width / slots
        // Measured from the quietest moment on show, so that it moves in a quiet room and with any microphone.
        val floor = trail.minOrNull() ?: 0f
        for (i in 0 until slots) {
            val db = trail.getOrNull(i - (slots - trail.size))
            val part = if (db == null || !micOk) 0f else ((db - floor) / 30f).coerceIn(0f, 1f)
            val h = (part * size.height).coerceAtLeast(step * 0.5f)
            drawRoundRect(
                lerp(StageRem, Dawn, part).copy(alpha = 0.25f + 0.65f * i / slots),
                Offset(i * step + step * 0.25f, (size.height - h) / 2), Size(step * 0.5f, h), CornerRadius(step * 0.25f),
            )
        }
    }
    Text(
        when {
            !micOk -> "No sound from the microphone"
            latest == null -> "Starting the microphone…"
            else -> "Listening · ${latest.toInt()} dB"
        },
        Modifier.padding(top = 8.dp), color = if (micOk) Color(0xFF8C97AD) else Dawn,
    )
}
