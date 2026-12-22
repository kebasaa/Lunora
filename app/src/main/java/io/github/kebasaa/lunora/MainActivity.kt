package io.github.kebasaa.lunora

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.kebasaa.lunora.alarm.AlarmOnly
import io.github.kebasaa.lunora.alarm.AlarmRingActivity
import io.github.kebasaa.lunora.ui.JournalScreen
import io.github.kebasaa.lunora.ui.NightDetailScreen
import io.github.kebasaa.lunora.ui.NightScreen
import io.github.kebasaa.lunora.ui.OnboardingScreen
import io.github.kebasaa.lunora.ui.ReportScreen
import io.github.kebasaa.lunora.ui.SettingsScreen
import io.github.kebasaa.lunora.ui.SleepAidScreen
import io.github.kebasaa.lunora.ui.SleepScreen
import io.github.kebasaa.lunora.ui.StatsScreen
import io.github.kebasaa.lunora.ui.theme.LunoraTheme

/** Routes: tabs (sleep, journal, stats, settings) plus pushed screens ("night:<id>", "report", "sleepaid"). */
class Nav {
    var tab by mutableStateOf("sleep")
    val stack = mutableStateListOf<String>()
    fun push(r: String) { stack.add(r) }
    fun pop(): Boolean = if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); true } else false
    val top: String? get() = stack.lastOrNull()
}

class MainActivity : ComponentActivity() {
    private val nav = Nav()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        val app = application as LunoraApp
        if (app.tracking.live.value == null) AlarmOnly.publish(this)
        setContent {
            LunoraTheme {
                var onboarded by androidx.compose.runtime.remember { mutableStateOf(app.settings.onboardingDone) }
                val live by app.tracking.live.collectAsState()
                val awake = live?.alarmOnly == true && (live?.ringing == true || live?.snoozed == true)
                LaunchedEffect(awake) { if (awake) startActivity(Intent(this@MainActivity, AlarmRingActivity::class.java)) }
                when {
                    nav.top == "privacy" -> io.github.kebasaa.lunora.ui.PrivacyScreen(onBack = { if (!nav.pop() || nav.stack.isEmpty() && isPrivacyLaunch) finish() })
                    !onboarded -> OnboardingScreen { app.settings.onboardingDone = true; onboarded = true }
                    live?.alarmOnly == false && nav.top !in setOf("sleepaid", "programmes") -> NightScreen(live!!, onSleepAid = { nav.push("sleepaid") })
                    else -> Main(nav)
                }
            }
        }
    }

    private var isPrivacyLaunch = false

    override fun onResume() {
        super.onResume()
        // 02 §3.3: make sure a running (or interrupted) night is being tracked. Sent while we are visible, so the
        // service may also take the microphone back after a restart in the background.
        window.decorView.postDelayed({
            val app = application as LunoraApp
            if (AlarmOnly.pending(this) != null) AlarmOnly.restore(this, ringLate = false)
            else if (app.tracking.live.value != null || io.github.kebasaa.lunora.tracking.RecoveryStore(this).load() != null) {
                io.github.kebasaa.lunora.tracking.TrackingService.send(this, io.github.kebasaa.lunora.tracking.TrackingService.ACTION_MAINTAIN, fromUi = true)
            }
        }, 300)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(i: Intent?) {
        val app = application as LunoraApp
        when (val route = i?.getStringExtra(EXTRA_ROUTE)) {
            null -> Unit
            "report" -> { nav.tab = "journal"; nav.push("report") }
            "sleepaid" -> nav.push("sleepaid")
            "programmes" -> nav.push("programmes")
            "night" -> Unit
            else -> if (route.startsWith("prestart")) { nav.tab = "sleep"; app.pendingStartMethod = if ("reminder" in route) "reminder" else "button"; app.launchTick.value++ }
                else if (route.startsWith("journal:")) { nav.tab = "journal"; nav.push("night:" + route.removePrefix("journal:")) }
        }
        when (i?.action) {
            "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE", "android.intent.action.VIEW_PERMISSION_USAGE" -> {
                isPrivacyLaunch = true; nav.push("privacy")
            }
            ACTION_START_ALARM -> { nav.tab = "sleep"; app.pendingStartMethod = "shortcutAlarm"; app.autoStart = true; app.launchTick.value++ }
            ACTION_START_NO_ALARM -> { nav.tab = "sleep"; app.pendingStartMethod = "shortcutNoAlarm"; app.autoStart = true; app.launchTick.value++ }
        }
        // Widget and tile starts record their own method (07 §2: widget, tile).
        if (i?.action == ACTION_START_ALARM) i.getStringExtra(EXTRA_METHOD)?.let { app.pendingStartMethod = it }
    }

    companion object {
        const val EXTRA_ROUTE = "route"
        const val EXTRA_METHOD = "method"
        const val ACTION_START_ALARM = "io.github.kebasaa.lunora.START_ALARM"
        const val ACTION_START_NO_ALARM = "io.github.kebasaa.lunora.START_NO_ALARM"
    }
}

@Composable
private fun Main(nav: Nav) {
    BackHandler(enabled = nav.stack.isNotEmpty()) { nav.pop() }
    val top = nav.top
    if (top != null) {
        when {
            top.startsWith("night:") -> NightDetailScreen(top.removePrefix("night:"), onBack = { nav.pop() }, open = { nav.push(it) })
            top == "report" -> ReportScreen(onBack = { nav.pop() })
            top == "sleepaid" -> SleepAidScreen(onBack = { nav.pop() }, onProgrammes = { nav.push("programmes") })
            top == "sound" -> io.github.kebasaa.lunora.ui.SoundPickerScreen(onBack = { nav.pop() })
            top == "programmes" -> io.github.kebasaa.lunora.ui.ProgrammesScreen(onBack = { nav.pop() })
        }
        return
    }
    Scaffold(
        bottomBar = {
            NavigationBar {
                listOf(
                    Triple("sleep", "Sleep", Icons.Filled.Bedtime), Triple("journal", "Journal", Icons.Filled.MenuBook),
                    Triple("stats", "Trends", Icons.Filled.BarChart), Triple("settings", "Settings", Icons.Filled.Settings),
                ).forEach { (k, label, icon) ->
                    NavigationBarItem(selected = nav.tab == k, onClick = { nav.tab = k }, icon = { Icon(icon, null) }, label = { Text(label) })
                }
            }
        },
    ) { pad ->
        val m = Modifier.padding(pad)
        when (nav.tab) {
            "sleep" -> SleepScreen(m, open = { nav.push(it) })
            "journal" -> JournalScreen(m, open = { nav.push(it) })
            "stats" -> StatsScreen(m, open = { nav.push(it) })
            else -> SettingsScreen(m, open = { nav.push(it) })
        }
    }
}
