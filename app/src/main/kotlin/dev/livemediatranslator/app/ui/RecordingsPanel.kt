package dev.livemediatranslator.app.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.livemediatranslator.app.settings.SettingsRepository
import kotlinx.coroutines.launch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.core.content.FileProvider
import java.io.File

/** Debug builds: caption recordings, share the latest, delete older ones; test switches. */
@Composable
fun RecordingsPanel(settingsRepo: SettingsRepository) {
    val context = LocalContext.current
    val settings by settingsRepo.settings.collectAsStateWithLifecycle(null)
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val files = remember(version) { sessionFiles(context) }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Recordings: ${files.size} (${files.sumOf { it.length() } / 1024} KB)" + (files.firstOrNull()?.let { " · latest ${it.name}" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { shareLatest(context); version++ }, enabled = files.isNotEmpty()) { Text("Share latest") }
            OutlinedButton(onClick = { confirmDelete = true }, enabled = files.size > 1) { Text("Delete older") }
            TextButton(onClick = { version++ }) { Text("Refresh") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Simulate unknown Live Caption layout", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Switch(
                checked = settings?.simulateUnknownLayout == true,
                onCheckedChange = { on -> scope.launch { settingsRepo.setSimulateUnknownLayout(on) } },
            )
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete older recordings?") },
            text = { Text("Deletes ${files.size - 1} file(s) and keeps the latest one. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; sessionFiles(context).drop(1).forEach { it.delete() }; version++ }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** Newest first. The directory exists only in debug builds. */
private fun sessionFiles(context: Context): List<File> =
    File(context.filesDir, "captions").listFiles { f -> f.name.endsWith(".jsonl") }
        ?.sortedByDescending { it.name }
        .orEmpty()

/** Shares only the newest session file (the current one while the service runs). */
private fun shareLatest(context: Context) {
    val latest = sessionFiles(context).firstOrNull() ?: return
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", latest)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share ${latest.name}"))
}
