package io.github.kebasaa.lunora.alarm

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.MainActivity
import io.github.kebasaa.lunora.tracking.TrackingService
import io.github.kebasaa.lunora.ui.BigClock
import io.github.kebasaa.lunora.ui.GlassButton
import io.github.kebasaa.lunora.ui.MainButton
import io.github.kebasaa.lunora.ui.SwipeUp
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
                SkyBackground(strength = if (snoozed) SKY_DIM else 1f, dawn = if (snoozed) 0.4f else 1f) {
                    Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 28.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        val soft = MaterialTheme.colorScheme.onSurfaceVariant
                        Spacer(Modifier.weight(1f))
                        val snoozeEnd = a?.snoozeEndTime
                        Text(
                            when {
                                mood -> "How did you wake up?"
                                snoozed && snoozeEnd != null -> {
                                    val left = ((snoozeEnd - now) / 1000).coerceAtLeast(0)
                                    "Ringing again in ${left / 60}:${"%02d".format(left % 60)}"
                                }
                                else -> "Good morning"
                            }, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
                        )
                        BigClock(fmtClock(this@AlarmRingActivity, now))
                        Text(DateUtils.formatDateTime(this@AlarmRingActivity, now, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY), color = soft)
                        Spacer(Modifier.weight(1.6f))
                        if (mood) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                listOf("good" to "Rested", "neutral" to "Okay", "bad" to "Groggy").forEach { (k, t) ->
                                    GlassButton(t, Modifier.weight(1f), height = 64.dp) { stop(k) }
                                }
                            }
                            TextButton(onClick = { stop(null) }, Modifier.padding(top = 10.dp)) { Text("Skip") }
                        } else {
                            val canSnooze = a != null && a.canSnooze && a.strategy().canSnooze(now) && !snoozed
                            if (canSnooze) MainButton("Snooze", height = 76.dp) {
                                TrackingService.send(this@AlarmRingActivity, TrackingService.ACTION_SNOOZE, fromUi = true)
                            }
                            SwipeUp("Swipe up to stop the alarm", "Let go to stop the alarm", Modifier.padding(top = 10.dp)) {
                                val valid = l != null && !l.alarmOnly && (System.currentTimeMillis() - l.startMs >= 15 * 60_000 || app.settings.keepShortSessions)
                                if (app.settings.moodPrompt && valid) { mood = true; TrackingService.send(this@AlarmRingActivity, TrackingService.ACTION_STOP_SOUND, fromUi = true) }
                                else stop(null)
                            }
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
