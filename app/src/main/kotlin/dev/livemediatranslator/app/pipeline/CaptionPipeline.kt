package dev.livemediatranslator.app.pipeline

import android.os.SystemClock
import dev.livemediatranslator.app.capture.CaptureSink
import dev.livemediatranslator.app.settings.Settings
import dev.livemediatranslator.app.translate.LanguageDetector
import dev.livemediatranslator.app.translate.MlKitTranslator
import dev.livemediatranslator.core.CaptionSnapshot
import dev.livemediatranslator.core.CaptionStabilizer
import dev.livemediatranslator.core.LanguageSampler
import dev.livemediatranslator.core.SourceLanguagePolicy
import dev.livemediatranslator.core.StabilizerUpdate
import dev.livemediatranslator.core.TranslationScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Snapshots -> stabilizer -> scheduler -> ML Kit, with language detection.
 * Runs on the service's main-thread scope; publishes to [Live.state].
 */
class CaptionPipeline(
    private val scope: CoroutineScope,
    settings: Flow<Settings>,
    private val sink: CaptureSink,
) : AutoCloseable {

    private val stabilizer = CaptionStabilizer()
    private val policy = SourceLanguagePolicy()
    private val sampler = LanguageSampler()
    private val detector = LanguageDetector()
    private val engine = MlKitTranslator(Live.models)
    private val metered = MeteredTranslator(engine)
    private val scheduler = TranslationScheduler(metered, scope, from = null, to = "en")

    private var target = "en"
    private var detecting: Job? = null
    private var lastTail = ""
    private val commitTimes = HashMap<Long, Long>()
    private val jobs = ArrayList<Job>()

    init {
        // Turning the service off and on keeps the detected language.
        Live.state.value.let { if (!it.sourceFixed) policy.seed(it.source) }
        Live.mutableState.update { it.copy(running = true) }
        jobs += scope.launch {
            settings.collect { s ->
                target = s.target
                policy.fixed = s.fixedSource
                applyLanguages()
            }
        }
        jobs += scope.launch {
            scheduler.state.collect { st ->
                Live.mutableState.update {
                    it.copy(
                        subtitle = st,
                        calls = metered.calls.get(),
                        avgCallMs = metered.calls.get().let { n -> if (n == 0) 0 else metered.totalMs.get() / n },
                        maxCallMs = metered.maxMs.get(),
                    )
                }
            }
        }
        jobs += scope.launch {
            scheduler.translated.collect { line ->
                val latency = commitTimes.remove(line.id)?.let { SystemClock.elapsedRealtime() - it } ?: -1
                sink.translation(line, policy.current, target, latency)
                Live.mutableState.update { it.copy(history = (it.history + line).takeLast(50), lastSentenceMs = latency) }
            }
        }
    }

    fun onSnapshot(s: CaptionSnapshot) = handle(stabilizer.onSnapshot(s))

    /** Text not yet committed: the pause rule still needs ticks. */
    fun hasPending(): Boolean = lastTail.isNotEmpty()

    fun onTick(uptimeMs: Long) = handle(stabilizer.onTick(uptimeMs))

    private fun handle(u: StabilizerUpdate) {
        if (u.committed.isEmpty() && u.liveTail == lastTail) return // most ticks change nothing
        lastTail = u.liveTail
        for (s in u.committed) commitTimes[s.id] = SystemClock.elapsedRealtime()
        // Failed translations never take theirs out.
        while (commitTimes.size > MAX_COMMIT_TIMES) commitTimes.remove(commitTimes.keys.min())
        scheduler.submit(u)
        sampler.onUpdate(u.committed.map { it.text }, u.liveTail, languageUnknown = policy.current == null)?.let(::detect)
    }

    private fun detect(text: String) {
        if (detecting?.isActive == true) return
        detecting = scope.launch {
            val guesses = try { detector.guesses(text) } catch (e: Exception) { emptyList() }
            val before = policy.current
            policy.onSample(text, guesses)
            sink.language(text, guesses, policy.current)
            if (policy.current != before) applyLanguages()
        }
    }

    private fun applyLanguages() {
        scheduler.setLanguages(policy.current, target)
        Live.mutableState.update { it.copy(source = policy.current, sourceFixed = policy.fixed != null, target = target) }
        policy.current?.let { Live.models.refresh(listOf(it, target, "en").distinct()) }
    }

    override fun close() {
        jobs.forEach { it.cancel() }
        detecting?.cancel()
        scheduler.close()
        engine.close()
        detector.close()
        Live.mutableState.update { it.copy(running = false) }
    }

    private companion object {
        const val MAX_COMMIT_TIMES = 100
    }
}
