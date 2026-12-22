package dev.livemediatranslator.app.translate

import android.os.SystemClock
import android.util.Log
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * ML Kit translation models on the device: status, download, delete.
 * Downloads happen only when the user asks (about 30 MB per language).
 * Logs `MDL` lines under the FMT tag: model names and timings only.
 */
class ModelManager(private val scope: CoroutineScope) {

    enum class Status { UNKNOWN, MISSING, DOWNLOADING, DOWNLOADED, FAILED }

    private val manager = RemoteModelManager.getInstance()
    private val _status = MutableStateFlow<Map<String, Status>>(emptyMap())
    val status: StateFlow<Map<String, Status>> = _status.asStateFlow()
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private fun model(tag: String): TranslateRemoteModel {
        val lang = TranslateLanguage.fromLanguageTag(tag) ?: throw UnsupportedLanguage(tag)
        return TranslateRemoteModel.Builder(lang).build()
    }

    /** Re-reads which of [tags] are downloaded. */
    fun refresh(tags: Collection<String>) {
        scope.launch {
            val downloaded = try {
                manager.getDownloadedModels(TranslateRemoteModel::class.java).await().map { it.language }.toSet()
            } catch (e: Exception) {
                _lastError.value = "list models: ${e.message}"; return@launch
            }
            _status.update { old ->
                old + tags.associateWith { tag ->
                    val lang = TranslateLanguage.fromLanguageTag(tag)
                    when {
                        lang != null && lang in downloaded -> Status.DOWNLOADED
                        old[tag] == Status.DOWNLOADING -> Status.DOWNLOADING
                        else -> Status.MISSING
                    }
                }
            }
        }
    }

    /** Starts a download. Calling it again while one runs is a retry: ML Kit joins them. */
    fun download(tag: String, wifiOnly: Boolean = false) {
        _status.update { it + (tag to Status.DOWNLOADING) }
        _lastError.value = null
        scope.launch {
            val start = SystemClock.elapsedRealtime()
            Log.i(TAG, "MDL download $tag start wifiOnly=$wifiOnly")
            try {
                val conditions = DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()
                manager.download(model(tag), conditions).await()
                Log.i(TAG, "MDL download $tag done ${SystemClock.elapsedRealtime() - start} ms")
                _status.update { it + (tag to Status.DOWNLOADED) }
            } catch (e: Exception) {
                Log.w(TAG, "MDL download $tag failed after ${SystemClock.elapsedRealtime() - start} ms: $e")
                _lastError.value = "download $tag: ${e.message}"
                _status.update { it + (tag to Status.FAILED) }
            }
        }
    }

    fun delete(tag: String) {
        scope.launch {
            Log.i(TAG, "MDL delete $tag")
            try {
                manager.deleteDownloadedModel(model(tag)).await()
                _status.update { it + (tag to Status.MISSING) }
            } catch (e: Exception) {
                Log.w(TAG, "MDL delete $tag failed: $e")
                _lastError.value = "delete $tag: ${e.message}"
            }
        }
    }

    private companion object {
        const val TAG = "FMT"
    }

    /** Which of [tags] have no model on the device. */
    suspend fun missing(tags: Collection<String>): List<String> = tags.filter { tag ->
        runCatching { !manager.isModelDownloaded(model(tag)).await() }.getOrDefault(true)
    }
}

class UnsupportedLanguage(tag: String) : Exception("ML Kit cannot translate '$tag'")
/** Its message is shown to the user as is, e.g. in the overlay. */
class ModelMissing(tags: List<String>) :
    Exception("${tags.joinToString(" and ") { Languages.englishName(it) }} not downloaded. $HINT") {
    companion object {
        const val HINT = "Open Media Translator to add it."
    }
}
