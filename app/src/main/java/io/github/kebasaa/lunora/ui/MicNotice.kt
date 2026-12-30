package io.github.kebasaa.lunora.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * What the microphone does, shown before Android's own question and before the first recording. Google Play requires
 * this notice and an active consent, so the text must stay complete, also in the setup screens. docs/privacy.md says
 * the same.
 */
const val MIC_NOTICE_TITLE = "Lunora listens with the microphone"
val MIC_NOTICE = listOf(
    "During a night you start, Lunora records sound with the microphone, also when the screen is off or the app is in the background. " +
        "It uses the sound to notice movement, breathing, snoring and talking, to estimate your sleep phases and to wake you in light sleep.",
    "The sound is analysed on this phone and isn't sent anywhere. Only short clips are kept, for example of snoring or talking, never the whole night. " +
        "Recording stops when the night ends.",
    "Without the microphone, Lunora is a normal alarm. You can change this at any time.",
)

/** Only the button is a consent. Tapping outside or going back leaves everything as it was. */
@Composable
fun MicNotice(onDismiss: () -> Unit, onDecline: () -> Unit, onAgree: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(MIC_NOTICE_TITLE) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MIC_NOTICE.forEach { Text(it) }
            }
        },
        confirmButton = { Button(onClick = onAgree) { Text("Agree") } },
        dismissButton = { TextButton(onClick = onDecline) { Text("Not now") } },
    )
}

/** Android's list differs between phones, so the way through the app's own page is named too. */
const val BATTERY_HELP = "In Android's list, choose \"All apps\", then Lunora, then \"Don't optimise\". " +
    "If Lunora isn't in the list: open Android's settings, Apps, Lunora, Battery, and choose \"Unrestricted\"."

/** Android's list of battery exceptions. Asking for the exception directly is restricted on Google Play. */
fun openBatterySettings(c: Context) {
    runCatching { c.startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }.onFailure { openAppSettings(c) }
}
