package dev.livemediatranslator.core.replay

import dev.livemediatranslator.core.CaptionSnapshot
import dev.livemediatranslator.core.CaptionText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Self-tests for the oracle and the diff, so the acceptance test can trust them. */
class ReplayToolsTest {

    private var up = 0L
    private fun snap(win: Int, vararg lines: String) =
        CaptionSnapshot(up, up.also { up += 400 }, win, lines.toList(), "event")

    private fun keys(t: List<CaptionText.Word>) = t.joinToString(" ") { it.key }

    @Test
    fun `growth and tail rewrite give the final text`() {
        val ref = ReferenceTranscript.build(listOf(
            snap(1, "Наша кошка не"),
            snap(1, "Наша кошка не любит дож"),
            snap(1, "Наша кошка не любит дождь. Наверное, боится воды."),
        ))
        assertEquals(listOf("наша кошка не любит дождь наверное боится воды"), ref.map(::keys))
    }

    @Test
    fun `front trim keeps trimmed words, sound tags are dropped`() {
        val ref = ReferenceTranscript.build(listOf(
            snap(1, "One two three. Four five six seven."),
            snap(1, "[music]", "Four five six seven. Eight [sighs] nine ten."),
        ))
        assertEquals(listOf("one two three four five six seven eight nine ten"), ref.map(::keys))
    }

    @Test
    fun `new window with new text starts a new transcript, rotation does not`() {
        val ref = ReferenceTranscript.build(listOf(
            snap(1, "Alpha beta gamma delta."),
            snap(2, "Alpha beta gamma delta. Epsilon."),   // rotation: continues
            snap(3, "Something else entirely here."),       // after a pause
            snap(3, ""),                                    // empty reading ignored
        ))
        assertEquals(listOf("alpha beta gamma delta epsilon", "something else entirely here"), ref.map(::keys))
    }

    @Test
    fun `a short text in a closed box is not rewritten by the next box`() {
        val ref = ReferenceTranscript.build(listOf(snap(1, "Next"), snap(2, "Тихое зимнее утро.")))
        assertEquals(listOf("next", "тихое зимнее утро"), ref.map(::keys))
    }

    @Test
    fun `diff separates small edits from duplicated and missing runs`() {
        val ref = "a b c d e f g h i j".split(' ')
        val dup = WordDiff.diff(ref, "a b c d e c d e f g h i j".split(' '))
        assertEquals(1, dup.duplicatedRuns.size)
        val miss = WordDiff.diff(ref, "a b c g h i j".split(' '))
        assertEquals(1, miss.missingRuns.size)
        val sub = WordDiff.diff(ref, "a b x d e f g h i j".split(' '))
        assertTrue(sub.duplicatedRuns.isEmpty() && sub.missingRuns.isEmpty())
        assertEquals(1, sub.smallEdits)
    }
}
