package dev.livemediatranslator.core

import dev.livemediatranslator.core.replay.Fixtures
import dev.livemediatranslator.core.replay.ReferenceTranscript
import dev.livemediatranslator.core.replay.StabilizerReplay
import dev.livemediatranslator.core.replay.VisibleLatency
import dev.livemediatranslator.core.replay.WordDiff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Phase 1 "done when": replaying every fixture yields each sentence exactly
 * once, in order, with no duplicates and no lost words.
 *
 * Measured as a word diff (match keys) between the committed sentences and
 * the offline reference transcript:
 * - no run of >= 3 duplicated words and no run of >= 3 missing words;
 * - small edits from late Live Caption rewrites at most 1 % of words.
 * - 90 % of sentences committed within [MAX_VISIBLE_P90_MS] of being fully
 *   on screen (the phone test showed 4-10 s waits as hard to follow).
 * A readable report goes to build/reports/stabilizer/<fixture>.txt.
 */
class StabilizerFixtureTest {

    private companion object {
        const val MAX_VISIBLE_P90_MS = 3000L
    }

    @Test fun `ru-01 replays cleanly`() = check("ru-01-car-battery")
    @Test fun `ru-02 replays cleanly`() = check("ru-02-sochi")
    @Test fun `en-01 replays cleanly`() = check("en-01-office")
    @Test fun `tr-01 replays cleanly`() = check("tr-01-show")
    // Once, Live Caption showed three words for 2 s with no change and then
    // replaced them: the pause rule committed them, as designed.
    @Test fun `ru-03 replays cleanly`() = check("ru-03-sochi-live", allowedExtraRuns = 1)

    /** [allowedExtraRuns]: short extra runs the viewer really saw before Live Caption replaced them. */
    private fun check(name: String, allowedExtraRuns: Int = 0) {
        val snaps = Fixtures.load(name)
        val run = StabilizerReplay.run(snaps)
        val ref = ReferenceTranscript.build(snaps).flatten().map { it.key }.filter { it.isNotEmpty() }
        val out = run.sentences.flatMap { CaptionText.words(it.text) }.map { it.key }.filter { it.isNotEmpty() }
        val diff = WordDiff.diff(ref, out)
        val visible = VisibleLatency.measure(snaps, run.sentences)
        writeReport(name, run, diff, visible)

        assertEquals("sentence ids unique", run.sentences.size, run.sentences.map { it.id }.toSet().size)
        assertTrue("sentences in time order", run.sentences.zipWithNext().all { (a, b) -> b.committedAtMs >= a.committedAtMs })
        var allowed = allowedExtraRuns
        val duplicated = diff.duplicatedRuns.filterNot { it.missing.isEmpty() && it.extra.size <= 3 && allowed-- > 0 }
        assertTrue("duplicated runs: ${duplicated.take(5)}", duplicated.isEmpty())
        assertTrue("missing runs: ${diff.missingRuns.take(5)}", diff.missingRuns.isEmpty())
        assertTrue("small edit rate ${"%.2f".format(diff.smallEditRate * 100)} %", diff.smallEditRate <= 0.01)
        assertTrue("visible latency p90 ${visible.quantile(0.9)} ms", visible.quantile(0.9) <= MAX_VISIBLE_P90_MS)
    }

    private fun writeReport(name: String, run: StabilizerReplay.Result, diff: WordDiff.Result, visible: VisibleLatency.Result) {
        val lat = run.sentences.map { it.committedAtMs - it.lastWordSeenAtMs }.sorted()
        fun q(p: Double) = if (lat.isEmpty()) 0 else lat[((lat.size - 1) * p).toInt()]
        val reasons = run.sentences.groupingBy { it.reason }.eachCount()
        val t0 = run.updates.firstOrNull()?.first ?: 0
        val text = buildString {
            appendLine("fixture: $name")
            appendLine("reference words: ${diff.refWords}  output words: ${diff.outWords}")
            appendLine("duplicated runs: ${diff.duplicatedRuns.size}  missing runs: ${diff.missingRuns.size}  " +
                "small edits: ${diff.smallEdits} (${"%.2f".format(diff.smallEditRate * 100)} %)")
            appendLine("sentences: ${run.sentences.size}  reasons: $reasons")
            appendLine("commit latency ms (last word seen -> commit): p50 ${q(0.5)}  p90 ${q(0.9)}  max ${lat.lastOrNull() ?: 0}")
            appendLine("visible latency ms (sentence on screen -> commit): p50 ${visible.quantile(0.5)}  " +
                "p90 ${visible.quantile(0.9)}  max ${visible.measured.lastOrNull() ?: 0}  unmatched ${visible.unmatched}")
            appendLine()
            appendLine("== diff hunks (ref index: -missing +extra)")
            diff.hunks.forEach { appendLine("  @${it.refIndex}: -${it.missing} +${it.extra}") }
            appendLine()
            appendLine("== sentences")
            run.sentences.forEachIndexed { i, it ->
                appendLine("%7.1fs  t%-2d %-14s +%4dms  vis %6s  %s".format((it.committedAtMs - t0) / 1000.0, it.transcript,
                    it.reason, it.committedAtMs - it.lastWordSeenAtMs, visible.latenciesMs[i]?.toString() ?: "-", it.text))
            }
        }
        File("build/reports/stabilizer").apply { mkdirs() }.resolve("$name.txt").writeText(text)
    }
}
