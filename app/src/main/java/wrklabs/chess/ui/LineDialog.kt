/*
 * Copyright (C) 2026 naveen s
 * SPDX-License-Identifier: GPL-3.0-or-later. See NOTICE.
 */
package wrklabs.chess.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import wrklabs.chess.engine.PieceColor
import wrklabs.chess.training.CustomLessons
import wrklabs.chess.ui.theme.Palette

/**
 * Keeps an opening line of your own from PGN: pasted, picked from a file, or handed in ([initial], as from the analysis
 * board). Its variations are the lines Maia can answer with in Play.
 */
@Composable
fun LineDialog(initial: String, side: PieceColor, onDismiss: () -> Unit, onSaved: () -> Unit) {
    val c = Palette.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(initial) }
    var title by remember { mutableStateOf("") }
    var plays by remember { mutableStateOf(side) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            ?.let { text = it; error = null } ?: run { error = "That file could not be read." }
    }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = c.cardHigh,
        title = { Text("New opening line", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name (optional)") })
                Segmented(listOf(PieceColor.WHITE to "I play White", PieceColor.BLACK to "I play Black"), plays, { plays = it }, Modifier.fillMaxWidth())
                androidx.compose.material3.OutlinedTextField(text, { text = it; error = null }, Modifier.fillMaxWidth().height(160.dp), isError = error != null, label = { Text("PGN, with variations") }, placeholder = { Text("1. d4 d5 2. c4 …") })
                error?.let { Text(it, color = c.danger, style = MaterialTheme.typography.bodySmall) }
                TextButton({ picker.launch("*/*") }) { Text("Choose a PGN file…") }
            }
        },
        confirmButton = {
            TextButton({
                busy = true
                scope.launch { val e = CustomLessons.save(context, text, title, plays); busy = false; if (e == null) { onSaved(); onDismiss() } else error = e }
            }, enabled = text.isNotBlank() && !busy) { Text("Save") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
