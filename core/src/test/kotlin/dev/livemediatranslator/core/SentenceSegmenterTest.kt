package dev.livemediatranslator.core

import org.junit.Assert.assertEquals
import org.junit.Test

class SentenceSegmenterTest {

    private val seg = SentenceSegmenter(wordLimit = 25)

    private fun split(final: Boolean, vararg lines: String): List<Pair<String, CommitReason>> {
        val words = CaptionText.words(lines.toList())
        var start = 0
        return seg.cuts(words, final, CommitReason.PAUSE).map { c ->
            (CaptionText.join(words.subList(start, c.end)) to c.reason).also { start = c.end }
        }
    }

    @Test
    fun `ends at terminal punctuation and keeps the incomplete rest`() {
        assertEquals(
            listOf("Привет. " .trim() to CommitReason.PUNCTUATION, "Как дела?" to CommitReason.PUNCTUATION),
            split(false, "Привет. Как дела? Я тоже"),
        )
    }

    @Test
    fun `final flushes the rest with the given reason`() {
        assertEquals(listOf("Hello there." to CommitReason.PUNCTUATION, "and then" to CommitReason.PAUSE),
            split(true, "Hello there. and then"))
    }

    @Test
    fun `abbreviations, initials and decimals do not end a sentence`() {
        assertEquals(listOf("Mr. Brown met Dr. J. Smith at 3.5 p.m. today." to CommitReason.PUNCTUATION),
            split(false, "Mr. Brown met Dr. J. Smith at 3.5 p.m. today."))
        assertEquals(listOf("Это т.е. пример и т.д. всё." to CommitReason.PUNCTUATION),
            split(false, "Это т.е. пример и т.д. всё."))
    }

    @Test
    fun `ellipsis, exclamation and closing quotes end a sentence`() {
        assertEquals(listOf("Wait..." to CommitReason.PUNCTUATION, "No!" to CommitReason.PUNCTUATION,
            "He said \"go.\"" to CommitReason.PUNCTUATION), split(false, "Wait... No! He said \"go.\" and"))
    }

    @Test
    fun `line breaks are hard boundaries`() {
        assertEquals(listOf("Merhaba herkese" to CommitReason.LINE_BREAK),
            split(false, "Merhaba herkese", "Bugün hava güzel"))
    }

    @Test
    fun `word limit cuts at the last comma, else at the limit`() {
        val long = (1..30).joinToString(" ") { if (it == 20) "w$it," else "w$it" }
        val cuts = split(false, long)
        assertEquals(1, cuts.size)
        assertEquals(CommitReason.WORD_LIMIT, cuts[0].second)
        assertEquals(20, cuts[0].first.split(' ').size)
        val noComma = (1..30).joinToString(" ") { "w$it" }
        assertEquals(25, split(false, noComma)[0].first.split(' ').size)
    }
}
