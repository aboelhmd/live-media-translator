package dev.livemediatranslator.core

import dev.livemediatranslator.core.replay.Fixtures
import dev.livemediatranslator.core.replay.StabilizerReplay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every fixture through stabilizer -> scheduler -> fake translator, on the fixture's own clock. */
@OptIn(ExperimentalCoroutinesApi::class)
class PipelineReplayTest {

    @Test fun `ru-01 pipeline`() = check("ru-01-car-battery")
    @Test fun `ru-02 pipeline`() = check("ru-02-sochi")
    @Test fun `en-01 pipeline`() = check("en-01-office")
    @Test fun `tr-01 pipeline`() = check("tr-01-show")

    private fun check(name: String) = runTest {
        val run = StabilizerReplay.run(Fixtures.load(name))
        val fake = FakeTranslator(delayMs = 150)
        val scheduler = TranslationScheduler(fake, backgroundScope, "xx", "en", clock = { testScheduler.currentTime })
        val t0 = run.updates.first().first
        val translated = ArrayList<SubtitleLine>()
        backgroundScope.launch { scheduler.translated.collect { translated += it } }
        runCurrent()
        for ((at, u) in run.updates) {
            val target = at - t0
            if (target > testScheduler.currentTime) advanceTimeBy(target - testScheduler.currentTime)
            scheduler.submit(u)
            runCurrent()
        }
        advanceTimeBy(5000); runCurrent()

        val sentenceTexts = run.sentences.map { it.text }
        // No text is ever sent to the engine twice (cache), so no sentence is translated twice.
        assertEquals("duplicate translator calls: ${fake.calls.groupingBy { it }.eachCount().filter { it.value > 1 }.keys.take(5)}", fake.calls.size, fake.calls.toSet().size)
        // Every committed sentence got its translation exactly once, in commit order.
        assertEquals(run.sentences.map { it.id }, translated.map { it.id })
        assertTrue(translated.all { it.translation == "EN<${it.source}>" })
        val sentenceCalls = fake.calls.count { it in sentenceTexts }
        val tailCalls = fake.calls.size - sentenceCalls
        val durationMs = run.updates.last().first - t0
        assertTrue("tail calls $tailCalls over budget", tailCalls <= durationMs / 400)
        println("$name: ${run.sentences.size} sentences, ${fake.calls.size} translator calls ($tailCalls tail), ${durationMs / 1000} s")
    }
}
