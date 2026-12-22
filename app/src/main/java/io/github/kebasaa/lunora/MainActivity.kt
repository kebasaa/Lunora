package io.github.kebasaa.lunora

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import io.github.kebasaa.lunora.alarm.AlarmOnly
import io.github.kebasaa.lunora.alarm.AlarmRingActivity
import io.github.kebasaa.lunora.ui.JournalScreen
import io.github.kebasaa.lunora.ui.AlarmScreen
import io.github.kebasaa.lunora.ui.NightScreen
import io.github.kebasaa.lunora.ui.NightsScreen
import io.github.kebasaa.lunora.ui.OnboardingScreen
import io.github.kebasaa.lunora.ui.PrivacyScreen
import io.github.kebasaa.lunora.ui.ProgrammesScreen
import io.github.kebasaa.lunora.ui.ReportScreen
import io.github.kebasaa.lunora.ui.SleepAidScreen
import io.github.kebasaa.lunora.ui.SoundPickerScreen
import io.github.kebasaa.lunora.ui.StatsScreen
import io.github.kebasaa.lunora.ui.settings.ProfileScreen
import io.github.kebasaa.lunora.ui.settings.SettingsPage
import io.github.kebasaa.lunora.ui.theme.LunoraTheme
import io.github.kebasaa.lunora.ui.theme.SKY_DIM
import io.github.kebasaa.lunora.ui.theme.SkyBackground

/** Routes: tabs (alarm, journal, stats, profile) plus pushed screens ("settings:<page>", "nights", "report", "sleepaid" and so on). */
class Nav {
    var tab by mutableStateOf("alarm")
    /** Night shown in the journal; null for the latest one. */
    var night by mutableStateOf<String?>(null)
    val stack = mutableStateListOf<String>()
    fun push(r: String) { stack.add(r) }
    fun pop(): Boolean = if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); true } else false
    val top: String? get() = stack.lastOrNull()
}

class MainActivity : ComponentActivity() {
    private val nav = Nav()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Always light icons: the sky is dark in the light system theme too.
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        handle(intent)
        val app = application as LunoraApp
        if (app.tracking.live.value == null) AlarmOnly.publish(this)
        setContent {
            LunoraTheme {
                var onboarded by remember { mutableStateOf(app.settings.onboardingDone) }
                val live by app.tracking.live.collectAsState()
                val awake = live?.alarmOnly == true && (live?.ringing == true || live?.snoozed == true)
                LaunchedEffect(awake) { if (awake) startActivity(Intent(this@MainActivity, AlarmRingActivity::class.java)) }
                when {
                    nav.top == "privacy" -> PrivacyScreen(onBack = { if (!nav.pop() || nav.stack.isEmpty() && isPrivacyLaunch) finish() })
                    !onboarded -> OnboardingScreen { app.settings.onboardingDone = true; onboarded = true; app.repo.scheduleWeeklyReport() }
                    live?.alarmOnly == false && nav.top !in setOf("sleepaid", "programmes") -> NightScreen(live!!, onSleepAid = { nav.push("sleepaid") })
                    else -> Main(nav)
                }
            }
        }
    }

    private var isPrivacyLaunch = false
    private var stoppedAt = 0L

    override fun onStop() {
        super.onStop()
        stoppedAt = System.currentTimeMillis()
    }

    override fun onStart() {
        super.onStart()
        // Back after a while: start on the alarm again. A page stays open, it may be waiting for a file or a permission.
        if (stoppedAt > 0 && System.currentTimeMillis() - stoppedAt > 60_000 && nav.stack.isEmpty()) { nav.tab = "alarm"; nav.night = null }
    }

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
            else -> if (route.startsWith("prestart")) { nav.tab = "alarm"; nav.stack.clear(); app.pendingStartMethod = if ("reminder" in route) "reminder" else "button"; app.launchTick.value++ }
                else if (route.startsWith("journal:")) { nav.stack.clear(); nav.tab = "journal"; nav.night = route.removePrefix("journal:") }
        }
        when (i?.action) {
            "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE", "android.intent.action.VIEW_PERMISSION_USAGE" -> {
                isPrivacyLaunch = true; nav.push("privacy")
            }
            ACTION_START_ALARM -> { nav.tab = "alarm"; nav.stack.clear(); app.pendingStartMethod = "shortcutAlarm"; app.autoStart = true; app.launchTick.value++ }
            ACTION_START_NO_ALARM -> { nav.tab = "alarm"; nav.stack.clear(); app.pendingStartMethod = "shortcutNoAlarm"; app.autoStart = true; app.launchTick.value++ }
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
    // Back from a page to its tab, and from another tab to the alarm.
    BackHandler(enabled = nav.stack.isNotEmpty() || nav.tab != "alarm") { if (!nav.pop()) nav.tab = "alarm" }
    // Keeps the scroll positions of the tabs.
    val kept = rememberSaveableStateHolder()
    val top = nav.top
    if (top != null) {
        val back: () -> Unit = { nav.pop() }
        when {
            top.startsWith("settings:") -> SettingsPage(top.removePrefix("settings:"), back)
            top == "nights" -> NightsScreen(back) { nav.pop(); nav.night = it }
            top == "report" -> ReportScreen(back)
            top == "sleepaid" -> SleepAidScreen(back, onProgrammes = { nav.push("programmes") })
            top == "sound" -> SoundPickerScreen(back)
            top == "programmes" -> ProgrammesScreen(back)
        }
        return
    }
    SkyBackground(strength = if (nav.tab == "alarm") 1f else SKY_DIM) {
        Scaffold(
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f)) {
                    listOf(
                        Triple("alarm", "Alarm", Icons.Filled.Alarm), Triple("journal", "Journal", Icons.AutoMirrored.Filled.MenuBook),
                        Triple("stats", "Trends", Icons.Filled.BarChart), Triple("profile", "Profile", Icons.Filled.Person),
                    ).forEach { (k, label, icon) ->
                        NavigationBarItem(selected = nav.tab == k, onClick = { nav.tab = k }, icon = { Icon(icon, null) }, label = { Text(label) })
                    }
                }
            },
        ) { pad ->
            val m = Modifier.fillMaxSize().padding(pad)
            val open: (String) -> Unit = { nav.push(it) }
            kept.SaveableStateProvider(nav.tab) {
                when (nav.tab) {
                    "journal" -> JournalScreen(m, nav.night, onNight = { nav.night = it }, open = open)
                    "stats" -> StatsScreen(m, open)
                    "profile" -> ProfileScreen(m, open)
                    else -> AlarmScreen(m, open)
                }
            }
        }
    }
}
