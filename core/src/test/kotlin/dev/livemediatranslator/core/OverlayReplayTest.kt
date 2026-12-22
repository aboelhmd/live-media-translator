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
 * Fixtures through stabilizer -> scheduler (fake translator) -> [OverlayModel],
 * sampled every 100 ms the way the overlay controller will.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OverlayReplayTest {

    @Test fun `ru-03 overlay`() = check("ru-03-sochi-live")
    @Test fun `en-01 overlay`() = check("en-01-office")

    private fun check(name: String) = runTest {
        val run = StabilizerReplay.run(Fixtures.load(name))
        val scheduler = TranslationScheduler(FakeTranslator(delayMs = 60), backgroundScope, "xx", "en",
            clock = { testScheduler.currentTime })
        val model = OverlayModel()
        val t0 = run.updates.first().first
        val shownFinal = HashMap<Long, String>()
        var lastActivity = Long.MIN_VALUE / 2
        var hiddenWhileSpeaking = 0
        var samples = 0

        for ((at, u) in run.updates) {
            val target = at - t0
            if (target > testScheduler.currentTime) advanceTimeBy(target - testScheduler.currentTime)
            scheduler.submit(u)
            runCurrent()
            if (u.committed.isNotEmpty()) lastActivity = at
            val c = model.update(scheduler.state.value, captionWindowPresent = true, nowMs = at)
            samples++

            assertTrue("$name: ${c.lines.size} entries at $at", c.lines.size <= OverlayConfig().committedLines + 1)
            for (l in c.lines.filter { it.final }) {
                val before = shownFinal.putIfAbsent(l.id, l.text)
                assertTrue("$name: line ${l.id} changed from '$before' to '${l.text}'", before == null || before == l.text)
            }
            // A sentence committed within the last 2 s must be on screen.
            if (at - lastActivity < 2_000 && !c.visible) hiddenWhileSpeaking++
        }
        assertEquals("$name: hidden while speaking", 0, hiddenWhileSpeaking)
        val missing = run.sentences.map { it.id }.filter { it !in shownFinal }
        assertTrue("$name: sentences never shown: $missing", missing.isEmpty())
        println("$name: $samples samples, ${shownFinal.size} sentences shown")
    }
}
