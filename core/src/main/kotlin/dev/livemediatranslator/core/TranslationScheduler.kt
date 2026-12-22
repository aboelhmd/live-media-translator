package dev.livemediatranslator.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlin.coroutines.ContinuationInterceptor

data class SchedulerConfig(
    /** Translate the live tail this long after it stops changing. */
    val tailDebounceMs: Long = 400,
    /** While the tail keeps changing, translate it at least this often. */
    val tailMaxWaitMs: Long = 1500,
    /** Committed lines kept in [SubtitleState.lines]. */
    val keepLines: Int = 12,
    /** Translations cached by source text. */
    val cacheSize: Int = 500,
)

/**
 * Drives a [Translator] from [StabilizerUpdate]s.
 *
 * - Committed sentences are translated once each, in order, by one worker;
 *   results are cached by source text (tail results too, so a tail that
 *   becomes a sentence unchanged costs no second call).
 * - The live tail is translated [SchedulerConfig.tailDebounceMs] after it
 *   stops changing, and at least every [SchedulerConfig.tailMaxWaitMs] while
 *   it keeps changing. A result is dropped if a newer request was made or
 *   the tail was cleared.
 * - Each text is sent to the translator once: a sentence committed while
 *   the same text is in flight as the tail waits for that request.
 *
 * - Until the source language is known ([from] null), nothing is sent to
 *   the translator; queued sentences go out once [setLanguages] gives one.
 * - A translator error (e.g. a model not downloaded) leaves that line
 *   untranslated and sets [SubtitleState.error]; work continues.
 *
 * All state is confined to one serial view of [scope]'s dispatcher, so
 * [submit] and [setLanguages] may be called from any thread.
 *
 * @param from  source language tag, or null while unknown.
 * @param clock milliseconds, monotonic; tests pass the virtual time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TranslationScheduler(
    private val translator: Translator,
    private val scope: CoroutineScope,
    from: String?,
    to: String,
    private val config: SchedulerConfig = SchedulerConfig(),
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val serial =
        ((scope.coroutineContext[ContinuationInterceptor] as? CoroutineDispatcher) ?: Dispatchers.Default).limitedParallelism(1)

    private val _state = MutableStateFlow(SubtitleState())
    val state: StateFlow<SubtitleState> = _state.asStateFlow()

    private val _translated = MutableSharedFlow<SubtitleLine>(extraBufferCapacity = 256)
    /** Every committed sentence once it has its translation, in commit order. */
    val translated: SharedFlow<SubtitleLine> = _translated.asSharedFlow()

    private data class Pair(val from: String?, val to: String)
    private val languages = MutableStateFlow(Pair(from, to))

    /** For the long-session test. */
    internal val cacheEntries: Int get() = cache.size

    private val cache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > config.cacheSize
    }

    /** Translator calls in flight, by cache key; confined to [serial]. */
    private val inflight = HashMap<String, Deferred<String?>>()

    private val sentences = Channel<Sentence>(Channel.UNLIMITED)
    private val worker = scope.launch(serial) {
        for (s in sentences) {
            val pair = languages.first { it.from != null }
            val translation = translate(pair, s.text)
            _state.update { st ->
                st.copy(lines = st.lines.map { if (it.id == s.id) it.copy(translation = translation) else it })
            }
            _translated.emit(SubtitleLine(s.id, s.text, translation, final = true))
        }
    }

    private var tailText = ""
    private var tailTranslation: String? = null
    private var tailPendingSince = -1L
    private var tailTimer: Job? = null
    private var tailRequest: Job? = null
    private var tailGeneration = 0L

    fun submit(update: StabilizerUpdate) {
        scope.launch(serial) { handle(update) }
    }

    /** Sets the language pair; text from now on uses it. [from] null = unknown. */
    fun setLanguages(from: String?, to: String) {
        scope.launch(serial) {
            val next = Pair(from, to)
            val old = languages.value
            if (next == old) return@launch
            languages.value = next
            // Drop history that would now look wrong: translations into the old
            // target, or untranslated pass-through (source == target). Lines
            // still waiting for a source language stay.
            if (old.from != null && (old.to != next.to || old.from == old.to)) {
                _state.update { it.copy(lines = emptyList()) }
                tailTranslation = null
                _state.update { st -> st.copy(tail = st.tail?.copy(translation = null)) }
            }
            // Re-translate the current tail with the new pair.
            if (tailText.isNotEmpty()) {
                tailTimer?.cancel(); tailPendingSince = -1
                fireTail()
            }
        }
    }

    private fun key(pair: Pair, text: String) = "${pair.from}|${pair.to}|$text"
    private fun cached(pair: Pair, text: String) = cache[key(pair, text)]

    /**
     * The translation of [text]: from the cache, from a call already in
     * flight, or from a new call. Null (and [SubtitleState.error] set) on
     * failure. Cancelling the caller does not cancel a shared call.
     */
    private suspend fun translate(pair: Pair, text: String): String? {
        val k = key(pair, text)
        cache[k]?.let { return it }
        val call = inflight.getOrPut(k) {
            scope.async(serial) {
                try {
                    translator.translate(text, pair.from!!, pair.to).also { cache[k] = it }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { it.copy(error = e.message ?: e.toString()) }
                    null
                } finally {
                    inflight.remove(k)
                }
            }
        }
        return call.await()
    }

    fun close() {
        sentences.close()
        tailTimer?.cancel()
        tailRequest?.cancel()
        worker.cancel()
        scope.launch(serial) { inflight.values.toList().forEach { it.cancel() } }
    }

    private fun handle(u: StabilizerUpdate) {
        for (s in u.committed) {
            _state.update { st ->
                val line = SubtitleLine(s.id, s.text, cached(languages.value, s.text), final = true)
                st.copy(lines = (st.lines + line).takeLast(config.keepLines))
            }
            // Through the worker even on a cache hit, so [translated] keeps commit order.
            sentences.trySend(s)
        }
        onTail(u.liveTail)
    }

    private fun onTail(text: String) {
        if (text == tailText) return
        tailText = text
        if (text.isEmpty()) {
            // The tail was committed (or cleared): nothing to translate, drop in-flight work.
            tailTimer?.cancel(); tailRequest?.cancel(); tailGeneration++
            tailPendingSince = -1; tailTranslation = null
            _state.update { it.copy(tail = null) }
            return
        }
        _state.update { it.copy(tail = SubtitleLine(-1, text, tailTranslation, final = false)) }
        cached(languages.value, text)?.let { hit ->
            tailTimer?.cancel(); tailPendingSince = -1
            showTailTranslation(hit); return
        }
        val now = clock()
        if (tailPendingSince < 0) tailPendingSince = now
        val wait = minOf(config.tailDebounceMs, (tailPendingSince + config.tailMaxWaitMs - now).coerceAtLeast(0))
        tailTimer?.cancel()
        tailTimer = scope.launch(serial) {
            delay(wait)
            fireTail()
        }
    }

    private fun fireTail() {
        val text = tailText
        tailPendingSince = -1
        val pair = languages.value
        if (text.isEmpty() || pair.from == null) return
        val gen = ++tailGeneration
        tailRequest?.cancel()
        tailRequest = scope.launch(serial) {
            val translation = translate(pair, text) ?: return@launch
            if (gen == tailGeneration) showTailTranslation(translation)
        }
    }

    /** Shows [translation] under the current tail; it may lag behind the tail's source. */
    private fun showTailTranslation(translation: String) {
        tailTranslation = translation
        _state.update { st -> st.tail?.let { st.copy(tail = it.copy(translation = translation)) } ?: st }
    }
}
