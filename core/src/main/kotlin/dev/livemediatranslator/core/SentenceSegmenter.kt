package dev.livemediatranslator.core

import dev.livemediatranslator.core.CaptionText.Word

/**
 * Splits settled caption words into sentences.
 *
 * A sentence ends at `.` `?` `!` `…` (closing quotes and brackets allowed
 * after them), at a line break (Turkish sound-tag lines), or after
 * [wordLimit] words without punctuation (cut at the last comma if there is
 * one). Known abbreviations, single Latin initials and decimals do not end a
 * sentence.
 */
class SentenceSegmenter(
    private val wordLimit: Int = 25,
    private val minWordsBeforeComma: Int = 6,
) {
    data class Cut(val end: Int, val reason: CommitReason)

    /**
     * Cut points (exclusive word indices) for [words]. When [final], the
     * incomplete rest is cut too, with [finalReason].
     */
    fun cuts(words: List<Word>, final: Boolean, finalReason: CommitReason): List<Cut> {
        val out = ArrayList<Cut>()
        var start = 0
        var i = 0
        while (i < words.size) {
            if (i > start && words[i].lineBreakBefore) {
                out += Cut(i, CommitReason.LINE_BREAK); start = i
            }
            if (isTerminal(words[i].raw)) {
                out += Cut(i + 1, CommitReason.PUNCTUATION); start = i + 1
            } else if (i + 1 - start >= wordLimit) {
                val comma = (i downTo start + minWordsBeforeComma - 1).firstOrNull { words[it].raw.endsWith(',') }
                val end = (comma ?: i) + 1
                out += Cut(end, CommitReason.WORD_LIMIT); start = end
                i = end - 1
            }
            i++
        }
        if (final && start < words.size) out += Cut(words.size, finalReason)
        return out
    }

    private val closers = "\"'»”’)]"

    fun isTerminal(raw: String): Boolean {
        val w = raw.trimEnd { it in closers }
        if (w.isEmpty()) return false
        val last = w.last()
        if (last == '?' || last == '!' || last == '…') return true
        if (last != '.') return false
        if (w.endsWith("...")) return true
        val lower = w.lowercase()
        if (lower in ABBREVIATIONS) return false
        // Single Latin initial ("J.") or dotted abbreviations ("p.m.", "т.е.").
        if (w.length == 2 && w[0] in 'A'..'Z') return false
        if (DOTTED.matches(lower)) return false
        return true
    }

    companion object {
        private val DOTTED = Regex("""^(\p{L}\.){2,}$""")
        private val ABBREVIATIONS = setOf(
            // English
            "mr.", "mrs.", "ms.", "dr.", "st.", "vs.", "etc.", "jr.", "sr.", "prof.", "no.",
            // Russian
            "г.", "гг.", "ул.", "им.", "т.", "др.", "пр.",
            // Turkish
            "vb.", "vs.", "dr.", "prof.", "sn.",
        )
    }
}
