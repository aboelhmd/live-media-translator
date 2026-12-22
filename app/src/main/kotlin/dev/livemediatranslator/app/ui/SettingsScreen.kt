package dev.livemediatranslator.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.livemediatranslator.app.pipeline.Live
import dev.livemediatranslator.app.settings.Settings
import dev.livemediatranslator.app.settings.SettingsRepository
import dev.livemediatranslator.app.translate.Languages
import dev.livemediatranslator.app.translate.ModelManager.Status
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(settingsRepo: SettingsRepository) {
    val settings by settingsRepo.settings.collectAsStateWithLifecycle(null)
    val models by Live.models.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val actions = remember { LanguageActions(settingsRepo, Live.appScope) }
    val s = settings ?: return
    var pickingTarget by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Section("Languages")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Translate to: ${Languages.name(s.target)}${modelMark(models[s.target])}", Modifier.weight(1f))
            TextButton(onClick = { pickingTarget = true }) { Text("Change") }
        }
        Text("Videos are in:", style = MaterialTheme.typography.labelLarge)
        VideoLanguageChips(s.videoLanguages, models, onAdd = { actions.addVideoLanguage(s, it) }, onRemove = { removing = it })
        Text("Each language is about 30 MB, downloaded once.", style = MaterialTheme.typography.bodySmall)

        Text("Language of the video:", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = s.fixedSource == null,
                onClick = { scope.launch { settingsRepo.setFixedSource(null) } },
                label = { Text("Detect automatically") },
            )
            s.videoLanguages.sortedBy { Languages.englishName(it) }.forEach { tag ->
                FilterChip(
                    selected = s.fixedSource == tag,
                    onClick = { scope.launch { settingsRepo.setFixedSource(tag) } },
                    label = { Text("Always ${Languages.englishName(tag)}") },
                )
            }
        }
        Text(
            "Detection follows the captions. Pick a fixed language if a video mixes languages or detection gets it wrong.",
            style = MaterialTheme.typography.bodySmall,
        )

        HorizontalDivider()
        Section("Floating translation")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Show the floating translation", Modifier.weight(1f))
            Switch(checked = s.overlayEnabled, onCheckedChange = { on -> scope.launch { settingsRepo.setOverlayEnabled(on) } })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Show the original text under each line", Modifier.weight(1f))
            Switch(checked = s.showSource, onCheckedChange = { on -> scope.launch { settingsRepo.setShowSource(on) } })
        }
        PercentSlider(
            label = "Text size",
            value = s.textScale,
            range = Settings.MIN_TEXT_SCALE..Settings.MAX_TEXT_SCALE,
            steps = 4,
            onDone = { scope.launch { settingsRepo.setTextScale(it) } },
        )
        PercentSlider(
            label = "Background",
            value = s.backgroundOpacity,
            range = 0f..1f,
            steps = 9,
            onDone = { scope.launch { settingsRepo.setBackgroundOpacity(it) } },
        )
        Text("Text size is on top of the system caption size (Accessibility → caption preferences).", style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { scope.launch { settingsRepo.resetOverlayPosition() } }) { Text("Reset box position") }
    }

    if (pickingTarget) {
        LanguagePickerDialog(
            title = "Translate to…",
            choices = Languages.targets,
            onPick = { pickingTarget = false; actions.setTarget(s, it) },
            onDismiss = { pickingTarget = false },
        )
    }
    removing?.let { tag ->
        val name = Languages.englishName(tag)
        val downloaded = models[tag] == Status.DOWNLOADED && tag != "en" && tag != s.target
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove $name?") },
            text = {
                Text(
                    if (downloaded) "Also delete the $name model (about 30 MB)? You can download it again later."
                    else "Videos in $name will no longer be translated.",
                )
            },
            confirmButton = {
                TextButton(onClick = { actions.removeVideoLanguage(s, tag, deleteModel = downloaded); removing = null }) {
                    Text(if (downloaded) "Remove and delete" else "Remove")
                }
            },
            dismissButton = {
                Row {
                    if (downloaded) {
                        TextButton(onClick = { actions.removeVideoLanguage(s, tag, deleteModel = false); removing = null }) { Text("Keep model") }
                    }
                    TextButton(onClick = { removing = null }) { Text("Cancel") }
                }
            },
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
}

/** A slider shown in percent; saves when the finger lifts. */
@Composable
private fun PercentSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, onDone: (Float) -> Unit) {
    var v by remember(value) { mutableFloatStateOf(value) }
    Column {
        Text("$label: ${(v * 100).roundToInt()} %")
        Slider(value = v, onValueChange = { v = it }, valueRange = range, steps = steps, onValueChangeFinished = { onDone(v) })
    }
}
