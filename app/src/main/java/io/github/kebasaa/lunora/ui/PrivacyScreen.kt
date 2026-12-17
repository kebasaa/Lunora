package io.github.kebasaa.lunora.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Privacy policy. Health Connect opens it from its permission screens (07 §4). */
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("Privacy", style = MaterialTheme.typography.headlineMedium)
        PRIVACY.forEach { (h, t) ->
            Text(h, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
            Text(t, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
        }
        TextButton(onClick = onBack, Modifier.padding(top = 16.dp)) { Text("Close") }
    }
}

private val PRIVACY = listOf(
    "Everything stays on your phone" to
        "Lunora has no account and no server. Your nights, notes, sound clips and settings are stored only in the app's private storage.",
    "Weather (off unless you turn it on)" to
        "If you turn weather on, Lunora remembers your approximate position (rounded to about 1 km) when a night starts. After the night it sends that rounded position, " +
            "and nothing else, to open-meteo.com to get the night's weather. The phone's geocoder may turn the position into a city name. Without weather, Lunora never uses the internet.",
    "Microphone and motion sensor" to
        "While a night is being tracked, Lunora listens through the microphone and/or reads the motion sensor to notice movement, snoring and other sounds. " +
            "Audio is analysed on the phone as it arrives. Short clips are kept only if you turned clip recording on, and you can delete them at any time.",
    "Health Connect" to
        "If you switch it on, Lunora writes each finished night (sleep session and estimated stages) to Health Connect, and reads your step count to show next to your nights. " +
            "Lunora uses this data only inside the app. It is never sold, shared or used for advertising. You can turn the link off in Lunora's settings or in Health Connect, " +
            "and Lunora can remove the entries it wrote.",
    "Backups and export" to
        "Android's own backup may include the database and settings, never audio. Data leaves the phone only when you export or share it yourself.",
    "Deleting your data" to
        "Settings → Your data lets you erase single nights, all audio, or everything. Uninstalling Lunora removes all of its data from the phone.",
)
