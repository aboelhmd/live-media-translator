package dev.livemediatranslator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayModelTest {

    private val model = OverlayModel()

    private fun line(id: Long, src: String, tr: String?) = SubtitleLine(id, src, tr, final = true)
    private fun tail(src: String, tr: String?) = SubtitleLine(-1, src, tr, final = false)
    private fun texts(c: OverlayContent) = c.lines.map { it.text }

    @Test
    fun `shows the last two committed translations, then the tail translation`() {
        val model = OverlayModel(OverlayConfig(committedLines = 2))
        val st = SubtitleState(
            lines = listOf(line(1, "Один.", "One."), line(2, "Два.", "Two."), line(3, "Три.", "Three.")),
            tail = tail("Четы", "Fou"),
        )
        val c = model.update(st, captionWindowPresent = true, nowMs = 0)
        assertEquals(listOf("Two.", "Three.", "Fou"), texts(c))
        assertEquals(listOf(true, true, false), c.lines.map { it.final })
        assertEquals(listOf("Два.", "Три.", "Четы"), c.lines.map { it.source })
        assertTrue(c.visible)
    }

    @Test
    fun `lines without a translation yet are skipped`() {
        val st = SubtitleState(lines = listOf(line(1, "Один.", "One."), line(2, "Два.", null)), tail = tail("Три", null))
        assertEquals(listOf("One."), texts(model.update(st, true, 0)))
    }

    @Test
    fun `hides 5 s after the last change and comes back on new text`() {
        val st = SubtitleState(lines = listOf(line(1, "Один.", "One.")))
        assertTrue(model.update(st, true, 0).visible)
        assertTrue(model.update(st, true, 4_900).visible)
        assertFalse(model.update(st, true, 5_000).visible)
        val more = st.copy(tail = tail("Два", "Two"))
        val c = model.update(more, true, 6_000)
        assertTrue(c.visible)
        assertEquals(listOf("One.", "Two"), texts(c))
    }

    @Test
    fun `hides at once when the caption window goes away`() {
        val st = SubtitleState(lines = listOf(line(1, "Один.", "One.")))
        assertTrue(model.update(st, true, 0).visible)
        assertFalse(model.update(st, false, 100).visible)
    }

    @Test
    fun `nothing to show means hidden`() {
        assertFalse(model.update(SubtitleState(tail = tail("Привет", null)), true, 0).visible)
    }

    @Test
    fun `an error shows only while text waits for a translation`() {
        val failing = SubtitleState(lines = listOf(line(1, "Один.", null)), error = "model missing: ru")
        val c = model.update(failing, true, 0)
        assertTrue(c.lines.isEmpty())
        assertEquals("model missing: ru", c.error)
        assertTrue(c.visible)
        // An old error stays in SubtitleState; once translations work again it is not shown.
        val ok = failing.copy(lines = listOf(line(2, "Два.", "Two.")))
        val later = model.update(ok, true, 1_000)
        assertNull(later.error)
        assertEquals(listOf("Two."), texts(later))
    }

    @Test
    fun `an error for the newest text shows under older translations and stays while speech goes on`() {
        val ok = listOf(line(1, "Один.", "One."))
        val st = SubtitleState(lines = ok, tail = tail("Bilet", null), error = "Turkish not downloaded.")
        val c = model.update(st, true, 0)
        assertEquals("Turkish not downloaded.", c.error)
        assertEquals(listOf("One."), texts(c))
        // More untranslated speech after 4 s keeps it up past the 5 s idle rule.
        assertTrue(model.update(st.copy(tail = tail("Bilet mendil", null)), true, 4_000).visible)
        assertTrue(model.update(st.copy(tail = tail("Bilet mendil", null)), true, 8_000).visible)
        assertFalse(model.update(st.copy(tail = tail("Bilet mendil", null)), true, 9_000).visible)
    }

    @Test
    fun `hold keeps the box up through silence and a missing caption window`() {
        val st = SubtitleState(lines = listOf(line(1, "Один.", "One.")))
        model.update(st, true, 0, hold = true)
        assertTrue(model.update(st, true, 60_000, hold = true).visible)
        assertTrue(model.update(st, false, 61_000, hold = true).visible)
        assertFalse(model.update(st, false, 62_000, hold = false).visible)
        assertFalse(model.update(SubtitleState(), true, 63_000, hold = true).visible) // nothing to show
    }
}
