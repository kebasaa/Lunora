package io.github.kebasaa.lunora.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.sleepaid.SleepAid
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SleepAidScreen(onBack: () -> Unit, onProgrammes: () -> Unit = {}) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    var refresh by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(s.sleepAidSound) }
    var timer by remember { mutableIntStateOf(s.sleepAidTimer) }
    var withSession by remember { mutableStateOf(s.sleepAidWithSession) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "sound"
        val dir = SleepAid.userDir(c).apply { mkdirs() }
        c.contentResolver.openInputStream(uri)?.use { inp -> File(dir, name.replace('/', '_')).outputStream().use { inp.copyTo(it) } }
        refresh++
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        TopAppBar(title = { Text("Sleep sounds") }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
        TextButton(onClick = onProgrammes, Modifier.padding(horizontal = 12.dp)) { Text("Sleep programmes →") }
        Section("Sounds") {
            key(refresh) {
                SleepAid.all(c).forEach { snd ->
                    Row(Modifier.clickable { selected = snd.key; s.sleepAidSound = snd.key; SleepAid.start(c, snd.key, timer) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected == snd.key, { selected = snd.key; s.sleepAidSound = snd.key; SleepAid.start(c, snd.key, timer) })
                        Text(snd.title ?: c.getString(snd.titleRes!!), Modifier.weight(1f))
                        if (snd.key.startsWith("file:")) IconButton(onClick = { File(snd.key.removePrefix("file:")).delete(); refresh++ }) { Icon(Icons.Filled.Delete, "Remove") }
                    }
                }
            }
            TextButton(onClick = { pick.launch(arrayOf("audio/*")) }) { Text("Add my own sound") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { SleepAid.stop(c) }) { Text("Stop playing") }
            }
        }
        Section("Stop after") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "When I fall asleep", 10 to "10 min", 20 to "20 min", 30 to "30 min", 45 to "45 min", 60 to "1 h", 90 to "1.5 h", -1 to "All night").forEach { (m, l) ->
                    FilterChip(timer == m, { timer = m; s.sleepAidTimer = m }, label = { Text(l) })
                }
            }
            Text("While a sound plays, Lunora doesn't record clips, since it would hear its own sound.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Section {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Start with every night", Modifier.weight(1f))
                Switch(withSession, { withSession = it; s.sleepAidWithSession = it })
            }
        }
    }
}

@Composable
private fun key(k: Any, content: @Composable () -> Unit) = androidx.compose.runtime.key(k) { content() }
