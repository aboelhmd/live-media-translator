package dev.livemediatranslator.core

/**
 * A translation engine. Engines live in app/translate/ (ML Kit first) and
 * implement only this interface.
 */
interface Translator {
    /** Translates [text] from [from] to [to] (BCP-47 language tags, e.g. "ru", "en"). */
    suspend fun translate(text: String, from: String, to: String): String
}
