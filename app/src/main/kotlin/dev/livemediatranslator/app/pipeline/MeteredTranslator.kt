package dev.livemediatranslator.app.pipeline

import android.os.SystemClock
import dev.livemediatranslator.core.Translator
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Wraps a translator and counts calls and their duration. */
class MeteredTranslator(private val inner: Translator) : Translator {
    val calls = AtomicInteger()
    val totalMs = AtomicLong()
    val maxMs = AtomicLong()

    override suspend fun translate(text: String, from: String, to: String): String {
        val start = SystemClock.elapsedRealtime()
        try {
            return inner.translate(text, from, to)
        } finally {
            val ms = SystemClock.elapsedRealtime() - start
            calls.incrementAndGet(); totalMs.addAndGet(ms)
            maxMs.accumulateAndGet(ms) { a, b -> maxOf(a, b) }
        }
    }
}
