package io.github.kebasaa.lunora.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SelfImprovement
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SleepAidScreen(onBack: () -> Unit, onProgrammes: () -> Unit = {}) {
    val c = LocalContext.current
    val s = LunoraApp.instance.settings
    var refresh by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf(s.sleepAidSound) }
    var timer by remember { mutableIntStateOf(s.sleepAidTimer) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "sound"
        val dir = SleepAid.userDir(c).apply { mkdirs() }
        // A file that can't be read is simply not added.
        runCatching { c.contentResolver.openInputStream(uri)?.use { inp -> File(dir, name.replace('/', '_')).outputStream().use { inp.copyTo(it) } } }
        refresh++
    }
    val now by SleepAid.now.collectAsState()
    val failed by SleepAid.failed.collectAsState()
    Page("Sleep sounds", onBack) {
        Section {
            key(refresh) {
                SleepAid.all(c).forEach { snd ->
                    val playing = now == snd.key
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            selected = snd.key; s.sleepAidSound = snd.key
                            if (playing) SleepAid.stop(c) else SleepAid.start(c, snd.key, timer)
                        }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected == snd.key, null, Modifier.padding(end = 14.dp))
                        Text(snd.title ?: c.getString(snd.titleRes!!), Modifier.weight(1f))
                        if (snd.key.startsWith("file:")) IconButton(onClick = {
                            if (playing) SleepAid.stop(c)
                            File(snd.key.removePrefix("file:")).delete()
                            if (s.sleepAidSound == snd.key) { s.sleepAidSound = null; selected = null }
                            refresh++
                        }) { Icon(Icons.Filled.Delete, "Remove") }
                        Icon(if (playing) Icons.Filled.Stop else Icons.Filled.PlayArrow, if (playing) "Stop" else "Play",
                            tint = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (failed) Text("That sound couldn't be played.", color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { pick.launch(arrayOf("audio/*")) }) { Text("Add my own sound") }
        }
        Section("Stop after") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "When I fall asleep", 10 to "10 min", 20 to "20 min", 30 to "30 min", 45 to "45 min", 60 to "1 h", 90 to "1.5 h", -1 to "All night").forEach { (m, l) ->
                    FilterChip(timer == m, { timer = m; s.sleepAidTimer = m }, label = { Text(l) })
                }
            }
            Text("Without tracking, \"When I fall asleep\" means after 30 min. While a sound plays, Lunora doesn't record clips, since it would hear its own sound.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Section {
            SwitchRow("Start with every night", s.sleepAidWithSession) { s.sleepAidWithSession = it }
            SettingRow(Icons.Filled.SelfImprovement, "Sleep programmes", onClick = onProgrammes)
        }
    }
}
