package dev.livemediatranslator.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.livemediatranslator.app.pipeline.Live
import dev.livemediatranslator.app.settings.Settings
import dev.livemediatranslator.app.settings.SettingsRepository
import dev.livemediatranslator.app.translate.ModelManager.Status
import dev.livemediatranslator.core.SubtitleLine
import kotlinx.coroutines.launch

/** Debug screen: overlay switch, source and translation side by side, models, stats. */
@Composable
fun LiveScreen(settingsRepo: SettingsRepository) {
    val live by Live.state.collectAsStateWithLifecycle()
    val models by Live.models.status.collectAsStateWithLifecycle()
    val modelError by Live.models.lastError.collectAsStateWithLifecycle()
    val settings by settingsRepo.settings.collectAsStateWithLifecycle(Settings())
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { Live.models.refresh(Live.LANGUAGES) }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Service: ${if (live.running) "running" else "off"}  ·  " +
                "source: ${live.source ?: "detecting…"}${if (live.sourceFixed) " (fixed)" else ""}  →  ${live.target}",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (listOf<String?>(null) + Live.LANGUAGES).forEach { tag ->
                FilterChip(
                    selected = settings.fixedSource == tag,
                    onClick = { scope.launch { settingsRepo.setFixedSource(tag) } },
                    label = { Text(tag ?: "auto") },
                )
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Floating translation", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { scope.launch { settingsRepo.resetOverlayPosition() } }) { Text("Reset position") }
            Switch(
                checked = settings.overlayEnabled,
                onCheckedChange = { on -> scope.launch { settingsRepo.setOverlayEnabled(on) } },
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        Text("Translation models (about 30 MB each, Wi-Fi recommended)", style = MaterialTheme.typography.labelMedium)
        Live.LANGUAGES.forEach { tag ->
            val st = models[tag] ?: Status.UNKNOWN
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("$tag: ${st.name.lowercase()}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                when (st) {
                    Status.DOWNLOADED -> OutlinedButton(onClick = { confirmDelete = tag }) { Text("Delete") }
                    Status.DOWNLOADING -> TextButton(onClick = { Live.models.download(tag) }) { Text("Retry") }
                    else -> OutlinedButton(onClick = { Live.models.download(tag) }) { Text("Download") }
                }
            }
        }
        confirmDelete?.let { tag ->
            AlertDialog(
                onDismissRequest = { confirmDelete = null },
                title = { Text("Delete the $tag model?") },
                text = { Text("Translation from or to $tag stops until you download it again (about 30 MB).") },
                confirmButton = { TextButton(onClick = { Live.models.delete(tag); confirmDelete = null }) { Text("Delete") } },
                dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
            )
        }
        modelError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        HorizontalDivider()

        val listState = rememberLazyListState()
        val lines = live.history
        LaunchedEffect(lines.size) { if (lines.isNotEmpty()) listState.animateScrollToItem(lines.size - 1) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(lines, key = { it.id }) { PairRow(it) }
        }
        live.subtitle.tail?.let { tail ->
            HorizontalDivider()
            PairRow(tail)
        }
        HorizontalDivider()
        Text(
            "calls ${live.calls} · avg ${live.avgCallMs} ms · max ${live.maxCallMs} ms · " +
                "last sentence commit→shown ${live.lastSentenceMs} ms",
            style = MaterialTheme.typography.bodySmall,
        )
        live.subtitle.error?.let {
            Text("last error: $it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PairRow(line: SubtitleLine) {
    val style = if (line.final) FontStyle.Normal else FontStyle.Italic
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(line.source, Modifier.weight(1f), fontStyle = style, style = MaterialTheme.typography.bodyMedium)
        Text(
            line.translation ?: "…",
            Modifier.weight(1f),
            fontStyle = style,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
