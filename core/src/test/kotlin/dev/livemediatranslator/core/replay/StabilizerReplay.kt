package dev.livemediatranslator.core.replay

import dev.livemediatranslator.core.CaptionSnapshot
import dev.livemediatranslator.core.CaptionStabilizer
import dev.livemediatranslator.core.Sentence
import dev.livemediatranslator.core.StabilizerUpdate

/** Feeds a fixture to a stabilizer the way the service will: snapshots plus 100 ms ticks. */
object StabilizerReplay {

    const val TICK_MS = 100L
    const val TAIL_MS = 3000L

    data class Result(val sentences: List<Sentence>, val updates: List<Pair<Long, StabilizerUpdate>>)

    fun run(snapshots: List<CaptionSnapshot>, stabilizer: CaptionStabilizer = CaptionStabilizer()): Result {
        val sentences = ArrayList<Sentence>()
        val updates = ArrayList<Pair<Long, StabilizerUpdate>>()
        fun take(at: Long, u: StabilizerUpdate) {
            sentences += u.committed
            updates += at to u
        }
        var now = snapshots.firstOrNull()?.uptimeMs ?: return Result(emptyList(), emptyList())
        for (s in snapshots) {
            while (now + TICK_MS < s.uptimeMs) {
                now += TICK_MS
                take(now, stabilizer.onTick(now))
            }
            now = s.uptimeMs
            take(now, stabilizer.onSnapshot(s))
        }
        val end = now + TAIL_MS
        while (now < end) {
            now += TICK_MS
            take(now, stabilizer.onTick(now))
        }
        return Result(sentences, updates)
    }
}
