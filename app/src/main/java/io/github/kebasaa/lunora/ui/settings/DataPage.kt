package io.github.kebasaa.lunora.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.kebasaa.lunora.LunoraApp
import io.github.kebasaa.lunora.core.io.GenericCsv
import io.github.kebasaa.lunora.data.Exporter
import io.github.kebasaa.lunora.ui.Choice
import io.github.kebasaa.lunora.ui.Confirm
import io.github.kebasaa.lunora.ui.ConfirmDialog
import io.github.kebasaa.lunora.ui.MessageDialog
import io.github.kebasaa.lunora.ui.Page
import io.github.kebasaa.lunora.ui.Section
import io.github.kebasaa.lunora.ui.Toggle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Export, import and erasing. The work runs in the app's own scope, so leaving the page doesn't cut it short. */
@Composable
internal fun DataPage(onBack: () -> Unit) = Page("Your data", onBack) {
    val c = LocalContext.current
    val app = LunoraApp.instance
    val s = app.settings
    val exporter = remember { Exporter(c.applicationContext, app.db, s) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    var includeAudio by remember { mutableStateOf(true) }
    var csvOnly by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        app.appScope.launch(Dispatchers.IO) {
            val r = runCatching {
                c.contentResolver.openOutputStream(uri)!!.use { out ->
                    if (csvOnly) out.write(exporter.csv().toByteArray()) else exporter.exportArchive(out, includeAudio)
                }
            }
            withContext(Dispatchers.Main) { message = if (r.isSuccess) "Export saved." else "Export failed: ${r.exceptionOrNull()?.message}" }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        app.appScope.launch(Dispatchers.IO) {
            val r = runCatching { c.contentResolver.openInputStream(uri)!!.use { exporter.importArchive(it, replace = false) } }
            withContext(Dispatchers.Main) {
                message = r.fold({ "Imported ${it.imported} nights, skipped ${it.skipped} that already existed." }, { "Import failed: ${it.message}" })
            }
        }
    }
    var csvTable by remember { mutableStateOf<GenericCsv.Table?>(null) }
    val csvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        app.appScope.launch(Dispatchers.IO) {
            val t = runCatching { c.contentResolver.openInputStream(uri)!!.use { GenericCsv.parse(it.readBytes().toString(Charsets.UTF_8)) } }.getOrNull()
            withContext(Dispatchers.Main) { if (t == null || t.header.isEmpty()) message = "That file couldn't be read as CSV." else csvTable = t }
        }
    }

    Section("Export") {
        Toggle("Spreadsheet (CSV) only", csvOnly) { csvOnly = it }
        if (!csvOnly) Toggle("Include sound clips", includeAudio) { includeAudio = it }
        TextButton(onClick = {
            val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))
            exportLauncher.launch(if (csvOnly) "lunora-$stamp.csv" else "lunora-export-$stamp.zip")
        }) { Text("Export data") }
    }
    Section("Import") {
        TextButton(onClick = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("Import a Lunora archive") }
        TextButton(onClick = { csvLauncher.launch(arrayOf("text/*", "application/csv", "application/octet-stream")) }) { Text("Import from another sleep app (CSV)") }
    }
    Section("Erase") {
        var alsoSettings by remember { mutableStateOf(false) }
        var alsoHealth by remember { mutableStateOf(false) }
        Toggle("Also reset settings and goals", alsoSettings) { alsoSettings = it }
        Toggle("Also remove Lunora's Health Connect entries", alsoHealth) { alsoHealth = it }
        TextButton(onClick = { confirm = Confirm("Erase all nights and clips? This can't be undone.") { app.appScope.launch(Dispatchers.IO) { app.repo.eraseAll(alsoSettings, alsoHealth) } } }) {
            Text("Erase all data", color = MaterialTheme.colorScheme.error)
        }
    }
    csvTable?.let { t ->
        CsvMappingDialog(t, onDismiss = { csvTable = null }) { m ->
            csvTable = null
            app.appScope.launch(Dispatchers.IO) {
                val read = GenericCsv.read(t, m, java.time.ZoneId.systemDefault())
                val r = exporter.importGeneric(read.nights)
                withContext(Dispatchers.Main) {
                    message = "Imported ${r.imported} nights. Skipped ${r.skipped} already in Lunora and ${read.skipped} rows that couldn't be read."
                }
            }
        }
    }
    MessageDialog(message) { message = null }
    ConfirmDialog(confirm) { confirm = null }
}

/** Column mapping for a CSV from another app: start, end, and optionally quality (07 §5.4). */
@Composable
private fun CsvMappingDialog(t: GenericCsv.Table, onDismiss: () -> Unit, onImport: (GenericCsv.Mapping) -> Unit) {
    val guess = remember { GenericCsv.guess(t.header) }
    var start by remember { mutableIntStateOf(guess?.start ?: 0) }
    var end by remember { mutableIntStateOf(guess?.end ?: minOf(1, t.header.lastIndex)) }
    var quality by remember { mutableStateOf(guess?.quality) }
    val cols = t.header.mapIndexed { i, h -> i to h.ifBlank { "Column ${i + 1}" } }
    val preview = remember(start, end, quality) {
        GenericCsv.read(t, GenericCsv.Mapping(start, end, quality), java.time.ZoneId.systemDefault())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Which columns?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice("Went to bed", cols, start) { start = it }
                Choice("Got up", cols, end) { end = it }
                Choice("Sleep quality (optional)", listOf<Pair<Int?, String>>(null to "None") + cols.map { it.first to it.second }, quality) { quality = it }
                Text("${preview.nights.size} nights can be read" + if (preview.skipped > 0) ", ${preview.skipped} rows can't." else ".",
                    style = MaterialTheme.typography.bodySmall)
                preview.nights.firstOrNull()?.let { n ->
                    val f = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                    Text("First: ${f.format(java.util.Date(n.startMs))} – ${f.format(java.util.Date(n.endMs))}" + (n.quality?.let { " · ${Math.round(it * 100)} %" } ?: ""),
                        style = MaterialTheme.typography.bodySmall)
                }
                Text("Imported nights only have these summary values; they have no graph or sounds.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(enabled = preview.nights.isNotEmpty(), onClick = { onImport(GenericCsv.Mapping(start, end, quality)) }) { Text("Import") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
