package wrklabs.chess.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import wrklabs.chess.Graph
import wrklabs.chess.backup.Backup
import wrklabs.chess.backup.BackupInfo
import wrklabs.chess.ui.theme.Palette
import java.io.InputStream

private const val PLATFORM = "android"

/** Export everything to a file, or import one (from the desktop app or another phone) in place of what is here. */
@Composable
fun ColumnScope.BackupSection() {
    val c = Palette.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var staged by remember { mutableStateOf<Backup.Staged?>(null) }
    var undo by remember { mutableStateOf(false) }
    val hasPrevious = remember(busy) { Backup.previous(context).exists() }

    fun stage(open: () -> InputStream?, isUndo: Boolean) = scope.launch {
        busy = "Reading the backup…"; note = null
        val result = withContext(Dispatchers.IO) { runCatching { open()?.use { Backup.stage(context, it) } ?: error("That file couldn't be opened.") } }
        busy = null
        result.onSuccess { staged = it; undo = isUndo }.onFailure { note = it.message ?: "That backup couldn't be read." }
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            busy = "Exporting…"; note = null
            note = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri)?.use { Backup.export(context, PLATFORM, Graph.settings.exportEntries(), it) } ?: error("That file couldn't be written.") }
                    .fold({ "Exported ${contents(it)}." }, { "Couldn't export: ${it.message}" })
            }
            busy = null
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) stage({ context.contentResolver.openInputStream(uri) }, isUndo = false)
    }

    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RButton("Export…", { exporter.launch(Backup.suggestedName()) }, Modifier.weight(1f).testTag("backup-export"), style = ButtonStyle.Tonal, enabled = busy == null)
        RButton("Import…", { importer.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }, Modifier.weight(1f).testTag("backup-import"), style = ButtonStyle.Tonal, enabled = busy == null)
    }
    busy?.let {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), color = c.brand, strokeWidth = 2.dp)
            Text(it, style = MaterialTheme.typography.bodySmall, color = c.muted, modifier = Modifier.padding(start = 8.dp))
        }
    }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.text, modifier = Modifier.padding(top = 10.dp)) }
    if (hasPrevious && busy == null) {
        Text(
            "Put back what was here before the last import",
            style = MaterialTheme.typography.bodyMedium, color = c.brand,
            modifier = Modifier.padding(top = 12.dp).clickableText { stage({ Backup.previous(context).inputStream() }, isUndo = true) },
        )
    }

    staged?.let { s ->
        AlertDialog(
            onDismissRequest = { s.discard(); staged = null },
            title = { Text(if (undo) "Put the old data back?" else "Replace everything here?") },
            text = {
                Text(
                    "${if (undo) "From before the last import" else "From ${source(s.info)}"}: ${contents(s.info)}.\n\n" +
                        "It replaces everything on this phone: games, reviews, mistakes, puzzles, notes, your opening lines and settings. " +
                        "What's here now is kept, so you can put it back. The app restarts afterwards.",
                )
            },
            confirmButton = {
                TextButton({
                    staged = null
                    scope.launch {
                        busy = "Importing…"
                        val result = withContext(Dispatchers.IO) {
                            runCatching { Backup.apply(context, s, PLATFORM, Graph.settings.exportEntries()) { Graph.settings.restore(it) } }
                        }
                        result.onSuccess { restart(context) }.onFailure { busy = null; note = "Couldn't import: ${it.message}" }
                    }
                }) { Text("Replace") }
            },
            dismissButton = { TextButton({ s.discard(); staged = null }) { Text("Cancel") } },
        )
    }
}

private fun Modifier.clickableText(onClick: () -> Unit) = this.clickable(onClick = onClick).padding(vertical = 4.dp)

internal fun source(info: BackupInfo): String {
    val where = when (info.platform) { "desktop" -> "the desktop app"; "android" -> "a phone"; else -> "another device" }
    val date = if (info.exportedAt > 0) java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(info.exportedAt)) else null
    return listOfNotNull(where, date).joinToString(", ")
}

internal fun contents(info: BackupInfo): String {
    fun n(v: Int, one: String, many: String = one + "s") = "%,d %s".format(v, if (v == 1) one else many)
    return "${n(info.games, "reviewed game")}, ${n(info.cards, "practice card")}, ${n(info.lessons, "opening line file")}"
}

/** Starts the app afresh, so everything is read from the data just put in place. */
private fun restart(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    context.startActivity(Intent.makeRestartActivityTask(intent.component))
    Runtime.getRuntime().exit(0)
}
