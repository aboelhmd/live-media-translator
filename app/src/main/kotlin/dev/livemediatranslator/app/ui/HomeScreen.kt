package dev.livemediatranslator.app.ui

import android.app.Activity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.livemediatranslator.app.pipeline.Live
import dev.livemediatranslator.app.settings.Settings
import dev.livemediatranslator.app.settings.SettingsRepository
import dev.livemediatranslator.app.setup.SystemChecks
import dev.livemediatranslator.app.translate.Languages
import dev.livemediatranslator.app.translate.ModelManager.Status
import dev.livemediatranslator.core.CaptureState
import dev.livemediatranslator.core.SetupChecklist
import dev.livemediatranslator.core.SetupFacts
import dev.livemediatranslator.core.SetupStatus
import dev.livemediatranslator.core.SetupStepId
import kotlinx.coroutines.launch

/** The onboarding checklist; once everything is set, a short "ready" card. */
@Composable
fun HomeScreen(settingsRepo: SettingsRepository) {
    val activity = LocalContext.current as Activity
    val settings by settingsRepo.settings.collectAsStateWithLifecycle(null)
    val models by Live.models.status.collectAsStateWithLifecycle()
    val live by Live.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val actions = remember { LanguageActions(settingsRepo, Live.appScope) }

    var liveCaption by remember { mutableStateOf(SystemChecks.liveCaptionOn(activity)) }
    var serviceEnabled by remember { mutableStateOf(SystemChecks.serviceEnabled(activity)) }
    LifecycleResumeEffect(Unit) {
        liveCaption = SystemChecks.liveCaptionOn(activity)
        serviceEnabled = SystemChecks.serviceEnabled(activity)
        actions.refreshModels()
        onPauseOrDispose {}
    }
    DisposableEffect(Unit) {
        val unwatch = SystemChecks.watchLiveCaption(activity) { liveCaption = SystemChecks.liveCaptionOn(activity) }
        onDispose { unwatch() }
    }

    val s = settings ?: return
    // Before Phase 4 there was no "video languages" setting: adopt the models already on the phone.
    LaunchedEffect(s.videoLanguagesChosen, models) {
        if (!s.videoLanguagesChosen) {
            val have = models.filterValues { it == Status.DOWNLOADED }.keys - "en" - s.target
            if (have.isNotEmpty()) settingsRepo.setVideoLanguages(have)
        }
    }

    val report = SetupChecklist.evaluate(
        SetupFacts(
            liveCaptionOn = liveCaption,
            captionWindowSeen = s.liveCaptionSeen,
            serviceEnabled = serviceEnabled,
            serviceConnected = live.running,
            videoLanguages = s.videoLanguages,
            target = s.target,
            downloadedModels = models.filterValues { it == Status.DOWNLOADED }.keys,
            downloadingModels = models.filterValues { it == Status.DOWNLOADING }.keys,
            translationShown = s.translationShown,
        )
    )
    var showSteps by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Media Translator", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Translates Live Caption into ${Languages.englishName(s.target)} and shows it in a floating box over any video.",
            style = MaterialTheme.typography.bodyMedium,
        )

        if (live.capture == CaptureState.UNRECOGNISED) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Can't read Live Caption", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Live Caption is on screen, but its layout is not the one Media Translator knows. This usually " +
                            "follows an update of Android System Intelligence (the app behind Live Caption). " +
                            "Media Translator needs an update to read it again.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        MissingDetectedLanguage(s, live.source.takeIf { !live.sourceFixed }, models, actions)

        // After the first translation, the reader gets an on/off switch (banking apps).
        val paused = s.translationShown && !serviceEnabled
        if (s.translationShown) {
            ReaderSwitchCard(
                on = serviceEnabled,
                canSwitchOn = SystemChecks.canSwitchReaderOn(activity),
                onChange = { on ->
                    if (on) {
                        if (!SystemChecks.turnReaderOn(activity)) SystemChecks.openServiceSettings(activity)
                    } else {
                        SystemChecks.turnReaderOff(activity)
                    }
                    scope.launch {
                        delay(SWITCH_SETTLE_MS)
                        serviceEnabled = SystemChecks.serviceEnabled(activity)
                        liveCaption = SystemChecks.liveCaptionOn(activity)
                    }
                },
            )
        }

        if (report.ready) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("✓ Ready", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Play a video in ${s.videoLanguages.joinToString(" or ") { Languages.englishName(it) }} with Live Caption on. " +
                            "The translation floats over the video; drag the box to move it.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Floating translation", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        Switch(checked = s.overlayEnabled, onCheckedChange = { on -> scope.launch { settingsRepo.setOverlayEnabled(on) } })
                    }
                }
            }
            TextButton(onClick = { showSteps = !showSteps }) { Text(if (showSteps) "Hide setup steps" else "Show setup steps") }
        }
        if (paused) {
            TextButton(onClick = { showSteps = !showSteps }) { Text(if (showSteps) "Hide setup steps" else "Show setup steps") }
        }
        if ((!report.ready && !paused) || showSteps) {
            val st = { id: SetupStepId -> report.step(id) }

            val service = st(SetupStepId.SERVICE).status
            StepCard(1, "Let Media Translator read the captions", service, report.next == SetupStepId.SERVICE,
                when (service) {
                    SetupStatus.DONE -> "Allowed"
                    SetupStatus.WAITING -> "Allowed, starting…"
                    else -> "Not allowed yet"
                },
            ) {
                Text(
                    "Android asks for an accessibility permission. Media Translator uses it only to read the Live Caption text: " +
                        "no audio, no other apps.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(onClick = { SystemChecks.openServiceSettings(activity) }) { Text("Open settings") }
                Hint(
                    if (SystemChecks.isSamsung) {
                        "In Accessibility, tap Installed apps → Media Translator caption reader, switch it on and tap Allow."
                    } else {
                        "In Accessibility, find Media Translator caption reader (under Downloaded or Installed apps), switch it on and tap Allow."
                    },
                )
                if (service == SetupStatus.TODO && SystemChecks.mayNeedRestrictedSettings(activity)) {
                    Hint(
                        "If Android says \"Restricted setting\": open App info, tap ⋮ (top right), choose " +
                            "\"Allow restricted settings\", then come back and try again.",
                    )
                    OutlinedButton(onClick = { SystemChecks.openAppInfo(activity) }) { Text("Open App info") }
                }
            }

            StepCard(2, "Turn on Live Caption", st(SetupStepId.LIVE_CAPTION).status, report.next == SetupStepId.LIVE_CAPTION,
                when (st(SetupStepId.LIVE_CAPTION).status) {
                    SetupStatus.DONE -> "On"
                    SetupStatus.UNKNOWN -> "This phone does not let apps check it. Turn it on, then play any video."
                    else -> "Off"
                },
            ) {
                Text("Live Caption writes down what a video says. Media Translator translates that text.", style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { SystemChecks.openLiveCaptionSettings(activity) }) { Text("Open Live Caption settings") }
                Hint("Live Caption must also have the video's language: in Live Caption settings, open Language and download it.")
                Hint("Switching an accessibility permission on or off can turn Live Caption off. If this step shows Off again, turn it back on.")
            }

            val langs = st(SetupStepId.LANGUAGES)
            var pickingTarget by remember { mutableStateOf(false) }
            StepCard(3, "Choose languages", langs.status, report.next == SetupStepId.LANGUAGES,
                when {
                    langs.status == SetupStatus.DONE -> "Downloaded"
                    langs.status == SetupStatus.WAITING -> "Downloading…"
                    s.videoLanguages.isEmpty() -> "Pick the language of your videos"
                    else -> "To download: ${langs.missingModels.joinToString { Languages.englishName(it) }}"
                },
            ) {
                Text("Videos are in:", style = MaterialTheme.typography.labelLarge)
                VideoLanguageChips(
                    chosen = s.videoLanguages,
                    models = models,
                    onAdd = { actions.addVideoLanguage(s, it) },
                    onRemove = { actions.removeVideoLanguage(s, it, deleteModel = false) },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Translate to: ${Languages.name(s.target)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { pickingTarget = true }) { Text("Change") }
                }
                if (langs.missingModels.any { models[it] != Status.DOWNLOADING } && s.videoLanguages.isNotEmpty()) {
                    Button(onClick = { actions.downloadMissing(s.videoLanguages, s.target) }) { Text("Download") }
                }
                Hint("Each language is about 30 MB, downloaded once. Translation then works offline.")
                Live.models.lastError.collectAsStateWithLifecycle().value?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (pickingTarget) {
                LanguagePickerDialog(
                    title = "Translate to…",
                    choices = Languages.targets,
                    onPick = { pickingTarget = false; actions.setTarget(s, it) },
                    onDismiss = { pickingTarget = false },
                )
            }

            StepCard(4, "Try it", st(SetupStepId.TRY_IT).status, report.next == SetupStepId.TRY_IT,
                if (st(SetupStepId.TRY_IT).status == SetupStatus.DONE) "Working" else "Not yet",
            ) {
                Text(
                    "Play a video with speech in it. When Live Caption shows text, the translation appears in a floating box. " +
                        "Drag the box anywhere; it hides when the video stops.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** Auto-detect found a language whose model is missing. */
@Composable
private fun MissingDetectedLanguage(s: Settings, detected: String?, models: Map<String, Status>, actions: LanguageActions) {
    if (detected == null || detected !in Languages.all) return
    val st = models[detected]
    if (st == null || st == Status.DOWNLOADED) return // null: not checked yet
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "The video is in ${Languages.englishName(detected)}, which is not downloaded yet.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (st == Status.DOWNLOADING) {
                Text("Downloading…", style = MaterialTheme.typography.bodySmall)
            } else {
                Button(onClick = { actions.addVideoLanguage(s, detected) }) { Text("Download ${Languages.englishName(detected)} (about 30 MB)") }
            }
        }
    }
}

/** Caption reader on/off, for apps that refuse to run with accessibility on. */
@Composable
private fun ReaderSwitchCard(on: Boolean, canSwitchOn: Boolean, onChange: (Boolean) -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Caption reader", style = MaterialTheme.typography.titleMedium)
                    Text(if (on) "On" else "Off: nothing is translated", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = on, onCheckedChange = onChange)
            }
            Hint(
                "Turn it off before opening a banking app that will not open while an " +
                    "accessibility service is on. The \"Media Translator\" Quick Settings tile does the same.",
            )
            if (!canSwitchOn) {
                Hint("Turning it back on opens Accessibility settings. For a one-tap switch, run this once from a computer:")
                SelectionContainer {
                    Text(SystemChecks.GRANT_COMMAND, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

private const val SWITCH_SETTLE_MS = 600L

@Composable
private fun StepCard(
    number: Int,
    title: String,
    status: SetupStatus,
    isNext: Boolean,
    statusText: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val done = status == SetupStatus.DONE
    OutlinedCard(
        Modifier.fillMaxWidth(),
        border = if (isNext) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else CardDefaults.outlinedCardBorder(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    shape = CircleShape,
                    color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(28.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            if (done) "✓" else "$number",
                            color = if (done) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Finished steps stay short; the next and unfinished ones show their help.
            if (!done || isNext) content()
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
