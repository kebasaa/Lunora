package io.github.kebasaa.lunora.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

/** Google Play asks health apps for a notice like the first sentence, also in the store entry (docs/play-store/listing.md). */
const val MEDICAL_NOTICE = "Lunora is not a medical device and does not diagnose, treat, cure or prevent any medical condition. " +
    "Sleep phases, snoring and breathing are estimates. If you sleep badly, stop breathing at night or are very tired during the day, please see a doctor."

/** The privacy policy. docs/privacy.md is the public version of it, so change both together. */
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Page("Privacy", onBack) {
        PRIVACY.forEach { (h, t) -> Section(h) { Text(t, style = MaterialTheme.typography.bodyMedium) } }
    }
}

private val PRIVACY = listOf(
    "In short" to
        "Lunora has no account, no ads, no tracking and no server. Your nights, notes, sound clips and settings are stored only on your phone, in the app's private storage.",
    "Microphone" to
        "During a night you start, Lunora records sound with the microphone, also when the screen is off or the app is in the background. " +
            "It uses the sound to notice movement, breathing, snoring and talking, to estimate your sleep phases and to wake you in light sleep. " +
            "The sound is analysed on the phone as it arrives and isn't sent anywhere. Recording stops when the night ends. " +
            "Without your consent and Android's permission nothing is recorded, and Lunora is a normal alarm.",
    "Sound clips" to
        "Short clips, for example of snoring or talking, are kept on the phone, never the whole night. They can contain the voices of other people in the room, so please tell them. " +
            "By default, clips are kept for the last 20 nights. In Profile → Night sounds you can choose another time, switch clips off or delete them all.",
    "Motion and light sensors" to
        "During a tracked night, Lunora may read the phone's motion sensor to notice movement, and its light sensor to note how bright the room is. These values stay on the phone.",
    "Weather and location (off unless you turn it on)" to
        "If you turn weather on, Lunora notes your approximate location when a night starts, rounded to two decimal places. After the night it sends this location over an encrypted connection to open-meteo.com, " +
            "to get the weather. As with every internet request, Open-Meteo also sees your IP address. By its own account, it deletes its server logs after 90 days. To show a place name, Lunora asks the location service of your phone, often Google's, which may receive the location too. " +
            "The location, the place name and the weather are stored with the night. Without weather, Lunora doesn't use your location or the internet.",
    "Android's backup and new phones" to
        "If backup is switched on in Android, it may save Lunora's nights and settings to your own Google account, or copy them to a new phone. Sound clips are left out.",
    "Export and sharing" to
        "Exports and shared clips leave the phone only when you create or share them yourself. They then lie where you put them, and Lunora can't delete them there.",
    "Deleting your data" to
        "Your nights stay on the phone until you delete them. You can delete a clip or a night in the journal, all clips in Profile → Night sounds, and everything in Profile → Your data. " +
            "Uninstalling Lunora removes its data from the phone, but not your exports or a backup in your Google account.",
    "Links" to
        "The page \"Support this app\" has links to other websites. They open in your browser, and their own privacy rules apply there.",
    "Not a medical device" to MEDICAL_NOTICE,
    "Contact" to
        "Questions about privacy: write to the address on Lunora's page in Google Play, or open an issue at github.com/kebasaa/Lunora. The full policy is at kebasaa.github.io/Lunora/privacy.",
)
