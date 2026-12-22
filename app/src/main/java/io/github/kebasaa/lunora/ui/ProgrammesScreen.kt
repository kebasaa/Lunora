package io.github.kebasaa.lunora.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.kebasaa.lunora.core.programme.ModuleType
import io.github.kebasaa.lunora.core.programme.Programme
import io.github.kebasaa.lunora.programme.ProgrammeStore
import io.github.kebasaa.lunora.sleepaid.SleepAid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Sleep programmes: packs → programmes → modules, with optional in-order unlocking (08 §8, Lunora). */
@Composable
fun ProgrammesScreen(onBack: () -> Unit) {
    val c = LocalContext.current
    val store = remember { ProgrammeStore(c) }
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    val packs = remember(refresh) { store.packs() }
    var open by remember { mutableStateOf<Pair<ProgrammeStore.Loaded, Programme>?>(null) }
    var moduleId by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var inOrder by remember { mutableStateOf(store.inOrder) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val r = runCatching { c.contentResolver.openInputStream(uri)!!.use { store.import(it) } }
            withContext(Dispatchers.Main) { message = r.fold({ "Added \"$it\"." }, { "Couldn't add the pack: ${it.message}" }); refresh++ }
        }
    }

    BackHandler { if (moduleId != null) moduleId = null else if (open != null) open = null else onBack() }
    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
        val o = open
        val m = moduleId
        when {
            o != null && m != null -> ModuleView(store, o, m, inOrder, onDone = { moduleId = null; refresh++ })
            o != null -> {
                val (l, p) = o
                val progress = remember(refresh) { store.progress(l.pack.id, p.id) }
                Text(p.title, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.headlineSmall)
                if (p.description.isNotBlank()) Text(p.description, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
                LinearProgressIndicator({ progress.fraction(p).toFloat() }, Modifier.fillMaxWidth().padding(20.dp))
                p.modules.forEach { mod ->
                    val unlocked = progress.isUnlocked(p, mod.id, inOrder)
                    val done = mod.id in progress.completed
                    Section {
                        Row(Modifier.fillMaxWidth().clickable(enabled = unlocked) { moduleId = mod.id }, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (done) "✓" else if (unlocked) "○" else "🔒", Modifier.padding(end = 12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(mod.title)
                                mod.minutes?.let { Text("$it min", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
                TextButton(onClick = { store.save(l.pack.id, p.id, progress.reset()); refresh++ }, Modifier.padding(horizontal = 12.dp)) { Text("Start over") }
                TextButton(onClick = { open = null }, Modifier.padding(horizontal = 12.dp)) { Text("Back") }
            }
            else -> {
                Text("Sleep programmes", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.headlineMedium)
                packs.forEach { l ->
                    l.pack.collections.forEach { col ->
                        Section(col.title) {
                            if (col.description.isNotBlank()) Text(col.description, style = MaterialTheme.typography.bodySmall)
                            col.programmes.forEach { p ->
                                val pr = remember(refresh) { store.progress(l.pack.id, p.id) }
                                Column(Modifier.fillMaxWidth().clickable { open = l to p }.padding(vertical = 8.dp)) {
                                    Text(p.title, style = MaterialTheme.typography.titleMedium)
                                    Text("${p.modules.size} steps · ${Math.round(pr.fraction(p) * 100)} % done", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Text("${l.pack.title} · ${l.pack.licence.ifBlank { "no licence given" }}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (!l.bundled) TextButton(onClick = { store.remove(l); refresh++ }) { Text("Remove pack") }
                        }
                    }
                }
                Section("Options") {
                    SwitchRow("Unlock steps in order", inOrder) { inOrder = it; store.inOrder = it }
                    TextButton(onClick = { importer.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("Add a programme pack (.zip)") }
                }
                TextButton(onClick = onBack, Modifier.padding(horizontal = 12.dp)) { Text("Back") }
            }
        }
    }
    message?.let { AlertDialog(onDismissRequest = { message = null }, text = { Text(it) }, confirmButton = { TextButton(onClick = { message = null }) { Text("OK") } }) }
}

@Composable
private fun ModuleView(store: ProgrammeStore, o: Pair<ProgrammeStore.Loaded, Programme>, id: String, inOrder: Boolean, onDone: () -> Unit) {
    val c = LocalContext.current
    val (l, p) = o
    val m = p.modules.first { it.id == id }
    var answer by remember { mutableStateOf(store.progress(l.pack.id, p.id).answers[id]) }
    fun complete(a: String? = null) {
        store.save(l.pack.id, p.id, store.progress(l.pack.id, p.id).complete(p, id, inOrder, a))
        onDone()
    }
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(m.title, style = MaterialTheme.typography.headlineSmall)
        if (m.type != ModuleType.QUESTION) ProgrammeStore.paragraphs(m).forEach { Text(it) }
        when (m.type) {
            ModuleType.AUDIO, ModuleType.AUDIO_GROUP -> m.media.forEachIndexed { i, path ->
                val key = store.mediaKey(l, path)
                OutlinedButton(enabled = key != null, onClick = { key?.let { SleepAid.start(c, it, m.minutes ?: 15) } }) {
                    Text(if (m.media.size > 1) "Play part ${i + 1}" else "Play")
                }
            }
            ModuleType.VIDEO -> m.media.firstOrNull()?.let { store.mediaKey(l, it) }?.let { key ->
                OutlinedButton(onClick = {
                    runCatching {
                        val f = java.io.File(key.removePrefix("file:"))
                        val uri = androidx.core.content.FileProvider.getUriForFile(c, c.packageName + ".files", f)
                        c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, "video/*").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }
                }) { Text("Watch") }
            }
            ModuleType.QUESTION -> {
                Text(m.body)
                m.options.forEach { opt ->
                    OutlinedButton(onClick = { answer = opt; complete(opt) }, Modifier.fillMaxWidth()) { Text(if (answer == opt) "✓ $opt" else opt) }
                }
            }
            ModuleType.TEXT -> Unit
        }
        if (m.type == ModuleType.AUDIO || m.type == ModuleType.AUDIO_GROUP) OutlinedButton(onClick = { SleepAid.stop(c) }) { Text("Stop sound") }
        if (m.type != ModuleType.QUESTION) Button(onClick = { complete() }, Modifier.fillMaxWidth()) { Text("Done") }
        TextButton(onClick = onDone) { Text("Back") }
    }
}
