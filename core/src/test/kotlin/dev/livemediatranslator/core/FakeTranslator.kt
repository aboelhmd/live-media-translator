package dev.livemediatranslator.core

import kotlinx.coroutines.delay

/**
 * Test translator: "EN<text>", after [delayMs] of virtual time; records every
 * call. Texts in [failOn] throw instead.
 */
class FakeTranslator(private val delayMs: Long = 100, private val failOn: Set<String> = emptySet()) : Translator {
    val calls = ArrayList<String>()
    val pairs = ArrayList<String>()
    override suspend fun translate(text: String, from: String, to: String): String {
        calls += text
        pairs += "$from>$to"
        delay(delayMs)
        if (text in failOn) throw IllegalStateException("model missing: $from")
        return "${to.uppercase()}<$text>"
    }
}
