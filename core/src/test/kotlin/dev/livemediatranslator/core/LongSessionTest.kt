package dev.livemediatranslator.core

import dev.livemediatranslator.core.replay.Fixtures
import dev.livemediatranslator.core.replay.StabilizerReplay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hours of captions through one stabilizer, scheduler and overlay model: all
 * fixtures back to back, ten times, each round in new windows later in time.
 * State must stay bounded and the output must not drift.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LongSessionTest {

    private val rounds = 10

    /** All fixtures, shifted to start [startMs] later, in fresh window ids. */
    private fun round(k: Int, startMs: Long): List<CaptionSnapshot> {
        val out = ArrayList<CaptionSnapshot>()
        var at = startMs
        Fixtures.ALL.forEachIndexed { f, name ->
            val snaps = Fixtures.load(name)
            val t0 = snaps.first().uptimeMs
            for (s in snaps) out += s.copy(uptimeMs = at + (s.uptimeMs - t0), windowId = s.windowId + 100_000 * k + 1_000 * f)
            at = out.last().uptimeMs + GAP_MS
        }
        return out
    }

    @Test
    fun `ten rounds of every fixture stay bounded and do not drift`() = runTest {
        var start = 1_000_000L
        val snaps = ArrayList<CaptionSnapshot>()
        val roundStarts = ArrayList<Long>()
        repeat(rounds) { k ->
            roundStarts += start
            val r = round(k, start)
            snaps += r
            start = r.last().uptimeMs + GAP_MS
        }

        val stabilizer = CaptionStabilizer()
        val maxSizes = HashMap<String, Int>()
        val run = StabilizerReplay.run(snaps, stabilizer)
        // StabilizerReplay feeds the same stabilizer; sample its state along the way.
        val probe = CaptionStabilizer()
        for (s in snaps) {
            probe.onSnapshot(s)
            probe.stateSizes().forEach { (k, v) -> maxSizes.merge(k, v, ::maxOf) }
        }
        println("max stabilizer state: $maxSizes over ${snaps.size} snapshots, ${run.sentences.size} sentences")
        assertTrue("words $maxSizes", maxSizes.getValue("words") <= 600)
        assertTrue("births $maxSizes", maxSizes.getValue("births") <= 600)
        assertTrue("tail $maxSizes", maxSizes.getValue("committedTail") <= StabilizerConfig().anchorWords)

        // No drift: every round after the first commits exactly the same sentences.
        val perRound = (0 until rounds).map { k ->
            val from = roundStarts[k]
            val to = roundStarts.getOrElse(k + 1) { Long.MAX_VALUE }
            run.updates.filter { it.first in from until to }.flatMap { it.second.committed }.map { it.text }
        }
        println("sentences per round: ${perRound.map { it.size }}")
        for (k in 2 until rounds) assertEquals("round $k differs from round 1", perRound[1], perRound[k])
        assertTrue("round 0 vs 1: ${perRound[0].size} vs ${perRound[1].size}", kotlin.math.abs(perRound[0].size - perRound[1].size) <= 2)

        // Scheduler and overlay over the whole run: bounded too.
        val scheduler = TranslationScheduler(FakeTranslator(delayMs = 20), backgroundScope, "xx", "en", clock = { testScheduler.currentTime })
        val model = OverlayModel()
        val t0 = run.updates.first().first
        var maxLines = 0
        for ((at, u) in run.updates) {
            if (u.committed.isEmpty() && u.liveTail.isEmpty()) continue
            val target = at - t0
            if (target > testScheduler.currentTime) advanceTimeBy(target - testScheduler.currentTime)
            scheduler.submit(u)
            runCurrent()
            maxLines = maxOf(maxLines, scheduler.state.value.lines.size, model.update(scheduler.state.value, true, at).lines.size)
        }
        println("scheduler cache ${scheduler.cacheEntries}, max lines $maxLines")
        assertTrue(maxLines <= OverlayConfig().committedLines + 1)
        assertTrue(scheduler.cacheEntries <= SchedulerConfig().cacheSize)
    }

    private companion object {
        const val GAP_MS = 10_000L
    }
}
