package io.github.kebasaa.lunora.ui

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.alarm.AlarmSound
import io.github.kebasaa.lunora.alarm.SoundPreview
import io.github.kebasaa.lunora.core.sound.Synth
import io.github.kebasaa.lunora.data.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun toneTitle(index: Int): String =
    Synth.ALARMS[index].key.replace('_', ' ').replaceFirstChar { it.uppercase() }

private const val DEFAULT_TITLE = "Phone default"
private const val RANDOM_TITLE = "Surprise me"

/** Name of the chosen alarm sound, for the rows that open the picker. */
fun alarmSoundName(s: Settings): String {
    val key = s.alarmSound
    return when {
        key == AlarmSound.PHONE_DEFAULT -> DEFAULT_TITLE
        key == AlarmSound.RANDOM -> RANDOM_TITLE
        key.startsWith("builtin:") -> key.removePrefix("builtin:").toIntOrNull()?.takeIf { it in Synth.ALARMS.indices }?.let(::toneTitle) ?: toneTitle(0)
        else -> s.alarmSoundTitle ?: "My file"
    }
}

fun displayName(c: Context, uri: Uri): String? = runCatching {
    c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull()

/** Alarm sounds: the phone's alarms and ringtones, Lunora's tones and the user's own file. A tap selects and plays. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoundPickerScreen(onBack: () -> Unit) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val s = app.settings
    val scope = rememberCoroutineScope()
    val preview = remember { SoundPreview(c, s) }
    var selected by remember { mutableStateOf(s.alarmSound) }
    var playing by remember { mutableStateOf<String?>(null) }
    var alarms by remember { mutableStateOf<List<AlarmSound.Item>?>(null) }
    var ringtones by remember { mutableStateOf<List<AlarmSound.Item>>(emptyList()) }
    var failed by remember { mutableStateOf(false) }

    fun stop() { preview.stop(); playing = null }
    DisposableEffect(Unit) { onDispose { preview.stop() } }
    OnLifecycle(Lifecycle.Event.ON_PAUSE) { stop() }
    LaunchedEffect(Unit) {
        val a = withContext(Dispatchers.IO) { AlarmSound.phoneSounds(c, RingtoneManager.TYPE_ALARM) }
        val r = withContext(Dispatchers.IO) { AlarmSound.phoneSounds(c, RingtoneManager.TYPE_RINGTONE) }
        alarms = a; ringtones = r
    }

    fun choose(key: String, title: String?) {
        selected = key
        s.alarmSound = key; s.alarmSoundTitle = title
        app.appScope.launch(Dispatchers.IO) { AlarmSound.prepare(app, key) }
        if (playing == key) stop() else { preview.play(key); playing = key }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { AlarmSound.importFile(c, uri) to displayName(c, uri)?.substringBeforeLast('.') } }
            failed = r.isFailure
            r.getOrNull()?.let { (key, name) -> choose(key, name ?: "My file") }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Alarm sound") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item { GroupTitle("Phone alarms") }
            item { SoundRow(DEFAULT_TITLE, selected == AlarmSound.PHONE_DEFAULT, playing == AlarmSound.PHONE_DEFAULT) { choose(AlarmSound.PHONE_DEFAULT, null) } }
            items(alarms ?: emptyList(), key = { "a" + it.key }) { i -> SoundRow(i.title, selected == i.key, playing == i.key) { choose(i.key, i.title) } }

            item { GroupTitle("Lunora tones") }
            items(Synth.ALARMS.indices.toList(), key = { "t$it" }) { i ->
                val key = AlarmSound.builtin(i)
                SoundRow(toneTitle(i), selected == key, playing == key) { choose(key, null) }
            }
            item { SoundRow(RANDOM_TITLE, selected == AlarmSound.RANDOM, playing == AlarmSound.RANDOM, "A different Lunora tone each time") { choose(AlarmSound.RANDOM, null) } }

            item { GroupTitle("My file") }
            if (selected.startsWith("file:")) item {
                val key = selected
                SoundRow(s.alarmSoundTitle ?: "My file", true, playing == key) { choose(key, s.alarmSoundTitle) }
            }
            item {
                Text(
                    if (failed) "That file couldn't be read. Choose another audio file…" else "Choose an audio file…",
                    Modifier.fillMaxWidth().clickable { stop(); pick.launch(arrayOf("audio/*")) }.padding(horizontal = 28.dp, vertical = 16.dp),
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (ringtones.isNotEmpty()) item { GroupTitle("Phone ringtones") }
            items(ringtones, key = { "r" + it.key }) { i -> SoundRow(i.title, selected == i.key, playing == i.key) { choose(i.key, i.title) } }
        }
    }
}

@Composable
private fun GroupTitle(t: String) =
    Text(t, Modifier.padding(start = 28.dp, end = 28.dp, top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun SoundRow(title: String, selected: Boolean, playing: Boolean, sub: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Column(Modifier.weight(1f)) {
            Text(title)
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Icon(if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow, if (playing) "Stop" else "Play", Modifier.padding(end = 12.dp),
            tint = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
