package dev.livemediatranslator.app.translate

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import dev.livemediatranslator.core.LanguageGuess
import kotlinx.coroutines.tasks.await

/** ML Kit on-device language identification (model bundled with the app). */
class LanguageDetector : AutoCloseable {

    private val client = LanguageIdentification.getClient(
        LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.1f).build()
    )

    suspend fun guesses(text: String): List<LanguageGuess> =
        client.identifyPossibleLanguages(text).await().map { LanguageGuess(it.languageTag, it.confidence) }

    override fun close() = client.close()
}
