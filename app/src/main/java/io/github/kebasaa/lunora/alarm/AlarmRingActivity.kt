package io.github.kebasaa.lunora.alarm

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.MainActivity
import io.github.kebasaa.lunora.tracking.TrackingService
import io.github.kebasaa.lunora.ui.fmtClock
import io.github.kebasaa.lunora.ui.theme.LunoraTheme
import io.github.kebasaa.lunora.ui.theme.SKY_DIM
import io.github.kebasaa.lunora.ui.theme.SkyBackground
import kotlinx.coroutines.delay

/** Ringing / snoozed screen over the lock screen (05 §5.2, 08 §4). */
class AlarmRingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val app = application as LunoraApp
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        setContent {
            LunoraTheme {
                val live by app.tracking.live.collectAsState()
                var now by remember { mutableStateOf(System.currentTimeMillis()) }
                var mood by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1_000) } }
                // The service may still be starting; a moment later there is either an alarm to show or nothing to do.
                LaunchedEffect(live == null) { if (live == null && !mood) { delay(1_500); finish() } }
                val l = live
                val a = l?.alarm
                val snoozed = l?.snoozed == true
                LaunchedEffect(snoozed) {
                    val lp = window.attributes
                    lp.screenBrightness = if (snoozed) 0.3f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    window.attributes = lp
                }
                SkyBackground(strength = if (snoozed) SKY_DIM else 1f) {
                    Column(Modifier.align(Alignment.Center).systemBarsPadding().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        Text(fmtClock(this@AlarmRingActivity, now), fontSize = 80.sp, fontWeight = FontWeight.Light)
                        if (mood) {
                            Text("How did you wake up?", style = MaterialTheme.typography.titleLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                listOf("good" to "Rested", "neutral" to "Okay", "bad" to "Groggy").forEach { (k, t) ->
                                    FilledTonalButton(onClick = { stop(k) }) { Text(t) }
                                }
                            }
                            TextButton(onClick = { stop(null) }) { Text("Skip") }
                        } else {
                            val snoozeEnd = a?.snoozeEndTime
                            Text(
                                if (snoozed && snoozeEnd != null) "Snoozing – ringing again in ${((snoozeEnd - now) / 1000).coerceAtLeast(0) / 60}:${"%02d".format(((snoozeEnd - now) / 1000).coerceAtLeast(0) % 60)}"
                                else "Good morning", style = MaterialTheme.typography.titleLarge,
                            )
                            val canSnooze = a != null && a.canSnooze && a.strategy().canSnooze(now) && !snoozed
                            if (canSnooze) OutlinedButton(onClick = { TrackingService.send(this@AlarmRingActivity, TrackingService.ACTION_SNOOZE, fromUi = true) },
                                Modifier.fillMaxWidth().height(64.dp)) { Text("Snooze", fontSize = 20.sp) }
                            Button(onClick = {
                                val valid = l != null && !l.alarmOnly && (System.currentTimeMillis() - l.startMs >= 15 * 60_000 || app.settings.keepShortSessions)
                                if (app.settings.moodPrompt && valid) { mood = true; TrackingService.send(this@AlarmRingActivity, TrackingService.ACTION_STOP_SOUND, fromUi = true) }
                                else stop(null)
                            }, Modifier.fillMaxWidth().height(72.dp)) { Text("I'm up", fontSize = 22.sp) }
                        }
                    }
                }
            }
        }
    }

    private fun stop(mood: String?) {
        val app = application as LunoraApp
        val live = app.tracking.live.value
        TrackingService.stop(this, mood)
        // Only a night that is kept has a page to show: not an alarm without tracking, and not a very short night.
        val id = live?.takeIf { !it.alarmOnly && (app.settings.keepShortSessions || System.currentTimeMillis() - it.startMs >= 15 * 60_000) }?.sessionId
        if (id != null) getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, null)
        if (id != null) startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "journal:$id").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
