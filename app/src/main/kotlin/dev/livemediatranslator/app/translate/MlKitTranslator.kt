package dev.livemediatranslator.app.translate

import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import dev.livemediatranslator.core.Translator
import kotlinx.coroutines.tasks.await
import com.google.mlkit.nl.translate.Translator as MlKitClient

/**
 * On-device ML Kit translation. Never downloads models by itself: a missing
 * model fails with [ModelMissing], which the debug screen shows.
 */
class MlKitTranslator(private val models: ModelManager) : Translator, AutoCloseable {

    private val clients = HashMap<String, MlKitClient>()

    override suspend fun translate(text: String, from: String, to: String): String {
        val src = TranslateLanguage.fromLanguageTag(from) ?: throw UnsupportedLanguage(from)
        val dst = TranslateLanguage.fromLanguageTag(to) ?: throw UnsupportedLanguage(to)
        if (src == dst) return text
        val client = synchronized(clients) {
            clients.getOrPut("$src>$dst") {
                Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
            }
        }
        return try {
            client.translate(text).await()
        } catch (e: Exception) {
            // ML Kit pivots through English, so it needs that model too.
            val missing = models.missing(listOf(from, to, "en").distinct())
            if (missing.isNotEmpty()) throw ModelMissing(missing)
            throw e
        }
    }

    override fun close() {
        synchronized(clients) {
            clients.values.forEach { it.close() }
            clients.clear()
        }
    }
}
