package dev.livemediatranslator.core.replay

import dev.livemediatranslator.core.CaptionSnapshot
import dev.livemediatranslator.core.CaptionText
import dev.livemediatranslator.core.Sentence

/**
 * What the viewer waits: from the first snapshot in which a committed
 * sentence's words are all on screen (by key, as one contiguous run) to its
 * commit.
 *
 * Measured from the snapshots alone, independent of the stabilizer's own
 * word ages, which restart when Live Caption rewrites earlier text. To keep
 * a short sentence ("Да") from matching an earlier occurrence, the run is
 * searched together with the last two words of the previous sentence in the
 * same transcript; if Live Caption rewrote that join, the sentence alone is
 * searched within [FALLBACK_MS] before its commit. A sentence that never
 * appears as one run (rewritten before commit) is left out.
 */
object VisibleLatency {

    const val FALLBACK_MS = 15_000L
    private const val LOOKBACK_MS = 90_000L

    data class Result(val latenciesMs: List<Long?>) {
        val measured = latenciesMs.filterNotNull().sorted()
        fun quantile(p: Double): Long = if (measured.isEmpty()) 0 else measured[((measured.size - 1) * p).toInt()]
        val unmatched get() = latenciesMs.count { it == null }
    }

    fun measure(snapshots: List<CaptionSnapshot>, sentences: List<Sentence>): Result {
        val keyed = snapshots.map { s -> s.uptimeMs to CaptionText.words(s.lines).map { it.key }.filter { it.isNotEmpty() } }
        fun keys(text: String) = CaptionText.words(text).map { it.key }.filter { it.isNotEmpty() }
        fun firstSeen(pattern: List<String>, from: Long, to: Long): Long? {
            if (pattern.isEmpty()) return null
            for ((t, ks) in keyed) {
                if (t < from) continue
                if (t > to) break
                if (contains(ks, pattern)) return t
            }
            return null
        }
        val out = sentences.mapIndexed { i, s ->
            val own = keys(s.text)
            val prev = sentences.getOrNull(i - 1)?.takeIf { it.transcript == s.transcript }?.let { keys(it.text).takeLast(2) }
            val seen = prev?.let { firstSeen(it + own, s.committedAtMs - LOOKBACK_MS, s.committedAtMs) }
                ?: firstSeen(own, s.committedAtMs - FALLBACK_MS, s.committedAtMs)
            seen?.let { s.committedAtMs - it }
        }
        return Result(out)
    }

    private fun contains(hay: List<String>, needle: List<String>): Boolean {
        if (needle.size > hay.size) return false
        outer@ for (start in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[start + j] != needle[j]) continue@outer
            return true
        }
        return false
    }
}
