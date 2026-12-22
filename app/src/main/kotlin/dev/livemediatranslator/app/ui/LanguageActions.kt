package dev.livemediatranslator.app.ui

import dev.livemediatranslator.app.pipeline.Live
import dev.livemediatranslator.app.settings.Settings
import dev.livemediatranslator.app.settings.SettingsRepository
import dev.livemediatranslator.app.translate.Languages
import dev.livemediatranslator.app.translate.ModelManager.Status
import dev.livemediatranslator.core.SetupChecklist
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Language choices that also fetch the models they need (about 30 MB each). */
class LanguageActions(private val repo: SettingsRepository, private val scope: CoroutineScope) {

    fun addVideoLanguage(s: Settings, tag: String) = scope.launch {
        val langs = s.videoLanguages + tag
        repo.setVideoLanguages(langs)
        downloadMissing(langs, s.target)
    }

    /** Removes [tag]; deletes its model too when [deleteModel] and nothing else needs it. */
    fun removeVideoLanguage(s: Settings, tag: String, deleteModel: Boolean) = scope.launch {
        val langs = s.videoLanguages - tag
        repo.setVideoLanguages(langs)
        if (fixedSourceGone(s, langs)) repo.setFixedSource(null)
        if (deleteModel && tag !in SetupChecklist.neededModels(langs, s.target)) Live.models.delete(tag)
    }

    fun setTarget(s: Settings, tag: String) = scope.launch {
        repo.setTarget(tag)
        downloadMissing(s.videoLanguages, tag)
    }

    /** Starts downloads for needed models that are neither downloaded nor downloading. */
    fun downloadMissing(videoLanguages: Set<String>, target: String) {
        val status = Live.models.status.value
        SetupChecklist.neededModels(videoLanguages, target)
            .filter { status[it] != Status.DOWNLOADED && status[it] != Status.DOWNLOADING }
            .forEach { Live.models.download(it) }
    }

    /** Re-reads model state for every language the app may need. */
    fun refreshModels() = Live.models.refresh(Languages.all)

    private fun fixedSourceGone(s: Settings, langs: Set<String>) = s.fixedSource != null && s.fixedSource !in langs
}
