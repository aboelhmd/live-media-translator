package dev.livemediatranslator.core.replay

/**
 * LCS word diff between a reference and an output, on match keys.
 * A hunk is a maximal run of non-equal words: [missing] words are in the
 * reference only, [extra] words in the output only.
 */
object WordDiff {

    data class Hunk(val refIndex: Int, val missing: List<String>, val extra: List<String>)

    data class Result(val refWords: Int, val outWords: Int, val hunks: List<Hunk>) {
        /** A run of >= 3 extra words: something was committed twice. */
        val duplicatedRuns get() = hunks.filter { it.extra.size >= 3 && it.missing.size < it.extra.size - 1 }
        /** A run of >= 3 missing words: something was never committed. */
        val missingRuns get() = hunks.filter { it.missing.size >= 3 && it.extra.size < it.missing.size - 1 }
        /** Small edits from late rewrites (each hunk counts as its larger side). */
        val smallEdits get() = (hunks - duplicatedRuns.toSet() - missingRuns.toSet()).sumOf { maxOf(it.missing.size, it.extra.size) }
        val smallEditRate get() = if (refWords == 0) 0.0 else smallEdits.toDouble() / refWords
    }

    fun diff(ref: List<String>, out: List<String>): Result {
        val n = ref.size
        val m = out.size
        // lcs[i][j] = LCS length of ref[i..] and out[j..]
        val lcs = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            lcs[i][j] = if (ref[i] == out[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
        val hunks = ArrayList<Hunk>()
        var i = 0
        var j = 0
        var start = -1
        val miss = ArrayList<String>()
        val extra = ArrayList<String>()
        fun flush() {
            if (miss.isNotEmpty() || extra.isNotEmpty()) hunks += Hunk(start, miss.toList(), extra.toList())
            miss.clear(); extra.clear(); start = -1
        }
        while (i < n || j < m) {
            when {
                i < n && j < m && ref[i] == out[j] -> { flush(); i++; j++ }
                j < m && (i == n || lcs[i][j + 1] >= lcs[i + 1][j]) -> { if (start < 0) start = i; extra += out[j]; j++ }
                else -> { if (start < 0) start = i; miss += ref[i]; i++ }
            }
        }
        flush()
        return Result(n, m, hunks)
    }
}
