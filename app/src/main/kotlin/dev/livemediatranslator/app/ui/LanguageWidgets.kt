package dev.livemediatranslator.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.livemediatranslator.app.translate.Languages
import dev.livemediatranslator.app.translate.ModelManager.Status

/** A searchable list of languages to pick one from. */
@Composable
fun LanguagePickerDialog(title: String, choices: List<String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = remember(query, choices) {
        val q = query.trim()
        if (q.isEmpty()) choices else choices.filter { Languages.name(it).contains(q, ignoreCase = true) || it.equals(q, ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (shown.isEmpty()) Text("No language matches.", Modifier.padding(vertical = 12.dp))
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(shown) { tag ->
                    Text(
                        Languages.name(tag),
                        Modifier.fillMaxWidth().clickable { onPick(tag) }.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Chosen video languages with their model state; tap one to remove it, "+ Add" to add. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoLanguageChips(
    chosen: Set<String>,
    models: Map<String, Status>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        chosen.sortedBy { Languages.englishName(it) }.forEach { tag ->
            InputChip(
                selected = true,
                onClick = { onRemove(tag) },
                label = { Text("${Languages.englishName(tag)}${modelMark(models[tag])}  ✕") },
            )
        }
        AssistChip(onClick = { picking = true }, label = { Text("+ Add language") })
    }
    if (picking) {
        LanguagePickerDialog(
            title = "Videos are in…",
            choices = Languages.all.filter { it !in chosen },
            onPick = { picking = false; onAdd(it) },
            onDismiss = { picking = false },
        )
    }
}

/** " ✓", " (downloading…)", " (download failed)" or nothing. */
fun modelMark(s: Status?): String = when (s) {
    Status.DOWNLOADED -> " ✓"
    Status.DOWNLOADING -> " (downloading…)"
    Status.FAILED -> " (download failed)"
    else -> ""
}
